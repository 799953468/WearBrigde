package com.alfred.wearbridge.hook.unlock

import android.content.Context
import android.content.pm.PackageManager
import com.alfred.wearbridge.core.contract.PackageNames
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
    internal const val CSC_CHINA_REPO_CLASS =
        "com.samsung.android.rubin.sdk.common.condition.CscChinaRepository"
    internal const val HEALTH_CONNECT_RECEIVER_CLASS =
        "com.samsung.android.app.shealth.hsp.DataChangeReceiver"
    private const val BASE_FLAVOR_710_CLASS = "s080"
    private const val BASE_FLAVOR_710_METHOD = "n0"
    private const val HEALTH_CONNECT_ITEM_710_CLASS = "cfe"

    /**
     * Unobfuscated SDK / sync-service prefixes whose calls to `FlavorUtil.isChinaApk()` control
     * account-vs-APK legal sync validation and SHD withdrawal policy and MUST NOT be spoofed.
     */
    private val flavorSyncIntegrityPrefixes = listOf(
        "com.samsung.android.sdk.healthdata.privileged.",
        "com.samsung.android.service.health.server.",
    )

    private val healthConnect710Callers = setOf(
        HEALTH_CONNECT_ITEM_710_CLASS,
        HEALTH_CONNECT_RECEIVER_CLASS,
    )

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

    private fun isAdvancedUnlockEnabled(): Boolean = runOrNull {
        HookRuntime.remotePreferences().getBoolean(KEY_UNLOCK_SHEALTH_ADVANCED, true)
    } ?: true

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
            if (!isAdvancedUnlockEnabled() || shouldPreserveRealChinaApk(Throwable().stackTrace)) {
                chain.proceed()
            } else {
                false
            }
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

    internal fun findCscChinaDeviceMethod(repoClass: Class<*>): Method? =
        Reflect.findMatchingMethod(repoClass) {
            it.name == "isChinaDevice" &&
                !Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                Reflect.isBooleanType(it.returnType)
        }

    internal fun findImmediateHostCaller(
        stackTrace: Array<StackTraceElement>,
        hookedClass: String,
        hookedMethod: String,
    ): StackTraceElement? = stackTrace.firstOrNull { frame ->
        val cls = frame.className
        !cls.startsWith("com.alfred.wearbridge.") &&
            !cls.startsWith("io.github.libxposed.") &&
            !cls.startsWith("de.robv.android.xposed.") &&
            !cls.startsWith("LSPHooker_") &&
            !cls.startsWith("java.lang.reflect.") &&
            !cls.startsWith("dalvik.system.") &&
            !(cls == hookedClass && frame.methodName == hookedMethod)
    }

    /**
     * Returns `true` when `FlavorUtil.isChinaApk()` must return the real build flavor value so
     * cloud sync validation (`AccountOperation.isValidSync` / `isGuidChanged`) and SHD withdrawal
     * policy (`RemotePreferencesHelper` / `SyncStatusProvider`) stay consistent with the account.
     *
     * Defaults to `true` (preserve real value) if no host caller frame is found.
     */
    internal fun shouldPreserveRealChinaApk(stackTrace: Array<StackTraceElement>): Boolean {
        val caller = findImmediateHostCaller(stackTrace, FLAVOR_UTIL_CLASS, "isChinaApk")
            ?: return true
        val outerClass = caller.className.substringBefore('$')
        return flavorSyncIntegrityPrefixes.any { outerClass.startsWith(it) }
    }

    internal fun shouldUnlockHealthConnect710(stackTrace: Array<StackTraceElement>): Boolean {
        val caller = findImmediateHostCaller(stackTrace, BASE_FLAVOR_710_CLASS, BASE_FLAVOR_710_METHOD)
            ?: return false
        return caller.className.substringBefore('$') in healthConnect710Callers
    }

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
