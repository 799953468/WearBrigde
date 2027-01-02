package com.alfred.wearbridge.hook.unlock

import android.content.Context
import android.content.pm.PackageManager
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
import java.io.InputStream
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Locale

/**
 * Samsung Health (`com.sec.android.app.shealth`) region restriction & advanced capability unlocks:
 *
 * Core unlocks (always active when `unlock_shealth_region` is enabled):
 * 1. Pins the static `(Context) -> Boolean` China-account predicate (`l6i.z` in 7.1.4.003,
 *    `wun.t0` in 7.1.0.038) to `false`.
 * 2. Unblocks Google Play Services Wearable transport when `GmsWearableHelper` (`nmd.e` in
 *    7.1.4.003) rejects communication on a China-SIM device solely because China Wear OS LE
 *    (`com.google.android.wearable.app.cn`) is absent while `com.google.android.gms` is enabled.
 *
 * Advanced unlocks (additionally gated by `"unlock_shealth_advanced"`, default `true`):
 * 3. Caller-aware `FlavorUtil.isChinaApk()` (`com.samsung.android.sdk.healthdata.privileged.util.FlavorUtil`):
 *    - **Preserves real value** for Samsung Cloud Sync / SHD policy integrity callers
 *      (`AccountOperation.isValidSync`, `AccountOperation.isGuidChanged`,
 *      `RemotePreferencesHelper.isShdWithdrawn`, `SyncStatusProvider.isWithdrawnToShd`), because
 *      `AccountOperation.isValidSync("CN")` checks `TextUtils.equals(cc, "CN") == isChinaApk()` and
 *      spoofing it breaks cloud sync for China Samsung Accounts on the China APK.
 *    - **Returns `false`** for verified client-side feature/UI callers: Meditation (`xp80.q`),
 *      Sleep Coaching+ daily habits (`DailyHabitsRoomView.d`), Heart Health Score (`v0f.<init>`),
 *      PHR (`ysq.a`), BP Trend China-APK gate (`si3.e`), Medication China-APK gate (`zsk.e`/`zsk.f`),
 *      and `HeartHealthMainActivity.G1()`.
 * 4. `CscChinaRepository.isChinaDevice()` (`com.samsung.android.rubin.sdk.common.condition.CscChinaRepository`):
 *    - Returns `false`, preventing `NoClassDefFoundError` on `android.os.SemSystemProperties` on
 *      non-Samsung phones and lifting Runestone China-device gating.
 * 5. Health Connect settings & sync gate on verified 7.1.0.038 builds (`s080.n0()`):
 *    - Strictly scoped to 7.1.0.038 (only when `wun.t0` matched, avoiding R8 class drift on 7.1.4+)
 *      and strictly caller-scoped to `cfe` (Health Connect item in `HomeSettingsMainActivity`) and
 *      `com.samsung.android.app.shealth.hsp.DataChangeReceiver`, leaving the other 89 callers of
 *      `s080.n0()` (China OOBE, PP/Terms, Amap maps, China food DB) untouched.
 *
 * Intentionally NOT hooked (bytecode-verified hardware / cloud / OAuth constraints):
 * - `VascularLoadCapability`, `AntioxidantCapability`, `AgesIndexCapability`: constant JSON objects;
 *   phone already advertises `vascular_load_support=true`, `ages_support=true`, and
 *   `antioxidant.is_supported=true` (`Common_watch8_trackers=true`). Visibility is gated by paired
 *   watch hardware capability JSON (`wra0.b`, `hsa0.c`, `p11.c`, `i50.a`), not phone region.
 * - `BpTrendCapability` US-account gate (`si3.e` -> `wun.E0`) & `MedicationFeatures` US/IN/KR
 *   `CountryType` gates: cloud/regulatory gated; forcing US BP Trend also hides Vascular Load
 *   (`VascularLoadHService.onSubscribe` treats BP Trend and Vascular Load as mutually exclusive).
 * - `BrowserUtil.isChinaManufacturer()` (`com.osp.app.signin.sasdk.browser.BrowserUtil`): selects
 *   `StandAloneBrowser` WebView for Samsung Account OAuth on Chinese OEM ROMs without Chrome Custom
 *   Tabs; spoofing risks breaking Samsung Account sign-in.
 */
internal object SHealthRegionHook {
    internal const val KEY_UNLOCK_SHEALTH_ADVANCED = "unlock_shealth_advanced"

