package com.alfred.wearbridge.core.wifi

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/**
 * Pure-JVM parser for Android's `/data/misc/apexdata/com.android.wifi/WifiConfigStore.xml`
 * (and legacy `/data/misc/wifi/WifiConfigStore.xml`).
 *
 * Extracts saved personal Wi-Fi configurations compatible with Samsung's Galaxy Watch
 * `WifiConfigSyncManager` (Open, OWE, WEP, WPA/WPA2-PSK, WPA3-SAE), skipping Enterprise/EAP,
 * Passpoint, ephemeral, and auto-join-disabled networks.
 */
object WifiConfigStoreParser {

    // AOSP WifiConfiguration.SECURITY_TYPE_* values inside <SecurityParamsList>.
    private const val AOSP_SEC_OPEN = 0
    private const val AOSP_SEC_WEP = 1
    private const val AOSP_SEC_PSK = 2
    private const val AOSP_SEC_SAE = 4
    private const val AOSP_SEC_OWE = 6

    // AOSP WifiConfiguration.KeyMgmt bit indices inside <byte-array name="AllowedKeyMgmt">.
    private const val KEY_MGMT_NONE = 0
    private const val KEY_MGMT_WPA_PSK = 1
    private const val KEY_MGMT_SAE = 8
    private const val KEY_MGMT_OWE = 9

