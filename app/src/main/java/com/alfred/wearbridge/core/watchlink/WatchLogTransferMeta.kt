package com.alfred.wearbridge.core.watchlink

import com.alfred.wearbridge.core.diagnostics.LogRedactor
import java.util.Locale

/**
 * Pure-JVM codec for the authenticated Watch -> Phone log ZIP transfer metadata line embedded
 * at the top of a signed `WatchLinkProtocol.Result.text` payload:
 *
 * `[log.zip] transferId=<id> file=<fileName> size=<bytes> sha256=<64-hex> privileged=<0|1> entries=<n>`
 */
data class WatchLogTransferMeta(
    val transferId: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val privileged: Boolean,
    val entryCount: Int,
) {
    companion object {
        const val HEADER_PREFIX = "[log.zip]"
        const val MAX_LOG_ZIP_BYTES = 32L * 1024L * 1024L
        private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9_-]{8,64}$")
        private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")

        fun isSafeTransferId(id: String): Boolean {
            return SAFE_ID_REGEX.matches(id)
        }

        /** Checks the standard PKZIP local file header magic (`PK\x03\x04` or empty archive `PK\x05\x06`). */
        fun hasValidZipMagic(headerBytes: ByteArray): Boolean {
            if (headerBytes.size < 4) {
                return false
            }
            val isPk = headerBytes[0] == 0x50.toByte() && headerBytes[1] == 0x4B.toByte()
            if (!isPk) {
                return false
            }
            val isLocal = headerBytes[2] == 0x03.toByte() && headerBytes[3] == 0x04.toByte()
            val isEmptyArchive = headerBytes[2] == 0x05.toByte() && headerBytes[3] == 0x06.toByte()
            return isLocal || isEmptyArchive
        }

        fun format(meta: WatchLogTransferMeta): String {
            val safeFile = LogRedactor.sanitizeZipFileName(meta.fileName, "wearbridge_watch_logs.zip")
            val priv = if (meta.privileged) 1 else 0
            return "$HEADER_PREFIX transferId=${meta.transferId} file=$safeFile size=${meta.sizeBytes} " +
                "sha256=${meta.sha256.lowercase(Locale.ROOT)} privileged=$priv entries=${meta.entryCount}"
        }

        fun parse(resultText: String): WatchLogTransferMeta? {
            if (resultText.isBlank()) {
                return null
            }
            val headerLine = resultText.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith(HEADER_PREFIX) }
                ?: return null

            val tokens = headerLine.removePrefix(HEADER_PREFIX).trim().split(Regex("\\s+"))
            val fields = HashMap<String, String>(8)
            for (token in tokens) {
                val eq = token.indexOf('=')
                if (eq <= 0 || eq >= token.length - 1) {
                    continue
                }
                fields[token.substring(0, eq)] = token.substring(eq + 1)
            }

            val transferId = fields["transferId"]?.trim().orEmpty()
            val sizeBytes = fields["size"]?.toLongOrNull() ?: -1L
            val sha256 = fields["sha256"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (!isSafeTransferId(transferId)) {
                return null
            }
            if (sizeBytes <= 0L || sizeBytes > MAX_LOG_ZIP_BYTES) {
                return null
            }
            if (!SHA256_HEX_REGEX.matches(sha256)) {
                return null
            }

            val fileName = LogRedactor.sanitizeZipFileName(
                raw = fields["file"],
                fallback = "wearbridge_watch_logs.zip",
            )
            val privileged = fields["privileged"] == "1" || fields["privileged"].equals("true", ignoreCase = true)
            val entryCount = fields["entries"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            return WatchLogTransferMeta(
                transferId = transferId,
                fileName = fileName,
                sizeBytes = sizeBytes,
                sha256 = sha256,
                privileged = privileged,
                entryCount = entryCount,
            )
        }
    }
}
