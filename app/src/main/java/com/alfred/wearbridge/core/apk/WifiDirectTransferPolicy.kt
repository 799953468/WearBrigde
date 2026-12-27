package com.alfred.wearbridge.core.apk

import java.io.FileNotFoundException
import java.util.Locale

/**
 * Pure-JVM policy constants and decision helpers for Samsung watch-plugin Wi-Fi Direct APK
 * transfers (`WatchApkInstallHook` / `WatchWifiDirectTurboHook`).
 */
object WifiDirectTransferPolicy {
    /** Buffer size used when staging local APKs or copying ContentProvider streams (128 KB). */
    const val FILE_STAGE_BUFFER_BYTES = 128 * 1024

    /** Buffer size used for Wear OS DataLayer `ChannelClient` APK streaming (64 KB). */
    const val WATCHLINK_CHANNEL_BUFFER_BYTES = 64 * 1024

    /** Chunk size used when streaming APK payloads into the Wi-Fi Direct TCP socket (128 KB). */
    const val WIFI_STREAM_BUFFER_BYTES = 128 * 1024

    /** User-space `BufferedOutputStream` capacity wrapping the Wi-Fi Direct TCP socket (256 KB). */
    const val SOCKET_OUTPUT_BUFFER_BYTES = 256 * 1024

    /** Kernel TCP `SO_SNDBUF` hint for saturating Wi-Fi Direct links (512 KB). */
    const val SOCKET_SEND_BUFFER_BYTES = 512 * 1024

    /** Kernel TCP `SO_RCVBUF` hint for Wi-Fi Direct sockets (128 KB). */
    const val SOCKET_RECV_BUFFER_BYTES = 128 * 1024

    /** Per-attempt TCP SYN connect timeout to the watch's port 9011 server (3.5 s). */
    const val SOCKET_CONNECT_TIMEOUT_MS = 3_500

    /**
     * `SO_TIMEOUT` while waiting for the watch's `"done"` UTF acknowledgment after `shutdownOutput()`.
     * Samsung's stock 5 s timeout can false-fail on large APKs while the watch flushes flash storage.
     */
    const val SOCKET_READ_ACK_TIMEOUT_MS = 15_000

    /** Fast TCP connect attempts to bridge the race before watch `ServerSocket(9011)` starts listening. */
    const val SOCKET_MAX_CONNECT_ATTEMPTS = 6

    /** Delay between consecutive TCP connect attempts when `ConnectException` occurs (250 ms). */
    const val SOCKET_RETRY_BACKOFF_MS = 250L

    /** Fast timeout waiting for watch `watchface_wifi_flag_response` (down from Samsung's 60 s). */
    const val WIFI_FLAG_FAST_TIMEOUT_MS = 12_000L

    /** Fast timeout for Wi-Fi Direct P2P handshake steps during an active APK push (down from 30–40 s). */
    const val P2P_HANDSHAKE_FAST_TIMEOUT_MS = 15_000L

    /** Watchdog timeout waiting for `WATCHFACE_WIFI_SERVER_READY` after P2P link forms (10 s). */
    const val PEER_SERVER_READY_TIMEOUT_MS = 10_000L

    /**
     * Grace window for `WIFI_P2P_PEERS_CHANGED_ACTION` discovery results (10 s).
     * Prevents Samsung's `WiFiDirectManager.handlePeerList` from aborting with `-4` on the initial
     * empty peer-list broadcast fired immediately after `discoverPeers()`.
     */
    const val PEER_DISCOVERY_GRACE_MS = 10_000L

    /**
     * Delay before escalating API 33+ `discoverPeersOnSocialChannels()` (2.4 GHz ch 1/6/11 only)
     * to a full-channel `discoverPeers()` scan so 5 GHz / non-social listen channels are found.
     */
    const val SOCIAL_TO_FULL_SCAN_ESCALATION_MS = 2_500L

    /** Max attempts when opening WearBridge's FileProvider URI right after AppsFilter pre-warm. */
    const val PROVIDER_VISIBILITY_MAX_ATTEMPTS = 5

    /** Base linear backoff delay (ms) between FileProvider visibility retries (60/120/180/240 ms). */
    const val PROVIDER_VISIBILITY_BASE_DELAY_MS = 60L

