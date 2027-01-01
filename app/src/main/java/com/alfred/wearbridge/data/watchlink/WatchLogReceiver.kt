package com.alfred.wearbridge.data.watchlink

import android.content.Context
import android.util.Log
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.watchlink.WatchLinkProtocol
import com.alfred.wearbridge.core.watchlink.WatchLogTransferMeta
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Staged watch log ZIP received over Wear OS Data Layer `ChannelClient`. */
data class StagedWatchLogZip(
    val transferId: String,
    val file: File,
    val sizeBytes: Long,
    val sha256: String,
    val validZipHeader: Boolean,
    val error: String? = null,
)

/** Abstraction over incoming watch log ZIP channel staging so [WatchPluginRepository] stays JVM-testable. */
interface WatchLogStagingStore {
    /** Registers an expected phone-initiated [transferId] before dispatching `export_logs_zip`. */
    fun expectTransfer(transferId: String)

    /** Handles an incoming `/wearbridge/watchplugin/logs/<transferId>` channel from the watch. */
    fun onChannelOpened(channel: ChannelClient.Channel) {}

    /** Waits for the channel stream for [transferId] to finish, returning the staged file metadata. */
    fun awaitStaged(transferId: String, timeoutSec: Long = 25L): StagedWatchLogZip?

    /** Removes tracking state and deletes any temporary staged ZIP file for [transferId]. */
    fun clearStaged(transferId: String)
}

/**
 * Phone-side receiver for watch log ZIPs streamed from DirtyFrag over Wear OS Data Layer
 * [ChannelClient] (`/wearbridge/watchplugin/logs/<transferId>`).
 *
 * Security:
 * - Unsolicited channels (transferIds not registered via [expectTransfer]) are rejected and closed.
 * - Enforces [WatchLogTransferMeta.MAX_LOG_ZIP_BYTES] (32 MB) hard limit.
 * - Computes incremental SHA-256 and checks PKZIP header magic; the caller only trusts/exports
 *   the file after verifying its SHA-256 against the HMAC-signed `RESULT` message.
 */
class AndroidWatchLogStagingStore(
    context: Context,
) : WatchLogStagingStore {

    private val appContext: Context = context.applicationContext
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-WatchLogRecv").apply { isDaemon = true }
    }

    private class PendingSlot {
        val latch = CountDownLatch(1)

        @Volatile
        var result: StagedWatchLogZip? = null

        @Volatile
        var claimed: Boolean = false
    }

    private val slots = ConcurrentHashMap<String, PendingSlot>()

    override fun expectTransfer(transferId: String) {
        if (!WatchLogTransferMeta.isSafeTransferId(transferId)) {
            return
        }
        slots[transferId] = PendingSlot()
    }

    override fun onChannelOpened(channel: ChannelClient.Channel) {
        val path = channel.path
        if (!path.startsWith(WatchLinkProtocol.PATH_LOG_CHANNEL_PREFIX)) {
            return
        }
        val transferId = path.removePrefix(WatchLinkProtocol.PATH_LOG_CHANNEL_PREFIX).trim()
        val slot = if (WatchLogTransferMeta.isSafeTransferId(transferId)) {
            slots[transferId]
        } else {
            null
        }
        if (slot == null) {
            Log.w(PackageNames.LOG_TAG, "WatchLogReceiver rejected unexpected channel path=$path")
            try {
                Wearable.getChannelClient(appContext).close(channel)
            } catch (_: Throwable) {
            }
            return
        }
        synchronized(slot) {
            if (slot.claimed) {
                Log.w(PackageNames.LOG_TAG, "WatchLogReceiver rejected duplicate channel transferId=$transferId")
                try {
                    Wearable.getChannelClient(appContext).close(channel)
                } catch (_: Throwable) {
                }
                return
            }
            slot.claimed = true
        }
        ioExecutor.execute {
            receiveIntoStage(channel, transferId, slot)
        }
    }

    override fun awaitStaged(transferId: String, timeoutSec: Long): StagedWatchLogZip? {
        val slot = slots[transferId] ?: return null
        slot.latch.await(timeoutSec, TimeUnit.SECONDS)
        return slot.result
    }

    override fun clearStaged(transferId: String) {
        val slot = slots.remove(transferId)
        slot?.result?.file?.delete()
    }

    private fun receiveIntoStage(
        channel: ChannelClient.Channel,
        transferId: String,
        slot: PendingSlot,
    ) {
        val stageDir = File(appContext.cacheDir, STAGE_SUBDIR).apply {
            if (!exists()) {
                mkdirs()
            }
        }
        pruneStaleStageFiles(stageDir)

        val outFile = File(stageDir, "$transferId.zip")
        val client = Wearable.getChannelClient(appContext)
        try {
            val inputStream = Tasks.await(client.getInputStream(channel), 30L, TimeUnit.SECONDS)
            val digest = MessageDigest.getInstance("SHA-256")
            val magic = ByteArray(4)
            var magicRead = 0
            var total = 0L

            inputStream.use { rawInput ->
                BufferedInputStream(rawInput, BUFFER_BYTES).use { input ->
                    BufferedOutputStream(FileOutputStream(outFile), BUFFER_BYTES).use { output ->
                        val buf = ByteArray(BUFFER_BYTES)
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) {
                                break
                            }
                            if (read == 0) {
                                continue
                            }
                            total += read
                            if (total > WatchLogTransferMeta.MAX_LOG_ZIP_BYTES) {
                                throw IllegalStateException("手表日志 ZIP 超过 32 MB 上限")
                            }
                            if (magicRead < 4) {
                                val take = minOf(4 - magicRead, read)
                                System.arraycopy(buf, 0, magic, magicRead, take)
                                magicRead += take
                            }
                            digest.update(buf, 0, read)
                            output.write(buf, 0, read)
                        }
                        output.flush()
                    }
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            val validMagic = magicRead == 4 && WatchLogTransferMeta.hasValidZipMagic(magic)
            Log.i(
                PackageNames.LOG_TAG,
                "WatchLogReceiver received id=$transferId bytes=$total validZip=$validMagic sha256=${sha.take(16)}",
            )
            slot.result = StagedWatchLogZip(
                transferId = transferId,
                file = outFile,
                sizeBytes = total,
                sha256 = sha,
                validZipHeader = validMagic,
            )
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "WatchLogReceiver failed id=$transferId: ${t.message}")
            outFile.delete()
            slot.result = StagedWatchLogZip(
                transferId = transferId,
                file = outFile,
                sizeBytes = 0L,
                sha256 = "",
                validZipHeader = false,
                error = "${t.javaClass.simpleName}: ${t.message ?: "通道接收失败"}",
            )
        } finally {
            try {
                client.close(channel)
            } catch (_: Throwable) {
            }
            slot.latch.countDown()
        }
    }

    private fun pruneStaleStageFiles(stageDir: File) {
        val cutoff = System.currentTimeMillis() - 30L * 60L * 1_000L
        stageDir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                file.delete()
            }
        }
    }

    companion object {
        private const val STAGE_SUBDIR = "watch_logs_stage"
        private const val BUFFER_BYTES = 64 * 1024
    }
}
