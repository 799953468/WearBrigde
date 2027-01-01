package com.alfred.wearbridge.core.diagnostics

/**
 * Pure-JVM privacy scrubber and filename sanitizer for exported diagnostic log bundles.
 *
 * Explicitly redacts MAC addresses, email addresses, secret/password/token key-value pairs,
 * and sensitive Android system properties (serial numbers, IMEI, BT/Wi-Fi addresses).
 */
object LogRedactor {

    private val MAC_REGEX = Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}")
    private val EMAIL_REGEX = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val SECRET_KV_REGEX = Regex(
        "(?i)(password|passwd|psk|preSharedKey|token|secret|access_token|refresh_token|authorization|cookie|auth_key|session_key)\\s*[:=]\\s*[^,;\\s\\]}\"']+",
    )
    private val SENSITIVE_PROP_KEY_REGEX = Regex(
        "(?i)(serial|imei|meid|iccid|imsi|btaddr|bt_addr|wifiaddr|mac|phone_number|account|token|secret|passwd|password|auth_key|session_key)",
    )
    private val GETPROP_LINE_REGEX = Regex("^\\[([^\\]]+)]: \\[(.*)]$")
    private val UNSAFE_FILENAME_CHARS = Regex("[^A-Za-z0-9._-]")

    /** Redacts MAC addresses, emails, and credential/token KV pairs from arbitrary log text. */
    fun redactText(raw: String): String {
        if (raw.isEmpty()) {
            return raw
        }
        val noMac = MAC_REGEX.replace(raw, "[REDACTED_MAC]")
        val noEmail = EMAIL_REGEX.replace(noMac, "[REDACTED_EMAIL]")
        return SECRET_KV_REGEX.replace(noEmail) { match ->
            "${match.groupValues[1]}=[REDACTED]"
        }
    }

    /** Redacts sensitive property keys and values from `getprop` style output. */
    fun redactGetprop(raw: String): String {
        if (raw.isEmpty()) {
            return raw
        }
        return buildString(raw.length) {
            for (line in raw.lineSequence()) {
                val match = GETPROP_LINE_REGEX.matchEntire(line.trimEnd())
                if (match != null) {
                    val key = match.groupValues[1]
                    val value = match.groupValues[2]
                    if (SENSITIVE_PROP_KEY_REGEX.containsMatchIn(key)) {
                        append('[').append(key).append("]: [[REDACTED]]\n")
                    } else {
                        append('[').append(key).append("]: [").append(redactText(value)).append("]\n")
                    }
                } else {
                    appendLine(redactText(line))
                }
            }
        }
    }

    /**
     * Normalizes a candidate ZIP file name into a safe single-segment `.zip` basename
     * without path separators or traversal segments.
     */
    fun sanitizeZipFileName(raw: String?, fallback: String = "wearbridge_logs.zip"): String {
        val trimmed = raw?.trim().orEmpty()
        val lastSegment = trimmed.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = UNSAFE_FILENAME_CHARS.replace(lastSegment, "_")
            .trim('.')
            .take(96)
        if (cleaned.isEmpty()) {
            return fallback
        }
        return if (cleaned.endsWith(".zip", ignoreCase = true)) {
            cleaned
        } else {
            "$cleaned.zip"
        }
    }
}