    fun parse(xmlContent: String): List<WifiNetworkConfig> {
        if (xmlContent.isBlank()) return emptyList()

        val doc = try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                isExpandEntityReferences = false
                try {
                    setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                } catch (_: Throwable) {
                }
                try {
                    setFeature("http://xml.org/sax/features/external-general-entities", false)
                } catch (_: Throwable) {
                }
                try {
                    setFeature("http://xml.org/sax/features/external-parameter-entities", false)
                } catch (_: Throwable) {
                }
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xmlContent)))
        } catch (_: Throwable) {
            return emptyList()
        }

        val networkNodes = doc.getElementsByTagName("WifiConfiguration")
        val seenKeys = LinkedHashSet<Pair<String, WifiSecurityType>>()
        val results = ArrayList<WifiNetworkConfig>()

        for (i in 0 until networkNodes.length) {
            val configEl = networkNodes.item(i) as? Element ?: continue
            val parsed = parseWifiConfiguration(configEl) ?: continue
            val dedupKey = parsed.ssid to parsed.securityType
            if (seenKeys.add(dedupKey)) {
                results.add(parsed)
            }
        }
        return results
    }

    private fun parseWifiConfiguration(configEl: Element): WifiNetworkConfig? {
        val strings = HashMap<String, String>()
        val booleans = HashMap<String, Boolean>()
        val ints = HashMap<String, Int>()
        val byteArrays = HashMap<String, String>()
        val wepKeys = ArrayList<String>()
        val securityTypes = LinkedHashSet<Int>()

        val children = configEl.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child.nodeType != Node.ELEMENT_NODE) continue
            val el = child as Element
            val name = el.getAttribute("name")
            when (el.tagName) {
                "string" -> if (name.isNotEmpty()) strings[name] = el.textContent.orEmpty()
                "boolean" -> if (name.isNotEmpty()) {
                    booleans[name] = el.getAttribute("value").equals("true", ignoreCase = true)
                }
                "int" -> if (name.isNotEmpty()) {
                    el.getAttribute("value").toIntOrNull()?.let { ints[name] = it }
                }
                "byte-array" -> if (name.isNotEmpty()) {
                    byteArrays[name] = el.textContent.orEmpty().trim()
                }
                "string-array" -> if (name == "WEPKeys") {
                    extractStringArrayItems(el, wepKeys)
                }
                "SecurityParamsList" -> extractSecurityParams(el, securityTypes)
            }
        }

        // Validation rules matching Samsung WifiConfigSyncManager.validate():
        val rawSsid = strings["SSID"].orEmpty()
        val cleanSsid = WifiConfigPayloadBuilder.unquote(rawSsid)
        if (cleanSsid.isBlank()) return null

        val allowAutoJoin = booleans["AllowAutojoin"] ?: booleans["AutoJoinEnabled"] ?: true
        if (!allowAutoJoin) return null

        val isEphemeral = booleans["Ephemeral"] == true || booleans["IsEphemeral"] == true
        if (isEphemeral) return null

        val isPasspoint = booleans["IsPasspoint"] == true || !strings["FQDN"].isNullOrBlank()
        if (isPasspoint) return null

        val wepIndex = (ints["WEPTxKeyIndex"] ?: 0).coerceIn(0, 3)
        val primaryWepKey = wepKeys.getOrNull(wepIndex)?.takeIf { it.isNotBlank() }
            ?: wepKeys.firstOrNull { it.isNotBlank() }

        val securityType = resolveSecurityType(
            securityParams = securityTypes,
            allowedKeyMgmtHex = byteArrays["AllowedKeyMgmt"],
            configKey = strings["ConfigKey"],
            hasWepKey = primaryWepKey != null,
        ) ?: return null

        val password = when (securityType) {
            WifiSecurityType.PSK, WifiSecurityType.SAE -> strings["PreSharedKey"]?.takeIf { it.isNotBlank() }
            WifiSecurityType.WEP -> primaryWepKey
            WifiSecurityType.NONE, WifiSecurityType.OWE -> null
        }

        if (securityType.requiresPassword && password.isNullOrBlank()) {
            return null
        }

        val hidden = booleans["HiddenSSID"] == true
        return WifiNetworkConfig(
            ssid = cleanSsid,
            securityType = securityType,
            password = password,
            hidden = hidden,
        )
    }

    private fun extractStringArrayItems(arrayEl: Element, out: MutableList<String>) {
        val items = arrayEl.getElementsByTagName("item")
        for (i in 0 until items.length) {
            val itemEl = items.item(i) as? Element ?: continue
            val value = itemEl.getAttribute("value").ifEmpty { itemEl.textContent.orEmpty() }
            out.add(value)
        }
    }

    private fun extractSecurityParams(listEl: Element, out: MutableSet<Int>) {
        val paramsNodes = listEl.getElementsByTagName("SecurityParams")
        for (i in 0 until paramsNodes.length) {
            val paramEl = paramsNodes.item(i) as? Element ?: continue
            var secType: Int? = null
            var enabled = true
            val children = paramEl.childNodes
            for (j in 0 until children.length) {
                val child = children.item(j)
                if (child.nodeType != Node.ELEMENT_NODE) continue
                val el = child as Element
                when {
                    el.tagName == "int" && el.getAttribute("name") == "SecurityType" -> {
                        secType = el.getAttribute("value").toIntOrNull()
                    }
                    el.tagName == "boolean" && el.getAttribute("name") == "IsEnabled" -> {
                        enabled = el.getAttribute("value").equals("true", ignoreCase = true)
                    }
                }
            }
            if (enabled && secType != null) {
                out.add(secType)
            }
        }
    }

    private fun resolveSecurityType(
        securityParams: Set<Int>,
        allowedKeyMgmtHex: String?,
        configKey: String?,
        hasWepKey: Boolean,
    ): WifiSecurityType? {
        // 1. Prefer Android 12+ <SecurityParamsList> (matches WifiConfigConverter priority: SAE > PSK > OWE > WEP/NONE).
        if (securityParams.isNotEmpty()) {
            return when {
                AOSP_SEC_SAE in securityParams -> WifiSecurityType.SAE
                AOSP_SEC_PSK in securityParams -> WifiSecurityType.PSK
                AOSP_SEC_OWE in securityParams -> WifiSecurityType.OWE
                AOSP_SEC_WEP in securityParams -> WifiSecurityType.WEP
                AOSP_SEC_OPEN in securityParams -> if (hasWepKey) WifiSecurityType.WEP else WifiSecurityType.NONE
                else -> null
            }
        }

        // 2. Fallback to legacy <byte-array name="AllowedKeyMgmt"> bitset.
        if (!allowedKeyMgmtHex.isNullOrBlank()) {
            val bits = parseLittleEndianBitSet(allowedKeyMgmtHex)
            return when {
                KEY_MGMT_SAE in bits -> WifiSecurityType.SAE
                KEY_MGMT_WPA_PSK in bits -> WifiSecurityType.PSK
                KEY_MGMT_OWE in bits -> WifiSecurityType.OWE
                KEY_MGMT_NONE in bits -> if (hasWepKey) WifiSecurityType.WEP else WifiSecurityType.NONE
                else -> null
            }
        }

        // 3. Final fallback to ConfigKey suffix (e.g. `"SSID"WPA_PSK`).
        val key = configKey.orEmpty()
        return when {
            key.endsWith("SAE") -> WifiSecurityType.SAE
            key.endsWith("WPA_PSK") -> WifiSecurityType.PSK
            key.endsWith("OWE") -> WifiSecurityType.OWE
            key.endsWith("WEP") -> WifiSecurityType.WEP
            key.endsWith("NONE") -> if (hasWepKey) WifiSecurityType.WEP else WifiSecurityType.NONE
            else -> null
        }
    }

    /** Parses Android `XmlUtils.writeByteArrayXml` hex string representing `BitSet.toByteArray()`. */
    internal fun parseLittleEndianBitSet(hex: String): Set<Int> {
        val clean = hex.trim()
        if (clean.length < 2 || clean.length % 2 != 0) return emptySet()
        val bits = HashSet<Int>()
        val byteCount = clean.length / 2
        for (byteIndex in 0 until byteCount) {
            val byteVal = clean.substring(byteIndex * 2, byteIndex * 2 + 2).toIntOrNull(16)
                ?: return emptySet()
            for (bitInByte in 0 until 8) {
                if ((byteVal and (1 shl bitInByte)) != 0) {
                    bits.add(byteIndex * 8 + bitInByte)
                }
            }
        }
        return bits
    }
}
