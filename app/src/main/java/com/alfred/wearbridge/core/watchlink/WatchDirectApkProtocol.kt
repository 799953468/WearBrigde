package com.alfred.wearbridge.core.watchlink

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * Shared binary framing, transfer-mode naming, and LAN IPv4 selection helpers for direct
 * Phone <-> Watch APK streaming (`LAN TCP` and `Bluetooth RFCOMM`).
 *
 * Wire format (`WBAPK1`, identical on both TCP `Socket` and `BluetoothSocket` because neither side
 * relies on `shutdownOutput()`):
 * 1. Watch -> Phone: `WBAPK1 <transferId> <token>\n`
 * 2. Phone -> Watch: `OK <sizeBytes> <sha256>\n` (or `ERR <reason>\n`)
 * 3. Phone -> Watch: exact `<sizeBytes>` raw APK bytes
 * 4. Watch -> Phone: `DONE <actualSha256>\n` (or `ERR <reason>\n`)
 */
object WatchDirectApkProtocol {
    const val MAGIC = "WBAPK1"
    const val RFCOMM_SERVICE_NAME = "WearBridgeWatchLinkApk"
    val RFCOMM_UUID: UUID = UUID.fromString("8f3c2b10-5a4e-4d9c-9b2a-7e6f1d2c3b4a")

    /** Watch `hello.apkProto` level advertising direct TCP/RFCOMM + non-root PackageInstaller. */
    const val PROTO_DIRECT_V2 = 2

    const val MAX_APK_BYTES = 200L * 1024L * 1024L
    const val MAX_HEADER_LINE_BYTES = 512
    const val TCP_BUFFER_BYTES = 256 * 1024
    const val RFCOMM_BUFFER_BYTES = 32 * 1024
    const val PROGRESS_INTERVAL_MS = 150L
    const val MAX_CANDIDATE_HOSTS = 6

    const val TRANSPORT_LAN_TCP = "lan_tcp"
    const val TRANSPORT_BT_RFCOMM = "bt_rfcomm"
    const val TRANSPORT_DATA_LAYER = "data_layer"
    const val TRANSPORT_NONE = "none"

    const val ACK_STATUS_RECEIVED = "received"
    const val ACK_STATUS_FALLBACK_DATALAYER = "fallback_datalayer"
    const val ACK_STATUS_FAILED = "failed"

    private val EXCLUDED_IFACE_PREFIXES = listOf(
        "lo",
        "tun",
        "tap",
        "ppp",
        "rmnet",
        "ccmni",
        "clat",
        "v4-",
        "epdg",
        "dummy",
        "p2p",
        "bt-pan",
    )

