package com.alfred.wearbridge.core.platform

/**
 * Runtime host capabilities probed on the current device to drive graceful degradation,
 * provider selection, default settings, and ROM-aware UI presentation.
 */
enum class CapabilityId {
    CLOCK_ALARM_BRIDGE,
    CLOCK_TIMER_BRIDGE,
    CLOCK_WORLDCLOCK_BRIDGE,
    HEALTH_SINK_MI_HEALTH,
    HEALTH_SINK_HEALTH_CONNECT,
    RECORDER_EXPORT_MIUI,
    RECORDER_EXPORT_GENERIC,
    CAMERA_CONTROLLER,
    BT_BATTERY_BROADCAST,
    HYPEROS_FOCUS_NOTIFICATION,
    LIVE_CHARGING_CAPSULE,
    HYPEROS_DEVICE_CENTER,
    ROM_AUTOSTART_SETTINGS,
    ROM_MIUI_APPOPS,
}

/** Availability classification for a single [CapabilityId]. */
enum class CapabilityAvailability {
    /** Capability is supported and its host package/provider matches expectations. */
    AVAILABLE,

    /** Capability requires a different Android ROM family (e.g. HyperOS-only integration). */
    UNSUPPORTED_ROM,

    /** Required host or target package is not installed on this device. */
    MISSING_HOST_APP,

    /**
     * A package with the expected package name is installed, but its provider/signature/variant
     * does not match the adapted implementation (e.g. AOSP `com.android.deskclock`).
     */
    HOST_APP_MISMATCH,

    /** Host exists on a supported ROM, but a required companion service or prerequisite is absent. */
    MISSING_PREREQUISITE,
}

/** Resolution record for one [CapabilityId] on the current device. */
data class CapabilityResolution(
    val id: CapabilityId,
    val availability: CapabilityAvailability,
    val providerId: String? = null,
    val hostPackage: String? = null,
    val reason: String? = null,
) {
    val isAvailable: Boolean
        get() = availability == CapabilityAvailability.AVAILABLE
}

/**
 * Immutable snapshot of the host phone's [DeviceProfile] and resolved [CapabilityResolution] map.
 */
data class DeviceCapabilities(
    val profile: DeviceProfile,
    val items: Map<CapabilityId, CapabilityResolution>,
) {
    fun isAvailable(id: CapabilityId): Boolean =
        items[id]?.availability == CapabilityAvailability.AVAILABLE

    fun providerOf(id: CapabilityId): String? =
        items[id]?.takeIf { it.isAvailable }?.providerId

    fun hostPackageOf(id: CapabilityId): String? =
        items[id]?.takeIf { it.isAvailable }?.hostPackage

    fun availabilityOf(id: CapabilityId): CapabilityAvailability =
        items[id]?.availability ?: CapabilityAvailability.MISSING_PREREQUISITE

    fun resolutionOf(id: CapabilityId): CapabilityResolution? = items[id]

    companion object {
        const val PROVIDER_XIAOMI_DESKCLOCK = "xiaomi_deskclock"
        const val PROVIDER_MI_HEALTH = "mi_health"
        const val PROVIDER_HEALTH_CONNECT = "health_connect"
        const val PROVIDER_XIAOMI_CAMERA = "xiaomi_camera"
        const val PROVIDER_COLOROS_CAMERA = "coloros_camera"
        const val PROVIDER_GOOGLE_CAMERA = "google_camera"
        const val PROVIDER_DEFAULT_CAMERA = "default_system_camera"
        const val PROVIDER_XIAOMI_RECORDER = "xiaomi_sound_recorder"
        const val PROVIDER_COLOROS_RECORDER = "coloros_sound_recorder"
        const val PROVIDER_FLYME_RECORDER = "flyme_sound_recorder"
        const val PROVIDER_VIVO_RECORDER = "vivo_sound_recorder"
        const val PROVIDER_GENERIC_RECORDER = "generic_recordings"
        const val PROVIDER_AOSP_BLUETOOTH = "aosp_bluetooth"
        const val PROVIDER_HYPEROS_FOCUS = "hyperos_focus"
        const val PROVIDER_COLOROS_FLUID_CLOUD = "coloros_fluid_cloud"
        const val PROVIDER_ORIGINOS_ATOMIC_ISLAND = "originos_atomic_island"
        const val PROVIDER_ANDROID_LIVE_UPDATES = "android_live_updates"
        const val PROVIDER_HYPEROS_DEVICE_CENTER = "hyperos_milink"
        const val PROVIDER_MIUI_POWER = "miui_power"

        /**
         * Conservative placeholder snapshot used before the initial probe completes.
         * Leaves universal capabilities off/unprobed until [DeviceCapabilityProbe] publishes
         * real host results.
         */
        fun unknown(sdkInt: Int = 34): DeviceCapabilities = DeviceCapabilities(
            profile = DeviceProfile.unknown(sdkInt = sdkInt),
            items = emptyMap(),
        )
    }
}