    private val CHINA_ACCOUNT_PREDICATE_CANDIDATES = listOf(
        "l6i" to "z", // 7.1.4.003
        "wun" to "t0", // 7.1.0.038
    )
    private const val WEAR_OS_LISTENER_CLASS =
        "com.samsung.android.app.shealth.wearable.service.WearOsListenerService"
    private const val GMS_CHANNEL_CLASS = "com.google.android.gms.wearable.ChannelClient\$Channel"
    private const val FALLBACK_HELPER_CLASS = "nmd"
    private const val GMS_PACKAGE = "com.google.android.gms"

    internal const val FLAVOR_UTIL_CLASS =
        "com.samsung.android.sdk.healthdata.privileged.util.FlavorUtil"
    internal const val SERVER_API_UTIL_CLASS =
        "com.samsung.android.service.health.util.ServerApiUtil"
    internal const val COUNTRY_CHECKER_CLASS =
        "com.samsung.android.sdk.healthdata.privileged.CountryChecker"
    private const val ACCOUNT_COUNTRY_LOOKUP_CLASS =
        "com.samsung.android.sdk.healthdata.privileged.util.AccountCountryLookup"
    private const val COUNTRY_LOOKUP_CLASS =
        "com.samsung.android.sdk.healthdata.privileged.util.CountryLookup"
    private const val CONTEXT_HOLDER_CLASS =
        "com.samsung.android.app.shealth.app.helper.ContextHolder"
    internal const val CHINA_CLOUD_ENDPOINT = "https://api.samsungcloudcn.com"
    internal const val CSC_CHINA_REPO_CLASS =
        "com.samsung.android.rubin.sdk.common.condition.CscChinaRepository"
    internal const val HEALTH_CONNECT_RECEIVER_CLASS =
        "com.samsung.android.app.shealth.hsp.DataChangeReceiver"
    private const val BASE_FLAVOR_710_CLASS = "s080"
    private const val BASE_FLAVOR_710_METHOD = "n0"
    private const val HEALTH_CONNECT_ITEM_710_CLASS = "cfe"

    private val resolvingAccountCountry = ThreadLocal<Boolean>()

    /**
     * Unobfuscated SDK / sync-service prefixes whose calls to `FlavorUtil.isChinaApk()` control
     * account-vs-APK legal sync validation and SHD withdrawal policy and MUST NOT be spoofed.
     */
    private val flavorSyncIntegrityPrefixes = listOf(
        "com.samsung.android.sdk.healthdata.privileged.",
        "com.samsung.android.service.health.server.",
    )

    /**
     * Exact unobfuscated sync-integrity classes that invoke `FlavorUtil.isChinaApk()` directly.
     * Used as a near-top stack scan fail-safe so unrecognized Xposed/LSPosed/ART bridge frames
     * can never cause Samsung Cloud Sync validation to receive a spoofed `false`.
     */
    private val flavorSyncIntegrityClasses = setOf(
        "com.samsung.android.sdk.healthdata.privileged.AccountOperation",
        "com.samsung.android.sdk.healthdata.privileged.util.RemotePreferencesHelper",
        "com.samsung.android.service.health.server.SyncStatusProvider",
    )

    private const val SYNC_INTEGRITY_SCAN_DEPTH = 16

    private val healthConnect710Callers = setOf(
        HEALTH_CONNECT_ITEM_710_CLASS,
        HEALTH_CONNECT_RECEIVER_CLASS,
    )

    val managedModules: List<ManagedHookModule> = listOf(
        object : ManagedHookModule {
            override val unitId: String = WearBridgeHookCatalog.UNIT_SHEALTH_CHINA_ACCOUNT
            override fun install(context: ResolvedHookContext) = installChinaAccountManaged(context)
        },
        object : ManagedHookModule {
            override val unitId: String = WearBridgeHookCatalog.UNIT_SHEALTH_GMS_TRANSPORT
            override fun install(context: ResolvedHookContext) = installGmsTransportManaged(context)
        },
        object : ManagedHookModule {
            override val unitId: String = WearBridgeHookCatalog.UNIT_SHEALTH_FLAVOR_UTIL
            override fun install(context: ResolvedHookContext) = installFlavorUtilManaged(context)
        },
        object : ManagedHookModule {
            override val unitId: String = WearBridgeHookCatalog.UNIT_SHEALTH_CSC_REPO
            override fun install(context: ResolvedHookContext) = installCscChinaRepoManaged(context)
        },
        object : ManagedHookModule {
            override val unitId: String = WearBridgeHookCatalog.UNIT_SHEALTH_HEALTH_CONNECT
            override fun install(context: ResolvedHookContext) = installHealthConnectManaged(context)
        },
    )