    private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9_-]{8,64}$")

    data class InterfaceIpv4(
        val interfaceName: String,
        val hostAddress: String,
    )

    data class ClientHello(
        val transferId: String,
        val token: String,
    )

    data class ServerOk(
        val sizeBytes: Long,
        val sha256: String,
    )

    data class StreamTransferResult(
        val bytesTransferred: Long,
        val sha256: String,
    )

    fun isSafeTransferId(id: String): Boolean {
        return SAFE_ID_REGEX.matches(id)
    }

    fun transportDisplayName(transport: String): String {
        return when (transport) {
            TRANSPORT_LAN_TCP -> "局域网直连"
            TRANSPORT_BT_RFCOMM -> "蓝牙直连"
            TRANSPORT_DATA_LAYER -> "Data Layer"
            else -> "手表插件"
        }
    }

    fun formatSpeed(bytesPerSecond: Long): String {
        if (bytesPerSecond <= 0L) {
            return ""
        }
        return when {
            bytesPerSecond >= 1024L * 1024L -> {
                String.format(Locale.US, "%.1f MB/s", bytesPerSecond / (1024.0 * 1024.0))
            }
            bytesPerSecond >= 1024L -> {
                String.format(Locale.US, "%.0f KB/s", bytesPerSecond / 1024.0)
            }
            else -> "$bytesPerSecond B/s"
        }
    }

    fun formatClientHello(transferId: String, token: String): String {
        return "$MAGIC $transferId $token\n"
    }

    fun parseClientHello(line: String): ClientHello? {
        val parts = line.trim().split(' ')
        if (parts.size != 3 || parts[0] != MAGIC) {
            return null
        }
        val transferId = parts[1].trim()
        val token = parts[2].trim()
        if (!isSafeTransferId(transferId) || token.length < 32) {
            return null
        }
        return ClientHello(transferId = transferId, token = token)
    }

    fun formatServerOk(sizeBytes: Long, sha256: String): String {
        return "OK $sizeBytes ${sha256.lowercase(Locale.ROOT)}\n"
    }

    fun parseServerOk(line: String): ServerOk? {
        val parts = line.trim().split(' ')
        if (parts.size != 3 || parts[0] != "OK") {
            return null
        }
        val size = parts[1].toLongOrNull() ?: return null
        val sha = parts[2].trim().lowercase(Locale.ROOT)
        if (size <= 0L || size > MAX_APK_BYTES || sha.length != 64) {
            return null
        }
        return ServerOk(sizeBytes = size, sha256 = sha)
    }

    fun formatDone(sha256: String): String {
        return "DONE ${sha256.lowercase(Locale.ROOT)}\n"
    }

    fun parseDoneSha256(line: String): String? {
        val parts = line.trim().split(' ')
        if (parts.size != 2 || parts[0] != "DONE") {
            return null
        }
        val sha = parts[1].trim().lowercase(Locale.ROOT)
        return if (sha.length == 64) sha else null
    }

    fun formatError(reason: String): String {
        val sanitized = reason.replace('\r', ' ').replace('\n', ' ').trim().take(160)
        return "ERR ${sanitized.ifEmpty { "ERROR" }}\n"
    }

    /**
     * Reads one LF-terminated ASCII/UTF-8 header line up to [maxBytes] without buffering past LF,
     * so raw binary payload bytes immediately following the LF remain untouched in [input].
     */
    @Throws(IOException::class)
    fun readLineBounded(input: InputStream, maxBytes: Int = MAX_HEADER_LINE_BYTES): String {
        val buf = ByteArray(maxBytes)
        var count = 0
        while (true) {
            val b = input.read()
            if (b < 0) {
                if (count == 0) {
                    throw EOFException("Unexpected EOF while reading header line")
                }
                break
            }
            if (b == '\n'.code) {
                break
            }
            if (b == '\r'.code) {
                continue
            }
            if (count >= maxBytes) {
                throw IOException("Header line exceeds $maxBytes bytes")
            }
            buf[count++] = b.toByte()
        }
        return String(buf, 0, count, Charsets.UTF_8)
    }

    /**
     * Phone-side streaming handler once a direct client (`Socket` or `BluetoothSocket`) connects.
     * Verifies `WBAPK1` credentials, streams exact [sizeBytes] from [openPayload], and waits for
     * the watch's `DONE <sha256>` acknowledgment.
     *
     * @return `true` when authenticated and fully acknowledged; `false` if client auth was rejected.
     */
    @Throws(IOException::class)
    fun serveAuthenticatedStream(
        input: InputStream,
        output: OutputStream,
        expectedTransferId: String,
        expectedToken: String,
        sizeBytes: Long,
        expectedSha256: String,
        bufferBytes: Int,
        openPayload: () -> InputStream,
        nowMs: () -> Long = { System.currentTimeMillis() },
        onAuthenticated: () -> Unit = {},
        onProgress: (bytesSent: Long, totalBytes: Long, bytesPerSecond: Long) -> Unit = { _, _, _ -> },
    ): Boolean {
        val helloLine = readLineBounded(input)
        val hello = parseClientHello(helloLine)
        if (hello == null ||
            hello.transferId != expectedTransferId ||
            !WatchLinkAuth.constantTimeEquals(hello.token, expectedToken)
        ) {
            try {
                output.write(formatError("AUTH").toByteArray(Charsets.UTF_8))
                output.flush()
            } catch (_: Throwable) {
            }
            return false
        }

        onAuthenticated()
        val bufferedOut = BufferedOutputStream(output, bufferBytes)
        bufferedOut.write(formatServerOk(sizeBytes, expectedSha256).toByteArray(Charsets.UTF_8))
        bufferedOut.flush()

        val startedAt = nowMs()
        var sent = 0L
        var lastEmitAt = startedAt
        val buf = ByteArray(bufferBytes)
        openPayload().use { rawIn ->
            BufferedInputStream(rawIn, bufferBytes).use { fileIn ->
                while (sent < sizeBytes) {
                    val toRead = minOf(buf.size.toLong(), sizeBytes - sent).toInt()
                    val read = fileIn.read(buf, 0, toRead)
                    if (read < 0) {
                        throw EOFException("APK 文件读取提前结束（已读 $sent / $sizeBytes 字节）")
                    }
                    if (read == 0) {
                        continue
                    }
                    bufferedOut.write(buf, 0, read)
                    sent += read
                    val now = nowMs()
                    if (now - lastEmitAt >= PROGRESS_INTERVAL_MS) {
                        lastEmitAt = now
                        val elapsedMs = (now - startedAt).coerceAtLeast(1L)
                        val bps = (sent * 1000L) / elapsedMs
                        onProgress(sent, sizeBytes, bps)
                    }
                }
            }
        }
        bufferedOut.flush()
        val finalElapsedMs = (nowMs() - startedAt).coerceAtLeast(1L)
        onProgress(sizeBytes, sizeBytes, (sizeBytes * 1000L) / finalElapsedMs)

        val ackLine = readLineBounded(input)
        val doneSha = parseDoneSha256(ackLine)
        if (doneSha == null || !WatchLinkAuth.constantTimeEquals(doneSha, expectedSha256)) {
            throw IOException("手表端校验未通过：$ackLine")
        }
        return true
    }

    /**
     * Watch-side streaming client helper (also reusable in pure-JVM loopback tests).
     */
    @Throws(IOException::class)
    fun receiveAuthenticatedStream(
        input: InputStream,
        output: OutputStream,
        transferId: String,
        token: String,
        expectedSizeBytes: Long,
        expectedSha256: String,
        bufferBytes: Int,
        sinkOutput: OutputStream,
    ): StreamTransferResult {
        output.write(formatClientHello(transferId, token).toByteArray(Charsets.UTF_8))
        output.flush()

        val respLine = readLineBounded(input)
        val okHeader = parseServerOk(respLine)
            ?: throw IOException("手机端拒绝传输：$respLine")
        if (expectedSizeBytes > 0L && okHeader.sizeBytes != expectedSizeBytes) {
            try {
                output.write(formatError("SIZE_MISMATCH").toByteArray(Charsets.UTF_8))
                output.flush()
            } catch (_: Throwable) {
            }
            throw IOException("安装包大小不匹配（预期 $expectedSizeBytes，实际 ${okHeader.sizeBytes}）")
        }
        if (!WatchLinkAuth.constantTimeEquals(okHeader.sha256, expectedSha256)) {
            try {
                output.write(formatError("SHA_HEADER_MISMATCH").toByteArray(Charsets.UTF_8))
                output.flush()
            } catch (_: Throwable) {
            }
            throw IOException("安装包摘要头与签名指令不匹配")
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val targetBytes = okHeader.sizeBytes
        var received = 0L
        val buf = ByteArray(bufferBytes)
        BufferedOutputStream(sinkOutput, bufferBytes).use { fileOut ->
            while (received < targetBytes) {
                val toRead = minOf(buf.size.toLong(), targetBytes - received).toInt()
                val read = input.read(buf, 0, toRead)
                if (read < 0) {
                    throw EOFException("直连通道提前断开（已收 $received / $targetBytes 字节）")
                }
                if (read == 0) {
                    continue
                }
                digest.update(buf, 0, read)
                fileOut.write(buf, 0, read)
                received += read
            }
            fileOut.flush()
        }

        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
        if (!WatchLinkAuth.constantTimeEquals(actualSha, expectedSha256)) {
            try {
                output.write(formatError("SHA256_MISMATCH").toByteArray(Charsets.UTF_8))
                output.flush()
            } catch (_: Throwable) {
            }
            throw IOException("接收文件 SHA-256 校验失败")
        }

        output.write(formatDone(actualSha).toByteArray(Charsets.UTF_8))
        output.flush()
        return StreamTransferResult(bytesTransferred = received, sha256 = actualSha)
    }

    /**
     * Filters and ranks phone local IPv4 addresses suitable for direct watch connections:
     * 1. Wi-Fi client interfaces (`wlan*`)
     * 2. Phone Wi-Fi hotspot interfaces (`ap*`, `swlan*`, `softap*`)
     * 3. Other non-tunnel RFC1918 private LAN interfaces
     */
    fun selectPhoneCandidateIpv4s(candidates: List<InterfaceIpv4>): List<String> {
        val ranked = ArrayList<Pair<Int, String>>()
        for (candidate in candidates) {
            val iface = candidate.interfaceName.trim().lowercase(Locale.ROOT)
            val ip = candidate.hostAddress.trim()
            val octets = parseIpv4Octets(ip) ?: continue
            if (!isReachablePrivateIpv4(octets)) {
                continue
            }
            if (EXCLUDED_IFACE_PREFIXES.any { iface.startsWith(it) }) {
                continue
            }
            val priority = when {
                iface == "wlan0" -> 0
                iface.startsWith("wlan") -> 1
                iface.startsWith("ap") || iface.startsWith("swlan") || iface.startsWith("softap") -> 2
                else -> 3
            }
            ranked.add(priority to ip)
        }
        return ranked
            .sortedBy { it.first }
            .map { it.second }
            .distinct()
            .take(MAX_CANDIDATE_HOSTS)
    }

    /** Orders phone candidate hosts so any host sharing the watch's `/24` subnet is tried first. */
    fun sortHostsForWatchSubnet(hosts: List<String>, watchWifiIpv4: String?): List<String> {
        val cleaned = hosts.map { it.trim() }.filter { parseIpv4Octets(it) != null }.distinct()
        if (cleaned.size <= 1 || watchWifiIpv4.isNullOrBlank()) {
            return cleaned
        }
        val watchOctets = parseIpv4Octets(watchWifiIpv4) ?: return cleaned
        return cleaned.sortedBy { host ->
            val hostOctets = parseIpv4Octets(host)
            val sameSlash24 = hostOctets != null &&
                hostOctets[0] == watchOctets[0] &&
                hostOctets[1] == watchOctets[1] &&
                hostOctets[2] == watchOctets[2]
            if (sameSlash24) 0 else 1
        }
    }

    private fun isReachablePrivateIpv4(o: IntArray): Boolean {
        if (o[0] == 127 || o[0] == 0) {
            return false
        }
        if (o[0] == 169 && o[1] == 254) {
            return false
        }
        return o[0] == 10 ||
            (o[0] == 192 && o[1] == 168) ||
            (o[0] == 172 && o[1] in 16..31)
    }

    private fun parseIpv4Octets(ip: String): IntArray? {
        val parts = ip.trim().split('.')
        if (parts.size != 4) {
            return null
        }
        val out = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3) {
                return null
            }
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) {
                return null
            }
            out[i] = value
        }
        return out
    }
}
