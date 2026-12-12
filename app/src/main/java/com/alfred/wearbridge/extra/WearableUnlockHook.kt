package com.alfred.wearbridge.extra

import android.app.Activity
import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager
import com.alfred.wearbridge.hook.HookLog
import com.alfred.wearbridge.hook.HookRuntime
import com.alfred.wearbridge.hook.HookTarget
import com.alfred.wearbridge.hook.Reflect
import com.alfred.wearbridge.hook.safely
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Galaxy Wearable (watchuniteplugin) device/region unlock.
 *
 * The plugin hosts the whole watch-management UI. Its shared helper reports the host phone as
 * non-Samsung and China-model, which sends many features down the restricted branches (Samsung
 * Pay enabler, Samsung-only account flows, Galaxy Store content instead of global content).
 *
 * Device unlock reports the phone as a Samsung device. A few call sites would then touch Samsung
 * framework fields (`Build.VERSION.SEM_PLATFORM_INT`, `SemFloatingFeature`) that do not exist on
 * AOSP, so those methods are pinned to false as well.
 *
 * Region unlock makes the phone look like a non-China model, so store/search/OOBE pick the global
 * branches instead of the China-only ones.
 *
 * The standalone Samsung Pay gear plugin independently refuses to run Wallet on non-Samsung
 * phones; its two device checks are hooked together with the device unlock.
 */
object WearableUnlockHook {
    private const val TAG = "[WatchSleepDnd]"
    private const val PLUGIN = "com.samsung.wearable.watchuniteplugin"
    private const val SPAY_GEAR = "com.samsung.android.samsungpay.gear"

    private const val SHARED_UTILS = "com.samsung.android.plugin.sharedlib.utils.SharedCommonUtils"
    private const val DEVICE_BAR = "com.samsung.android.waterplugin.dashboard.devicebar.Util"

