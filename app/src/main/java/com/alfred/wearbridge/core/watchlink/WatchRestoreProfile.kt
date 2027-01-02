package com.alfred.wearbridge.core.watchlink

import android.content.SharedPreferences
import com.alfred.wearbridge.core.health.PureJson

/**
 * Parsed snapshot of `[profile.probe]` emitted by `SYSTEM_TWEAKS` (`action = "profile_probe"`).
 *
 * Used to detect whether an SM-L350 `AZL2` watch underwent a cold reboot that reset volatile
 * bind-mounts (`GMS` / `OMC`), runtime `prop_area` CSC spoofing, Bluetooth HD codec properties,
 * or `sec-battery` charge-cap sysfs nodes.
 */
data class WatchProfileProbeSnapshot(
    val rootdReady: Boolean,
    val gmsMounted: Boolean,
    val cscMounted: Boolean,
    val skipMounted: Boolean,
    val salesCode: String,
    val countryIso: String,
    val rroWcsEnabled: Boolean,
    val rroBurnInEnabled: Boolean,
    val cmiitDisabled: Boolean,
    val btLdacUnlocked: Boolean,
    val batteryCap: Int,
    val dockAmbient: Boolean,
)

/**
 * User-configurable cold-reboot replay profile for volatile `AZL2` watch unlocks.
 *
 * All volatile operations (`GMS Pro`, `OMC CSC/Wallet/Fonts`, `CSC Spoof`, `Bluetooth HD Audio`,
 * `Charge Limit`, `Dock Clock`) live in RAM / tmpfs / sysfs by design so Knox and dm-verity remain
 * 100% untouched. Persisting this profile on the phone allows 1-tap or automatic idempotent replay
 * whenever the watch reconnects after a cold reboot.
 */