    private fun installChinaAccountManaged(context: ResolvedHookContext) {
        val method = context.requireMethod("china_account_predicate")
        context.hookExecutable(
            pointId = "china_account_predicate",
            origin = method,
            onAfter = { _, _ -> false },
        )
        HookLog.i(
            "Samsung Health account region forced non-CN " +
                "(${method.declaringClass.name}.${method.name})",
        )
    }

    private fun installGmsTransportManaged(context: ResolvedHookContext) {
        val cl = context.target.classLoader
        val listenerMethod = context.optionalMethod("wear_os_listener_close")
        val helperClass = listenerMethod?.parameterTypes?.getOrNull(2)
            ?: Reflect.loadClassOrNull(WEAR_OS_LISTENER_CLASS, cl)?.let { resolveGmsWearableHelper(it) }
            ?: throw ClassNotFoundException("GmsWearableHelper not resolved from WearOsListenerService")
        val method = findTransportUnavailableMethod(helperClass)
            ?: throw NoSuchMethodException("GmsWearableHelper availability check not found in ${helperClass.name}")
        val contextField = findContextField(helperClass)
            ?: throw NoSuchFieldException("GmsWearableHelper context field not found in ${helperClass.name}")

        context.hookExecutable(
            pointId = "wear_os_listener_close",
            origin = method,
            onAfter = { chain, rawResult ->
                val originalBlocked = (rawResult as? Boolean) ?: true
                if (!originalBlocked) {
                    false
                } else {
                    val receiver = chain.thisObject
                    val hostCtx = receiver?.let { runOrNull { contextField.get(it) as? Context } }
                    if (hostCtx == null) {
                        true
                    } else {
                        val gmsEnabled = isPackageEnabled(hostCtx.packageManager, GMS_PACKAGE)
                        shouldReportTransportUnavailable(originalBlocked = true, gmsEnabled = gmsEnabled)
                    }
                }
            },
        )
        HookLog.i(
            "Samsung Health GMS wearable transport fallback installed " +
                "(${helperClass.name}.${method.name})",
        )
    }

    private fun installFlavorUtilManaged(context: ResolvedHookContext) {
        val cl = context.target.classLoader
        val method = context.optionalMethod("flavor_is_china_apk")
            ?: (if (context.usingFallback) {
                Reflect.loadClassOrNull(FLAVOR_UTIL_CLASS, cl)
                    ?.let(::findFlavorIsChinaApkMethod)
            } else {
                null
            })
            ?: throw NoSuchMethodException("FlavorUtil.isChinaApk() not resolved")

        val realIsChinaApk = runOrNull {
            method.isAccessible = true
            method.invoke(null) as? Boolean
        }
        context.hookExecutable(
            pointId = "flavor_is_china_apk",
            origin = method,
            onAfter = { _, rawResult ->
                val actualChinaApk = (rawResult as? Boolean) ?: (realIsChinaApk == true)
                val regionEnabled = isRegionUnlockEnabled()
                val chinaAccount = if (!actualChinaApk && regionEnabled) {
                    isChinaSamsungAccount(context.app, cl)
                } else {
                    false
                }
                resolveFlavorIsChinaApk(
                    realIsChinaApk = actualChinaApk,
                    advancedUnlockEnabled = isAdvancedUnlockEnabled(),
                    regionUnlockEnabled = regionEnabled,
                    isChinaAccount = chinaAccount,
                    stackTrace = Throwable().stackTrace,
                )
            },
        )
        HookLog.i(
            "Samsung Health FlavorUtil.isChinaApk caller-aware bypass installed " +
                "(realIsChinaApk=$realIsChinaApk, sync integrity + global-APK CN cloud bridge)",
        )

        // When running a Global (prodFinal) APK with a China (CN) Samsung Account, redirect
        // Samsung Cloud sync/E2EE endpoints to China Cloud (`api.samsungcloudcn.com`) and guard
        // CountryChecker consent so cloud sync works without switching back to a China APK.
        if (realIsChinaApk == false) {
            safely("SHealth Global APK CN cloud endpoint bridge") {
                installChinaCloudEndpointBridgeManaged(context, realIsChinaApk = false)
            }
            safely("SHealth Global APK CN consent guard") {
                installChinaConsentGuardManaged(context, realIsChinaApk = false)
            }
        }
    }

