package com.alfred.wearbridge.core.diagnostics

import com.alfred.wearbridge.core.health.PureJson
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Metadata describing one file entry archived inside an exported log ZIP. */
data class LogZipEntryMeta(
    val name: String,
    val sizeBytes: Long,
    val status: String = "ok",
    val note: String = "",
)

/** Final summary of a completed log ZIP archive on disk. */
data class LogZipArtifact(
    val file: File,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val entries: List<LogZipEntryMeta>,
) {
    val entryCount: Int
        get() = entries.size
}

/**
 * Pure-JVM streaming ZIP archive builder for WearBridge log exports.
 *
 * Enforces per-entry and total uncompressed byte budgets, defends against Zip-Slip path
 * traversal when merging child watch ZIP archives, writes an atomic temp file renamed on
 * completion, and prunes stale archives in the output directory.
 */
class LogZipWriter(
    private val outputDir: File,
    private val fileName: String,
    private val prunePrefix: String = "wearbridge_",
    private val maxStoredArchives: Int = DEFAULT_MAX_STORED_ARCHIVES,
    private val maxTotalUncompressedBytes: Long = DEFAULT_MAX_TOTAL_UNCOMPRESSED_BYTES,
) : Closeable {

    private val safeFileName = LogRedactor.sanitizeZipFileName(fileName)
    private val tempFile: File
    private val finalFile: File
    private val zos: ZipOutputStream
    private val recordedEntries = ArrayList<LogZipEntryMeta>()
    private val writtenEntryNames = LinkedHashSet<String>()
    private var totalUncompressedBytes: Long = 0L
    private var finished = false
    private var closed = false

    init {
        if (!outputDir.exists()) {
            outputDir.mkdirs()
        }
        tempFile = File(outputDir, "$safeFileName.tmp")
        finalFile = File(outputDir, safeFileName)
        if (tempFile.exists()) {
            tempFile.delete()
        }
        zos = ZipOutputStream(BufferedOutputStream(FileOutputStream(tempFile), IO_BUFFER_BYTES)).apply {
            setLevel(Deflater.DEFAULT_COMPRESSION)
        }
    }

    fun entriesSnapshot(): List<LogZipEntryMeta> {
        return recordedEntries.toList()
    }

    /**
     * Writes a UTF-8 text entry into the ZIP, optionally scrubbing PII and keeping the newest
     * tail when the text exceeds [maxBytes].
     */
    fun addTextEntry(
        entryName: String,
        content: String,
        maxBytes: Int = DEFAULT_MAX_ENTRY_BYTES,
        redact: Boolean = true,
        status: String = "ok",
        note: String = "",
    ): LogZipEntryMeta {
        val safeName = normalizeEntryPath(entryName)
            ?: throw IllegalArgumentException("Invalid ZIP entry path: $entryName")
        val uniqueName = deduplicateEntryName(safeName)
        val processed = if (redact) LogRedactor.redactText(content) else content
        val rawBytes = processed.toByteArray(StandardCharsets.UTF_8)

        val remainingBudget = (maxTotalUncompressedBytes - totalUncompressedBytes)
            .coerceAtLeast(0L)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        val effectiveLimit = minOf(maxBytes, remainingBudget)
        if (effectiveLimit <= 0) {
            val skipped = LogZipEntryMeta(
                name = uniqueName,
                sizeBytes = 0L,
                status = "skipped",
                note = "archive_budget_exceeded",
            )
            recordedEntries.add(skipped)
            return skipped
        }

        val (bytesToWrite, truncated) = if (rawBytes.size > effectiveLimit) {
            val banner = "[... truncated oldest ${rawBytes.size - effectiveLimit} bytes to fit $effectiveLimit byte limit ...]\n"
                .toByteArray(StandardCharsets.UTF_8)
            val tailBytes = (effectiveLimit - banner.size).coerceAtLeast(0)
            val tailStart = (rawBytes.size - tailBytes).coerceAtLeast(0)
            val out = ByteArray(banner.size + (rawBytes.size - tailStart))
            System.arraycopy(banner, 0, out, 0, banner.size)
            System.arraycopy(rawBytes, tailStart, out, banner.size, rawBytes.size - tailStart)
            out to true
        } else {
            rawBytes to false
        }

        zos.putNextEntry(ZipEntry(uniqueName))
        zos.write(bytesToWrite)
        zos.closeEntry()
        writtenEntryNames.add(uniqueName)
        totalUncompressedBytes += bytesToWrite.size.toLong()

        val combinedNote = buildList {
            if (note.isNotBlank()) {
                add(note)
            }
            if (truncated) {
                add("truncated_tail_kept")
            }
        }.joinToString(",")

        val meta = LogZipEntryMeta(
            name = uniqueName,
            sizeBytes = bytesToWrite.size.toLong(),
            status = status,
            note = combinedNote,
        )
        recordedEntries.add(meta)
        return meta
    }

    /**
     * Safely unpacks and merges entries from a verified child ZIP (for example, a watch log ZIP)
     * into this archive under [prefix] (e.g. `"watch"`), enforcing Zip-Slip traversal protection,
     * entry-count limits, and decompressed byte caps.
     */
    fun mergeZipUnderPrefix(
        sourceZip: File,
        prefix: String,
        maxEntries: Int = MAX_MERGED_ENTRIES,
        maxEntryBytes: Long = DEFAULT_MAX_MERGED_ENTRY_BYTES,
    ): List<LogZipEntryMeta> {
        val cleanPrefix = normalizeEntryPath(prefix)?.trimEnd('/')
            ?: throw IllegalArgumentException("Invalid merge prefix: $prefix")
        val added = ArrayList<LogZipEntryMeta>()
        val buffer = ByteArray(IO_BUFFER_BYTES)

        ZipFile(sourceZip).use { zip ->
            val enum = zip.entries()
            var count = 0
            while (enum.hasMoreElements()) {
                val srcEntry = enum.nextElement()
                if (srcEntry.isDirectory) {
                    continue
                }
                if (count >= maxEntries) {
                    break
                }
                val normalizedInner = normalizeEntryPath(srcEntry.name) ?: continue
                val targetName = deduplicateEntryName("$cleanPrefix/$normalizedInner")
                val remainingBudget = (maxTotalUncompressedBytes - totalUncompressedBytes).coerceAtLeast(0L)
                val cap = minOf(maxEntryBytes, remainingBudget)
                if (cap <= 0L) {
                    break
                }

                var copied = 0L
                var truncated = false
                zos.putNextEntry(ZipEntry(targetName))
                zip.getInputStream(srcEntry).use { rawIn ->
                    BufferedInputStream(rawIn, IO_BUFFER_BYTES).use { input ->
                        while (true) {
                            val left = cap - copied
                            if (left <= 0L) {
                                if (input.read() >= 0) {
                                    truncated = true
                                }
                                break
                            }
                            val toRead = minOf(buffer.size.toLong(), left).toInt()
                            val read = input.read(buffer, 0, toRead)
                            if (read < 0) {
                                break
                            }
                            if (read == 0) {
                                continue
                            }
                            zos.write(buffer, 0, read)
                            copied += read
                        }
                    }
                }
                zos.closeEntry()
                writtenEntryNames.add(targetName)
                totalUncompressedBytes += copied
                count += 1

                val meta = LogZipEntryMeta(
                    name = targetName,
                    sizeBytes = copied,
                    status = "ok",
                    note = if (truncated) "truncated_to_budget" else "",
                )
                recordedEntries.add(meta)
                added.add(meta)
            }
        }
        return added
    }

    /** Finalizes the ZIP, atomically moves it into place, prunes stale archives, and computes SHA-256. */
    fun finish(): LogZipArtifact {
        if (finished) {
            throw IllegalStateException("LogZipWriter already finished")
        }
        finished = true
        closed = true
        zos.finish()
        zos.close()

        if (finalFile.exists()) {
            finalFile.delete()
        }
        if (!tempFile.renameTo(finalFile)) {
            tempFile.copyTo(finalFile, overwrite = true)
            tempFile.delete()
        }
        pruneOldArchives(outputDir, prunePrefix, maxStoredArchives)

        return LogZipArtifact(
            file = finalFile,
            fileName = finalFile.name,
            sizeBytes = finalFile.length(),
            sha256 = computeSha256(finalFile),
            entries = recordedEntries.toList(),
        )
    }

    override fun close() {
        if (!closed) {
            closed = true
            try {
                zos.close()
            } catch (_: Throwable) {
            }
            if (!finished) {
                tempFile.delete()
            }
        }
    }

    private fun deduplicateEntryName(candidate: String): String {
        if (candidate !in writtenEntryNames) {
            return candidate
        }
        val dot = candidate.lastIndexOf('.')
        val stem = if (dot > 0) candidate.substring(0, dot) else candidate
        val ext = if (dot > 0) candidate.substring(dot) else ""
        var suffix = 2
        while (true) {
            val next = "${stem}_$suffix$ext"
            if (next !in writtenEntryNames) {
                return next
            }
            suffix += 1
        }
    }

    companion object {
        const val DEFAULT_MAX_STORED_ARCHIVES = 5
        const val DEFAULT_MAX_ENTRY_BYTES = 2 * 1024 * 1024
        const val DEFAULT_MAX_MERGED_ENTRY_BYTES = 8L * 1024L * 1024L
        const val DEFAULT_MAX_TOTAL_UNCOMPRESSED_BYTES = 64L * 1024L * 1024L
        const val MAX_MERGED_ENTRIES = 64
        private const val IO_BUFFER_BYTES = 64 * 1024

        /** Validates and normalizes a relative ZIP entry path, rejecting traversal or absolute paths. */
        fun normalizeEntryPath(rawPath: String): String? {
            val unified = rawPath.replace('\\', '/').trim().trimStart('/')
            if (unified.isEmpty() || unified.length > 240) {
                return null
            }
            val segments = unified.split('/')
            val safeSegments = ArrayList<String>(segments.size)
            for (seg in segments) {
                val trimmed = seg.trim()
                if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") {
                    return null
                }
                if (trimmed.contains(':') || trimmed.any { it.code < 32 }) {
                    return null
                }
                safeSegments.add(trimmed)
            }
            return safeSegments.joinToString("/")
        }

        fun formatByteSize(bytes: Long): String {
            if (bytes < 1024L) {
                return "$bytes B"
            }
            if (bytes < 1024L * 1024L) {
                return String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            }
            return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        }

        fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(IO_BUFFER_BYTES)
            BufferedInputStream(FileInputStream(file), IO_BUFFER_BYTES).use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) {
                        break
                    }
                    if (read == 0) {
                        continue
                    }
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun pruneOldArchives(dir: File, prefix: String, maxKeep: Int) {
            val files = dir.listFiles { file ->
                file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".zip")
            }?.sortedByDescending { it.lastModified() } ?: return
            for (stale in files.drop(maxKeep.coerceAtLeast(1))) {
                stale.delete()
            }
        }

        /** Formats a structured JSON `manifest.json` using [PureJson] (pure-JVM safe). */
        fun buildManifestJson(
            schemaVersion: Int,
            bundleType: String,
            generatedAtMs: Long,
            metadata: Map<String, Any?>,
            entries: List<LogZipEntryMeta>,
        ): String {
            return buildString(2048) {
                append('{')
                PureJson.appendKey(this, "schemaVersion", first = true)
                append(schemaVersion)
                PureJson.appendKey(this, "bundleType")
                PureJson.appendString(this, bundleType)
                PureJson.appendKey(this, "generatedAtMs")
                append(generatedAtMs)
                PureJson.appendKey(this, "metadata")
                append('{')
                var firstMeta = true
                for ((k, v) in metadata) {
                    if (v == null) {
                        continue
                    }
                    PureJson.appendKey(this, k, first = firstMeta)
                    firstMeta = false
                    when (v) {
                        is Boolean -> append(v)
                        is Number -> append(v)
                        else -> PureJson.appendString(this, LogRedactor.redactText(v.toString()))
                    }
                }
                append('}')
                PureJson.appendKey(this, "entries")
                append('[')
                entries.forEachIndexed { idx, item ->
                    if (idx > 0) {
                        append(',')
                    }
                    append('{')
                    PureJson.appendKey(this, "name", first = true)
                    PureJson.appendString(this, item.name)
                    PureJson.appendKey(this, "sizeBytes")
                    append(item.sizeBytes)
                    PureJson.appendKey(this, "status")
                    PureJson.appendString(this, item.status)
                    if (item.note.isNotBlank()) {
                        PureJson.appendKey(this, "note")
                        PureJson.appendString(this, item.note)
                    }
                    append('}')
                }
                append(']')
                append('}')
            }
        }
    }
}
