package com.alfred.wearbridge.data.recorder

import android.content.Context
import android.media.MediaScannerConnection
import android.util.Log
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.camera.VoiceRecorderPathPolicy
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.shell.ShellExecutor
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Result of attempting to import a watch recording into Xiaomi Sound Recorder. */
data class RecordingImportResult(
    val imported: Boolean,
    val destinationPath: String? = null,
    val usedRootFallback: Boolean = false,
    val skippedReason: String? = null,
)

/**
 * Phone-side bridge for Galaxy Watch Voice Recorder recordings.
 *
 * Receives [MediaBridgeContract.ACTION_RECORDER_FILE_RECEIVED] notifications from
 * `WatchVoiceRecorderHook`, validates paths against traversal/injection, copies the recording into
 * `/sdcard/MIUI/sound_recorder/` (trying standard Java File I/O first, then falling back to a
 * strictly single-quoted Root `cp`), and triggers `MediaScannerConnection.scanFile` so Xiaomi
 * Sound Recorder (including AI transcription) indexes the recording immediately.
 */
class VoiceRecorderBridge internal constructor(
    private val context: Context?,
    private val shell: ShellExecutor,
    private val targetDir: String,
    private val allowedSourceRoots: List<String>,
    private val executor: Executor,
    private val mediaScanner: (path: String, mimeType: String) -> Unit,
    private val logger: (String) -> Unit,
) {
    /** Production constructor used by `AppContainer` and `BridgeReceiver`. */
    constructor(context: Context, shell: ShellExecutor) : this(
        context = context.applicationContext,
        shell = shell,
        targetDir = MediaBridgeContract.DEFAULT_MI_SOUND_RECORDER_DIR,
        allowedSourceRoots = VoiceRecorderPathPolicy.DEFAULT_ALLOWED_SOURCE_ROOTS,
        executor = defaultExecutor,
        mediaScanner = { path, mimeType ->
            try {
                MediaScannerConnection.scanFile(
                    context.applicationContext,
                    arrayOf(path),
                    arrayOf(mimeType),
                    null,
                )
            } catch (t: Throwable) {
                Log.w(PackageNames.LOG_TAG, "VoiceRecorderBridge: scanFile failed for $path", t)
            }
        },
        logger = { msg -> Log.i(PackageNames.LOG_TAG, "VoiceRecorderBridge: $msg") },
    )

    /**
     * Asynchronously imports a received watch recording into Xiaomi Sound Recorder when
     * [importToMi] is enabled.
     */
    fun handleReceivedRecording(sourcePath: String, fileName: String, importToMi: Boolean) {
        if (!importToMi) {
            logger("auto-import disabled, skipping $fileName")
            return
        }
        executor.execute {
            val result = importRecordingSync(sourcePath, fileName)
            if (result.imported) {
                logger(
                    "imported ${result.destinationPath} " +
                        "(rootFallback=${result.usedRootFallback})",
                )
            } else {
                logger("import skipped/failed: ${result.skippedReason}")
            }
        }
    }

    /** Synchronous implementation exposed internally for deterministic pure-JVM unit tests. */
    internal fun importRecordingSync(
        sourcePath: String,
        fileName: String,
    ): RecordingImportResult {
        val validation = VoiceRecorderPathPolicy.validate(
            sourcePath = sourcePath,
            fileName = fileName,
            targetDir = targetDir,
            allowedSourceRoots = allowedSourceRoots,
        )
        val valid = when (validation) {
            is VoiceRecorderPathPolicy.ValidationResult.Valid -> validation
            is VoiceRecorderPathPolicy.ValidationResult.Invalid -> {
                return RecordingImportResult(
                    imported = false,
                    skippedReason = "rejected unsafe path: ${validation.reason}",
                )
            }
        }

        val sourceFile = File(valid.normalizedSourcePath)
        val destFile = File(valid.destinationPath)
        val allowedRootFiles = allowedSourceRoots.map(::File)

        // If the file is directly visible to our UID, also verify canonical path (blocks symlinks).
        if (sourceFile.exists()) {
            if (!sourceFile.isFile) {
                return RecordingImportResult(
                    imported = false,
                    skippedReason = "source is not a regular file",
                )
            }
            if (!VoiceRecorderPathPolicy.isWithinCanonicalRoot(sourceFile, allowedRootFiles)) {
                return RecordingImportResult(
                    imported = false,
                    skippedReason = "canonical source path escapes allowed recordings root",
                )
            }
            if (destFile.exists() && destFile.isFile &&
                destFile.length() == sourceFile.length() && destFile.length() > 0L
            ) {
                mediaScanner(valid.destinationPath, valid.mimeType)
                return RecordingImportResult(
                    imported = true,
                    destinationPath = valid.destinationPath,
                    usedRootFallback = false,
                    skippedReason = "already present with matching size",
                )
            }
            if (tryDirectFileCopy(sourceFile, destFile)) {
                mediaScanner(valid.destinationPath, valid.mimeType)
                return RecordingImportResult(
                    imported = true,
                    destinationPath = valid.destinationPath,
                    usedRootFallback = false,
                )
            }
        }

        // Fall back to strictly single-quoted Root copy (handles Android 14+ scoped storage isolation).
        val copyCmd = VoiceRecorderPathPolicy.buildRootCopyCommand(valid)
        val shellResult = shell.exec(copyCmd, timeoutSec = 20L)
        if (!shellResult.ok) {
            return RecordingImportResult(
                imported = false,
                destinationPath = valid.destinationPath,
                usedRootFallback = true,
                skippedReason = "root copy failed (code=${shellResult.code}): ${shellResult.text}",
            )
        }

        mediaScanner(valid.destinationPath, valid.mimeType)
        return RecordingImportResult(
            imported = true,
            destinationPath = valid.destinationPath,
            usedRootFallback = true,
        )
    }

    private fun tryDirectFileCopy(sourceFile: File, destFile: File): Boolean = try {
        val parent = destFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            false
        } else {
            val tempFile = File(parent, ".wearbridge_tmp_${destFile.name}")
            try {
                sourceFile.inputStream().use { input ->
                    tempFile.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                }
                if (tempFile.length() <= 0L) {
                    tempFile.delete()
                    false
                } else {
                    if (destFile.exists()) {
                        destFile.delete()
                    }
                    if (!tempFile.renameTo(destFile)) {
                        // Fallback when rename across mount points fails: direct overwrite.
                        tempFile.copyTo(destFile, overwrite = true)
                        tempFile.delete()
                    }
                    destFile.exists() && destFile.length() > 0L
                }
            } catch (_: Throwable) {
                tempFile.delete()
                false
            }
        }
    } catch (_: Throwable) {
        false
    }

    private companion object {
        private val defaultExecutor: Executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "WearBridge-VoiceRecorder").apply { isDaemon = true }
        }
    }
}