    fun installDevice(target: HookTarget) {
        if (target.packageName != PLUGIN) return
        val cl = target.classLoader

        // Main switch: treat the host phone as a Samsung device.
        hookStaticBool(cl, SHARED_UTILS, "isSamsungDevice", true)
            ?.let { HookLog.raw("$TAG wearable device spoof installed") }
            ?: error("isSamsungDevice not found")

        // Guard the Samsung-framework reads that only run after the spoof.
        for (name in listOf(
            "isSupportedPopOver", "isSupportedSemBlur",
            "isPhoneSupportOneUI7_0", "isPhoneSupportOneUI8_0",
        )) {
            safely("wearable guard $name") {
                hookStaticBool(cl, DEVICE_BAR, name, false)
            }
        }
        safely("wearable guard message") {
            val cls = Reflect.loadClass(
                "com.samsung.android.companionapps.message.common.util.MessagePreference", cl
            )
            val method = Reflect.findMethodExact(cls, "isSamsungSepOver150")
            HookRuntime.hook(method).intercept { false }
        }
        // WatchFaceSharedUtil asks UserHandle.semGetMyUserId() once the device looks Samsung; on
        // AOSP that method is missing and the NoSuchMethodError is not caught by its
        // catch(Exception). Pin the user id and disable AR emoji, which is Samsung-only content.
        safely("wearable guard userhandle") {
            val cls = Reflect.loadClass(
                "com.samsung.android.plugin.sharedlib.watchface.WatchFaceSharedUtil", cl
            )
            for (name in listOf("getUserID1", "getUserID")) {
                val method = cls.declaredMethods.firstOrNull {
                    it.name == name && it.parameterCount == 0 &&
                        it.returnType == Int::class.javaPrimitiveType
                } ?: continue
                HookRuntime.hook(method).intercept { 0 }
            }
            val arEmoji = Reflect.findMethodExact(cls, "isAREmojiAvailableDevice", Context::class.java)
            HookRuntime.hook(arEmoji).intercept { false }
        }
        // SharedCommonUtils.getCSC() reads SemSystemProperties once the phone looks Samsung,
        // and CapabilityExchangeMessage calls it on every handshake.
        safely("wearable guard csc") {
            val cls = Reflect.loadClass(SHARED_UTILS, cl)
            val csc = Reflect.findMethodExact(cls, "getCSC", Context::class.java)
            HookRuntime.hook(csc).intercept { "ETC" }
            val salesCode = Reflect.findMethodExact(cls, "getSalesCode")
            HookRuntime.hook(salesCode).intercept { "" }
            HookLog.raw("$TAG wearable guard: CSC -> ETC")
        }
        // Other Samsung-framework reads that are reached once the phone looks Samsung. These
        // classes are absent from AOSP, so keep their callers on the non-Samsung values.
        safely("wearable guard floating feature") {
            val suggested = Reflect.loadClass(
                "com.samsung.android.companionservice.watchapps.utils.SuggestedRepliesUtils\$Companion",
                cl
            )
            val floating = Reflect.findMethodExact(suggested, "isFloatingFeatureSupported")
            HookRuntime.hook(floating).intercept { false }

            val effect = Reflect.loadClass(
                "com.samsung.android.sesl.visualeffect.utils.c\$a", cl
            )
            val dynamicFrameRate = Reflect.findMethodExact(effect, "a")
            HookRuntime.hook(dynamicFrameRate).intercept { false }
        }
        safely("wearable guard camera controller") {
            val supportApi = Reflect.loadClass(
                "com.samsung.android.companionapps.cameracontroller.event.SupportApi", cl
            )
            val initialize = Reflect.findMethodExact(supportApi, "initialize")
            HookRuntime.hook(initialize).intercept { }
            HookLog.raw("$TAG wearable guard: camera controller init skipped")
        }
        // CountryWiseEmergencyNumbers would call the Samsung-only
        // TelephonyManager.semGetTelephonyProperty() once the spoof is active.
        safely("wearable guard telephony") {
            val cls = Reflect.loadClass(
                "com.samsung.android.companionservice.sos.service.api.CountryWiseEmergencyNumbers", cl
            )
            val method = Reflect.findMethodExact(cls, "getNetworkOperatorNumeric")
            HookRuntime.hook(method).intercept { chain ->
                val context = runCatching {
                    Reflect.getObjectField(chain.thisObject, "mContext") as? Context
                }.getOrNull()
                val tm = context?.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                tm?.networkOperator ?: "0"
            }
        }
        // Notifications and Search UI read Build.VERSION.SEM_PLATFORM_INT inside isSVISupported()
        // once the device looks Samsung, crashing with NoSuchFieldError on AOSP. Also keep the
        // Samsung-only notification features (blocked-on-phone API, selective phone mute hints)
        // on their non-Samsung paths so AOSP notification muting still works.
        safely("wearable guard notifications ui") {
            hookStaticBool(
                cl,
                "com.samsung.android.waterplugin.notifications.utils.UtilsKt",
                "isSVISupported",
                false,
            )
            hookStaticBool(
                cl,
                "com.samsung.android.waterplugin.notifications.utils.UtilsKt",
                "isBlockedOnPhoneApiSupported",
                false,
            )
            hookStaticBool(
                cl,
                "com.samsung.android.waterplugin.searchable.utils.SearchUtilKt",
                "isSVISupported",
                false,
            )
            hookStaticBool(
                cl,
                "com.samsung.android.plugin.sharedlib.utils.notifications.CommonUtilsKt",
                "isSupportSelectivePhoneMuteAlert",
                false,
            )
            HookLog.raw("$TAG wearable guard: notifications/search SVI & selective mute pinned")
        }
        // On Samsung phones NotificationBridge ignores com.android.mms / com.samsung.android.messaging
        // (expecting Samsung Messages native sync). On non-Samsung phones like HyperOS/MIUI, the
        // system SMS app is com.android.mms, so letting isIgnoredPackage() run the Samsung branch
        // silently discards all SMS notifications. Pin it to IgnoreResult.Pass (non-Samsung behavior).
        safely("wearable guard ignored packages") {
            val ignoredCls = Reflect.loadClass(
                "com.samsung.android.plugin.sharedlib.consant.notifications.IgnoredPackagesKt", cl
            )
            val resultCls = Reflect.loadClass(
                "com.samsung.android.plugin.sharedlib.consant.notifications.IgnoreResult", cl
            )
            val pass = Reflect.getStaticObjectField(resultCls, "Pass")
                ?: error("IgnoreResult.Pass not found")
            val method = Reflect.findMethodExact(
                ignoredCls, "isIgnoredPackage", String::class.java, Int::class.javaPrimitiveType!!
            )
            HookRuntime.hook(method).intercept { pass }
            HookLog.raw("$TAG wearable guard: IgnoredPackagesKt.isIgnoredPackage -> Pass")
        }
        // HMLaunchActivity and DashboardUtils call Activity.semOverridePendingTransition() once
        // the device looks Samsung, throwing NoSuchMethodError on AOSP.
        safely("wearable guard launch transition") {
            val launchCls = Reflect.loadClass(
                "com.samsung.android.waterplugin.activity.HMLaunchActivity", cl
            )
            val launchMethod = Reflect.findMethodExact(launchCls, "overrideTransitionAnimation")
            HookRuntime.hook(launchMethod).intercept { chain ->
                val activity = chain.thisObject as? Activity ?: return@intercept null
                val launchMode = runCatching {
                    Reflect.getObjectField(activity, "mLaunchMode") as? Int
                }.getOrNull() ?: 0
                if (launchMode != 1006 && launchMode != 1012) {
                    @Suppress("DEPRECATION")
                    activity.overridePendingTransition(0, 0)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0)
                } else {
                    @Suppress("DEPRECATION")
                    activity.overridePendingTransition(0, 0)
                }
                null
            }
            HookLog.raw("$TAG wearable guard: HMLaunchActivity transition redirected to AOSP")
        }
        safely("wearable guard dashboard transition") {
            val dashCompanion = Reflect.loadClass(
                "com.samsung.android.waterplugin.dashboard.util.DashboardUtils\$Companion", cl
            )
            val dashMethod = Reflect.findMethodExact(
                dashCompanion, "overrideTransitionAnimation", Activity::class.java
            )
            HookRuntime.hook(dashMethod).intercept { chain ->
                val activity = chain.args[0] as? Activity ?: return@intercept null
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0)
                } else {
                    @Suppress("DEPRECATION")
                    activity.overridePendingTransition(0, 0)
                }
                null
            }
            HookLog.raw("$TAG wearable guard: DashboardUtils transition redirected to AOSP")
        }
    }

    fun installRegion(target: HookTarget) {
        if (target.packageName != PLUGIN) return
        val cl = target.classLoader

        // SharedCommonUtils reports the host as China model when the SIM MCC is 460.
        for (name in listOf("isChinaModel", "isChinaRegion")) {
            safely("wearable region $name") {
                val cls = Reflect.loadClass(SHARED_UTILS, cl)
                val method = cls.declaredMethods.firstOrNull {
                    it.name == name &&
                        Modifier.isStatic(it.modifiers) &&
                        it.parameterCount == 1 &&
                        it.parameterTypes[0] == Context::class.java &&
                        it.returnType == Boolean::class.javaPrimitiveType
                } ?: error("$SHARED_UTILS.$name(Context) not found")
                HookRuntime.hook(method).intercept { false }
                HookLog.raw("$TAG wearable region: $name -> false")
            }
        }

        // Watch face store branches on both the phone model and the watch model.
        safely("wearable region watch model") {
            val cls = Reflect.loadClass(
                "com.samsung.android.waterplugin.watchface.compose.util.CommonUtils", cl
            )
            val method = cls.declaredMethods.firstOrNull {
                it.name == "isChinaWatchModel" && it.parameterCount == 0 &&
                    it.returnType == Boolean::class.javaPrimitiveType
            } ?: error("isChinaWatchModel not found")
            HookRuntime.hook(method).intercept { false }
            HookLog.raw("$TAG wearable region: isChinaWatchModel -> false")
        }
        safely("wearable region device state") {
            val cls = Reflect.loadClass(
                "com.samsung.android.waterplugin.watchface.compose.category.data.CommonDeviceState",
                cl
            )
            val method = cls.declaredMethods.firstOrNull {
                it.name == "isChinaModel" && it.parameterCount == 0 &&
                    it.returnType == Boolean::class.javaPrimitiveType
            } ?: error("CommonDeviceState.isChinaModel not found")
            HookRuntime.hook(method).intercept { false }
            HookLog.raw("$TAG wearable region: CommonDeviceState.isChinaModel -> false")
        }
    }

    /** Samsung Wallet/Pay on the watch is refused by this plugin when the phone is not Samsung. */
    fun installPayGear(target: HookTarget) {
        if (target.packageName != SPAY_GEAR) return
        val cl = target.classLoader
        var installed = 0

        safely("pay gear common") {
            val cls = Reflect.loadClass(
                "com.samsung.android.samsungpay.gear.common.SpayCommonUtils", cl
            )
            // 8.0.x has s(); 5.x has u() (the cached Build.MANUFACTURER check).
            val methods = cls.declaredMethods.filter {
                it.name in setOf("s", "u") && Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 0 && it.returnType == Boolean::class.javaPrimitiveType
            }
            if (methods.isEmpty()) error("SpayCommonUtils device check not found")
            methods.forEach { HookRuntime.hook(it).intercept { true } }
            installed++
        }
        safely("pay gear validity") {
            val cls = Reflect.loadClass(
                "com.samsung.android.sdk.samsungpay.v2.SpayValidity", cl
            )
            val method = Reflect.findMethodExact(cls, "isSamsungDevice")
            HookRuntime.hook(method).intercept { true }
            installed++
        }
        HookLog.raw("$TAG Samsung Pay gear device checks unlocked ($installed/2)")
    }

    /**
     * Stops the Samsung Pay gear app from querying the Galaxy Store version table.
     *
     * Every update path funnels through `SpayUpdateManager.getAvailableUpdates(AppType[],
     * ResultsListener)`. Answer the listener immediately with "no update", so the startup and
     * provisioning checks neither contact the server nor block on the old version's mandatory
     * update.
     */
    fun installPayGearUpdateCheck(target: HookTarget) {
        if (target.packageName != SPAY_GEAR) return
        val cl = target.classLoader
        val manager = Reflect.loadClass(
            "com.samsung.android.samsungpay.gear.common.update.SpayUpdateManager", cl
        )
        val method = manager.declaredMethods.firstOrNull {
            it.name == "getAvailableUpdates" && Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 2
        } ?: error("SpayUpdateManager.getAvailableUpdates not found")
        val listenerCls = Reflect.loadClass(
            "com.samsung.android.samsungpay.gear.common.update.SpayUpdateManager\$ResultsListener",
            cl
        )
        val onSuccess = listenerCls.methods.firstOrNull {
            it.name == "onSuccess" && it.parameterCount == 3
        }?.apply { isAccessible = true } ?: error("ResultsListener.onSuccess not found")
        val baseNoticeCls = Reflect.loadClass(
            "com.samsung.android.samsungpay.gear.common.update.AppVersionTableFetcher\$Notice", cl
        )
        val noticeCls = Reflect.loadClass(
            "com.samsung.android.samsungpay.gear.common.update.SpayUpdateManager\$Notice", cl
        )
        val baseNoticeCtor = baseNoticeCls.getDeclaredConstructor().apply { isAccessible = true }
        val noticeCtor = noticeCls.getDeclaredConstructor(baseNoticeCls).apply { isAccessible = true }

        HookRuntime.hook(method).intercept { chain ->
            runCatching {
                val notice = noticeCtor.newInstance(baseNoticeCtor.newInstance())
                // Same answer the original code gives when no update is found.
                onSuccess.invoke(chain.args[1], false, null, notice)
            }.onFailure { HookLog.raw("$TAG pay gear update bypass failed: $it") }
        }
        HookLog.raw("$TAG Samsung Pay gear update check disabled")
    }

    /**
     * Skips the provisioning account-token state.
     *
     * On this phone `SamsungAccountManagerNonSec.j()` returns without invoking its callback when
     * a login id is already cached, so `ProvisioningStateSamsungAccountSignIn.getAccessToken()`
     * shows a progress dialog that never closes. Advance the state machine directly.
     */
    fun installPayGearAccountSkip(target: HookTarget) {
        if (target.packageName != SPAY_GEAR) return
        val cl = target.classLoader
        val stateCls = Reflect.loadClass(
            "com.samsung.android.samsungpay.gear.ui.provisioning.state.ProvisioningStateSamsungAccountSignIn",
            cl
        )
        val getAccessToken = Reflect.findMethodExact(stateCls, "getAccessToken")
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        HookRuntime.hook(getAccessToken).intercept { chain ->
            val state = chain.thisObject
            main.post {
                runCatching {
                    Reflect.callMethod(state, "dismissCircleProgress\$SamsungPayForGear_release")
                }
                runCatching {
                    Reflect.callMethod(state, "runToNextState")
                    HookLog.raw("$TAG Samsung Pay gear account check skipped")
                }.onFailure {
                    HookLog.raw("$TAG pay gear account skip failed: $it")
                }
            }
        }
        HookLog.raw("$TAG Samsung Pay gear account check bypass installed")
    }

    private fun hookStaticBool(
        cl: ClassLoader,
        className: String,
        methodName: String,
        value: Boolean,
    ): Method? {
        val cls = Reflect.loadClassOrNull(className, cl) ?: return null
        val method = cls.declaredMethods.firstOrNull {
            it.name == methodName && Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                (it.returnType == Boolean::class.javaPrimitiveType ||
                    it.returnType == Boolean::class.javaObjectType)
        } ?: return null
        HookRuntime.hook(method).intercept { value }
        return method
    }
}