    private val nonP2pTunnelPrefixes = listOf(
        "tun",
        "tap",
        "ppp",
        "rmnet",
        "ccmni",
        "clat",
        "v4-",
        "lo",
        "dummy",
        "epdg",
    )

    data class InterfaceIpv4Candidate(
        val interfaceName: String,
        val hostAddress: String,
    )

    /** Normalizes a MAC address string to lowercase trimmed form, returning `""` for null/placeholder values. */
    fun normalizeMacAddress(mac: String?): String {
        val trimmed = mac?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return if (trimmed.isEmpty() || trimmed == "null") "" else trimmed
    }

    /** Case-insensitive comparison of two Wi-Fi Direct / Bluetooth MAC addresses. */
    fun matchesPeerMac(expectedMac: String?, candidateMac: String?): Boolean {
        val expected = normalizeMacAddress(expectedMac)
        val candidate = normalizeMacAddress(candidateMac)
        return expected.isNotEmpty() && expected == candidate
    }

    /**
     * Resolves all expected watch Wi-Fi P2P MAC addresses from Samsung's `prefWifiP2pAddressMap`
     * (`btMac -> p2pMac`), matching Bluetooth MAC keys case-insensitively.
     */
    fun lookupExpectedPeerMacs(
        addressMap: Map<*, *>?,
        requestedAddresses: Iterable<*>?,
    ): List<String> {
        if (addressMap.isNullOrEmpty() || requestedAddresses == null) return emptyList()
        val requestedNorm = requestedAddresses
            .mapNotNull { normalizeMacAddress(it as? String).takeIf(String::isNotEmpty) }
            .toSet()
        if (requestedNorm.isEmpty()) return emptyList()

        val result = ArrayList<String>(requestedNorm.size)
        for ((rawKey, rawVal) in addressMap) {
            val keyNorm = normalizeMacAddress(rawKey as? String)
            val valNorm = normalizeMacAddress(rawVal as? String)
            if (keyNorm in requestedNorm && valNorm.isNotEmpty() && valNorm !in result) {
                result.add(valNorm)
            }
        }
        return result
    }

    /** Returns `true` only once the discovery grace window has elapsed without finding the watch peer. */
    fun shouldAbortPeerDiscovery(
        discoveryStartedAtMs: Long,
        nowMs: Long,
        graceMs: Long = PEER_DISCOVERY_GRACE_MS,
    ): Boolean {
        if (discoveryStartedAtMs <= 0L) return true
        val elapsed = nowMs - discoveryStartedAtMs
        return elapsed >= graceMs
    }

    /** Returns `true` when social-channel discovery should be escalated to a full-band P2P scan. */
    fun shouldEscalateToFullChannelDiscovery(
        discoveryStartedAtMs: Long,
        alreadyEscalated: Boolean,
        nowMs: Long,
        escalationMs: Long = SOCIAL_TO_FULL_SCAN_ESCALATION_MS,
    ): Boolean {
        if (alreadyEscalated || discoveryStartedAtMs <= 0L) return false
        return (nowMs - discoveryStartedAtMs) >= escalationMs
    }

    /** Shortens Samsung's 60 s watch Wi-Fi flag timer during `application_package` transfers. */
    fun clampWifiFlagTimeoutMs(
        originalDelayMs: Long,
        isAppPackageTransfer: Boolean,
    ): Long = if (isAppPackageTransfer && originalDelayMs > WIFI_FLAG_FAST_TIMEOUT_MS) {
        WIFI_FLAG_FAST_TIMEOUT_MS
    } else {
        originalDelayMs
    }

    /**
     * Shortens Samsung's 30 s / 40 s P2P connection handshake timers during an active APK push,
     * while leaving the 10-minute (`600_000L`) connected session keep-alive timer untouched.
     */
    fun clampP2pHandshakeTimeoutMs(
        originalTimeoutMs: Long,
        activeApkPush: Boolean,
    ): Long = if (activeApkPush && originalTimeoutMs in 25_000L..60_000L) {
        P2P_HANDSHAKE_FAST_TIMEOUT_MS
    } else {
        originalTimeoutMs
    }

