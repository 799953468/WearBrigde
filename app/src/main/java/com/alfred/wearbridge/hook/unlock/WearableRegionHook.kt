package com.alfred.wearbridge.hook.unlock

import android.content.Context
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.safely
import java.lang.reflect.Modifier

/**
 * Galaxy Wearable (`watchuniteplugin` / `watch7plugin`) non-China region unlock so watch face store,
 * search, health inline cues (Sleep Apnea / SHM), and OOBE follow global branches instead of
 * China-only restrictions.
 */
internal object WearableRegionHook {
    private const val SHARED_UTILS = "com.samsung.android.plugin.sharedlib.utils.SharedCommonUtils"
    private const val WATCHFACE_COMMON_UTILS =
        "com.samsung.android.waterplugin.watchface.compose.util.CommonUtils"
    private const val WATCHFACE_DEVICE_STATE =
        "com.samsung.android.waterplugin.watchface.compose.category.data.CommonDeviceState"
    private const val WATCHFACE_LEGACY_UTILS =
        "com.samsung.android.waterplugin.watchface.common.util.WatchfaceUtils"
    private const val WATERPLUGIN_UI_UTILS =
        "com.samsung.android.waterplugin.utils.UIUtils"
    private const val HEALTH_CONNECTIVITY_LAUNCH =
        "com.samsung.android.waterplugin.activity.inlinecue.setting.HealthConnectivityLaunch"

    fun install(target: HookTarget) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        val cl = target.classLoader

        for (methodName in listOf("isChinaModel", "isChinaRegion")) {
            safely("wearable region $methodName") {
                val cls = Reflect.loadClassOrNull(SHARED_UTILS, cl) ?: return@safely
                val method = Reflect.findMatchingMethod(cls) {
                    it.name == methodName &&
                        Modifier.isStatic(it.modifiers) &&
                        it.parameterCount == 1 &&
                        it.parameterTypes[0] == Context::class.java &&
                        it.returnType == Boolean::class.javaPrimitiveType
                } ?: return@safely
                HookRuntime.hook(method).intercept { false }
                HookLog.i("wearable region: $methodName -> false")
            }
        }

        safely("wearable region watch model") {
            val cls = Reflect.loadClassOrNull(WATCHFACE_COMMON_UTILS, cl) ?: return@safely
            val method = Reflect.findMatchingMethod(cls) {
                it.name == "isChinaWatchModel" &&
                    it.parameterCount == 0 &&
                    it.returnType == Boolean::class.javaPrimitiveType
            } ?: return@safely
            HookRuntime.hook(method).intercept { false }
            HookLog.i("wearable region: isChinaWatchModel -> false")
        }

        safely("wearable region device state") {
            val cls = Reflect.loadClassOrNull(WATCHFACE_DEVICE_STATE, cl) ?: return@safely
            val method = Reflect.findMatchingMethod(cls) {
                it.name == "isChinaModel" &&
                    it.parameterCount == 0 &&
                    it.returnType == Boolean::class.javaPrimitiveType
            } ?: return@safely
            HookRuntime.hook(method).intercept { false }
            HookLog.i("wearable region: CommonDeviceState.isChinaModel -> false")
        }

        // Watch7 pre-Compose WatchfaceUtils.isChinaModelWatch() & UIUtils.isChinaModelWatch(Context, String).
        safely("wearable region legacy watchface utils") {
            val cls = Reflect.loadClassOrNull(WATCHFACE_LEGACY_UTILS, cl) ?: return@safely
            val method = Reflect.findMatchingMethod(cls) {
                it.name == "isChinaModelWatch" &&
                    it.parameterCount == 0 &&
                    it.returnType == Boolean::class.javaPrimitiveType
            } ?: return@safely
            HookRuntime.hook(method).intercept { false }
            HookLog.i("wearable region: WatchfaceUtils.isChinaModelWatch -> false")
        }

        safely("wearable region ui utils watch model") {
            val cls = Reflect.loadClassOrNull(WATERPLUGIN_UI_UTILS, cl) ?: return@safely
            val method = Reflect.findMatchingMethod(cls) {
                it.name == "isChinaModelWatch" &&
                    it.parameterCount == 2 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.parameterTypes[1] == String::class.java &&
                    it.returnType == Boolean::class.javaPrimitiveType
            } ?: return@safely
            HookRuntime.hook(method).intercept { false }
            HookLog.i("wearable region: UIUtils.isChinaModelWatch -> false")
        }

        safely("wearable region watchapps store") {
            val cls = Reflect.loadClassOrNull(
                "com.samsung.android.companionservice.watchapps.watchappsstore.common.WatchAppsStoreUtils",
                cl,
            ) ?: return@safely
            val method = Reflect.findMatchingMethod(cls) {
                it.name == "isChinaRegion" &&
                    it.returnType == Boolean::class.javaPrimitiveType
            } ?: return@safely
            HookRuntime.hook(method).intercept { false }
            HookLog.i("wearable region: WatchAppsStoreUtils.isChinaRegion -> false")
        }

        // HealthConnectivityLaunch has its own private Build.MANUFACTURER check and falls back to
        // SIM MCC/ISO on non-Samsung phones, blocking SHM / Sleep Apnea inline cue deep links on CN SIMs.
        safely("wearable region health connectivity launch") {
            val cls = Reflect.loadClassOrNull(HEALTH_CONNECTIVITY_LAUNCH, cl) ?: return@safely
            val method = Reflect.findMatchingMethod(cls) {
                it.name == "isChinaModel" &&
                    Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.returnType == Boolean::class.javaPrimitiveType
            } ?: return@safely
            HookRuntime.hook(method).intercept { false }
            HookLog.i("wearable region: HealthConnectivityLaunch.isChinaModel -> false")
        }
    }
}
