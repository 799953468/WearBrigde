package com.alfred.wearbridge.hook.unlock

import android.app.Activity
import android.content.Context
import android.telephony.TelephonyManager
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely

/**
 * Galaxy Wearable (`watchuniteplugin`) device unlock + all 12 AOSP compatibility guards.
 *
 * Spoofing `SharedCommonUtils.isSamsungDevice()` unlocks Samsung-only branches in the plugin,
 * so the guards below keep call sites that touch missing OneUI/SEM APIs (`SEM_PLATFORM_INT`,
 * `SemFloatingFeature`, `SemSystemProperties`, `semGetMyUserId`, `semOverridePendingTransition`,
 * etc.) safely on AOSP-compatible paths.
 */
internal object WearableDeviceHook {
    private const val SHARED_UTILS = "com.samsung.android.plugin.sharedlib.utils.SharedCommonUtils"
    private const val DEVICE_BAR_UTIL = "com.samsung.android.waterplugin.dashboard.devicebar.Util"

    private val deviceBarFalseFlags = listOf(
        "isSupportedPopOver",
        "isSupportedSemBlur",
        "isPhoneSupportOneUI7_0",
        "isPhoneSupportOneUI8_0",
    )

    private val notificationUiFalseFlags = listOf(
        "com.samsung.android.waterplugin.notifications.utils.UtilsKt" to "isSVISupported",
        "com.samsung.android.waterplugin.notifications.utils.UtilsKt" to "isBlockedOnPhoneApiSupported",
        "com.samsung.android.waterplugin.searchable.utils.SearchUtilKt" to "isSVISupported",
        "com.samsung.android.plugin.sharedlib.utils.notifications.CommonUtilsKt" to "isSupportSelectivePhoneMuteAlert",
    )