    private fun installChinaCloudEndpointBridgeManaged(
        context: ResolvedHookContext,
        realIsChinaApk: Boolean,
    ) {
        val cl = context.target.classLoader
        val cls = Reflect.loadClassOrNull(SERVER_API_UTIL_CLASS, cl) ?: return
        var hooked = 0
        for (methodName in listOf("getCloudServerEndPoint", "getE2eeServerEndPoint")) {
            val endpointMethod = findServerApiEndpointMethod(cls, methodName) ?: continue
            context.hookExecutable(
                pointId = "flavor_is_china_apk",
                origin = endpointMethod,
                onAfter = { _, rawResult ->
                    val originalUrl = rawResult as? String
                    val regionEnabled = isRegionUnlockEnabled()
                    val chinaAccount = if (!realIsChinaApk && regionEnabled) {
                        isChinaSamsungAccount(context.app, cl)
                    } else {
                        false
                    }
                    resolveChinaCloudEndpoint(
                        originalUrl = originalUrl,
                        realIsChinaApk = realIsChinaApk,
                        regionUnlockEnabled = regionEnabled,
                        isChinaAccount = chinaAccount,
                    )
                },
            )
            hooked++
        }
        if (hooked > 0) {
            HookLog.i(
                "Samsung Health Global-APK CN cloud endpoint bridge installed " +
                    "(ServerApiUtil methods=$hooked -> $CHINA_CLOUD_ENDPOINT for CN accounts)",
            )
        }
    }

    private fun installChinaConsentGuardManaged(
        context: ResolvedHookContext,
        realIsChinaApk: Boolean,
    ) {
        val cl = context.target.classLoader
        val cls = Reflect.loadClassOrNull(COUNTRY_CHECKER_CLASS, cl) ?: return
        val consentMethod = findConsentGrantedMethod(cls) ?: return
        context.hookExecutable(
            pointId = "flavor_is_china_apk",
            origin = consentMethod,
            onAfter = { _, rawResult ->
                val originalGranted = (rawResult as? Boolean) ?: false
                if (originalGranted) {
                    true
                } else {
                    val regionEnabled = isRegionUnlockEnabled()
                    val chinaAccount = if (!realIsChinaApk && regionEnabled) {
                        isChinaSamsungAccount(context.app, cl)
                    } else {
                        false
                    }
                    resolveChinaConsentGranted(
                        originalGranted = false,
                        realIsChinaApk = realIsChinaApk,
                        regionUnlockEnabled = regionEnabled,
                        isChinaAccount = chinaAccount,
                    )
                }
            },
        )
        HookLog.i("Samsung Health Global-APK CN CountryChecker.isConsentGranted guard installed")
    }

    private fun installCscChinaRepoManaged(context: ResolvedHookContext) {
        val method = context.optionalMethod("csc_is_china_device")
            ?: (if (context.usingFallback) {
                Reflect.loadClassOrNull(CSC_CHINA_REPO_CLASS, context.target.classLoader)
                    ?.let(::findCscChinaDeviceMethod)
            } else {
                null
            })
            ?: throw NoSuchMethodException("CscChinaRepository.isChinaDevice() not resolved")

        context.hookExecutable(
            pointId = "csc_is_china_device",
            origin = method,
            onBefore = {
                if (isAdvancedUnlockEnabled()) {
                    CircuitBreakerEngine.BeforeResult.ShortCircuit(false)
                } else {
                    CircuitBreakerEngine.BeforeResult.Proceed
                }
            },
        )
        HookLog.i("Samsung Health CscChinaRepository.isChinaDevice -> false (non-Samsung SEM safe)")
    }

    private fun installHealthConnectManaged(context: ResolvedHookContext) {
        val method = context.requireMethod("base_flavor_gate")
        val resolvedCallers = context.callerAllowlist("health_connect_caller") + HEALTH_CONNECT_RECEIVER_CLASS
        val hookedClass = method.declaringClass.name
        val hookedMethod = method.name

        context.hookExecutable(
            pointId = "base_flavor_gate",
            origin = method,
            onBefore = {
                if (isAdvancedUnlockEnabled() &&
                    shouldUnlockHealthConnect(
                        stackTrace = Throwable().stackTrace,
                        hookedClass = hookedClass,
                        hookedMethod = hookedMethod,
                        allowedCallers = resolvedCallers,
                    )
                ) {
                    CircuitBreakerEngine.BeforeResult.ShortCircuit(false)
                } else {
                    CircuitBreakerEngine.BeforeResult.Proceed
                }
            },
        )
        HookLog.i(
            "Samsung Health HealthConnect gate unlocked " +
                "($hookedClass.$hookedMethod, callers=${resolvedCallers.size})",
        )
    }

