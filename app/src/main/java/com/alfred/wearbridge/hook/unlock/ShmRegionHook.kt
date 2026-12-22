package com.alfred.wearbridge.hook.unlock

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.alfred.wearbridge.core.compat.CircuitBreakerEngine
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.compat.ManagedHookModule
import com.alfred.wearbridge.hook.compat.ResolvedHookContext
import com.alfred.wearbridge.hook.runtime.HookConfig
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Samsung Health Monitor (`com.samsung.android.shealthmonitor`) device, root, region, and optional
 * age-gate bypass (verified against SHM 1.5.4.004, 1.5.2.002 & legacy 1.3.x/1.4.x):
 * 1. Launcher redirect on non-Samsung devices so MainActivity doesn't exit immediately, preserving
 *    BP, Sleep Apnea (`uuid` + `action`), and IHRN/ECG `shealthmonitor://` deep links
 *    (`ra.b.h().g(...)` / `qa.b.w0().t0(...)` + `target_tab` extra + notification 1004 cancellation
 *    via `o.n0(this)` / `o.h0(this)`),
 * 2. Root & APK signature check bypass (`ol.a.k()` in 1.5.4 / `ll.a.j()` in 1.5.2 / `eg.a.e()` in
 *    older builds) so rooted non-Samsung devices don't get blocked by `RootingDetectedDialog`,
 * 3. Country check pinned to `SupportedType.ALL_SUPPORT` (resilient across obfuscated renames),
 * 4. Saved SIM/network country (`o.E()` / `o.D()` / `q.h()`), direct SIM/network country
 *    (`o.B(Context)` / `o.A(Context)` / `q.g(Context)`), CSC country (`o.p()` / `o.o()` / `q.d()`),
 *    and Contact Us country map (`io.reactivex.internal.operators.observable.b.k(Context)` /
 *    `s7.e.C(Context)`) spoofed to `"HK"` (in BP, ECG2+IHRN, and Sleep Apnea 2.0 allowlists in
 *    1.5.4+ as well as Sleep Apnea allowlists in 1.4.x/1.5.2, with no country-specific UI
 *    branches),
 * 5. Samsung Accessory SDK vendor check (`SsdkVendorCheck.isSamsungDevice()`) pinned to `true`,
 * 6. Opt-in age-22 / Sleep Apnea age-gate bypass (`o.c0(int)` / `o.X(int)`) gated by
 *    `"unlock_shm_age_gate"`,
 * 7. ECG onboarding flag forced true (`gb.f.e()` / `fb.f.e()` / `v8.d.e()`),
 * 8. Legacy ECG TNC flag forced true when present,
 * 9. Delayed retry of `syncAll()` (`ud.a.c()` / `td.a.c()` / `fb.a.h()`) after the wearable channel
 *    opens.
 */
internal object ShmRegionHook {
    private const val PKG = PackageNames.SHM
    private const val UTIL_PKG = "$PKG.util"
    private const val SUPPORTED_TYPE = "SupportedType"
    private const val ALL_SUPPORT = "ALL_SUPPORT"
    private const val ACTION_TYPE_CLASS = "$UTIL_PKG.CommonConstants\$ACTION_TYPE"
    private const val ACTION_DEEPLINK_LOGGING = "DO_DEEPLINK_LAUNCHER_LOGGING"
    private const val SSDK_VENDOR_CHECK_CLASS = "com.samsung.android.sdk.SsdkVendorCheck"
    private const val CONTACT_US_UTIL_154_CLASS = "io.reactivex.internal.operators.observable.b"
    private const val CONTACT_US_UTIL_152_CLASS = "s7.e"
    private const val CONTROL_MANAGER_154_CLASS = "ra.b"
    private const val CONTROL_MANAGER_152_CLASS = "qa.b"
    private const val SHM_NOTIFICATION_ID = 1004
    private const val SYNC_RETRY_DELAY_MS = 1_200L

    internal const val KEY_UNLOCK_SHM_AGE_GATE = "unlock_shm_age_gate"

    /**
     * Country ISO present in Blood Pressure (`o.f8573j` / `o.i` / `q.f7562h`), ECG2 + IHRN
     * (`o.f8576m` / `o.f8590l` / `q.f7565k`), and Sleep Apnea 2.0 (`o.f8577o` in 1.5.4+;
     * Sleep Apnea 1.0 `o.f8591m` / `q.f7566l` in 1.5.2 / 1.4.4), absent from legacy ECG-only
     * lists, and free of country-specific UI branches. Using `"HK"` instead of `"SG"` ensures
     * SHM 1.5.4+ negotiates SA 2.0 (`phone_feature_version = 2.0.2.003`) with capable watches
     * rather than downgrading them to SA 1.0.
     */
    internal const val SPOOFED_SIM_COUNTRY = "HK"

    private val rootCheckCandidates = listOf(
        "ol.a" to "k", // 1.5.4
        "ll.a" to "j", // 1.5.2
        "eg.a" to "e", // 1.3.x / 1.4.x
    )

