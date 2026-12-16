package com.alfred.wearbridge.hook.unlock

import android.app.Activity
import android.content.Context
import android.telephony.TelephonyManager
import android.view.View
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.lang.reflect.Modifier

/**
 * Galaxy Wearable (`watchuniteplugin` / `watch7plugin`) device unlock + AOSP compatibility guards.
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

    private val samsungAccountPassthroughClasses = setOf(
        "com.samsung.android.companionapps.bixby.infrastructure.SamsungAccountRepositoryImpl",
        "com.samsung.android.companionapps.bixby.ui.provision.view.SaLoginFragment",
        "com.samsung.android.companionservice.backuprestore.BackupPluginSettings",
        "com.samsung.android.companionservice.backuprestore.SamsungAccountHelper",
        "com.samsung.android.companionservice.service.AliasNameCompanion",
        "com.samsung.android.companionservice.service.SACompanion",
        "com.samsung.android.waterplugin.activity.inlinecue.ui.SamsungAccountInlineCue",
        "com.samsung.android.waterplugin.backuprestore.bnrhandler.WatchSASyncHandler",
        "com.samsung.android.waterplugin.searchable.domain.actioncontroller.accountsandbackup.AutoBackUpController",
        "com.samsung.android.waterplugin.watchface.common.util.SamsungAccountUtil",
    )

    private val settingsListSaMethods = setOf(
        "refreshSamsungAccountItem",
        "registerSaProfileInfoBroadcastReceiver",
        "onDestroy",
    )

    private val mainInfoSaMethods = setOf(
        "registerSaProfileReceiver",
        "unregisterSaProfileReceiver",
    )

    /**
     * Returns `true` when the immediate caller of `SharedCommonUtils.isSamsungDevice()` belongs to
     * Samsung Account sign-in/state/profile logic, so non-Samsung phones follow the built-in
     * WebView/Custom Tabs OAuth path instead of launching missing `com.osp.app.signin` activities.
     *
     * Only the first `com.samsung.*` caller frame is checked so deeper callers (such as
     * `GoogleRequirementUtils.isChinaPhoneByGoogleLogic`) keep the spoofed `true` path.
     */
    internal fun shouldUseRealDeviceForSamsungAccount(stackTrace: Array<StackTraceElement>): Boolean {
        val caller = stackTrace.firstOrNull { frame ->
            frame.className.startsWith("com.samsung.") &&
                !(frame.className == SHARED_UTILS && frame.methodName == "isSamsungDevice")
        } ?: return false
        return isSamsungAccountCaller(caller.className, caller.methodName)
    }

    internal fun isSamsungAccountCaller(className: String, methodName: String): Boolean {
        if (".samsungaccount." in className) return true
        if (className.substringBefore('$') in samsungAccountPassthroughClasses) return true
        if (className == "com.samsung.android.waterplugin.settings.list.SettingsListView" &&
            methodName in settingsListSaMethods
        ) {
            return true
        }
        if (className == "com.samsung.android.waterplugin.maininfo.data.repository.MainInfoRepository" &&
            methodName in mainInfoSaMethods
        ) {
            return true
        }
        if (className.endsWith(".InlineCueAreaModel") && methodName == "setSamsungAccountCard") {
            return true
        }
        return ".watchface." in className &&
            ("checkSamsungAccount" in methodName || "checkSamsungAccount" in className)
    }

    private fun defaultFallbackValue(returnType: Class<*>): Any? = when (returnType) {
        Boolean::class.javaPrimitiveType -> false
        Byte::class.javaPrimitiveType -> 0.toByte()
        Short::class.javaPrimitiveType -> 0.toShort()
        Char::class.javaPrimitiveType -> '\u0000'
        Int::class.javaPrimitiveType -> 0
        Long::class.javaPrimitiveType -> 0L
        Float::class.javaPrimitiveType -> 0f
        Double::class.javaPrimitiveType -> 0.0
        else -> null
    }

    fun install(target: HookTarget) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        val cl = target.classLoader

        // Main spoof: report the host phone as a Samsung device, except for Samsung Account flows.
        val sharedUtilsCls = Reflect.loadClass(SHARED_UTILS, cl)
        val isSamsungMethod = Reflect.findMatchingMethod(sharedUtilsCls) {
            it.name == "isSamsungDevice" &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                Reflect.isBooleanType(it.returnType)
        } ?: error("isSamsungDevice not found")
        HookRuntime.hook(isSamsungMethod).intercept { chain ->
            if (shouldUseRealDeviceForSamsungAccount(Throwable().stackTrace)) {
                chain.proceed()
            } else {
                true
            }
        }
        HookLog.i("wearable device spoof installed (with Samsung Account passthrough)")

        // Guard 1: Dashboard device-bar OneUI / SEM checks.
        for (methodName in deviceBarFalseFlags) {
            safely("wearable guard $methodName") {
                HookDsl.hookStaticBool(cl, DEVICE_BAR_UTIL, methodName, false)
            }
        }

        // Guard 2: MessagePreference SEP version check.
        safely("wearable guard message") {
            val cls = Reflect.loadClassOrNull(
                "com.samsung.android.companionapps.message.common.util.MessagePreference",
                cl,
            ) ?: return@safely
            val method = Reflect.findMatchingMethod(cls) {
                it.name == "isSamsungSepOver150" && it.parameterCount == 0
            } ?: return@safely
            HookRuntime.hook(method).intercept { false }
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

        // Guard 5: SemFloatingFeature.
        safely("wearable guard floating feature") {
            val suggested = Reflect.loadClass(
                "com.samsung.android.companionservice.watchapps.utils.SuggestedRepliesUtils\$Companion",
                cl,
            )
            HookRuntime.hook(Reflect.findMethodExact(suggested, "isFloatingFeatureSupported"))
                .intercept { false }
        }

        // Guard 6: SESL visual effect dynamic frame rate.
        safely("wearable guard visualeffect c\$a") {
            val effect = Reflect.loadClassOrNull(
                "com.samsung.android.sesl.visualeffect.utils.c\$a",
                cl,
            ) ?: return@safely
            HookRuntime.hook(Reflect.findMethodExact(effect, "a")).intercept { false }
        }
        safely("wearable guard visualeffect a") {
            val effect = Reflect.loadClassOrNull(
                "com.samsung.android.sesl.visualeffect.utils.a",
                cl,
            ) ?: return@safely
            val method = Reflect.findMatchingMethod(effect) {
                it.name == "a" &&
                    it.parameterCount == 0 &&
                    Reflect.isBooleanType(it.returnType)
            } ?: return@safely
            HookRuntime.hook(method).intercept { false }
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

        // Guard 13: KnoxPolicyBroadcastReceiver (avoids missing Samsung Knox SemContainerState listener).
        safely("wearable guard knox policy") {
            val knoxCls = Reflect.loadClassOrNull(
                "com.samsung.android.companionservice.notificationbridge.phone.receiver.KnoxPolicyBroadcastReceiver",
                cl,
            ) ?: return@safely
            val method = Reflect.findMethodExact(knoxCls, "isAvailableVersion")
            HookRuntime.hook(method).intercept { false }
            HookLog.i("wearable guard: KnoxPolicyBroadcastReceiver.isAvailableVersion -> false")
        }

        // Guard 14: Samsung Account profileProvider observers (missing on non-Samsung ROMs).
        safely("wearable guard alias name observer") {
            val cls = Reflect.loadClassOrNull(
                "com.samsung.android.companionservice.service.AliasNameCompanion",
                cl,
            ) ?: return@safely
            val method = Reflect.findMethodExact(cls, "registerObserver", Context::class.java)
            HookRuntime.hook(method).intercept { chain ->
                try {
                    chain.proceed()
                } catch (_: SecurityException) {
                    HookLog.i("wearable guard: skipped missing profileProvider in AliasNameCompanion")
                    null
                }
            }
        }
        safely("wearable guard main info sa profile observer") {
            val cls = Reflect.loadClassOrNull(
                "com.samsung.android.waterplugin.maininfo.data.repository.MainInfoRepository",
                cl,
            ) ?: return@safely
            val reg = Reflect.findMethodExact(cls, "registerSaProfileReceiver")
            HookRuntime.hook(reg).intercept { chain ->
                try {
                    chain.proceed()
                } catch (_: SecurityException) {
                    HookLog.i("wearable guard: skipped missing profileProvider in MainInfoRepository")
                    null
                }
            }
            val unreg = Reflect.findMatchingMethod(cls) {
                it.name == "unregisterSaProfileReceiver" && it.parameterCount == 0
            }
            if (unreg != null) {
                HookRuntime.hook(unreg).intercept { chain ->
                    try {
                        chain.proceed()
                    } catch (_: Throwable) {
                        null
                    }
                }
            }
        }
        safely("wearable guard settings list sa profile observer") {
            val cls = Reflect.loadClassOrNull(
                "com.samsung.android.waterplugin.settings.list.SettingsListView",
                cl,
            ) ?: return@safely
            val reg = Reflect.findMethodExact(cls, "registerSaProfileInfoBroadcastReceiver")
            HookRuntime.hook(reg).intercept { chain ->
                try {
                    chain.proceed()
                } catch (_: SecurityException) {
                    HookLog.i("wearable guard: skipped missing profileProvider in SettingsListView")
                    null
                }
            }
        }

        // Guard 15: SetupWizardUtils.performHapticFeedback (avoids HapticFeedbackConstants.semGetVibrationIndex Error).
        safely("wearable guard setup haptic") {
            val cls = Reflect.loadClassOrNull(
                "com.samsung.android.companionservice.oobe.util.SetupWizardUtils",
                cl,
            ) ?: return@safely
            val method = Reflect.findMethodExact(
                cls,
                "performHapticFeedback",
                View::class.java,
                Int::class.javaPrimitiveType!!,
            )
            HookRuntime.hook(method).intercept { chain ->
                try {
                    chain.proceed()
                } catch (_: Throwable) {
                    null
                }
            }
        }

        // Guard 16: Samsung SDL fallback adapters (selected when isSamsungDevice=true and isSemAvailable=false).
        safely("wearable guard sdl floatingfeature") {
            val ffCls = Reflect.loadClassOrNull(
                "com.samsung.android.app.watchmanager.plugin.sdllibrary.floatingfeature.b",
                cl,
            )
            if (ffCls != null) {
                for (method in ffCls.declaredMethods) {
                    if (method.isSynthetic) continue
                    when {
                        Reflect.isBooleanType(method.returnType) ->
                            HookRuntime.hook(method).intercept { false }
                        method.returnType == String::class.java ->
                            HookRuntime.hook(method).intercept { "" }
                    }
                }
                HookLog.i("wearable guard: sdllibrary.floatingfeature.b stubbed")
            }
        }
        safely("wearable guard sdl cscfeature") {
            val cscCls = Reflect.loadClassOrNull(
                "com.samsung.android.app.watchmanager.plugin.sdllibrary.floatingfeature.a",
                cl,
            ) ?: return@safely
            runOrNull { Reflect.findMethodExact(cscCls, "a", Int::class.javaPrimitiveType!!) }
                ?.let { HookRuntime.hook(it).intercept { false } }
            runOrNull {
                Reflect.findMethodExact(
                    cscCls,
                    "b",
                    String::class.java,
                    Boolean::class.javaPrimitiveType!!,
                )
            }?.let {
                HookRuntime.hook(it).intercept { chain ->
                    (chain.args.getOrNull(1) as? Boolean) ?: false
                }
            }
            runOrNull { Reflect.findMethodExact(cscCls, "c", String::class.java) }
                ?.let { HookRuntime.hook(it).intercept { false } }
            runOrNull { Reflect.findMethodExact(cscCls, "getString") }
                ?.let { HookRuntime.hook(it).intercept { "" } }
            runOrNull { Reflect.findMethodExact(cscCls, "getString", Int::class.javaPrimitiveType!!) }
                ?.let { HookRuntime.hook(it).intercept { "" } }
            runOrNull { Reflect.findMethodExact(cscCls, "getString", String::class.java) }
                ?.let { HookRuntime.hook(it).intercept { "" } }
            HookLog.i("wearable guard: sdllibrary.floatingfeature.a stubbed")
        }
        safely("wearable guard sdl sim/audio/context") {
            val simCls = Reflect.loadClassOrNull(
                "com.samsung.android.app.watchmanager.plugin.sdllibrary.sim.a",
                cl,
            )
            if (simCls != null) {
                for (method in simCls.declaredMethods) {
                    if (method.isSynthetic || method.name !in setOf("a", "c", "d", "i", "j", "k", "o")) continue
                    val fallback: Any? = when {
                        Reflect.isBooleanType(method.returnType) -> false
                        method.returnType == Int::class.javaPrimitiveType ->
                            if (method.name == "d" || method.name == "i") 1 else 0
                        else -> defaultFallbackValue(method.returnType)
                    }
                    HookRuntime.hook(method).intercept { chain ->
                        try {
                            chain.proceed()
                        } catch (_: Throwable) {
                            fallback
                        }
                    }
                }
            }
            for (clsName in listOf(
                "com.samsung.android.app.watchmanager.plugin.sdllibrary.audio.a",
                "com.samsung.android.app.watchmanager.plugin.sdllibrary.context.a",
            )) {
                val cls = Reflect.loadClassOrNull(clsName, cl) ?: continue
                for (method in cls.declaredMethods) {
                    if (method.isSynthetic) continue
                    val fallback: Any? = defaultFallbackValue(method.returnType)
                    HookRuntime.hook(method).intercept { chain ->
                        try {
                            chain.proceed()
                        } catch (_: Throwable) {
                            fallback
                        }
                    }
                }
            }
        }

        // Guard 17: Direct Sem* calls that lack Throwable/Error handling on AOSP.
        safely("wearable guard direct sem fallbacks") {
            for ((clsName, methodNames) in listOf(
                "com.samsung.android.companionapps.cameracontroller.connections.ProviderServiceImpl" to
                    listOf("isFoldableTypeFlipDevice", "isFoldableTypeFoldDevice"),
                "com.samsung.android.companionapps.cameracontroller.datalayer.ServiceConnection" to
                    listOf("isFoldableTypeFlipDevice"),
            )) {
                val cls = Reflect.loadClassOrNull(clsName, cl) ?: continue
                for (name in methodNames) {
                    val method = Reflect.findMatchingMethod(cls) {
                        it.name == name && Reflect.isBooleanType(it.returnType)
                    } ?: continue
                    HookRuntime.hook(method).intercept { false }
                }
            }
            Reflect.loadClassOrNull(
                "com.samsung.android.companionservice.backuprestore.ssbackup.ssutils.SmartSwitchBNRInfo",
                cl,
            )?.let { cls ->
                for (method in Reflect.findMethods(cls, "isSmartSwitchInDeepSleepMode")) {
                    HookRuntime.hook(method).intercept { chain ->
                        try {
                            chain.proceed()
                        } catch (_: Throwable) {
                            false
                        }
                    }
                }
            }
            Reflect.loadClassOrNull(
                "com.samsung.android.companionapps.runestone.receiver.dynamic.PackageUpdateReceiver",
                cl,
            )?.let { cls ->
                for (name in listOf("registerReceiver", "unregisterReceiver")) {
                    for (method in Reflect.findMethods(cls, name)) {
                        HookRuntime.hook(method).intercept { chain ->
                            try {
                                chain.proceed()
                            } catch (_: Throwable) {
                                null
                            }
                        }
                    }
                }
            }
        }

        // Guard 18: WatchPayUtil.getPDAVersion() crashes with StringIndexOutOfBoundsException on non-Samsung INCREMENTAL.
        safely("wearable guard watchpay pda") {
            val cls = Reflect.loadClassOrNull(
                "com.samsung.android.companionservice.service.pay.WatchPayUtil",
                cl,
            ) ?: return@safely
            val method = runOrNull { Reflect.findMethodExact(cls, "getPDAVersion") } ?: return@safely
            HookRuntime.hook(method).intercept { chain ->
                try {
                    chain.proceed()
                } catch (_: Throwable) {
                    ""
                }
            }
            HookLog.i("wearable guard: WatchPayUtil.getPDAVersion protected")
        }
    }
}
