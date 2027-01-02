package com.alfred.wearbridge.core.platform

/**
 * Detected Android ROM family used to gate OEM-specific enhancements and power/autostart flows
 * without relying solely on hardware brand or manufacturer (which misclassifies AOSP/LineageOS
 * running on Xiaomi hardware).
 */
enum class RomFamily(val displayName: String) {
    HYPER_OS("HyperOS"),
    MIUI("MIUI"),
    COLOR_OS("ColorOS"),
    ORIGIN_OS("OriginOS"),
    FLYME("Flyme"),
    MAGIC_OS("MagicOS"),
    NOTHING_OS("Nothing OS"),
    PIXEL_AOSP("Pixel / AOSP"),
    OTHER_AOSP("Android"),
}

/**
 * Immutable host phone ROM & device profile shared across capability probing, software adaptation
 * evaluation, remote hook snapshots, and UI presentation.
 */
data class DeviceProfile(
    val romFamily: RomFamily,
    val romVersion: String = "",
    val manufacturer: String = "",
    val model: String = "",
    val sdkInt: Int = 34,
) {
    /** True only when running an actual Xiaomi MIUI or HyperOS ROM. */
    val isXiaomiRom: Boolean
        get() = romFamily == RomFamily.HYPER_OS || romFamily == RomFamily.MIUI

    /** True when the ROM supports HyperOS Focus Notification / Super Island extras. */
    val supportsHyperOsFocus: Boolean
        get() = romFamily == RomFamily.HYPER_OS

    /** True when the ROM supports OriginOS Atomic Island (`notification.superx.*`) extras. */
    val supportsOriginOsAtomicIsland: Boolean
        get() = romFamily == RomFamily.ORIGIN_OS

    /** True when the Android release supports native API 36+ Live Updates (`ProgressStyle` promotion). */
    val supportsAndroidLiveUpdates: Boolean
        get() = sdkInt >= 36

    /** True when the host supports any rich status-bar charging capsule / live update channel. */
    val supportsLiveChargingCapsule: Boolean
        get() = supportsHyperOsFocus || supportsOriginOsAtomicIsland || supportsAndroidLiveUpdates

    /** Human-readable ROM summary such as `"HyperOS 2.0"`, `"Android 15 (Pixel)"`, `"ColorOS 15"`. */
    val displayLabel: String
        get() {
            val cleanVer = romVersion.trim()
            val androidRelease = androidReleaseLabel(sdkInt)
            return when (romFamily) {
                RomFamily.HYPER_OS -> {
                    val trimmed = cleanVer.removePrefix("OS").trim()
                    if (trimmed.isNotEmpty()) "HyperOS $trimmed" else "HyperOS"
                }

                RomFamily.MIUI -> {
                    val trimmed = cleanVer.removePrefix("V").trim()
                    if (trimmed.isNotEmpty()) "MIUI $trimmed" else "MIUI"
                }

                RomFamily.COLOR_OS -> {
                    val trimmed = cleanVer.removePrefix("V").trim()
                    if (trimmed.isNotEmpty()) "ColorOS $trimmed" else "ColorOS"
                }

                RomFamily.ORIGIN_OS ->
                    if (cleanVer.isNotEmpty()) "OriginOS $cleanVer" else "OriginOS"

                RomFamily.FLYME ->
                    if (cleanVer.isNotEmpty()) {
                        "Flyme $cleanVer"
                    } else {
                        "Flyme"
                    }

                RomFamily.MAGIC_OS ->
                    if (cleanVer.isNotEmpty()) {
                        "MagicOS $cleanVer"
                    } else {
                        "MagicOS"
                    }

                RomFamily.NOTHING_OS ->
                    if (cleanVer.isNotEmpty()) {
                        "Nothing OS $cleanVer"
                    } else {
                        "Nothing OS"
                    }

                RomFamily.PIXEL_AOSP ->
                    "Android $androidRelease (Pixel)"

                RomFamily.OTHER_AOSP -> {
                    val mfr = manufacturer.trim()
                    if (mfr.isNotEmpty()) "Android $androidRelease ($mfr)" else "Android $androidRelease"
                }
            }
        }

    companion object {
        fun unknown(sdkInt: Int = 34): DeviceProfile = DeviceProfile(
            romFamily = RomFamily.OTHER_AOSP,
            sdkInt = sdkInt,
        )

        /**
         * Pure-JVM ROM family classifier driven by system properties (`ro.mi.os.*`, `ro.miui.*`,
         * `ro.build.version.oplusrom`, `ro.vivo.os.version`, `ro.flyme.version.id`) rather than
         * hardware manufacturer alone.
         */
        fun detectFromProperties(
            props: Map<String, String>,
            manufacturer: String = "",
            brand: String = "",
            model: String = "",
            sdkInt: Int = 34,
        ): DeviceProfile {
            fun prop(vararg keys: String): String =
                keys.firstNotNullOfOrNull { key ->
                    props[key]?.trim()?.takeIf { it.isNotEmpty() }
                }.orEmpty()

            val hyperOsVer = prop("ro.mi.os.version.name", "ro.mi.os.version.incremental")
            val hyperOsCode = prop("ro.mi.os.version.code")
            if (hyperOsVer.isNotEmpty() || hyperOsCode.isNotEmpty()) {
                return DeviceProfile(
                    romFamily = RomFamily.HYPER_OS,
                    romVersion = hyperOsVer.ifEmpty { hyperOsCode },
                    manufacturer = manufacturer,
                    model = model,
                    sdkInt = sdkInt,
                )
            }

            val miuiVer = prop("ro.miui.ui.version.name", "ro.miui.ui.version.code")
            if (miuiVer.isNotEmpty()) {
                return DeviceProfile(
                    romFamily = RomFamily.MIUI,
                    romVersion = miuiVer,
                    manufacturer = manufacturer,
                    model = model,
                    sdkInt = sdkInt,
                )
            }

            val colorOsVer = prop(
                "ro.build.version.oplusrom",
                "ro.oplus.version.base",
                "ro.build.version.opporom",
            )
            if (colorOsVer.isNotEmpty()) {
                return DeviceProfile(
                    romFamily = RomFamily.COLOR_OS,
                    romVersion = colorOsVer,
                    manufacturer = manufacturer,
                    model = model,
                    sdkInt = sdkInt,
                )
            }

            val originOsVer = prop("ro.vivo.os.version", "ro.vivo.os.build.display.id")
            if (originOsVer.isNotEmpty()) {
                return DeviceProfile(
                    romFamily = RomFamily.ORIGIN_OS,
                    romVersion = originOsVer,
                    manufacturer = manufacturer,
                    model = model,
                    sdkInt = sdkInt,
                )
            }

            val flymeVer = prop("ro.flyme.version.id", "ro.build.display.id.flyme", "ro.flyme.published")
            val displayId = prop("ro.build.display.id")
            val isMeizuHardware = manufacturer.equals("Meizu", ignoreCase = true) ||
                brand.equals("Meizu", ignoreCase = true) ||
                prop("ro.meizu.build.spt").isNotEmpty()
            if (flymeVer.isNotEmpty() || displayId.contains("Flyme", ignoreCase = true) || isMeizuHardware) {
                val resolvedVer = when {
                    flymeVer.isNotEmpty() -> flymeVer
                    displayId.contains("Flyme", ignoreCase = true) -> displayId
                    else -> ""
                }
                return DeviceProfile(
                    romFamily = RomFamily.FLYME,
                    romVersion = resolvedVer,
                    manufacturer = manufacturer,
                    model = model,
                    sdkInt = sdkInt,
                )
            }

            val magicOsVer = prop("ro.build.version.magic")
            if (magicOsVer.isNotEmpty()) {
                return DeviceProfile(
                    romFamily = RomFamily.MAGIC_OS,
                    romVersion = magicOsVer.removePrefix("MagicOS").trim(),
                    manufacturer = manufacturer,
                    model = model,
                    sdkInt = sdkInt,
                )
            }

            val nothingVer = prop("ro.nothing.version.id", "ro.build.nothing.version")
            val isNothingHardware = manufacturer.equals("Nothing", ignoreCase = true) ||
                brand.equals("Nothing", ignoreCase = true)
            if (nothingVer.isNotEmpty() || isNothingHardware) {
                return DeviceProfile(
                    romFamily = RomFamily.NOTHING_OS,
                    romVersion = nothingVer,
                    manufacturer = manufacturer,
                    model = model,
                    sdkInt = sdkInt,
                )
            }

            val isGooglePixel = manufacturer.equals("Google", ignoreCase = true) ||
                brand.equals("google", ignoreCase = true)
            return DeviceProfile(
                romFamily = if (isGooglePixel) RomFamily.PIXEL_AOSP else RomFamily.OTHER_AOSP,
                romVersion = "",
                manufacturer = manufacturer,
                model = model,
                sdkInt = sdkInt,
            )
        }

        private fun androidReleaseLabel(sdkInt: Int): String = when {
            sdkInt >= 37 -> "17"
            sdkInt == 36 -> "16"
            sdkInt == 35 -> "15"
            sdkInt == 34 -> "14"
            else -> "SDK $sdkInt"
        }
    }
}