    /** Returns `true` when [name] looks like an Android Wi-Fi Direct interface (`p2p-wlan0-0`, `p2p0`, etc.). */
    fun isP2pInterfaceName(name: String?): Boolean {
        val lower = name?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return lower.startsWith("p2p") || lower.contains("p2p")
    }

    /** Checks whether two IPv4 literal addresses share the same `/24` prefix. */
    fun sameIpv4Slash24(ipA: String?, ipB: String?): Boolean {
        val a = parseIpv4Octets(ipA) ?: return false
        val b = parseIpv4Octets(ipB) ?: return false
        return a[0] == b[0] && a[1] == b[1] && a[2] == b[2]
    }

    /**
     * Selects the phone's local Wi-Fi Direct IPv4 address for talking to [peerOrGoIpv4].
     *
     * Used both to bind outbound TCP sockets to `p2p*` (preventing VPN `tun0` or mobile-data default
     * routes from hijacking `192.168.49.x` traffic) and to report a valid local IP when the watch
     * negotiates as Wi-Fi P2P Group Owner.
     */
    fun selectLocalP2pIpv4ForPeer(
        candidates: List<InterfaceIpv4Candidate>,
        peerOrGoIpv4: String?,
    ): String? {
        if (candidates.isEmpty()) return null
        val peerTrimmed = peerOrGoIpv4?.trim().orEmpty()
        val valid = candidates.filter { candidate ->
            val octets = parseIpv4Octets(candidate.hostAddress) ?: return@filter false
            octets[0] != 127 && candidate.hostAddress.trim() != peerTrimmed
        }
        if (valid.isEmpty()) return null

        // 1. Best match: a p2p* interface on the exact same /24 subnet as peerOrGoIpv4.
        valid.firstOrNull {
            isP2pInterfaceName(it.interfaceName) && sameIpv4Slash24(it.hostAddress, peerTrimmed)
        }?.let { return it.hostAddress.trim() }

        // 2. Non-tunnel interface on the exact same /24 subnet (e.g. OEM interface naming).
        valid.firstOrNull {
            !isTunnelOrCellularInterface(it.interfaceName) && sameIpv4Slash24(it.hostAddress, peerTrimmed)
        }?.let { return it.hostAddress.trim() }

        // 3. Fallback when peerOrGoIpv4 is empty/unknown: active non-link-local p2p* IPv4.
        valid.firstOrNull { candidate ->
            val octets = parseIpv4Octets(candidate.hostAddress) ?: return@firstOrNull false
            isP2pInterfaceName(candidate.interfaceName) && !(octets[0] == 169 && octets[1] == 254)
        }?.let { return it.hostAddress.trim() }

        return null
    }

    /** Returns true when a `FileNotFoundException` indicates Android 11+ AppsFilter provider visibility miss. */
    fun isProviderVisibilityMiss(error: FileNotFoundException): Boolean =
        error.message?.contains("No content provider", ignoreCase = true) == true

    /**
     * Retries [block] with progressive linear backoff when [FileNotFoundException] reports a
     * transient `"No content provider"` AppsFilter visibility miss.
     */
    fun <T> retryOnProviderVisibilityMiss(
        maxAttempts: Int = PROVIDER_VISIBILITY_MAX_ATTEMPTS,
        baseDelayMs: Long = PROVIDER_VISIBILITY_BASE_DELAY_MS,
        sleep: (Long) -> Unit = Thread::sleep,
        onRetry: (attempt: Int, delayMs: Long) -> Unit = { _, _ -> },
        block: () -> T,
    ): T {
        val attempts = maxAttempts.coerceAtLeast(1)
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: FileNotFoundException) {
                if (!isProviderVisibilityMiss(e) || attempt >= attempts - 1) {
                    throw e
                }
                attempt++
                val delayMs = baseDelayMs * attempt
                onRetry(attempt, delayMs)
                try {
                    sleep(delayMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                }
            }
        }
    }

    private fun isTunnelOrCellularInterface(name: String?): Boolean {
        val lower = name?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return nonP2pTunnelPrefixes.any { lower.startsWith(it) }
    }

    private fun parseIpv4Octets(ip: String?): IntArray? {
        val raw = ip?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val parts = raw.split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3) return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            octets[i] = value
        }
        return octets
    }
}