    fun install(target: HookTarget) {
        if (target.packageName != PackageNames.PLUGIN) return
        val cl = target.classLoader

        // Main spoof: report the host phone as a Samsung device.
        HookDsl.hookStaticBool(cl, SHARED_UTILS, "isSamsungDevice", true)
            ?: error("isSamsungDevice not found")
        HookLog.i("wearable device spoof installed")

        // Guard 1: Dashboard device-bar OneUI / SEM checks.
        for (methodName in deviceBarFalseFlags) {
            safely("wearable guard $methodName") {
                HookDsl.hookStaticBool(cl, DEVICE_BAR_UTIL, methodName, false)
            }
        }

        // Guard 2: MessagePreference SEP version check.
        safely("wearable guard message") {
            val cls = Reflect.loadClass(
                "com.samsung.android.companionapps.message.common.util.MessagePreference",
                cl,
            )
            HookRuntime.hook(Reflect.findMethodExact(cls, "isSamsungSepOver150")).intercept { false }
        }

        // Guard 3: WatchFaceSharedUtil UserHandle.semGetMyUserId() & AR Emoji.
        safely("wearable guard userhandle") {
            val cls = Reflect.loadClass(
                "com.samsung.android.plugin.sharedlib.watchface.WatchFaceSharedUtil",
                cl,
            )
            for (name in listOf("getUserID1", "getUserID")) {
                val method = Reflect.findMatchingMethod(cls) {
                    it.name == name &&
                        it.parameterCount == 0 &&
                        it.returnType == Int::class.javaPrimitiveType
                } ?: continue
                HookRuntime.hook(method).intercept { 0 }
            }
            val arEmoji = Reflect.findMethodExact(cls, "isAREmojiAvailableDevice", Context::class.java)
            HookRuntime.hook(arEmoji).intercept { false }
        }

        // Guard 4: SharedCommonUtils CSC & SalesCode (avoids SemSystemProperties).
        safely("wearable guard csc") {
            val cls = Reflect.loadClass(SHARED_UTILS, cl)
            HookRuntime.hook(Reflect.findMethodExact(cls, "getCSC", Context::class.java))
                .intercept { "ETC" }
            HookRuntime.hook(Reflect.findMethodExact(cls, "getSalesCode"))
                .intercept { "" }
            HookLog.i("wearable guard: CSC -> ETC")
        }

        // Guards 5 & 6: SemFloatingFeature & SESL visual effect dynamic frame rate.
        safely("wearable guard floating feature") {
            val suggested = Reflect.loadClass(
                "com.samsung.android.companionservice.watchapps.utils.SuggestedRepliesUtils\$Companion",
                cl,
            )
            HookRuntime.hook(Reflect.findMethodExact(suggested, "isFloatingFeatureSupported"))
                .intercept { false }

            val effect = Reflect.loadClass(
                "com.samsung.android.sesl.visualeffect.utils.c\$a",
                cl,
            )
            HookRuntime.hook(Reflect.findMethodExact(effect, "a")).intercept { false }
        }

        // Guard 7: Camera controller SupportApi.initialize() (Samsung camera SDK).
        safely("wearable guard camera controller") {
            val supportApi = Reflect.loadClass(
                "com.samsung.android.companionapps.cameracontroller.event.SupportApi",
                cl,
            )
            HookRuntime.hook(Reflect.findMethodExact(supportApi, "initialize")).intercept { null }
            HookLog.i("wearable guard: camera controller init skipped")
        }

        // Guard 8: CountryWiseEmergencyNumbers (avoids TelephonyManager.semGetTelephonyProperty).
        safely("wearable guard telephony") {
            val cls = Reflect.loadClass(
                "com.samsung.android.companionservice.sos.service.api.CountryWiseEmergencyNumbers",
                cl,
            )
            val method = Reflect.findMethodExact(cls, "getNetworkOperatorNumeric")
            HookRuntime.hook(method).intercept { chain ->
                val self = chain.thisObject ?: return@intercept "0"
                val context = runOrNull { Reflect.getObjectField(self, "mContext") as? Context }
                val tm = context?.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                tm?.networkOperator ?: "0"
            }
        }

        // Guards 9 & 10: Notifications & Search SVI (`SEM_PLATFORM_INT`) + selective phone mute.
        safely("wearable guard notifications ui") {
            for ((className, methodName) in notificationUiFalseFlags) {
                HookDsl.hookStaticBool(cl, className, methodName, false)
            }
            HookLog.i("wearable guard: notifications/search SVI & selective mute pinned")
        }

        // Guard 11: IgnoredPackagesKt (prevents discarding com.android.mms SMS on non-Samsung ROMs).
        safely("wearable guard ignored packages") {
            val ignoredCls = Reflect.loadClass(
                "com.samsung.android.plugin.sharedlib.consant.notifications.IgnoredPackagesKt",
                cl,
            )
            val resultCls = Reflect.loadClass(
                "com.samsung.android.plugin.sharedlib.consant.notifications.IgnoreResult",
                cl,
            )
            val pass = Reflect.getStaticObjectField(resultCls, "Pass")
                ?: error("IgnoreResult.Pass not found")
            val method = Reflect.findMethodExact(
                ignoredCls,
                "isIgnoredPackage",
                String::class.java,
                Int::class.javaPrimitiveType!!,
            )
            HookRuntime.hook(method).intercept { pass }
            HookLog.i("wearable guard: IgnoredPackagesKt.isIgnoredPackage -> Pass")
        }

        // Guard 12a & 12b: HMLaunchActivity & DashboardUtils (avoids Activity.semOverridePendingTransition).
        safely("wearable guard launch transition") {
            val launchCls = Reflect.loadClass(
                "com.samsung.android.waterplugin.activity.HMLaunchActivity",
                cl,
            )
            val launchMethod = Reflect.findMethodExact(launchCls, "overrideTransitionAnimation")
            HookRuntime.hook(launchMethod).intercept { chain ->
                val activity = chain.thisObject as? Activity ?: return@intercept null
                val launchMode = runOrNull { Reflect.getObjectField(activity, "mLaunchMode") as? Int } ?: 0
                if (launchMode != 1006 && launchMode != 1012) {
                    @Suppress("DEPRECATION")
                    activity.overridePendingTransition(0, 0)
                } else {
                    activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0)
                }
                null
            }
            HookLog.i("wearable guard: HMLaunchActivity transition redirected to AOSP")
        }

        safely("wearable guard dashboard transition") {
            val dashCompanion = Reflect.loadClass(
                "com.samsung.android.waterplugin.dashboard.util.DashboardUtils\$Companion",
                cl,
            )
            val dashMethod = Reflect.findMethodExact(
                dashCompanion,
                "overrideTransitionAnimation",
                Activity::class.java,
            )
            HookRuntime.hook(dashMethod).intercept { chain ->
                val activity = chain.args.firstOrNull() as? Activity ?: return@intercept null
                activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0)
                null
            }
            HookLog.i("wearable guard: DashboardUtils transition redirected to AOSP")
        }
    }
}