    private val savedCountryMethodNames = listOf(
        "E", // 1.5.4 (util.o)
        "D", // 1.5.2 (util.o)
        "h", // 1.3.x / 1.4.x (util.q)
        "getSavedSimNetworkCountry",
    )

    private val controlManagerClassCandidates = listOf(
        CONTROL_MANAGER_154_CLASS, // 1.5.4.004
        CONTROL_MANAGER_152_CLASS, // 1.5.2.002
        "$PKG.controller.ControlManager",
    )

    internal data class ControlManagerBinding(
        val singletonMethod: Method,
        val actionMethod: Method,
    )

    internal enum class DeepLinkRoute {
        NONE,
        BP_DETAIL,
        SLEEP_BROADCAST,
        MAIN_TARGET_TAB,
    }

    internal data class DeepLinkPlan(
        val route: DeepLinkRoute,
        val target: String? = null,
        val action: String? = null,
        val uuid: String = "",
    )

    val managedModules: List<ManagedHookModule> = listOf(
        object : ManagedHookModule {
            override val unitId: String = WearBridgeHookCatalog.UNIT_SHM_CORE
            override fun install(context: ResolvedHookContext) = installCoreManaged(context)
        },
        object : ManagedHookModule {
            override val unitId: String = WearBridgeHookCatalog.UNIT_SHM_AGE_GATE
            override fun install(context: ResolvedHookContext) = installAgeGateManaged(context)
        },
        object : ManagedHookModule {
            override val unitId: String = WearBridgeHookCatalog.UNIT_SHM_SYNC_RETRY
            override fun install(context: ResolvedHookContext) = installSyncRetryManaged(context)
        },
    )

    private fun installCoreManaged(context: ResolvedHookContext) {
        val cl = context.target.classLoader

        // 1. Required country check (SupportedType.ALL_SUPPORT) — anchors onboardingClass.
        val supportedTypeMethod = context.optionalMethod("supported_type_method")
            ?: (if (context.usingFallback) findSupportedTypeMethod(cl) else null)
            ?: throw NoSuchMethodException("no SupportedType-returning method in $UTIL_PKG")
        val allSupport = supportedTypeMethod.returnType.enumConstants
            ?.firstOrNull { (it as? Enum<*>)?.name == ALL_SUPPORT }
            ?: throw NoSuchFieldException("no $ALL_SUPPORT constant in ${supportedTypeMethod.returnType.name}")
        val onboardingClass = supportedTypeMethod.declaringClass

        context.hookExecutable(
            pointId = "supported_type_method",
            origin = supportedTypeMethod,
            onAfter = { _, _ -> allSupport },
        )
        HookLog.i("SHM country check ${onboardingClass.name}.${supportedTypeMethod.name} -> $ALL_SUPPORT")

        // 2. Required saved SIM/network country spoof.
        val savedCountryMethod = context.optionalMethod("saved_country")
            ?: (if (context.usingFallback) findSavedCountryMethod(onboardingClass) else null)
            ?: throw NoSuchMethodException("no getSavedSimNetworkCountry method in ${onboardingClass.name}")
        context.hookExecutable(
            pointId = "saved_country",
            origin = savedCountryMethod,
            onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit(SPOOFED_SIM_COUNTRY) },
        )
        HookLog.i(
            "SHM feature country spoofed ${onboardingClass.name}.${savedCountryMethod.name} -> $SPOOFED_SIM_COUNTRY",
        )

