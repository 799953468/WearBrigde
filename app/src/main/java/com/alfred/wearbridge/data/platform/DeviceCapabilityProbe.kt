package com.alfred.wearbridge.data.platform

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.health.connect.client.HealthConnectClient
import com.alfred.wearbridge.core.contract.AlarmBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.platform.CapabilityAvailability
import com.alfred.wearbridge.core.platform.CapabilityId
import com.alfred.wearbridge.core.platform.CapabilityResolution
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.platform.RomFamily
import com.alfred.wearbridge.core.telemetry.WatchSystemIntegrationPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Runtime host ROM & capability detector backed by read-only Android system properties and
 * O(1) [PackageManager] provider/activity resolution (zero Root required, zero DEX scanning).
 */
class DeviceCapabilityProbe(
    context: Context,
    private val propertyReader: (String) -> String = ::readSystemProperty,
) {
    private val appContext = context.applicationContext
    private val pm: PackageManager = appContext.packageManager

    private val _capabilities = MutableStateFlow(probeNow())
    val capabilities: StateFlow<DeviceCapabilities> = _capabilities.asStateFlow()

    fun current(): DeviceCapabilities = _capabilities.value

    /** Re-evaluates host packages and providers (e.g. after package install/uninstall). */
    fun refresh(): DeviceCapabilities {
        val next = probeNow()
        _capabilities.value = next
        return next
    }

    private fun probeNow(): DeviceCapabilities {
        val props = ROM_PROPERTY_KEYS.associateWith { key -> propertyReader(key) }
        val profile = DeviceProfile.detectFromProperties(
            props = props,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            model = Build.MODEL.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
        )

        val clockResolution = probeClockResolution()
        val miHealthInstalled = isPackageInstalled(PackageNames.MI_HEALTH)
        val healthConnectStatus = probeHealthConnectSdkStatus()
        val milinkInstalled = isPackageInstalled(PackageNames.MILINK_SERVICE)
        val milinkProviderPresent = milinkInstalled && hasContentProvider(
            WatchSystemIntegrationPolicy.MILINK_DEVICE_AUTHORITY,
            expectedPackage = PackageNames.MILINK_SERVICE,
        )
        val miSoundRecorderInstalled = isPackageInstalled(PackageNames.SOUND_RECORDER)
        val colorOsSoundRecorderInstalled = isPackageInstalled(PackageNames.COLOROS_SOUND_RECORDER)
        val flymeSoundRecorderInstalled = isPackageInstalled(PackageNames.FLYME_SOUND_RECORDER)
        val vivoSoundRecorderInstalled = isPackageInstalled(PackageNames.VIVO_SOUND_RECORDER)
        val hasXiaomiCamera = profile.isXiaomiRom && hasActivity(
            ComponentName(PackageNames.CAMERA, XIAOMI_CAMERA_CLASS),
        )
        val hasColorOsCamera = profile.romFamily == RomFamily.COLOR_OS &&
            isPackageInstalled(PackageNames.COLOROS_CAMERA)
        val defaultCameraPkg = resolveDefaultCameraPackage()
        val hasGoogleCamera = defaultCameraPkg == PackageNames.GOOGLE_CAMERA ||
            (profile.romFamily == RomFamily.PIXEL_AOSP && isPackageInstalled(PackageNames.GOOGLE_CAMERA))
        val bluetoothPkg = PackageNames.BLUETOOTH_PACKAGES.firstOrNull(::isPackageInstalled)
        val powerAdapter = RomPowerAdapter.forProfile(profile)

        val items = linkedMapOf<CapabilityId, CapabilityResolution>(
            CapabilityId.CLOCK_ALARM_BRIDGE to clockResolution.copy(id = CapabilityId.CLOCK_ALARM_BRIDGE),
            CapabilityId.CLOCK_TIMER_BRIDGE to clockResolution.copy(id = CapabilityId.CLOCK_TIMER_BRIDGE),
            CapabilityId.CLOCK_WORLDCLOCK_BRIDGE to clockResolution.copy(id = CapabilityId.CLOCK_WORLDCLOCK_BRIDGE),
            CapabilityId.HEALTH_SINK_MI_HEALTH to if (miHealthInstalled) {
                CapabilityResolution(
                    id = CapabilityId.HEALTH_SINK_MI_HEALTH,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_MI_HEALTH,
                    hostPackage = PackageNames.MI_HEALTH,
                )
            } else {
                CapabilityResolution(
                    id = CapabilityId.HEALTH_SINK_MI_HEALTH,
                    availability = CapabilityAvailability.MISSING_HOST_APP,
                    hostPackage = PackageNames.MI_HEALTH,
                    reason = "未安装小米运动健康",
                )
            },
            CapabilityId.HEALTH_SINK_HEALTH_CONNECT to when (healthConnectStatus) {
                HealthConnectClient.SDK_AVAILABLE -> CapabilityResolution(
                    id = CapabilityId.HEALTH_SINK_HEALTH_CONNECT,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_HEALTH_CONNECT,
                    hostPackage = PackageNames.HEALTH_CONNECT,
                )

                HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> CapabilityResolution(
                    id = CapabilityId.HEALTH_SINK_HEALTH_CONNECT,
                    availability = CapabilityAvailability.MISSING_PREREQUISITE,
                    hostPackage = PackageNames.HEALTH_CONNECT,
                    reason = "需要更新系统健康连接组件（Health Connect）",
                )

                else -> CapabilityResolution(
                    id = CapabilityId.HEALTH_SINK_HEALTH_CONNECT,
                    availability = CapabilityAvailability.UNSUPPORTED_ROM,
                    hostPackage = PackageNames.HEALTH_CONNECT,
                    reason = "当前系统未启用 Android Health Connect 服务",
                )
            },
            CapabilityId.RECORDER_EXPORT_MIUI to when {
                !profile.isXiaomiRom -> CapabilityResolution(
                    id = CapabilityId.RECORDER_EXPORT_MIUI,
                    availability = CapabilityAvailability.UNSUPPORTED_ROM,
                    reason = "仅适用于小米 MIUI / HyperOS",
                )

                miSoundRecorderInstalled -> CapabilityResolution(
                    id = CapabilityId.RECORDER_EXPORT_MIUI,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_XIAOMI_RECORDER,
                    hostPackage = PackageNames.SOUND_RECORDER,
                )

                else -> CapabilityResolution(
                    id = CapabilityId.RECORDER_EXPORT_MIUI,
                    availability = CapabilityAvailability.MISSING_HOST_APP,
                    hostPackage = PackageNames.SOUND_RECORDER,
                    reason = "未安装小米录音机",
                )
            },
            CapabilityId.RECORDER_EXPORT_GENERIC to when {
                profile.romFamily == RomFamily.COLOR_OS && colorOsSoundRecorderInstalled -> CapabilityResolution(
                    id = CapabilityId.RECORDER_EXPORT_GENERIC,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_COLOROS_RECORDER,
                    hostPackage = PackageNames.COLOROS_SOUND_RECORDER,
                )

                profile.romFamily == RomFamily.FLYME && flymeSoundRecorderInstalled -> CapabilityResolution(
                    id = CapabilityId.RECORDER_EXPORT_GENERIC,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_FLYME_RECORDER,
                    hostPackage = PackageNames.FLYME_SOUND_RECORDER,
                )

                profile.romFamily == RomFamily.ORIGIN_OS && vivoSoundRecorderInstalled -> CapabilityResolution(
                    id = CapabilityId.RECORDER_EXPORT_GENERIC,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_VIVO_RECORDER,
                    hostPackage = PackageNames.VIVO_SOUND_RECORDER,
                )

                else -> CapabilityResolution(
                    id = CapabilityId.RECORDER_EXPORT_GENERIC,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_GENERIC_RECORDER,
                )
            },
            CapabilityId.CAMERA_CONTROLLER to when {
                hasXiaomiCamera -> CapabilityResolution(
                    id = CapabilityId.CAMERA_CONTROLLER,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_XIAOMI_CAMERA,
                    hostPackage = PackageNames.CAMERA,
                )

                hasColorOsCamera -> CapabilityResolution(
                    id = CapabilityId.CAMERA_CONTROLLER,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_COLOROS_CAMERA,
                    hostPackage = PackageNames.COLOROS_CAMERA,
                )

                hasGoogleCamera -> CapabilityResolution(
                    id = CapabilityId.CAMERA_CONTROLLER,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_GOOGLE_CAMERA,
                    hostPackage = PackageNames.GOOGLE_CAMERA,
                )

                else -> CapabilityResolution(
                    id = CapabilityId.CAMERA_CONTROLLER,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_DEFAULT_CAMERA,
                    hostPackage = defaultCameraPkg,
                )
            },
            CapabilityId.BT_BATTERY_BROADCAST to if (bluetoothPkg != null) {
                CapabilityResolution(
                    id = CapabilityId.BT_BATTERY_BROADCAST,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_AOSP_BLUETOOTH,
                    hostPackage = bluetoothPkg,
                )
            } else {
                CapabilityResolution(
                    id = CapabilityId.BT_BATTERY_BROADCAST,
                    availability = CapabilityAvailability.MISSING_HOST_APP,
                    reason = "未检测到系统蓝牙服务包",
                )
            },
            CapabilityId.HYPEROS_FOCUS_NOTIFICATION to if (profile.supportsHyperOsFocus) {
                CapabilityResolution(
                    id = CapabilityId.HYPEROS_FOCUS_NOTIFICATION,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_HYPEROS_FOCUS,
                )
            } else {
                CapabilityResolution(
                    id = CapabilityId.HYPEROS_FOCUS_NOTIFICATION,
                    availability = CapabilityAvailability.UNSUPPORTED_ROM,
                    reason = "仅适用于小米 HyperOS",
                )
            },
            CapabilityId.LIVE_CHARGING_CAPSULE to when {
                profile.supportsHyperOsFocus -> CapabilityResolution(
                    id = CapabilityId.LIVE_CHARGING_CAPSULE,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_HYPEROS_FOCUS,
                )

                profile.romFamily == RomFamily.COLOR_OS && profile.supportsAndroidLiveUpdates -> CapabilityResolution(
                    id = CapabilityId.LIVE_CHARGING_CAPSULE,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_COLOROS_FLUID_CLOUD,
                )

                profile.supportsOriginOsAtomicIsland -> CapabilityResolution(
                    id = CapabilityId.LIVE_CHARGING_CAPSULE,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_ORIGINOS_ATOMIC_ISLAND,
                )

                profile.supportsAndroidLiveUpdates -> CapabilityResolution(
                    id = CapabilityId.LIVE_CHARGING_CAPSULE,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_ANDROID_LIVE_UPDATES,
                )

                else -> CapabilityResolution(
                    id = CapabilityId.LIVE_CHARGING_CAPSULE,
                    availability = CapabilityAvailability.UNSUPPORTED_ROM,
                    reason = "当前系统使用标准常驻进度通知（Android 16+ 将自动启用实况胶囊）",
                )
            },
            CapabilityId.HYPEROS_DEVICE_CENTER to when {
                !profile.isXiaomiRom -> CapabilityResolution(
                    id = CapabilityId.HYPEROS_DEVICE_CENTER,
                    availability = CapabilityAvailability.UNSUPPORTED_ROM,
                    reason = "仅适用于小米 HyperOS",
                )

                !miHealthInstalled -> CapabilityResolution(
                    id = CapabilityId.HYPEROS_DEVICE_CENTER,
                    availability = CapabilityAvailability.MISSING_HOST_APP,
                    hostPackage = PackageNames.MI_HEALTH,
                    reason = "需安装小米运动健康作为融合设备桥接宿主",
                )

                !milinkProviderPresent -> CapabilityResolution(
                    id = CapabilityId.HYPEROS_DEVICE_CENTER,
                    availability = CapabilityAvailability.MISSING_PREREQUISITE,
                    hostPackage = PackageNames.MILINK_SERVICE,
                    reason = "缺少 HyperOS 融合设备中心服务（com.milink.service）",
                )

                else -> CapabilityResolution(
                    id = CapabilityId.HYPEROS_DEVICE_CENTER,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_HYPEROS_DEVICE_CENTER,
                    hostPackage = PackageNames.MILINK_SERVICE,
                )
            },
            CapabilityId.ROM_AUTOSTART_SETTINGS to if (powerAdapter.hasAutostartPage) {
                CapabilityResolution(
                    id = CapabilityId.ROM_AUTOSTART_SETTINGS,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = profile.romFamily.name.lowercase(),
                )
            } else {
                CapabilityResolution(
                    id = CapabilityId.ROM_AUTOSTART_SETTINGS,
                    availability = CapabilityAvailability.UNSUPPORTED_ROM,
                    reason = "当前系统无独立自启动管理页",
                )
            },
            CapabilityId.ROM_MIUI_APPOPS to if (profile.isXiaomiRom) {
                CapabilityResolution(
                    id = CapabilityId.ROM_MIUI_APPOPS,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_MIUI_POWER,
                )
            } else {
                CapabilityResolution(
                    id = CapabilityId.ROM_MIUI_APPOPS,
                    availability = CapabilityAvailability.UNSUPPORTED_ROM,
                    reason = "仅适用于小米 MIUI / HyperOS",
                )
            },
        )

        return DeviceCapabilities(profile = profile, items = items)
    }

    private fun probeClockResolution(): CapabilityResolution {
        val deskClockInstalled = isPackageInstalled(PackageNames.DESKCLOCK)
        if (!deskClockInstalled) {
            return CapabilityResolution(
                id = CapabilityId.CLOCK_ALARM_BRIDGE,
                availability = CapabilityAvailability.MISSING_HOST_APP,
                hostPackage = PackageNames.DESKCLOCK,
                reason = "未安装已适配的时钟应用",
            )
        }
        val hasXiaomiAdditionProvider = hasContentProvider(
            authority = AlarmBridgeContract.DESKCLOCK_BRIDGE_AUTHORITY,
            expectedPackage = PackageNames.DESKCLOCK,
        )
        return if (hasXiaomiAdditionProvider) {
            CapabilityResolution(
                id = CapabilityId.CLOCK_ALARM_BRIDGE,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_XIAOMI_DESKCLOCK,
                hostPackage = PackageNames.DESKCLOCK,
            )
        } else {
            CapabilityResolution(
                id = CapabilityId.CLOCK_ALARM_BRIDGE,
                availability = CapabilityAvailability.HOST_APP_MISMATCH,
                hostPackage = PackageNames.DESKCLOCK,
                reason = "当前系统的 com.android.deskclock 非小米时钟实现（缺少 AdditionProvider）",
            )
        }
    }

    private fun probeHealthConnectSdkStatus(): Int {
        return try {
            HealthConnectClient.getSdkStatus(appContext)
        } catch (_: Throwable) {
            HealthConnectClient.SDK_UNAVAILABLE
        }
    }

    private fun isPackageInstalled(packageName: String): Boolean = try {
        pm.getPackageInfo(packageName, 0)
        true
    } catch (_: Throwable) {
        false
    }

    private fun hasContentProvider(authority: String, expectedPackage: String? = null): Boolean = try {
        val info = pm.resolveContentProvider(authority, 0) ?: return false
        expectedPackage == null || info.packageName == expectedPackage
    } catch (_: Throwable) {
        false
    }

    private fun hasActivity(component: ComponentName): Boolean = try {
        pm.getActivityInfo(component, 0)
        true
    } catch (_: Throwable) {
        false
    }

    private fun resolveDefaultCameraPackage(): String? = try {
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo
            ?.packageName
            ?.takeIf { it.isNotBlank() && it != "android" }
    } catch (_: Throwable) {
        null
    }

    companion object {
        private const val XIAOMI_CAMERA_CLASS = "com.android.camera.Camera"

        private val ROM_PROPERTY_KEYS = listOf(
            "ro.mi.os.version.name",
            "ro.mi.os.version.incremental",
            "ro.mi.os.version.code",
            "ro.miui.ui.version.name",
            "ro.miui.ui.version.code",
            "ro.build.version.oplusrom",
            "ro.oplus.version.base",
            "ro.build.version.opporom",
            "ro.vivo.os.version",
            "ro.vivo.os.build.display.id",
            "ro.flyme.version.id",
            "ro.build.display.id.flyme",
            "ro.build.version.magic",
            "ro.nothing.version.id",
            "ro.build.nothing.version",
        )

        private fun readSystemProperty(key: String): String = try {
            val spCls = Class.forName("android.os.SystemProperties")
            val getMethod = spCls.getMethod("get", String::class.java, String::class.java)
            (getMethod.invoke(null, key, "") as? String)?.trim().orEmpty()
        } catch (_: Throwable) {
            ""
        }
    }
}