    fun install(target: HookTarget) {
        if (target.packageName != PackageNames.SHEALTH) return

        var chinaAccountMethod: Method? = null
        safely("SHealth china account") {
            chinaAccountMethod = installChinaAccountBypass(target.classLoader)
        }
        safely("SHealth GMS wearable transport") {
            installGmsWearableTransportFix(target.classLoader)
        }
        if (isAdvancedUnlockEnabled()) {
            safely("SHealth FlavorUtil") { installFlavorUtilBypass(target.classLoader) }
            safely("SHealth Runestone CSC China") { installCscChinaRepoBypass(target.classLoader) }
            safely("SHealth Health Connect 7.1.0") {
                installHealthConnectGate710(target.classLoader, chinaAccountMethod)
            }
        } else {
            HookLog.i("Samsung Health advanced unlocks disabled by config ($KEY_UNLOCK_SHEALTH_ADVANCED=false)")
        }
    }

    private fun isRegionUnlockEnabled(): Boolean = HookConfig.current().shealthRegionUnlock

    private fun isAdvancedUnlockEnabled(): Boolean = HookConfig.current().let {
        it.shealthRegionUnlock && it.unlockSHealthAdvanced
    }

    private fun installChinaAccountBypass(cl: ClassLoader): Method {
        val method = findChinaAccountPredicate(cl)
            ?: error("China account predicate not found in $CHINA_ACCOUNT_PREDICATE_CANDIDATES")
        HookDsl.hookProceedThenReturn(method, false)
        HookLog.i(
            "Samsung Health account region forced non-CN " +
                "(${method.declaringClass.name}.${method.name})",
        )
        return method
    }

    private fun installFlavorUtilBypass(cl: ClassLoader) {
        val cls = Reflect.loadClassOrNull(FLAVOR_UTIL_CLASS, cl)
        if (cls == null) {
            HookLog.i("Samsung Health FlavorUtil absent (skipping)")
            return
        }
        val method = findFlavorIsChinaApkMethod(cls)
        if (method == null) {
            HookLog.i("Samsung Health FlavorUtil.isChinaApk absent (skipping)")
            return
        }
        HookRuntime.hook(method).intercept { chain ->
            val actualChinaApk = (chain.proceed() as? Boolean) ?: false
            val regionEnabled = isRegionUnlockEnabled()
            val chinaAccount = if (!actualChinaApk && regionEnabled) {
                isChinaSamsungAccount(null, cl)
            } else {
                false
            }
            resolveFlavorIsChinaApk(
                realIsChinaApk = actualChinaApk,
                advancedUnlockEnabled = isAdvancedUnlockEnabled(),
                regionUnlockEnabled = regionEnabled,
                isChinaAccount = chinaAccount,
                stackTrace = Throwable().stackTrace,
            )
        }
        HookLog.i(
            "Samsung Health FlavorUtil.isChinaApk caller-aware bypass installed " +
                "(preserves AccountOperation/RemotePreferencesHelper/SyncStatusProvider sync integrity)",
        )
    }

    private fun installCscChinaRepoBypass(cl: ClassLoader) {
        val cls = Reflect.loadClassOrNull(CSC_CHINA_REPO_CLASS, cl)
        if (cls == null) {
            HookLog.i("Samsung Health CscChinaRepository absent (skipping)")
            return
        }
        val method = findCscChinaDeviceMethod(cls)
        if (method == null) {
            HookLog.i("Samsung Health CscChinaRepository.isChinaDevice absent (skipping)")
            return
        }
        HookRuntime.hook(method).intercept { chain ->
            if (isAdvancedUnlockEnabled()) false else chain.proceed()
        }
        HookLog.i("Samsung Health CscChinaRepository.isChinaDevice -> false (non-Samsung SEM safe)")
    }