        // 3. Optional direct SIM & CSC country spoofs.
        val directSim = context.optionalMethod("direct_sim_country")
            ?: if (context.usingFallback) findDirectSimCountryMethod(onboardingClass, savedCountryMethod.name) else null
        directSim?.let { method ->
            context.hookExecutable(
                pointId = "direct_sim_country",
                origin = method,
                onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit(SPOOFED_SIM_COUNTRY) },
            )
            HookLog.i("SHM direct SIM country spoofed ${onboardingClass.name}.${method.name} -> $SPOOFED_SIM_COUNTRY")
        }

        val directCsc = context.optionalMethod("direct_csc_country")
            ?: if (context.usingFallback) findDirectCscCountryMethod(onboardingClass, savedCountryMethod.name) else null
        directCsc?.let { method ->
            context.hookExecutable(
                pointId = "direct_csc_country",
                origin = method,
                onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit(SPOOFED_SIM_COUNTRY) },
            )
            HookLog.i("SHM direct CSC country spoofed ${onboardingClass.name}.${method.name} -> $SPOOFED_SIM_COUNTRY")
        }

        // 4. Optional Contact Us country map rewrite (runtime-guarded by "countryCd" key).
        context.optionalMethod("contact_us_map")?.let { method ->
            context.hookExecutable(
                pointId = "contact_us_map",
                origin = method,
                onAfter = { _, original -> rewriteCountryCodeMap(original, SPOOFED_SIM_COUNTRY) ?: original },
            )
            HookLog.i("SHM ContactUs country map hook installed (${method.declaringClass.name}.${method.name})")
        }

        // 5. Optional SsdkVendorCheck.isSamsungDevice -> true.
        val vendorMethod = context.optionalMethod("vendor_check")
            ?: if (context.usingFallback) {
                Reflect.loadClassOrNull(SSDK_VENDOR_CHECK_CLASS, cl)?.let { cls ->
                    Reflect.findMatchingMethod(cls) {
                        it.name == "isSamsungDevice" &&
                            Modifier.isStatic(it.modifiers) &&
                            it.parameterCount == 0 &&
                            Reflect.isBooleanType(it.returnType)
                    }
                }
            } else {
                null
            }
        vendorMethod?.let { method ->
            context.hookExecutable(
                pointId = "vendor_check",
                origin = method,
                onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit(true) },
            )
            HookLog.i("SHM SsdkVendorCheck.isSamsungDevice -> true")
        }

        // 6. Required launcher redirect & deep-link dispatch.
        val launcherOnCreate = context.optionalMethod("launcher_on_create")
            ?: (if (context.usingFallback) {
                Reflect.findMethodExact(
                    Reflect.loadClass("$PKG.ui.activity.MainActivity", cl),
                    "onCreate",
                    Bundle::class.java,
                )
            } else {
                null
            })
            ?: throw NoSuchMethodException("SHM MainActivity.onCreate(Bundle) not resolved")
        val homeCls = context.optionalClass("home_activity")
            ?: (if (context.usingFallback) {
                Reflect.loadClass("$PKG.home.ui.activity.SHealthMonitorMainActivity", cl)
            } else {
                null
            })
            ?: throw ClassNotFoundException("SHealthMonitorMainActivity not resolved")
        val bpDeepLinkCls = context.optionalClass("bp_deeplink_activity")
            ?: if (context.usingFallback) {
                Reflect.loadClassOrNull("$PKG.bp.ui.activity.SHealthMonitorDeepLinkActivity", cl)
            } else {
                null
            }
        val resolvedCancelMethod = context.optionalMethod("cancel_notification")
        val resolvedControlActionMethod = context.optionalMethod("control_manager_action")

        context.hookExecutable(
            pointId = "launcher_on_create",
            origin = launcherOnCreate,
            onAfter = { chain, result ->
                val activity = chain.thisObject as? Activity
                if (activity != null && activity.isFinishing) {
                    safely("SHM launcher redirect startActivity") {
                        if (!dispatchDeepLinkIfPresent(
                                activity = activity,
                                cl = cl,
                                homeCls = homeCls,
                                bpDeepLinkCls = bpDeepLinkCls,
                                onboardingClass = onboardingClass,
                                cancelMethodOverride = resolvedCancelMethod,
                                controlActionMethodOverride = resolvedControlActionMethod,
                            )
                        ) {
                            cancelShmNotification(activity, onboardingClass, resolvedCancelMethod)
                            activity.startActivity(
                                Intent(activity, homeCls).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
                            )
                            HookLog.i("launcher redirected to SHM main")
                        }
                    }
                }
                result
            },
        )
        HookLog.i("SHM launcher redirect hook installed")

        // 7. Optional root/signature check bypass.
        context.optionalMethod("root_check")?.let { method ->
            context.hookExecutable(
                pointId = "root_check",
                origin = method,
                onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit(false) },
            )
            HookLog.i("SHM root/signature check bypassed (${method.declaringClass.name}.${method.name} -> false)")
        }

        // 8. Optional ECG onboarding & legacy ECG TNC flags.
        context.optionalMethod("ecg_onboarding")?.let { method ->
            context.hookExecutable(
                pointId = "ecg_onboarding",
                origin = method,
                onAfter = { _, _ -> true },
            )
            HookLog.i("SHM ECG onboarding forced true (${method.declaringClass.name}.${method.name})")
        }
        context.optionalMethod("ecg_tnc")?.let { method ->
            context.hookExecutable(
                pointId = "ecg_tnc",
                origin = method,
                onAfter = { _, _ -> true },
            )
            HookLog.i("SHM ECG TNC flag forced true (${method.declaringClass.name}.${method.name})")
        }
    }

    private fun installAgeGateManaged(context: ResolvedHookContext) {
        val cl = context.target.classLoader
        val method = context.optionalMethod("age_gate_method")
            ?: (if (context.usingFallback) {
                val onboarding = context.optionalMethod("supported_type_anchor")?.declaringClass
                    ?: findSupportedTypeMethod(cl)?.declaringClass
                onboarding?.let { cls ->
                    val savedName = findSavedCountryMethod(cls)?.name
                    findAgeGateMethod(cls, savedName)
                }
            } else {
                null
            })
            ?: throw NoSuchMethodException("SHM age-gate method not resolved")

        context.hookExecutable(
            pointId = "age_gate_method",
            origin = method,
            onBefore = {
                if (isAgeGateBypassEnabled()) {
                    CircuitBreakerEngine.BeforeResult.ShortCircuit(false)
                } else {
                    CircuitBreakerEngine.BeforeResult.Proceed
                }
            },
        )
        HookLog.i(
            "SHM age-gate hook installed (${method.declaringClass.name}.${method.name}, " +
                "enabled=${isAgeGateBypassEnabled()})",
        )
    }

    private fun installSyncRetryManaged(context: ResolvedHookContext) {
        val sync = context.requireMethod("sync_all")
        val mainHandler = Handler(Looper.getMainLooper())
        context.hookExecutable(
            pointId = "sync_all",
            origin = sync,
            onAfter = { _, result ->
                mainHandler.postDelayed(
                    {
                        safely("SHM retry syncAll") {
                            HookRuntime.invokeOriginal(sync, null)
                            HookLog.i("retried syncAll after channel open")
                        }
                    },
                    SYNC_RETRY_DELAY_MS,
                )
                result
            },
        )
        HookLog.i("SHM sync retry hook installed (${sync.declaringClass.name}.${sync.name})")
    }

    fun install(target: HookTarget) {
        if (target.packageName != PKG) return

        var onboardingClass: Class<*>? = null
        var savedCountryMethod: Method? = null
        safely("SHM country check") { onboardingClass = installCountryCheck(target) }
        safely("SHM feature country spoof") {
            savedCountryMethod = installSavedCountrySpoof(target.classLoader, onboardingClass)
        }
        safely("SHM direct country checks") {
            installDirectCountrySpoofs(target.classLoader, onboardingClass, savedCountryMethod)
        }
        safely("SHM vendor check") { installVendorCheckBypass(target.classLoader) }
        safely("SHM age gate bypass") {
            installAgeGateBypass(target.classLoader, onboardingClass, savedCountryMethod)
        }
        safely("SHM launcher redirect") { installLauncherRedirect(target, onboardingClass) }
        safely("SHM root check bypass") { installRootCheckBypass(target) }
        safely("SHM ECG onboarding") { installEcgOnboarding(target) }
        safely("SHM ECG TNC") { installEcgTnc(target) }
        safely("SHM sync retry") { installSyncRetry(target) }
    }

    private fun isAgeGateBypassEnabled(): Boolean = HookConfig.current().let {
        it.shmRegionUnlock && it.unlockShmAgeGate
    }

    private fun installLauncherRedirect(target: HookTarget, onboardingClass: Class<*>?) {
        val cl = target.classLoader
        val launcherCls = Reflect.loadClass("$PKG.ui.activity.MainActivity", cl)
        val homeCls = Reflect.loadClass("$PKG.home.ui.activity.SHealthMonitorMainActivity", cl)
        val bpDeepLinkCls = Reflect.loadClassOrNull(
            "$PKG.bp.ui.activity.SHealthMonitorDeepLinkActivity",
            cl,
        )
        HookRuntime.hook(
            Reflect.findMethodExact(launcherCls, "onCreate", Bundle::class.java),
        ).intercept { chain ->
            val result = chain.proceed()
            val activity = chain.thisObject as? Activity
            if (activity != null && activity.isFinishing) {
                safely("SHM launcher redirect startActivity") {
                    if (!dispatchDeepLinkIfPresent(activity, cl, homeCls, bpDeepLinkCls, onboardingClass)) {
                        cancelShmNotification(activity, onboardingClass)
                        activity.startActivity(
                            Intent(activity, homeCls).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
                        )
                        HookLog.i("launcher redirected to SHM main")
                    }
                }
            }
            result
        }
        HookLog.i("SHM launcher redirect hook installed")
    }

    internal fun planDeepLink(
        type: String?,
        target: String?,
        action: String?,
        uuid: String?,
    ): DeepLinkPlan {
        if ("BP".equals(type, ignoreCase = true)) {
            val isDetailTarget =
                "SHealthMonitorBpHowToUseDetailActivity".equals(target, ignoreCase = true) ||
                    "SHealthMonitorBpCalibrateFirstPrerequisiteActivity".equals(target, ignoreCase = true)
            return if (isDetailTarget) {
                DeepLinkPlan(DeepLinkRoute.BP_DETAIL, target = target)
            } else {
                DeepLinkPlan(DeepLinkRoute.NONE)
            }
        }
        if ("SLEEP".equals(type, ignoreCase = true)) {
            return if (!action.isNullOrEmpty()) {
                val resolvedUuid = if ("RESULT".equals(action, ignoreCase = true)) {
                    uuid.orEmpty()
                } else {
                    ""
                }
                DeepLinkPlan(DeepLinkRoute.SLEEP_BROADCAST, action = action, uuid = resolvedUuid)
            } else {
                DeepLinkPlan(DeepLinkRoute.NONE)
            }
        }
        // MainActivity.java:86-90 handles all other `shealthmonitor://` deep links (IHRN, ECG,
        // tab deep links) by logging via `qa.b.w0().t0(ACTION_TYPE.f8530h, target)`, cancelling
        // notification 1004 via `o.h0(this)`, and launching SHealthMonitorMainActivity with
        // `target_tab`.
        return DeepLinkPlan(DeepLinkRoute.MAIN_TARGET_TAB, target = target)
    }

    private fun dispatchDeepLinkIfPresent(
        activity: Activity,
        cl: ClassLoader,
        homeCls: Class<*>,
        bpDeepLinkCls: Class<*>?,
        onboardingClass: Class<*>?,
        cancelMethodOverride: Method? = null,
        controlActionMethodOverride: Method? = null,
    ): Boolean {
        val dataString = activity.intent?.dataString ?: return false
        val uri = Uri.parse(dataString)
        val plan = planDeepLink(
            type = uri.getQueryParameter("type"),
            target = uri.getQueryParameter("target"),
            action = uri.getQueryParameter("action"),
            uuid = uri.getQueryParameter("uuid"),
        )
        return when (plan.route) {
            DeepLinkRoute.BP_DETAIL -> {
                if (bpDeepLinkCls == null) return false
                activity.startActivity(
                    Intent(activity, bpDeepLinkCls).putExtra("parameter", dataString),
                )
                HookLog.i("launcher redirected BP deeplink (${plan.target})")
                true
            }
            DeepLinkRoute.SLEEP_BROADCAST -> {
                val broadcast = Intent("$PKG.sleep.deeplink").apply {
                    setPackage(activity.packageName)
                    putExtra("uuid", plan.uuid)
                    if (!plan.action.isNullOrEmpty()) {
                        putExtra("action", plan.action)
                    }
                }
                activity.sendBroadcast(broadcast)
                HookLog.i("launcher dispatched SLEEP deeplink broadcast (${plan.action})")
                true
            }
            DeepLinkRoute.MAIN_TARGET_TAB -> {
                notifyDeepLinkLauncherLogging(cl, plan.target, controlActionMethodOverride)
                cancelShmNotification(activity, onboardingClass, cancelMethodOverride)
                val homeIntent = Intent(activity, homeCls).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (!plan.target.isNullOrEmpty()) {
                        putExtra("target_tab", plan.target)
                    }
                }
                activity.startActivity(homeIntent)
                HookLog.i("launcher routed SHM deeplink to main (target_tab=${plan.target})")
                true
            }
            DeepLinkRoute.NONE -> false
        }
    }

    private fun notifyDeepLinkLauncherLogging(
        cl: ClassLoader,
        targetTab: String?,
        controlActionMethodOverride: Method? = null,
    ) {
        safely("SHM deeplink ControlManager logging") {
            val actionTypeCls = Reflect.loadClassOrNull(ACTION_TYPE_CLASS, cl) ?: return@safely
            val loggingAction = actionTypeCls.enumConstants
                ?.firstOrNull { (it as? Enum<*>)?.name == ACTION_DEEPLINK_LOGGING }
                ?: return@safely
            val binding = controlActionMethodOverride?.let { actionMethod ->
                matchControlManagerBinding(actionMethod.declaringClass, actionTypeCls)
                    ?.copy(actionMethod = actionMethod.apply { isAccessible = true })
            } ?: findControlManagerBinding(cl, actionTypeCls) ?: return@safely
            val manager = binding.singletonMethod.invoke(null) ?: return@safely
            binding.actionMethod.invoke(manager, loggingAction, targetTab)
        }
    }

    internal fun findControlManagerBinding(
        cl: ClassLoader,
        actionTypeCls: Class<*>,
    ): ControlManagerBinding? {
        for (className in controlManagerClassCandidates) {
            val cls = Reflect.loadClassOrNull(className, cl) ?: continue
            val binding = matchControlManagerBinding(cls, actionTypeCls)
            if (binding != null) return binding
        }
        return null
    }

    internal fun matchControlManagerBinding(
        cls: Class<*>,
        actionTypeCls: Class<*>,
    ): ControlManagerBinding? {
        val singletonMethod = Reflect.findMatchingMethod(cls) {
            Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                it.returnType == cls
        } ?: return null
        val actionMethod = Reflect.findMatchingMethod(cls) {
            !Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 2 &&
                it.parameterTypes[0] == actionTypeCls &&
                it.parameterTypes[1] == Any::class.java
        } ?: return null
        return ControlManagerBinding(singletonMethod, actionMethod)
    }

    private fun cancelShmNotification(
        activity: Activity,
        onboardingClass: Class<*>?,
        cancelMethodOverride: Method? = null,
    ) {
        safely("SHM cancel notification 1004") {
            val cancelMethod = cancelMethodOverride
                ?: onboardingClass?.let { findCancelNotificationMethod(it) }
            if (cancelMethod != null) {
                cancelMethod.invoke(null, activity)
                return@safely
            }
            val nm = activity.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return@safely
            val hasAlert = runOrNull {
                nm.activeNotifications.any { it.id == SHM_NOTIFICATION_ID }
            } == true
            if (hasAlert) {
                nm.cancel(SHM_NOTIFICATION_ID)
            }
        }
    }

    internal fun findCancelNotificationMethod(onboardingClass: Class<*>): Method? {
        val named = Reflect.findMatchingMethod(onboardingClass) {
            it.name in setOf("n0", "h0", "cancelNotification") &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Context::class.java &&
                it.returnType == Void.TYPE
        }
        if (named != null) return named
        val candidates = onboardingClass.declaredMethods.filter {
            !it.isSynthetic &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Context::class.java &&
                it.returnType == Void.TYPE
        }
        return candidates.singleOrNull()?.apply { isAccessible = true }
    }

    private fun installRootCheckBypass(target: HookTarget) {
        val method = findRootCheckMethod(target.classLoader)
        if (method == null) {
            HookLog.i("SHM root check target not found")
            return
        }
        HookRuntime.hook(method).intercept { false }
        HookLog.i("SHM root/signature check bypassed (${method.declaringClass.name}.${method.name} -> false)")
    }

    internal fun findRootCheckMethod(cl: ClassLoader): Method? {
        for ((className, methodName) in rootCheckCandidates) {
            val cls = Reflect.loadClassOrNull(className, cl) ?: continue
            val method = matchRootCheckMethod(cls, methodName)
            if (method != null) return method
        }
        return null
    }

    /**
     * Verifies the obfuscated `RootingCheckUtil` candidate has the expected non-static no-arg
     * boolean method and crypto/root-table fields so we never hook an unrelated class across builds.
     */
    internal fun matchRootCheckMethod(cls: Class<*>, methodName: String): Method? {
        val method = Reflect.findMatchingMethod(cls) {
            it.name == methodName &&
                !Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                Reflect.isBooleanType(it.returnType)
        } ?: return null
        val fields = cls.declaredFields
        val hasCryptoOrObjectFields = fields.any {
            it.type == Cipher::class.java ||
                it.type == SecretKeySpec::class.java ||
                it.type == Array<ByteArray>::class.java ||
                it.type == Any::class.java
        }
        return if (hasCryptoOrObjectFields && fields.size >= 4) method else null
    }

    private fun installCountryCheck(target: HookTarget): Class<*> {
        val method = findSupportedTypeMethod(target.classLoader)
            ?: error("no SupportedType-returning method in $UTIL_PKG")
        val allSupport = method.returnType.enumConstants
            ?.firstOrNull { (it as? Enum<*>)?.name == ALL_SUPPORT }
            ?: error("no $ALL_SUPPORT constant in ${method.returnType.name}")

        HookDsl.hookProceedThenReturn(method, allSupport)
        HookLog.i("SHM country check ${method.declaringClass.name}.${method.name} -> $ALL_SUPPORT")
        return method.declaringClass
    }

    private fun installSavedCountrySpoof(cl: ClassLoader, onboardingClass: Class<*>?): Method? {
        val targetClass = onboardingClass
            ?: Reflect.loadClassOrNull("$UTIL_PKG.o", cl)
            ?: Reflect.loadClassOrNull("$UTIL_PKG.q", cl)
            ?: return null
        val method = findSavedCountryMethod(targetClass)
            ?: error("no getSavedSimNetworkCountry method in ${targetClass.name}")
        HookRuntime.hook(method).intercept { SPOOFED_SIM_COUNTRY }
        HookLog.i(
            "SHM feature country spoofed ${targetClass.name}.${method.name} -> $SPOOFED_SIM_COUNTRY " +
                "(unlocks BP + ECG2 + IHRN + Sleep Apnea)",
        )
        return method
    }

    /**
     * Patches direct country lookups that bypass `getSavedSimNetworkCountry()` (`o.D()`):
     * - `o.A(Context)` (1.5.2) / `q.g(Context)` (1.3/1.4): SIM/network country read by Contact Us,
     *   ProfileEdit, and `s7.e.C(Context)`,
     * - `o.o()` (1.5.2) / `q.d()` (1.3/1.4): CSC country ISO read by `NoticeJs.java:299`,
     *   `ld/p.java:36`, `ContactUsActivity:344`, and `s7.e.C(Context)`,
     * - `s7.e.C(Context)` (1.5.2 `s7/e.java:58-64`): Contact Us / Muse webview POST map; only
     *   rewrites `"countryCd"` when present so unrelated methods in other builds are untouched.
     */
    private fun installDirectCountrySpoofs(
        cl: ClassLoader,
        onboardingClass: Class<*>?,
        savedCountryMethod: Method?,
    ) {
        val targetClass = onboardingClass
            ?: Reflect.loadClassOrNull("$UTIL_PKG.o", cl)
            ?: Reflect.loadClassOrNull("$UTIL_PKG.q", cl)
        val savedName = savedCountryMethod?.name

        if (targetClass != null) {
            findDirectSimCountryMethod(targetClass, savedName)?.let { method ->
                HookRuntime.hook(method).intercept { SPOOFED_SIM_COUNTRY }
                HookLog.i("SHM direct SIM country spoofed ${targetClass.name}.${method.name} -> $SPOOFED_SIM_COUNTRY")
            } ?: HookLog.i("SHM direct SIM country method not found in ${targetClass.name}")

            findDirectCscCountryMethod(targetClass, savedName)?.let { method ->
                HookRuntime.hook(method).intercept { SPOOFED_SIM_COUNTRY }
                HookLog.i("SHM direct CSC country spoofed ${targetClass.name}.${method.name} -> $SPOOFED_SIM_COUNTRY")
            } ?: HookLog.i("SHM direct CSC country method not found in ${targetClass.name}")
        }

        // 1.5.4 (io.reactivex.internal.operators.observable.b.k) / 1.5.2 (s7.e.C): guard by
        // verifying the returned Map contains "countryCd".
        val contactCandidates = when (savedName) {
            "E" -> listOf(CONTACT_US_UTIL_154_CLASS to "k")
            "D" -> listOf(CONTACT_US_UTIL_152_CLASS to "C")
            null -> listOf(CONTACT_US_UTIL_154_CLASS to "k", CONTACT_US_UTIL_152_CLASS to "C")
            else -> emptyList()
        }
        if (contactCandidates.isNotEmpty()) {
            val contactCountryMethod = contactCandidates.firstNotNullOfOrNull { (clsName, methodName) ->
                Reflect.loadClassOrNull(clsName, cl)?.let { findContactUsCountryMapMethod(it, methodName) }
            }
            if (contactCountryMethod != null) {
                HookRuntime.hook(contactCountryMethod).intercept { chain ->
                    val original = chain.proceed()
                    rewriteCountryCodeMap(original, SPOOFED_SIM_COUNTRY) ?: original
                }
                HookLog.i(
                    "SHM ContactUs country map hook installed " +
                        "(${contactCountryMethod.declaringClass.name}.${contactCountryMethod.name})",
                )
            } else {
                HookLog.i("SHM ContactUs country map target absent (skipping)")
            }
        }
    }

    /**
     * Patches `com.samsung.android.sdk.SsdkVendorCheck.isSamsungDevice()` (called by
     * `SAft.java:87` and `com.samsung.android.sdk.accessory.g:30`) to return `true`.
     */
    private fun installVendorCheckBypass(cl: ClassLoader) {
        val cls = Reflect.loadClassOrNull(SSDK_VENDOR_CHECK_CLASS, cl)
        if (cls == null) {
            HookLog.i("SHM SsdkVendorCheck class absent (skipping)")
            return
        }
        val method = Reflect.findMatchingMethod(cls) {
            it.name == "isSamsungDevice" &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                Reflect.isBooleanType(it.returnType)
        }
        if (method == null) {
            HookLog.i("SHM SsdkVendorCheck.isSamsungDevice method absent (skipping)")
            return
        }
        HookRuntime.hook(method).intercept { true }
        HookLog.i("SHM SsdkVendorCheck.isSamsungDevice -> true")
    }

    /**
     * Opt-in age-gate bypass for `o.X(22)` (BP/ECG/IHRN) and `o.X(vq.c.I())` (Sleep Apnea 18/22).
     * `o.X(int minAge)` returns `true` when the user is restricted (under `minAge`) and `false`
     * when eligible. Checked live against `"unlock_shm_age_gate"` (default `false`).
     */
    private fun installAgeGateBypass(
        cl: ClassLoader,
        onboardingClass: Class<*>?,
        savedCountryMethod: Method?,
    ) {
        val targetClass = onboardingClass
            ?: Reflect.loadClassOrNull("$UTIL_PKG.o", cl)
            ?: return
        val method = findAgeGateMethod(targetClass, savedCountryMethod?.name)
        if (method == null) {
            HookLog.i("SHM age-gate method not found in ${targetClass.name} (skipping)")
            return
        }
        HookRuntime.hook(method).intercept { chain ->
            if (isAgeGateBypassEnabled()) {
                false
            } else {
                chain.proceed()
            }
        }
        HookLog.i(
            "SHM age-gate hook installed (${targetClass.name}.${method.name}, " +
                "enabled=${isAgeGateBypassEnabled()})",
        )
    }

    internal fun findSavedCountryMethod(onboardingClass: Class<*>): Method? {
        for (name in savedCountryMethodNames) {
            val method = Reflect.findMatchingMethod(onboardingClass) {
                it.name == name &&
                    Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 0 &&
                    it.returnType == String::class.java
            }
            if (method != null) return method
        }
        return null
    }

    internal fun findDirectSimCountryMethod(
        onboardingClass: Class<*>,
        savedCountryMethodName: String?,
    ): Method? {
        val names = when (savedCountryMethodName) {
            "E" -> listOf("B", "getNetworkCountryIso", "getSimNetworkCountry")
            "D" -> listOf("A", "getNetworkCountryIso", "getSimNetworkCountry")
            "h" -> listOf("g", "getNetworkCountryIso", "getSimNetworkCountry")
            else -> listOf("getNetworkCountryIso", "getSimNetworkCountry")
        }
        for (name in names) {
            val method = Reflect.findMatchingMethod(onboardingClass) {
                it.name == name &&
                    Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Context::class.java &&
                    it.returnType == String::class.java
            }
            if (method != null) return method
        }
        return null
    }

    internal fun findDirectCscCountryMethod(
        onboardingClass: Class<*>,
        savedCountryMethodName: String?,
    ): Method? {
        val names = when (savedCountryMethodName) {
            "E" -> listOf("p", "getCscCountryIso", "getCountryIso")
            "D" -> listOf("o", "getCscCountryIso", "getCountryIso")
            "h" -> listOf("d", "getCscCountryIso", "getCountryIso")
            else -> listOf("getCscCountryIso", "getCountryIso")
        }
        for (name in names) {
            val method = Reflect.findMatchingMethod(onboardingClass) {
                it.name == name &&
                    Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 0 &&
                    it.returnType == String::class.java
            }
            if (method != null) return method
        }
        return null
    }

    internal fun findContactUsCountryMapMethod(
        cls: Class<*>,
        expectedName: String? = null,
    ): Method? {
        val allowedNames = if (expectedName != null) setOf(expectedName) else setOf("k", "C")
        return Reflect.findMatchingMethod(cls) {
            it.name in allowedNames &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Context::class.java &&
                Map::class.java.isAssignableFrom(it.returnType)
        }
    }

    internal fun rewriteCountryCodeMap(raw: Any?, countryIso: String): Map<Any?, Any?>? {
        val map = raw as? Map<*, *> ?: return null
        if (!map.containsKey("countryCd")) return null
        val updated = LinkedHashMap<Any?, Any?>(map)
        updated["countryCd"] = countryIso
        return updated
    }

    internal fun findAgeGateMethod(
        onboardingClass: Class<*>,
        savedCountryMethodName: String?,
    ): Method? {
        val preferredNames = buildList {
            when (savedCountryMethodName) {
                "E" -> add("c0")
                "D" -> add("X")
            }
            add("isUnderAge")
            add("isAgeRestricted")
        }
        for (name in preferredNames) {
            val method = Reflect.findMatchingMethod(onboardingClass) {
                it.name == name &&
                    Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    Reflect.isBooleanType(it.returnType)
            }
            if (method != null) return method
        }
        // In SHM 1.5.2 util.o, X(int) is the unique static (int) -> boolean method.
        val singleFallback = onboardingClass.declaredMethods.filter {
            !it.isSynthetic &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                Reflect.isBooleanType(it.returnType)
        }
        return singleFallback.singleOrNull()?.apply { isAccessible = true }
    }

    private fun findSupportedTypeMethod(cl: ClassLoader): Method? {
        val candidates = buildList {
            add("$UTIL_PKG.o") // 1.5.2.002
            add("$UTIL_PKG.q") // older releases
            for (c in 'a'..'z') add("$UTIL_PKG.$c")
            add("$UTIL_PKG.OnboardingUtil")
        }
        for (name in candidates) {
            val cls = Reflect.loadClassOrNull(name, cl) ?: continue
            val method = Reflect.findMatchingMethod(cls) {
                Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 0 &&
                    // Use binary name: getSimpleName() can be empty for R8-renamed nested classes.
                    it.returnType.name.endsWith(SUPPORTED_TYPE) &&
                    it.returnType.enumConstants?.any { e ->
                        (e as? Enum<*>)?.name == ALL_SUPPORT
                    } == true
            }
            if (method != null) return method
        }
        return null
    }

    private fun installEcgOnboarding(target: HookTarget) {
        val cl = target.classLoader
        val method = HookDsl.findNoArgBool(cl, "gb.f", "e") // 1.5.4
            ?: HookDsl.findNoArgBool(cl, "fb.f", "e") // 1.5.2
            ?: HookDsl.findNoArgBool(cl, "v8.d", "e") // older releases
            ?: error("no ECG onboarding flag method")
        HookDsl.hookProceedThenReturn(method, true)
        HookLog.i("SHM ECG onboarding forced true (${method.declaringClass.name}.${method.name})")
    }

    private fun installEcgTnc(target: HookTarget) {
        val method = HookDsl.findNoArgBool(target.classLoader, "d8.b", "d")
        if (method == null) {
            HookLog.i("SHM ECG TNC flag target absent (host answers TNC itself)")
            return
        }
        HookDsl.hookProceedThenReturn(method, true)
        HookLog.i("SHM ECG TNC flag forced true (${method.declaringClass.name}.${method.name})")
    }

    private fun installSyncRetry(target: HookTarget) {
        val cl = target.classLoader
        val sync = HookDsl.findStaticNoArg(cl, "ud.a", "c") // 1.5.4
            ?: HookDsl.findStaticNoArg(cl, "td.a", "c") // 1.5.2
            ?: HookDsl.findStaticNoArg(cl, "fb.a", "h") // older releases
            ?: error("no syncAll method")
        val mainHandler = Handler(Looper.getMainLooper())
        HookRuntime.hook(sync).intercept { chain ->
            val result = chain.proceed()
            mainHandler.postDelayed(
                {
                    safely("SHM retry syncAll") {
                        HookRuntime.invokeOriginal(sync, null)
                        HookLog.i("retried syncAll after channel open")
                    }
                },
                SYNC_RETRY_DELAY_MS,
            )
            result
        }
        HookLog.i("SHM sync retry hook installed (${sync.declaringClass.name}.${sync.name})")
    }
}