data class WatchRestoreProfile(
    val autoRestoreOnConnect: Boolean = false,
    val gmsPro: Boolean = true,
    val enableGmsComponents: Boolean = true,
    val gmsNlp: Boolean = false,
    val omcOverlays: Boolean = true,
    val cleanCnCsc: Boolean = true,
    val spoofCsc: Boolean = true,
    val salesCode: String = "XSP",
    val countryIso: String = "SG",
    val btHdAudio: Boolean = true,
    val chargeLimit: Int = 0,
    val dockClock: Boolean = false,
    val allowRestart: Boolean = true,
) {
    /** Builds the JSON argument payload for `WatchPluginCommand.SYSTEM_TWEAKS` (`restore_profile`). */
    fun toCommandArgsJson(): String {
        val cleanSales = salesCode.trim().uppercase().ifBlank { "XSP" }
        val cleanIso = countryIso.trim().uppercase().ifBlank { "SG" }
        val normalizedCap = if (chargeLimit in 60..99) {
            chargeLimit
        } else {
            0
        }
        return buildString(280) {
            append('{')
            PureJson.appendKey(this, "action", first = true)
            PureJson.appendString(this, "restore_profile")
            PureJson.appendKey(this, "gmsPro")
            append(gmsPro)
            PureJson.appendKey(this, "enableGmsComponents")
            append(enableGmsComponents)
            PureJson.appendKey(this, "gmsNlp")
            append(gmsNlp)
            PureJson.appendKey(this, "omcOverlays")
            append(omcOverlays)
            PureJson.appendKey(this, "cleanCnCsc")
            append(cleanCnCsc)
            PureJson.appendKey(this, "spoofCsc")
            append(spoofCsc)
            PureJson.appendKey(this, "salesCode")
            PureJson.appendString(this, cleanSales)
            PureJson.appendKey(this, "countryIso")
            PureJson.appendString(this, cleanIso)
            PureJson.appendKey(this, "btHdAudio")
            append(btHdAudio)
            PureJson.appendKey(this, "chargeLimit")
            append(normalizedCap)
            PureJson.appendKey(this, "dockClock")
            append(dockClock)
            PureJson.appendKey(this, "allowRestart")
            append(allowRestart)
            append('}')
        }
    }

    /** Human-readable summary of enabled replay items for confirmation dialogs and status pills. */
    fun describeEnabledItems(): String {
        val parts = ArrayList<String>(7)
        if (gmsPro) {
            parts.add("GMS Pro + 钱包/字体")
        }
        if (enableGmsComponents) {
            parts.add("GMS 扩展组件")
        }
        if (cleanCnCsc) {
            parts.add("OMC 去国行限制")
        }
        if (spoofCsc) {
            val cleanSales = salesCode.trim().uppercase().ifBlank { "XSP" }
            val cleanIso = countryIso.trim().uppercase().ifBlank { "SG" }
            parts.add("CSC($cleanSales/$cleanIso)")
        }
        if (btHdAudio) {
            parts.add("LDAC/aptX HD")
        }
        if (chargeLimit in 60..99) {
            parts.add("充电上限 ${chargeLimit}%")
        }
        if (dockClock) {
            parts.add("床头常亮台钟")
        }
        if (parts.isEmpty()) {
            return "未勾选任何重放项"
        }
        return parts.joinToString(" · ")
    }

    companion object {
        const val PREFS_NAME = "watch_restore_profile"

        private const val KEY_AUTO_RESTORE = "auto_restore_on_connect"
        private const val KEY_GMS_PRO = "gms_pro"
        private const val KEY_ENABLE_GMS_COMPONENTS = "enable_gms_components"
        private const val KEY_GMS_NLP = "gms_nlp"
        private const val KEY_OMC_OVERLAYS = "omc_overlays"
        private const val KEY_CLEAN_CN_CSC = "clean_cn_csc"
        private const val KEY_SPOOF_CSC = "spoof_csc"
        private const val KEY_SALES_CODE = "sales_code"
        private const val KEY_COUNTRY_ISO = "country_iso"
        private const val KEY_BT_HD_AUDIO = "bt_hd_audio"
        private const val KEY_CHARGE_LIMIT = "charge_limit"
        private const val KEY_DOCK_CLOCK = "dock_clock"
        private const val KEY_ALLOW_RESTART = "allow_restart"

        private const val PROBE_PREFIX = "[profile.probe]"

        fun loadFromPrefs(prefs: SharedPreferences): WatchRestoreProfile {
            return WatchRestoreProfile(
                autoRestoreOnConnect = prefs.getBoolean(KEY_AUTO_RESTORE, false),
                gmsPro = prefs.getBoolean(KEY_GMS_PRO, true),
                enableGmsComponents = prefs.getBoolean(KEY_ENABLE_GMS_COMPONENTS, true),
                gmsNlp = prefs.getBoolean(KEY_GMS_NLP, false),
                omcOverlays = prefs.getBoolean(KEY_OMC_OVERLAYS, true),
                cleanCnCsc = prefs.getBoolean(KEY_CLEAN_CN_CSC, true),
                spoofCsc = prefs.getBoolean(KEY_SPOOF_CSC, true),
                salesCode = prefs.getString(KEY_SALES_CODE, "XSP").orEmpty().ifBlank { "XSP" },
                countryIso = prefs.getString(KEY_COUNTRY_ISO, "SG").orEmpty().ifBlank { "SG" },
                btHdAudio = prefs.getBoolean(KEY_BT_HD_AUDIO, true),
                chargeLimit = prefs.getInt(KEY_CHARGE_LIMIT, 0),
                dockClock = prefs.getBoolean(KEY_DOCK_CLOCK, false),
                allowRestart = prefs.getBoolean(KEY_ALLOW_RESTART, true),
            )
        }

        fun saveToPrefs(prefs: SharedPreferences, profile: WatchRestoreProfile) {
            prefs.edit()
                .putBoolean(KEY_AUTO_RESTORE, profile.autoRestoreOnConnect)
                .putBoolean(KEY_GMS_PRO, profile.gmsPro)
                .putBoolean(KEY_ENABLE_GMS_COMPONENTS, profile.enableGmsComponents)
                .putBoolean(KEY_GMS_NLP, profile.gmsNlp)
                .putBoolean(KEY_OMC_OVERLAYS, profile.omcOverlays)
                .putBoolean(KEY_CLEAN_CN_CSC, profile.cleanCnCsc)
                .putBoolean(KEY_SPOOF_CSC, profile.spoofCsc)
                .putString(KEY_SALES_CODE, profile.salesCode.trim().uppercase().ifBlank { "XSP" })
                .putString(KEY_COUNTRY_ISO, profile.countryIso.trim().uppercase().ifBlank { "SG" })
                .putBoolean(KEY_BT_HD_AUDIO, profile.btHdAudio)
                .putInt(KEY_CHARGE_LIMIT, if (profile.chargeLimit in 60..99) profile.chargeLimit else 0)
                .putBoolean(KEY_DOCK_CLOCK, profile.dockClock)
                .putBoolean(KEY_ALLOW_RESTART, profile.allowRestart)
                .apply()
        }

        /** Parses the structured `[profile.probe]` line returned by `WatchSystemTweaks`. */
        fun parseProbeOutput(rawText: String): WatchProfileProbeSnapshot? {
            if (rawText.isBlank()) {
                return null
            }
            val probeLine = rawText.lineSequence()
                .map { line -> line.trim() }
                .firstOrNull { line -> line.startsWith(PROBE_PREFIX) }
                ?: return null

            val kv = LinkedHashMap<String, String>()
            val tokens = probeLine.removePrefix(PROBE_PREFIX).trim().split(Regex("\\s+"))
            for (token in tokens) {
                val eq = token.indexOf('=')
                if (eq > 0 && eq < token.lastIndex) {
                    val key = token.substring(0, eq).trim()
                    val value = token.substring(eq + 1).trim()
                    kv[key] = value
                }
            }
            if (kv.isEmpty()) {
                return null
            }
            return WatchProfileProbeSnapshot(
                rootdReady = parseBoolFlag(kv["rootd"]),
                gmsMounted = parseBoolFlag(kv["gms_mount"]),
                cscMounted = parseBoolFlag(kv["csc_mount"]),
                skipMounted = parseBoolFlag(kv["skip_mount"]),
                salesCode = kv["sales"].orEmpty(),
                countryIso = kv["iso"].orEmpty(),
                rroWcsEnabled = parseBoolFlag(kv["rro_wcs"]),
                rroBurnInEnabled = parseBoolFlag(kv["rro_burnin"]),
                cmiitDisabled = parseBoolFlag(kv["cmiit_disabled"]),
                btLdacUnlocked = parseBoolFlag(kv["bt_ldac"]),
                batteryCap = kv["batt_cap"]?.toIntOrNull() ?: 100,
                dockAmbient = parseBoolFlag(kv["dock_ambient"]),
            )
        }

        /**
         * Returns `true` when [probe] shows `rootd` is online and at least one volatile item
         * enabled in [profile] is currently unapplied (indicating a cold reboot occurred).
         */
        fun needsColdRebootRestore(
            profile: WatchRestoreProfile,
            probe: WatchProfileProbeSnapshot,
        ): Boolean {
            if (!probe.rootdReady) {
                return false
            }
            if (profile.gmsPro && !probe.gmsMounted) {
                return true
            }
            if (profile.cleanCnCsc && !probe.cscMounted) {
                return true
            }
            if (profile.spoofCsc) {
                val targetSales = profile.salesCode.trim().uppercase().ifBlank { "XSP" }
                if (probe.salesCode.isNotEmpty() && !probe.salesCode.equals(targetSales, ignoreCase = true)) {
                    return true
                }
            }
            if (profile.btHdAudio && !probe.btLdacUnlocked) {
                return true
            }
            if (profile.chargeLimit in 60..99 && probe.batteryCap != profile.chargeLimit) {
                return true
            }
            if (profile.dockClock && !probe.dockAmbient) {
                return true
            }
            return false
        }

        private fun parseBoolFlag(raw: String?): Boolean {
            if (raw == null) {
                return false
            }
            val normalized = raw.trim().lowercase()
            return normalized == "1" || normalized == "true" || normalized == "yes" || normalized == "ok"
        }
    }
}