    private fun installHealthConnectGate710(cl: ClassLoader, chinaAccountMethod: Method?) {
        // Strictly guard on verified 7.1.0.038 build (`wun.t0`) so R8-renamed `s080.n0` is never
        // touched on 7.1.4+ where `s080` may map to an unrelated class.
        if (chinaAccountMethod?.declaringClass?.name != "wun") {
            HookLog.i(
                "Samsung Health HealthConnect 7.1.0 R8 gate skipped " +
                    "(build predicate=${chinaAccountMethod?.declaringClass?.name})",
            )
            return
        }
        val cls = Reflect.loadClassOrNull(BASE_FLAVOR_710_CLASS, cl) ?: return
        val method = Reflect.findMatchingMethod(cls) {
            it.name == BASE_FLAVOR_710_METHOD &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                Reflect.isBooleanType(it.returnType)
        } ?: return
        HookRuntime.hook(method).intercept { chain ->
            if (isAdvancedUnlockEnabled() &&
                shouldUnlockHealthConnect710(Throwable().stackTrace)
            ) {
                false
            } else {
                chain.proceed()
            }
        }
        HookLog.i("Samsung Health HealthConnect gate unlocked (7.1.0.038 s080.n0 caller-scoped)")
    }

    private fun installGmsWearableTransportFix(cl: ClassLoader) {
        val helperClass = Reflect.loadClassOrNull(WEAR_OS_LISTENER_CLASS, cl)
            ?.let { resolveGmsWearableHelper(it) }
            ?: Reflect.loadClassOrNull(FALLBACK_HELPER_CLASS, cl)
            ?: error("GmsWearableHelper class not found")
        val method = findTransportUnavailableMethod(helperClass)
            ?: error("GmsWearableHelper availability check not found in ${helperClass.name}")
        val contextField = findContextField(helperClass)
            ?: error("GmsWearableHelper context field not found in ${helperClass.name}")

        HookRuntime.hook(method).intercept { chain ->
            val originalBlocked = (chain.proceed() as? Boolean) ?: true
            if (!originalBlocked) return@intercept false

            val context = chain.thisObject?.let { receiver ->
                runOrNull { contextField.get(receiver) as? Context }
            } ?: return@intercept true
            val gmsEnabled = isPackageEnabled(context.packageManager, GMS_PACKAGE)
            shouldReportTransportUnavailable(originalBlocked = true, gmsEnabled = gmsEnabled)
        }
        HookLog.i(
            "Samsung Health GMS wearable transport fallback installed " +
                "(${helperClass.name}.${method.name})",
        )
    }

    internal fun findFlavorIsChinaApkMethod(flavorUtilClass: Class<*>): Method? =
        Reflect.findMatchingMethod(flavorUtilClass) {
            it.name == "isChinaApk" &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                Reflect.isBooleanType(it.returnType)
        }

    internal fun findServerApiEndpointMethod(serverApiUtilClass: Class<*>, name: String): Method? =
        Reflect.findMatchingMethod(serverApiUtilClass) {
            it.name == name &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                it.returnType == String::class.java
        }

    internal fun findConsentGrantedMethod(countryCheckerClass: Class<*>): Method? =
        Reflect.findMatchingMethod(countryCheckerClass) {
            it.name == "isConsentGranted" &&
                !Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                Reflect.isBooleanType(it.returnType)
        }

    internal fun isChinaAccountCountryCode(countryCode: String?): Boolean {
        val normalized = countryCode?.trim()?.uppercase(Locale.US) ?: return false
        return normalized == "CN" || normalized == "CHN"
    }

    internal fun resolveFlavorIsChinaApk(
        realIsChinaApk: Boolean,
        advancedUnlockEnabled: Boolean,
        regionUnlockEnabled: Boolean,
        isChinaAccount: Boolean,
        stackTrace: Array<StackTraceElement>,
    ): Boolean {
        if (shouldPreserveRealChinaApk(stackTrace)) {
            return if (!realIsChinaApk && regionUnlockEnabled && isChinaAccount) {
                true
            } else {
                realIsChinaApk
            }
        }
        return if (advancedUnlockEnabled) false else realIsChinaApk
    }

    internal fun resolveChinaCloudEndpoint(
        originalUrl: String?,
        realIsChinaApk: Boolean,
        regionUnlockEnabled: Boolean,
        isChinaAccount: Boolean,
    ): String? = if (!realIsChinaApk && regionUnlockEnabled && isChinaAccount) {
        CHINA_CLOUD_ENDPOINT
    } else {
        originalUrl
    }

