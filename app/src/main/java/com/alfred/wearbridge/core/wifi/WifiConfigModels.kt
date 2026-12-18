package com.alfred.wearbridge.core.wifi

/**
 * Samsung `/w_module_sec_watch_setting/wificonfigsync` security type codes verified against
 * `com.samsung.android.companionapps.wifi.WifiConfigSyncManager$WifiConfigConverter`.
 */
enum class WifiSecurityType(val samsungCode: Int) {
    NONE(0),
    OWE(1),
    WEP(2),
    PSK(3),
    SAE(4),
    ;

    val requiresPassword: Boolean
        get() = this == WEP || this == PSK || this == SAE
}

/**
 * Sanitized Wi-Fi network entry parsed from AOSP `WifiConfigStore.xml`.
 *
 * [toString] deliberately redacts [password] so credentials can never leak into logs.
 */
data class WifiNetworkConfig(
    /** Unquoted human-readable SSID (for display/filtering); quoted when serialized to Samsung JSON. */
    val ssid: String,
    val securityType: WifiSecurityType,
    /** Raw password (may already be quoted `"..."` or unquoted passphrase/hex); null for open networks. */
    val password: String? = null,
    val hidden: Boolean = false,
) {
    override fun toString(): String =
        "WifiNetworkConfig(ssid=$ssid, security=$securityType, hidden=$hidden, hasPassword=${!password.isNullOrEmpty()})"
}

/** Result of building the Samsung watch Wi-Fi sync payload. */
data class WifiSyncPayload(
    val networkCount: Int,
    /** Sanitized summary (SSIDs only, no passwords) for optional UI preview. */
    val ssids: List<String>,
    /** Exact JSON string expected by `/w_module_sec_watch_setting/wificonfigsync`. NEVER log this field. */
    val json: String,
) {
    override fun toString(): String = "WifiSyncPayload(networkCount=$networkCount)"
}

/**
 * Pure-JVM JSON builder matching `WifiConfigSyncManager.getSyncData()` and
 * `WifiConfigConverter.getJson()` verbatim:
 * `{"size":N,"wifiConfigs":[{"s":"\"SSID\"","k":3,"p":"\"psk\"","h":true},...]}`.
 */
object WifiConfigPayloadBuilder {
    private val HEX_64_REGEX = Regex("^[0-9a-fA-F]{64}$")

    fun build(networks: List<WifiNetworkConfig>): WifiSyncPayload? {
        val valid = networks.filter { isValidForSamsungWatch(it) }
        if (valid.isEmpty()) return null

        val json = buildString {
            append("{\"size\":").append(valid.size).append(",\"wifiConfigs\":[")
            valid.forEachIndexed { index, net ->
                if (index > 0) append(',')
                append("{\"s\":\"").append(escapeJson(ensureQuoted(net.ssid))).append('"')
                append(",\"k\":").append(net.securityType.samsungCode)
                if (net.securityType.requiresPassword) {
                    val formattedPassword = formatPasswordForSamsung(net.password.orEmpty(), net.securityType)
                    append(",\"p\":\"").append(escapeJson(formattedPassword)).append('"')
                }
                if (net.hidden) {
                    append(",\"h\":true")
                }
                append('}')
            }
            append("]}")
        }

        return WifiSyncPayload(
            networkCount = valid.size,
            ssids = valid.map { unquote(it.ssid) },
            json = json,
        )
    }

    internal fun isValidForSamsungWatch(net: WifiNetworkConfig): Boolean {
        if (unquote(net.ssid).isBlank()) return false
        if (net.securityType.requiresPassword && net.password.isNullOrBlank()) return false
        return true
    }

    internal fun unquote(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) {
            trimmed.substring(1, trimmed.length - 1)
        } else {
            trimmed
        }
    }

    internal fun ensureQuoted(raw: String): String {
        val inner = unquote(raw)
        return "\"$inner\""
    }

    private fun formatPasswordForSamsung(rawPassword: String, securityType: WifiSecurityType): String {
        val trimmed = rawPassword.trim()
        // 64-char hex raw PSK in Android WifiConfiguration is kept unquoted.
        if (securityType == WifiSecurityType.PSK && HEX_64_REGEX.matches(trimmed)) {
            return trimmed
        }
        return if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) {
            trimmed
        } else {
            "\"$trimmed\""
        }
    }

    private fun escapeJson(value: String): String = buildString(value.length + 8) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
                }
            }
        }
    }
}
