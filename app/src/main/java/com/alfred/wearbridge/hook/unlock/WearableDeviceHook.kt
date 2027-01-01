package com.alfred.wearbridge.hook.unlock

import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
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
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Galaxy Wearable (`watchuniteplugin` / `watch7plugin`) device unlock + AOSP compatibility guards.
 *
 * Spoofing `SharedCommonUtils.isSamsungDevice()` unlocks Samsung-only branches in the plugin,
 * so the caller-aware passthroughs and guards below keep call sites that touch missing OneUI/SEM
 * APIs or Samsung-only system apps safely on working AOSP-compatible paths, while unlocking
 * additional watch features that bypass `SharedCommonUtils.isSamsungDevice()`.
 */
internal object WearableDeviceHook {
    private const val SHARED_UTILS = "com.samsung.android.plugin.sharedlib.utils.SharedCommonUtils"
    private const val DEVICE_BAR_UTIL = "com.samsung.android.waterplugin.dashboard.devicebar.Util"
    private val CALL_SERVICE_UTILS_CLASSES = setOf(
        "com.samsung.android.companionapps.callservice.util.CallServiceUtils",
        "com.samsung.android.companionapps.callservice.utils.CallServiceUtils",
    )
    private const val CALL_SERVICE_PHONE_ACCOUNT_MANAGER =
        "com.samsung.android.companionapps.callservice.phoneaccount.CallServicePhoneAccountManager"
    private const val NOTI_BRIDGE_COMMON_UTIL =
        "com.samsung.android.companionservice.notificationbridge.utils.CommonUtil"
    private const val WATCH_APPS_UTILS =
        "com.samsung.android.companionservice.watchapps.utils.WatchAppsUtils"
    private const val SPOOFED_ONE_UI_VERSION_STR = "7.0"
    private const val SPOOFED_ONE_UI_SERVER_STR = "70000"
    private const val SPOOFED_SEM_PLATFORM_INT = 160000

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
        "com.samsung.android.companionservice.oobe.setupwizardrestore.OOBESetupWizardRestoreFragment",
        "com.samsung.android.companionservice.oobe.verifyage.SelfVerifyWebViewActivity",
        "com.samsung.android.companionservice.service.AliasNameCompanion",
        "com.samsung.android.companionservice.service.SACompanion",
        "com.samsung.android.waterplugin.activity.inlinecue.ui.SamsungAccountInlineCue",
        "com.samsung.android.waterplugin.backuprestore.bnrhandler.WatchSASyncHandler",
        "com.samsung.android.waterplugin.backuprestore.smartswitchbnr.ssmanualbnr.delete.adapter.a",
        "com.samsung.android.waterplugin.backuprestore.viewmodel.BackupRestoreMainViewModel",
        "com.samsung.android.waterplugin.pm.webstore.MobileWebStoreConfig",
        "com.samsung.android.waterplugin.pm.webstore.b",
        "com.samsung.android.waterplugin.searchable.domain.actioncontroller.accountsandbackup.AutoBackUpController",
        "com.samsung.android.waterplugin.watchface.common.util.SamsungAccountUtil",
        "com.samsung.android.waterplugin.watchface.compose.customization.ui.screens.DetailViewScreenKt",
        "com.samsung.android.waterplugin.watchface.compose.mywatchface.MyWatchFaceActivityKt",
    )

    /**
     * Non-Samsung AOSP compatibility passthroughs where `SharedCommonUtils.isSamsungDevice() == true`
     * either crashes on missing SEM/OneUI classes or disables a working non-Samsung fallback
     * (calendar sync, music transfer, work-profile/dual-apps notifications, Mobile Web Store,
     * BT/Wi-Fi prompts, local Smart Switch backup, standard APK installer, etc.).
     */
    private val aospCompatPassthroughClasses = setOf(
        // Android 16+ SemBlurInfo.Builder crashes & broken watch rename button.
        "com.samsung.android.waterplugin.quickpanel.util.QuickPanelUIUtils",
        "com.samsung.android.waterplugin.commonui.i",
        "com.samsung.android.waterplugin.commonui.c",
        "com.samsung.android.waterplugin.watchstatus.fragments.AboutWatchMainFragment",
        // WalkieTalkie unguarded SemSystemProperties / SemImsManager crashes.
        "com.samsung.android.companionapps.walkietalkie.controller.WalkieTalkieController",
        "com.samsung.android.companionapps.walkietalkie.receiver.WKTKSimStateChangeReceiver",
        // DiagnosisFragment BluetoothAdapter.shutdown() reflection NPE.
        "com.samsung.android.waterplugin.activity.connectivity.DiagnosisFragment",
        // Calendar sync: non-Samsung branch reports installed=true for AOSP CalendarProvider.
        "com.samsung.android.companionapps.calendar.common.CalendarPackageInfo",
        // Music transfer: Samsung branch requires ungrantable WIFI_FACTORY_TEST permission.
        "com.samsung.android.companionapps.musictransfer.basics.permission.PermissionUtils",
        // Work profile / Dual Apps notifications & LauncherApps icon loading + AOSP defaults.
        "com.samsung.android.companionservice.notifications.NotificationManager",
        "com.samsung.android.companionservice.notifications.NotificationReceivers",
        "com.samsung.android.companionservice.notifications.model.apps.utils.UtilsKt",
        "com.samsung.android.companionservice.notifications.model.apps.NotificationAppsModel",
        "com.samsung.android.companionservice.notifications.utils.PackageUtilsKt",
        "com.samsung.android.waterplugin.notifications.utils.BindingUtilsKt",
        "com.samsung.android.companionservice.notifications.configurations.DefaultOnConfiguration",
        "com.samsung.android.companionservice.notifications.define.PredefinedPackage",
        "com.samsung.android.plugin.sharedlib.consant.notifications.FeatureExchange",
        "com.samsung.android.companionservice.notifications.model.settings.NotificationSettingsModel",
        // Watch store deep links -> built-in Mobile Web Store instead of missing Galaxy Store.
        "com.samsung.android.waterplugin.activity.GalaxyAppsLaunchHelper",
        "com.samsung.android.waterplugin.searchable.utils.SearchInAppStoreUtil",
        "com.samsung.android.waterplugin.watchface.home.categorylist.presentation.uihelper.WatchFaceCategoryHelper",
        "com.samsung.android.companionservice.service.PackageManageCompanion",
        // Connectivity prompts & ACL disconnect recovery.
        "com.samsung.android.waterplugin.utils.BluetoothEnabler",
        "com.samsung.android.companionservice.connection.wifip2p.WiFiDirectManager",
        "com.samsung.android.companionservice.connection.bluetooth.work.ConnectionWork",
        // Runtime phone permissions (not pre-granted on non-Samsung ROMs).
        "com.samsung.android.waterplugin.permission.PermissionCheckerMain",
        "com.samsung.android.companionservice.permission.PermissionCheckerOOBE",
        // Smart Switch local phone backup instead of missing com.samsung.android.scloud.
        "com.samsung.android.companionservice.backuprestore.ssbackup.ssutils.SmartSwitchBackupInfoReceiver",
        "com.samsung.android.companionservice.backuprestore.ssbackup.ssutils.SCloudBNRInfo",
        "com.samsung.android.companionservice.backuprestore.ssbackup.ssutils.SmartSwitchBNRInfo",
        "com.samsung.android.waterplugin.backuprestore.fragment.bnrmainview.SSBNRView",
        "com.samsung.android.waterplugin.backuprestore.fragment.bnrmainview.SSManualBnRView",
        "com.samsung.android.waterplugin.backuprestore.smartswitchbnr.ssmanualbnr.backup.view.SSBackupFragment",
        "com.samsung.android.waterplugin.backuprestore.smartswitchbnr.tipcard.GeneralWatchTipsTypeHandler",
        "com.samsung.android.companionservice.backuprestore.ssbackup.workmanager.SSBNRWorkController",
        "com.samsung.android.companionservice.backuprestore.ssbackup.workmanager.validator.SCloudBackupFailedValidator",
        "com.samsung.android.waterplugin.backuprestore.smartswitchbnr.ssutils.SSBNRUtils",
        "com.samsung.android.companionservice.backuprestore.ssbackup.AppUpdateInstallationProcess",
        "com.samsung.android.waterplugin.activity.inlinecue.ui.BNRInlineCue",
        // Watch Pay APK installer -> standard ACTION_VIEW FileProvider installer.
        "com.samsung.android.companionservice.service.pay.ApkUtils",
        // BatteryProviderFactory -> keep AOSP BatteryProvider instead of BatteryProviderOneUi5
        // (which calls missing com.samsung.android.os.SemCompanionDeviceBatteryInfo when OneUI >= 5.1.1).
        "com.samsung.android.companionservice.batteryprovider.providers.BatteryProviderFactory",
        // Dashboard devicebar.Util OneUI/SEM checks (SEM_PLATFORM_INT / SemFloatingFeature).
        DEVICE_BAR_UTIL,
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
     * Returns `true` when the immediate `com.samsung.*` caller of `SharedCommonUtils.isSamsungDevice()`
     * should receive the real (non-Samsung) device result instead of the spoofed `true`, either
     * because it belongs to Samsung Account OAuth/profile logic or because its Samsung branch
     * crashes / breaks working AOSP functionality on non-Samsung ROMs.
     *
     * Only the first `com.samsung.*` caller frame is checked so deeper callers (such as
     * `GoogleRequirementUtils.isChinaPhoneByGoogleLogic`) keep the spoofed `true` path.
     */
    internal fun shouldUseRealDevice(stackTrace: Array<StackTraceElement>): Boolean {
        val caller = findImmediateSamsungCaller(stackTrace, SHARED_UTILS, "isSamsungDevice")
            ?: return false
        return isSamsungAccountCaller(caller.className, caller.methodName) ||
            isAospCompatPassthroughCaller(caller.className, caller.methodName)
    }

    /** Backwards-compatible alias kept for tests and callers expecting the original name. */
    internal fun shouldUseRealDeviceForSamsungAccount(stackTrace: Array<StackTraceElement>): Boolean =
        shouldUseRealDevice(stackTrace)

    internal fun findImmediateSamsungCaller(
        stackTrace: Array<StackTraceElement>,
        hookedClass: String,
        hookedMethod: String,
    ): StackTraceElement? = stackTrace.firstOrNull { frame ->
        frame.className.startsWith("com.samsung.") &&
            !(frame.className == hookedClass && frame.methodName == hookedMethod)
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

    internal fun isAospCompatPassthroughCaller(className: String, methodName: String): Boolean {
        val outerClass = className.substringBefore('$')
        if (outerClass in aospCompatPassthroughClasses) return true
        if (outerClass == SHARED_UTILS && methodName == "getPrimaryIMEI") return true
        if (outerClass == "com.samsung.android.companionservice.aidl.notifications.NotificationSettings" &&
            methodName == "isSmartDeviceSelectionAvailable"
        ) {
            return true
        }
        // Watch7/WatchUnite R8-obfuscated RenameDialogFragment subclasses in waterplugin.commonui
        // invoke SemBlurInfo.Builder directly inside onResume() on API > 35.
        if (outerClass.startsWith("com.samsung.android.waterplugin.commonui.") &&
            methodName == "onResume"
        ) {
            return true
        }
        return false
    }

    internal fun shouldSpoofCallServiceDevice(stackTrace: Array<StackTraceElement>): Boolean {
        val caller = stackTrace.firstOrNull { frame ->
            frame.className.startsWith("com.samsung.") &&
                !(frame.className in CALL_SERVICE_UTILS_CLASSES && frame.methodName == "isSamsungDevice")
        } ?: return false
        return caller.className.substringBefore('$') == CALL_SERVICE_PHONE_ACCOUNT_MANAGER
    }

    /**
     * Resolves stubbable methods on an SDL adapter class. Falls back to resolving declared
     * interface methods individually when `cls.declaredMethods` throws `NoClassDefFoundError`
     * (e.g., Watch6/Watch7 `sdllibrary.floatingfeature.a` exposes `d(): CscFeature` referencing
     * the Samsung-framework-only `com.sec.android.app.CscFeature`).
     */
    internal fun resolveStubbableMethods(cls: Class<*>): List<Method> {
        val direct = try {
            cls.declaredMethods.filter { !it.isSynthetic }
        } catch (_: Throwable) {
            null
        }
        if (direct != null) return direct

        val resolved = LinkedHashMap<String, Method>()
        for (iface in cls.interfaces) {
            val ifaceMethods = try {
                iface.declaredMethods
            } catch (_: Throwable) {
                continue
            }
            for (ifaceMethod in ifaceMethods) {
                if (ifaceMethod.isSynthetic) continue
                val concrete = runOrNull {
                    cls.getDeclaredMethod(ifaceMethod.name, *ifaceMethod.parameterTypes)
                } ?: continue
                if (concrete.isSynthetic) continue
                val key = "${concrete.name}(${concrete.parameterTypes.joinToString(",") { it.name }})"
                resolved.putIfAbsent(key, concrete)
            }
        }
        return resolved.values.toList()
    }

    internal fun shouldSpoofNotiBridgeDevice(stackTrace: Array<StackTraceElement>): Boolean {
        val caller = findImmediateSamsungCaller(stackTrace, NOTI_BRIDGE_COMMON_UTIL, "isSamsungDevice")
            ?: return false
        return caller.className.substringBefore('$') == WATCH_APPS_UTILS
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

        // Main spoof: report the host phone as a Samsung device, except for Samsung Account and
        // AOSP-compatibility passthrough call sites.
        val sharedUtilsCls = Reflect.loadClass(SHARED_UTILS, cl)
        val isSamsungMethod = Reflect.findMatchingMethod(sharedUtilsCls) {
            it.name == "isSamsungDevice" &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                Reflect.isBooleanType(it.returnType)
        } ?: error("isSamsungDevice not found")
        val walker = StackWalker.getInstance()
        HookRuntime.hook(isSamsungMethod).intercept { chain ->
            val useReal = walker.walk { frames ->
                var passthrough = false
                val iter = frames.iterator()
                while (iter.hasNext()) {
                    val frame = iter.next()
                    val cls = frame.className
                    if (cls.startsWith("com.samsung.") &&
                        !(cls == SHARED_UTILS && frame.methodName == "isSamsungDevice")
                    ) {
                        passthrough = isSamsungAccountCaller(cls, frame.methodName) ||
                            isAospCompatPassthroughCaller(cls, frame.methodName)
                        break
                    }
                }
                passthrough
            }
            if (useReal) {
                chain.proceed()
            } else {
                true
            }
        }
        HookLog.i("wearable device spoof installed (with SA & AOSP compat passthrough)")

        // Guard 1: Dashboard device-bar OneUI / SEM checks (Kotlin `object Util` instance methods).
        var deviceBarHooked = 0
        for (methodName in deviceBarFalseFlags) {
            safely("wearable guard $methodName") {
                if (HookDsl.hookNoArgBool(cl, DEVICE_BAR_UTIL, methodName, false) != null) {
                    deviceBarHooked++
                }
            }
        }
        HookLog.i("wearable guard: devicebar.Util flags pinned ($deviceBarHooked/${deviceBarFalseFlags.size})")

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

        // Guard 7: Camera controller SupportApi.initialize() (Samsung SemFloatingFeature/SemSystemProperties).
        // Already hoisted into SupportApiGuardHook (EARLY_PACKAGE_READY); skip here to avoid double-hooking.
        if (!SupportApiGuardHook.isSupportApiGuarded) {
            safely("wearable guard camera controller") {
                val supportApi = Reflect.loadClass(
                    "com.samsung.android.companionapps.cameracontroller.event.SupportApi",
                    cl,
                )
                HookRuntime.hook(Reflect.findMethodExact(supportApi, "initialize")).intercept { null }
                HookLog.i("wearable guard: camera controller init skipped")
            }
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
            val reg = runOrNull { Reflect.findMethodExact(cls, "registerSaProfileReceiver") } ?: return@safely
            HookRuntime.hook(reg).intercept { chain ->
                try {
                    chain.proceed()
                } catch (_: SecurityException) {
                    HookLog.i("wearable guard: skipped missing profileProvider in MainInfoRepository")
                    null
                }
            }
            val unreg = runOrNull { Reflect.findMethodExact(cls, "unregisterSaProfileReceiver") }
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
        // Covers a/b/c across watch7plugin and watchuniteplugin obfuscated mappings (CscFeature & FloatingFeature).
        safely("wearable guard sdl floatingfeature/csc") {
            var stubbed = 0
            for (suffix in listOf("a", "b", "c")) {
                // Isolate per class: on some plugin flavors (watch6plugin 2.2.13) one of the
                // sibling classes declares a member whose signature references the framework-
                // only CscFeature, so enumerating its declaredMethods throws
                // NoClassDefFoundError. One bad class must not leave the other wrappers
                // (notably "b", which the FMP fold-state chain dereferences unguarded)
                // unstubbed - that kills the plugin's main process in a crash loop.
                runOrNull {
                    val cls = Reflect.loadClassOrNull(
                        "com.samsung.android.app.watchmanager.plugin.sdllibrary.floatingfeature.$suffix",
                        cl,
                    ) ?: return@runOrNull
                    var classStubbed = 0
                    for (method in resolveStubbableMethods(cls)) {
                        val params = method.parameterTypes
                        when {
                            Reflect.isBooleanType(method.returnType) &&
                                params.size == 2 &&
                                params[0] == String::class.java &&
                                Reflect.isBooleanType(params[1]) -> {
                                HookRuntime.hook(method).intercept { chain ->
                                    (chain.args.getOrNull(1) as? Boolean) ?: false
                                }
                                classStubbed++
                            }
                            Reflect.isBooleanType(method.returnType) -> {
                                HookRuntime.hook(method).intercept { false }
                                classStubbed++
                            }
                            method.returnType == String::class.java -> {
                                HookRuntime.hook(method).intercept { "" }
                                classStubbed++
                            }
                        }
                    }
                    if (classStubbed > 0) {
                        stubbed++
                    }
                }
            }
            if (stubbed > 0) {
                HookLog.i("wearable guard: sdllibrary.floatingfeature stubbed ($stubbed classes)")
            }
        }

        // FMP keeps the watch in sync with a Samsung flip-foldable's hinge state. Once the
        // spoof is on, isFoldableTypeFlipDevice() dereferences the framework-only
        // FloatingFeature inside FMPCompanion.setContext during Application.onCreate and the
        // main plugin process dies with NoClassDefFoundError in a crash loop. A non-Samsung
        // phone is never a Samsung flip device, so pin the gate. Name-only lookup: enumerating
        // declaredMethods on this class also throws NoClassDefFoundError (another method's
        // return type extends the Samsung-framework-only SemWindowManager.FoldStateListener).
        safely("wearable guard fold state manager") {
            FoldStateGate.install(cl)
        }
        safely("wearable guard sdl sim/audio/context/bluetooth") {
            runOrNull {
                val simCls = Reflect.loadClassOrNull(
                    "com.samsung.android.app.watchmanager.plugin.sdllibrary.sim.a",
                    cl,
                ) ?: return@runOrNull
                for (method in simCls.declaredMethods) {
                    if (method.isSynthetic) continue
                    val params = method.parameterTypes
                    val isSimCountMethod = method.returnType == Int::class.javaPrimitiveType &&
                        params.size == 1 &&
                        (params[0] == TelephonyManager::class.java || params[0] == SubscriptionManager::class.java)
                    val fallback: Any? = when {
                        isSimCountMethod -> 1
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
                "com.samsung.android.app.watchmanager.plugin.sdllibrary.bluetooth.a",
                "com.samsung.android.app.watchmanager.plugin.sdllibrary.bluetooth.b",
                "com.samsung.android.app.watchmanager.plugin.sdllibrary.bluetooth.c",
            )) {
                runOrNull {
                    val cls = Reflect.loadClassOrNull(clsName, cl) ?: return@runOrNull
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
        }

        // Guard 17: Direct Sem* calls that lack Throwable/Error handling on AOSP.
        safely("wearable guard direct sem fallbacks") {
            if (!SupportApiGuardHook.isCameraFoldableGuarded) {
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

        // Guard 19: Android 16+ EnableSystemDndKt.enableSystemDnd uses missing NotificationManager.semSetZenMode.
        safely("wearable guard enableSystemDnd sdk36") {
            if (Build.VERSION.SDK_INT < 36) return@safely
            val cls = Reflect.loadClassOrNull(
                "com.samsung.android.companionservice.service.settings.util.EnableSystemDndKt",
                cl,
            ) ?: return@safely
            val method = Reflect.findMatchingMethod(cls) {
                it.name == "enableSystemDnd" &&
                    Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 3 &&
                    it.parameterTypes[0] == NotificationManager::class.java &&
                    Reflect.isBooleanType(it.parameterTypes[1])
            } ?: return@safely
            HookRuntime.hook(method).intercept { chain ->
                val nm = chain.args.getOrNull(0) as? NotificationManager ?: return@intercept null
                val enable = chain.args.getOrNull(1) as? Boolean ?: return@intercept null
                val filter = if (enable) {
                    NotificationManager.INTERRUPTION_FILTER_PRIORITY
                } else {
                    NotificationManager.INTERRUPTION_FILTER_ALL
                }
                safely("enableSystemDnd AOSP fallback") { nm.setInterruptionFilter(filter) }
                null
            }
            HookLog.i("wearable guard: EnableSystemDndKt redirected to AOSP setInterruptionFilter on SDK >= 36")
        }

        // Guard 20: SemImsManagerHelper.connectService() catches Exception|NoSuchMethodError, missing NoClassDefFoundError.
        // Name-only lookup: enumerating declaredMethods throws NoClassDefFoundError on sibling synthetic
        // lambda$disconnectService$0(Integer, SemImsManager) referencing Samsung-framework-only SemImsManager.
        safely("wearable guard semImsManager") {
            val cls = Reflect.loadClassOrNull(
                "com.samsung.android.companionapps.walkietalkie.util.ims.SemImsManagerHelper",
                cl,
            ) ?: return@safely
            val method = runOrNull { Reflect.findMethodExact(cls, "connectService") } ?: return@safely
            HookRuntime.hook(method).intercept { chain ->
                try {
                    chain.proceed()
                } catch (_: Throwable) {
                    null
                }
            }
        }

        // Guard 21: MessageCompanionInitReceiver's background thread can call
        // WearClientManager.initWearConnection() before MessageCompanion's Context is initialized
        // (e.g. cold restart on connection state broadcast), throwing an uncaught NPE in
        // PreferenceProxy.<init> -> Context.getSharedPreferences() and killing the plugin process.
        safely("wearable guard message wear client init") {
            val cls = Reflect.loadClassOrNull(
                "com.samsung.android.companionapps.message.communication.WearClientManager",
                cl,
            ) ?: return@safely
            val methods = findMethodsByNameSafely(cls, "initWearConnection")
            if (methods.isEmpty()) {
                return@safely
            }
            for (method in methods) {
                val fallback = defaultFallbackValue(method.returnType)
                HookRuntime.hook(method).intercept { chain ->
                    try {
                        chain.proceed()
                    } catch (_: NullPointerException) {
                        HookLog.i(
                            "wearable guard: skipped WearClientManager.initWearConnection NPE (null context)",
                        )
                        fallback
                    }
                }
            }
            HookLog.i("wearable guard: WearClientManager.initWearConnection protected (${methods.size})")
        }

        installAdditionalSamsungUnlocks(cl)
    }

    /**
     * Unlocks additional watch-side and pure-AOSP features in the plugin that bypass
     * `SharedCommonUtils.isSamsungDevice()` by checking `Build.MANUFACTURER` / `SEM_PLATFORM_INT`
     * directly.
     */
    private fun installAdditionalSamsungUnlocks(cl: ClassLoader) {
        // Unlock 1: WatchFace phone status feature flag (0 = Samsung, -1 = non-Samsung).
        safely("wearable unlock watchface feature") {
            val cls = Reflect.loadClassOrNull(
                "com.samsung.android.companionservice.watchface.util.WatchFaceFunctionUtil",
                cl,
            ) ?: return@safely
            val method = Reflect.findMatchingMethod(cls) {
                it.name == "getFeature" &&
                    it.parameterCount == 0 &&
                    it.returnType == Int::class.javaPrimitiveType
            } ?: return@safely
            HookRuntime.hook(method).intercept { 0 }
            HookLog.i("wearable unlock: WatchFaceFunctionUtil.getFeature -> 0")
        }

        // Unlock 2: Media Controller phone DND sync (pure AOSP NotificationManager + zen_mode) & OneUI string.
        safely("wearable unlock media controller dnd") {
            val helperCls = Reflect.loadClassOrNull(
                "com.samsung.android.companionapps.mediacontrol.util.SMediaAudioHelper",
                cl,
            )
            if (helperCls != null) {
                for (ctor in helperCls.declaredConstructors) {
                    HookRuntime.hook(ctor).intercept { chain ->
                        val result = chain.proceed()
                        chain.thisObject?.let { self ->
                            runOrNull { Reflect.setObjectField(self, "workingCondition", true) }
                        }
                        result
                    }
                }
                HookLog.i("wearable unlock: SMediaAudioHelper.workingCondition -> true")
            }
            val deviceHelperCls = Reflect.loadClassOrNull(
                "com.samsung.android.companionapps.mediacontrol.util.SMediaDeviceHelper",
                cl,
            )
            if (deviceHelperCls != null) {
                val method = Reflect.findMatchingMethod(deviceHelperCls) {
                    it.name == "oneUIVersion" &&
                        it.parameterCount == 1 &&
                        it.returnType == String::class.java
                }
                if (method != null) {
                    HookRuntime.hook(method).intercept { SPOOFED_ONE_UI_VERSION_STR }
                    HookLog.i("wearable unlock: SMediaDeviceHelper.oneUIVersion -> $SPOOFED_ONE_UI_VERSION_STR")
                }
            }
        }

        // Unlock 3: Call Service multi-SIM / PhoneAccount info sync to watch.
        // Scoped to CallServicePhoneAccountManager so CallServiceCommandManager/AudioManager stay on AOSP paths.
        // CallServicePhoneAccountManager.updateDefaultPhoneId() calls TelecomManager.getUserSelectedOutgoingPhoneAccount(),
        // which requires READ_PRIVILEGED_PHONE_STATE (or default dialer) on AOSP and otherwise kills the plugin process
        // with an uncaught SecurityException on Dispatchers.IO. Guard both TelecomManager and updateDefaultPhoneId()
        // before enabling the spoof.
        safely("wearable unlock callservice phoneaccount") {
            val telecomGuarded = runOrNull { installTelecomUserSelectedAccountGuard() } == true
            val updateDefaultGuarded = runOrNull { installCallServiceUpdateDefaultPhoneIdGuard(cl) } == true
            if (!telecomGuarded && !updateDefaultGuarded) {
                HookLog.i(
                    "wearable unlock: skipped CallServicePhoneAccountManager spoof (no READ_PRIVILEGED_PHONE_STATE guard)",
                )
                return@safely
            }
            var hooked = false
            for (clsName in CALL_SERVICE_UTILS_CLASSES) {
                val cls = Reflect.loadClassOrNull(clsName, cl) ?: continue
                val method = Reflect.findMatchingMethod(cls) {
                    it.name == "isSamsungDevice" &&
                        it.parameterCount == 0 &&
                        Reflect.isBooleanType(it.returnType)
                } ?: continue
                HookRuntime.hook(method).intercept { chain ->
                    if (shouldSpoofCallServiceDevice(Throwable().stackTrace)) {
                        true
                    } else {
                        chain.proceed()
                    }
                }
                hooked = true
            }
            if (hooked) {
                HookLog.i("wearable unlock: CallServicePhoneAccountManager multi-SIM sync enabled")
            }
        }

        // Unlock 4: Watch Apps list filter (scoped to WatchAppsUtils so PhoneStatus skips SemDesktopModeManager).
        safely("wearable unlock watchapps filter") {
            val cls = Reflect.loadClassOrNull(NOTI_BRIDGE_COMMON_UTIL, cl) ?: return@safely
            val method = Reflect.findMatchingMethod(cls) {
                it.name == "isSamsungDevice" &&
                    it.parameterCount == 0 &&
                    Reflect.isBooleanType(it.returnType)
            } ?: return@safely
            HookRuntime.hook(method).intercept { chain ->
                if (shouldSpoofNotiBridgeDevice(Throwable().stackTrace)) {
                    true
                } else {
                    chain.proceed()
                }
            }
            HookLog.i("wearable unlock: WatchAppsUtils non-Samsung app filter lifted")
        }

        // Unlock 5: Watch-bound metadata strings (Bixby, WorldClock, Keyboard RichContent, WatchPay server).
        safely("wearable unlock watch metadata") {
            Reflect.loadClassOrNull(
                "com.samsung.android.companionapps.bixby.util.BixbyDeviceInfoUtils",
                cl,
            )?.let { cls ->
                Reflect.findMatchingMethod(cls) {
                    it.name == "getDeviceManufacturer" &&
                        it.parameterCount == 0 &&
                        it.returnType == String::class.java
                }?.let { HookRuntime.hook(it).intercept { "samsung" } }
            }
            Reflect.loadClassOrNull(
                "com.samsung.android.companionapps.worldclock.Util.WCUtil\$Companion",
                cl,
            )?.let { cls ->
                Reflect.findMatchingMethod(cls) {
                    it.name == "getDeviceManufacturer" &&
                        it.parameterCount == 0 &&
                        it.returnType == String::class.java
                }?.let { HookRuntime.hook(it).intercept { "samsung" } }
            }
            Reflect.loadClassOrNull(
                "com.samsung.android.companionapps.keyboard.richcontent.model.RichContentSynchronizer",
                cl,
            )?.let { cls ->
                Reflect.findMatchingMethod(cls) {
                    it.name == "getOneUIVersion" &&
                        it.parameterCount == 0 &&
                        it.returnType == Int::class.javaPrimitiveType
                }?.let { HookRuntime.hook(it).intercept { SPOOFED_SEM_PLATFORM_INT } }
            }
            Reflect.loadClassOrNull(
                "com.samsung.android.companionservice.service.pay.server.WatchPayServerApiRequester",
                cl,
            )?.let { cls ->
                Reflect.findMatchingMethod(cls) {
                    it.name == "getOneUIVersion" &&
                        it.parameterCount == 0 &&
                        it.returnType == String::class.java
                }?.let { HookRuntime.hook(it).intercept { SPOOFED_ONE_UI_SERVER_STR } }
            }
            HookLog.i("wearable unlock: Bixby/WorldClock/RichContent/WatchPay metadata spoofed")
        }
    }

    /**
     * Guards `TelecomManager.getUserSelectedOutgoingPhoneAccount()` inside watch plugin processes:
     * on non-Samsung ROMs the plugin is neither the default dialer nor privileged, so the system
     * throws `SecurityException` (`READ_PRIVILEGED_PHONE_STATE`). Fall back to the public
     * `getDefaultOutgoingPhoneAccount("tel")` API (which only needs `READ_PHONE_STATE`), or `null`.
     */
    @SuppressLint("MissingPermission")
    private fun installTelecomUserSelectedAccountGuard(): Boolean {
        val method = runOrNull {
            Reflect.findMethodExact(
                TelecomManager::class.java,
                "getUserSelectedOutgoingPhoneAccount",
            )
        } ?: return false
        HookRuntime.hook(method).intercept { chain ->
            resolveUserSelectedOutgoingAccount(
                primary = { chain.proceed() as? PhoneAccountHandle },
                fallback = {
                    val tm = chain.thisObject as? TelecomManager
                    runOrNull { tm?.getDefaultOutgoingPhoneAccount("tel") }
                },
            )
        }
        HookLog.i(
            "wearable guard: TelecomManager.getUserSelectedOutgoingPhoneAccount guarded with AOSP fallback",
        )
        return true
    }

    /**
     * Belt-and-suspenders guard on `CallServicePhoneAccountManager.updateDefaultPhoneId` so any
     * `SecurityException` from privileged Telecom calls can never crash `watch7plugin` on
     * `Dispatchers.IO`.
     */
    private fun installCallServiceUpdateDefaultPhoneIdGuard(cl: ClassLoader): Boolean {
        val cls = Reflect.loadClassOrNull(CALL_SERVICE_PHONE_ACCOUNT_MANAGER, cl) ?: return false
        val methods = findMethodsByNameSafely(cls, "updateDefaultPhoneId")
        if (methods.isEmpty()) {
            return false
        }
        for (method in methods) {
            val fallback = defaultFallbackValue(method.returnType)
            HookRuntime.hook(method).intercept { chain ->
                try {
                    chain.proceed()
                } catch (_: SecurityException) {
                    HookLog.i(
                        "wearable guard: caught SecurityException in CallServicePhoneAccountManager.updateDefaultPhoneId",
                    )
                    fallback
                }
            }
        }
        HookLog.i(
            "wearable guard: CallServicePhoneAccountManager.updateDefaultPhoneId protected (${methods.size})",
        )
        return true
    }

    internal fun findMethodsByNameSafely(cls: Class<*>, name: String): List<Method> {
        val direct = runOrNull { Reflect.findMethods(cls, name) }
        if (direct != null) {
            return direct
        }
        val fallback = mutableListOf<Method>()
        runOrNull { Reflect.findMethodExact(cls, name) }?.let { fallback += it }
        runOrNull { Reflect.findMethodExact(cls, name, Context::class.java) }?.let { fallback += it }
        return fallback
    }

    internal fun <T> resolveUserSelectedOutgoingAccount(
        primary: () -> T?,
        fallback: () -> T?,
    ): T? {
        return try {
            primary()
        } catch (_: SecurityException) {
            try {
                fallback()
            } catch (_: SecurityException) {
                null
            }
        }
    }

    /**
     * Belt-and-suspenders gate for the FMP fold-state crash chain: pins
     * `FoldStateManagerFrom29.isFoldableTypeFlipDevice` to false with an exact-name method
     * lookup, so the stubbed sdllibrary wrappers being (partially) unavailable for a plugin
     * flavor can never bring the WRCompanion service back up as a crash loop.
     */
    private object FoldStateGate {
        fun install(cl: ClassLoader) {
            val cls = Reflect.loadClassOrNull(
                "com.samsung.android.companionservice.fmp.managers.foldstate.FoldStateManagerFrom29",
                cl,
            ) ?: return
            val gate = runOrNull {
                Reflect.findMethodExact(cls, "isFoldableTypeFlipDevice")
            } ?: return
            if (!Reflect.isBooleanType(gate.returnType)) return
            HookRuntime.hook(gate).intercept { false }
            HookLog.i("wearable guard: fold state manager disabled")
        }
    }
}