    internal fun resolveChinaConsentGranted(
        originalGranted: Boolean,
        realIsChinaApk: Boolean,
        regionUnlockEnabled: Boolean,
        isChinaAccount: Boolean,
    ): Boolean = if (!originalGranted && !realIsChinaApk && regionUnlockEnabled && isChinaAccount) {
        true
    } else {
        originalGranted
    }

    private fun resolveContextHolder(cl: ClassLoader): Context? = runOrNull {
        val holderCls = Reflect.loadClassOrNull(CONTEXT_HOLDER_CLASS, cl) ?: return@runOrNull null
        Reflect.callStaticMethod(holderCls, "getContext") as? Context
    }

    private fun isChinaSamsungAccount(hostContext: Context?, cl: ClassLoader): Boolean {
        if (resolvingAccountCountry.get() == true) return false
        resolvingAccountCountry.set(true)
        return try {
            val ctx = hostContext ?: resolveContextHolder(cl) ?: return false
            val accountLookupCls = Reflect.loadClassOrNull(ACCOUNT_COUNTRY_LOOKUP_CLASS, cl)
            if (accountLookupCls != null) {
                val cc = runOrNull {
                    Reflect.callStaticMethod(accountLookupCls, "getCountryCode", ctx) as? String
                }
                return isChinaAccountCountryCode(cc)
            }
            val countryLookupCls = Reflect.loadClassOrNull(COUNTRY_LOOKUP_CLASS, cl) ?: return false
            val cc = runOrNull {
                Reflect.callStaticMethod(countryLookupCls, "getAccountCountryCode", ctx) as? String
            }
            isChinaAccountCountryCode(cc)
        } finally {
            resolvingAccountCountry.set(false)
        }
    }

    internal fun findCscChinaDeviceMethod(repoClass: Class<*>): Method? =
        Reflect.findMatchingMethod(repoClass) {
            it.name == "isChinaDevice" &&
                !Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                Reflect.isBooleanType(it.returnType)
        }

    private fun isHookEntryFrame(
        frame: StackTraceElement,
        hookedClass: String,
        hookedMethod: String,
    ): Boolean {
        val cls = frame.className
        return (cls == hookedClass && frame.methodName == hookedMethod) ||
            cls.startsWith("LSPHooker_") ||
            cls.startsWith("LspHooker_") ||
            (cls.length == 1 && cls[0].isUpperCase() && frame.methodName == "callback")
    }

    private fun isFrameworkOrHookFrame(
        frame: StackTraceElement,
        hookedClass: String,
        hookedMethod: String,
    ): Boolean {
        val cls = frame.className
        return isHookEntryFrame(frame, hookedClass, hookedMethod) ||
            cls.startsWith("com.alfred.wearbridge.") ||
            cls.startsWith("io.github.libxposed.") ||
            cls.startsWith("org.lsposed.") ||
            cls.startsWith("de.robv.android.xposed.") ||
            cls.startsWith("java.lang.reflect.") ||
            cls.startsWith("java.lang.invoke.") ||
            cls.startsWith("dalvik.system.") ||
            cls.startsWith("kotlin.")
    }

    private fun isKnownHostPackageFrame(
        frame: StackTraceElement,
        hookedClass: String,
        hookedMethod: String,
    ): Boolean {
        val cls = frame.className
        if (cls == hookedClass && frame.methodName == hookedMethod) return false
        return cls.startsWith("com.samsung.") ||
            cls.startsWith("com.sec.") ||
            cls.startsWith("android.") ||
            cls.startsWith("androidx.")
    }

    internal fun findImmediateHostCaller(
        stackTrace: Array<StackTraceElement>,
        hookedClass: String,
        hookedMethod: String,
    ): StackTraceElement? {
        // Anchor on the hook-entry boundary (`LSPHooker_*`, `J.callback`, or `hookedClass.hookedMethod`)
        // before entering host code so any LSPosed/libxposed/obfuscated bridge frames above the
        // trampoline are skipped cleanly without leaking into outer nested hooks deeper in the stack.
        var lastEntryIdx = -1
        for (i in stackTrace.indices) {
            val frame = stackTrace[i]
            if (lastEntryIdx < 0) {
                if (isKnownHostPackageFrame(frame, hookedClass, hookedMethod)) break
                if (isHookEntryFrame(frame, hookedClass, hookedMethod)) {
                    lastEntryIdx = i
                }
            } else {
                if (frame.className.startsWith("com.alfred.wearbridge.") ||
                    !isFrameworkOrHookFrame(frame, hookedClass, hookedMethod)
                ) {
                    break
                }
                if (isHookEntryFrame(frame, hookedClass, hookedMethod)) {
                    lastEntryIdx = i
                }
            }
        }
        val startIdx = if (lastEntryIdx >= 0) lastEntryIdx + 1 else 0
        for (i in startIdx until stackTrace.size) {
            val frame = stackTrace[i]
            if (!isFrameworkOrHookFrame(frame, hookedClass, hookedMethod)) {
                return frame
            }
        }
        return null
    }

    /**
     * Returns `true` when `FlavorUtil.isChinaApk()` must return the real build flavor value so
     * cloud sync validation (`AccountOperation.isValidSync` / `isGuidChanged`) and SHD withdrawal
     * policy (`RemotePreferencesHelper` / `SyncStatusProvider`) stay consistent with the account.
     *
     * Defaults to `true` (preserve real value) if no host caller frame is found.
     */
    internal fun shouldPreserveRealChinaApk(stackTrace: Array<StackTraceElement>): Boolean {
        val limit = minOf(stackTrace.size, SYNC_INTEGRITY_SCAN_DEPTH)
        for (i in 0 until limit) {
            val outerClass = stackTrace[i].className.substringBefore('$')
            if (outerClass in flavorSyncIntegrityClasses) {
                return true
            }
        }
        val caller = findImmediateHostCaller(stackTrace, FLAVOR_UTIL_CLASS, "isChinaApk")
            ?: return true
        val outerClass = caller.className.substringBefore('$')
        return flavorSyncIntegrityPrefixes.any { outerClass.startsWith(it) }
    }

    internal fun shouldUnlockHealthConnect(
        stackTrace: Array<StackTraceElement>,
        hookedClass: String,
        hookedMethod: String,
        allowedCallers: Set<String>,
    ): Boolean {
        val caller = findImmediateHostCaller(stackTrace, hookedClass, hookedMethod) ?: return false
        return caller.className.substringBefore('$') in allowedCallers
    }

    internal fun shouldUnlockHealthConnect710(stackTrace: Array<StackTraceElement>): Boolean =
        shouldUnlockHealthConnect(
            stackTrace = stackTrace,
            hookedClass = BASE_FLAVOR_710_CLASS,
            hookedMethod = BASE_FLAVOR_710_METHOD,
            allowedCallers = healthConnect710Callers,
        )

    private fun findChinaAccountPredicate(cl: ClassLoader): Method? {
        for ((className, methodName) in CHINA_ACCOUNT_PREDICATE_CANDIDATES) {
            val cls = Reflect.loadClassOrNull(className, cl) ?: continue
            val method = Reflect.findMatchingMethod(cls) {
                it.name == methodName &&
                    Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Context::class.java &&
                    Reflect.isBooleanType(it.returnType)
            }
            if (method != null) return method
        }
        return null
    }

    internal fun resolveGmsWearableHelper(
        listenerClass: Class<*>,
        channelTypeName: String = GMS_CHANNEL_CLASS,
    ): Class<*>? = listenerClass.declaredMethods
        .firstOrNull { method ->
            !method.isSynthetic &&
                method.parameterCount == 3 &&
                method.parameterTypes[0] == InputStream::class.java &&
                method.parameterTypes[1].name == channelTypeName
        }
        ?.parameterTypes
        ?.get(2)

    internal fun findTransportUnavailableMethod(helperClass: Class<*>): Method? =
        Reflect.findMatchingMethod(helperClass) {
            !Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                Reflect.isBooleanType(it.returnType)
        }

    internal fun findContextField(helperClass: Class<*>): Field? =
        helperClass.declaredFields
            .firstOrNull { field ->
                !field.isSynthetic &&
                    !Modifier.isStatic(field.modifiers) &&
                    Context::class.java.isAssignableFrom(field.type)
            }
            ?.apply { isAccessible = true }

    internal fun shouldReportTransportUnavailable(
        originalBlocked: Boolean,
        gmsEnabled: Boolean,
    ): Boolean = originalBlocked && !gmsEnabled

    private fun isPackageEnabled(pm: PackageManager, packageName: String): Boolean = try {
        pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
            .applicationInfo
            ?.enabled == true
    } catch (_: Throwable) {
        false
    }
}
