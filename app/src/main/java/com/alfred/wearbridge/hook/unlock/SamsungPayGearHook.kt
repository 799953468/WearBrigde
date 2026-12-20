package com.alfred.wearbridge.hook.unlock

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.alfred.wearbridge.core.compat.CircuitBreakerEngine
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.compat.ManagedHookModule
import com.alfred.wearbridge.hook.compat.ResolvedHookContext
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.lang.reflect.Modifier

/**
 * Samsung Pay / Smart Card Gear (`com.samsung.android.samsungpay.gear`) hooks:
 * - caller-aware device check unlock (5.x & 8.x), keeping non-Samsung fallback paths intact for
 *   card refresh, watch capability checks, APK installation, and marketing APIs,
 * - Galaxy Store update-check bypass,
 * - non-Samsung account auth fixes:
 *   1. China (`CN`) OAuth / userinfo region URL (`cn-auth2.samsungosp.com.cn`),
 *   2. `SamsungAccountManagerNonSec.j()` missing callback when account email is already cached.
 */
internal object SamsungPayGearHook {
    private const val SPAY_COMMON_UTILS = "com.samsung.android.samsungpay.gear.common.SpayCommonUtils"
    private const val SPAY_VALIDITY = "com.samsung.android.sdk.samsungpay.v2.SpayValidity"
    private const val UPDATE_MANAGER = "com.samsung.android.samsungpay.gear.common.update.SpayUpdateManager"
    private const val RESULTS_LISTENER = "$UPDATE_MANAGER\$ResultsListener"
    private const val BASE_NOTICE =
        "com.samsung.android.samsungpay.gear.common.update.AppVersionTableFetcher\$Notice"
    private const val NOTICE = "$UPDATE_MANAGER\$Notice"
    private const val SA_MANAGER_NON_SEC =
        "com.samsung.android.samsungpay.gear.common.samsungaccount.SamsungAccountManagerNonSec"
    private const val SA_UTILS =
        "com.samsung.android.samsungpay.gear.common.samsungaccount.SamsungAccountUtils"
    private const val SA_PREF =
        "com.samsung.android.samsungpay.gear.preference.SamsungAccountPref"
    private const val ABS_PROP_KEY_TYPE =
        "com.samsung.android.samsungpay.gear.preference.AbsPropertyUtil\$KeyType"
    private const val COUNTRY_ISO_SELECTOR =
        "com.samsung.android.samsungpay.gear.common.util.CountryISOSelector"
    private const val SA_SDK_META_MANAGER = "com.osp.app.signin.sasdk.common.MetaManager"
    private const val CN_AUTH_SERVER = "cn-auth2.samsungosp.com.cn"
    private const val MSG_GET_ACCESS_TOKEN = 18

    /**
     * Callers of `SpayCommonUtils.u()` / `s()` that must keep the real non-Samsung result (`false`)
     * to avoid regressions:
     * - `SpayCardListFragment` / `RoundListViewHolder`: preserves manual Refresh button on
     *   suspended cards when FCM is absent on China non-Samsung phones.
     * - `SpayCommonUtils` (i.e. `s(Context)`), `ApkUtils`, `DownloadAndInstallServiceHelper`,
     *   `PluginUpdater`, `ParamUtil`, `NetworkParamBuilder`: preserves standard APK installer and
     *   non-Samsung update/installer detection.
     * - `AccessoryReceiverBase`: avoids Galaxy Store stub network call / wrong capability status.
     * - `SettingsMarketingUtil`: avoids Samsung-only marketing API endpoint with blocking spinner.
     * - `DeeplinkReceiverActivity`: avoids KR unsupported-host error dialog.
     * - `WearableReceiverExecutor` / `InitializeCommand`: avoids wrong `operation_type = 1`.
     */
    private val spayNonSamsungPassthroughClasses = setOf(
        SPAY_COMMON_UTILS,
        "com.samsung.android.samsungpay.gear.ui.cardmgr.SpayCardListFragment",
        "com.samsung.android.samsungpay.gear.ui.cardmgr.RoundListViewHolder",
        "com.samsung.android.samsungpay.gear.accessory.AccessoryReceiverBase",
        "com.samsung.android.samsungpay.gear.common.update.ApkUtils",
        "com.samsung.android.samsungpay.gear.common.update.DownloadAndInstallServiceHelper",
        "com.samsung.android.samsungpay.gear.common.update.PluginUpdater",
        "com.samsung.android.samsungpay.gear.common.update.galaxyapps.ParamUtil",
        "com.samsung.android.samsungpay.gear.common.update.galaxyapps.NetworkParamBuilder",
        "com.samsung.android.samsungpay.gear.ui.setting.SettingsMarketingUtil",
        "com.samsung.android.samsungpay.gear.DeeplinkReceiverActivity",
        "com.samsung.android.samsungpay.gear.paymentoperation.controller.global.transaction.adapter.WearableReceiverExecutor",
        "com.samsung.android.samsungpay.gear.paymentoperation.controller.global.transaction.command.InitializeCommand",
    )

    internal fun shouldUseRealDevice(
        stackTrace: Array<StackTraceElement>,
        hookedMethod: String,
    ): Boolean {
        val caller = stackTrace.firstOrNull { frame ->
            frame.className.startsWith("com.samsung.") &&
                !(frame.className == SPAY_COMMON_UTILS && frame.methodName == hookedMethod)
        } ?: return false
        return caller.className.substringBefore('$') in spayNonSamsungPassthroughClasses
    }

    val managedModules: List<ManagedHookModule> = listOf(
        object : ManagedHookModule {
            override val unitId: String = WearBridgeHookCatalog.UNIT_SPAY_DEVICE_UNLOCK
            override fun install(context: ResolvedHookContext) = installDeviceUnlockManaged(context)
        },
        object : ManagedHookModule {
            override val unitId: String = WearBridgeHookCatalog.UNIT_SPAY_UPDATE_BYPASS
            override fun install(context: ResolvedHookContext) = installUpdateBypassManaged(context)
        },
        object : ManagedHookModule {
            override val unitId: String = WearBridgeHookCatalog.UNIT_SPAY_ACCOUNT_FIX
            override fun install(context: ResolvedHookContext) = installAccountFixManaged(context)
        },
    )

    private fun installDeviceUnlockManaged(context: ResolvedHookContext) {
        val cl = context.target.classLoader
        val commonMethod = context.requireMethod("spay_common_is_samsung")
        context.hookExecutable(
            pointId = "spay_common_is_samsung",
            origin = commonMethod,
            onBefore = {
                if (shouldUseRealDevice(Throwable().stackTrace, commonMethod.name)) {
                    CircuitBreakerEngine.BeforeResult.Proceed
                } else {
                    CircuitBreakerEngine.BeforeResult.ShortCircuit(true)
                }
            },
        )
        var installed = 1

        val validityMethod = context.optionalMethod("spay_validity_is_samsung")
            ?: if (context.usingFallback) {
                Reflect.loadClassOrNull(SPAY_VALIDITY, cl)?.let { cls ->
                    runOrNull { Reflect.findMethodExact(cls, "isSamsungDevice") }
                }
            } else {
                null
            }
        if (validityMethod != null) {
            context.hookExecutable(
                pointId = "spay_validity_is_samsung",
                origin = validityMethod,
                onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit(true) },
            )
            installed++
        }
        HookLog.i("Samsung Pay gear device checks unlocked ($installed/2, caller-aware, managed)")
    }

    private fun installUpdateBypassManaged(context: ResolvedHookContext) {
        val cl = context.target.classLoader
        val getUpdates = context.optionalMethod("update_get_available")
            ?: (if (context.usingFallback) {
                Reflect.findMatchingMethod(Reflect.loadClass(UPDATE_MANAGER, cl)) {
                    it.name == "getAvailableUpdates" && Modifier.isStatic(it.modifiers) && it.parameterCount == 2
                }
            } else {
                null
            })
            ?: throw NoSuchMethodException("SpayUpdateManager.getAvailableUpdates not resolved")
        val onSuccess = context.optionalMethod("results_listener_on_success")
            ?: (if (context.usingFallback) {
                Reflect.loadClass(RESULTS_LISTENER, cl).methods.firstOrNull {
                    it.name == "onSuccess" && it.parameterCount == 3
                }?.apply { isAccessible = true }
            } else {
                null
            })
            ?: throw NoSuchMethodException("ResultsListener.onSuccess not resolved")
        val baseNoticeCtor = context.optionalCtor("base_notice_ctor")
            ?: (if (context.usingFallback) {
                Reflect.findConstructorExact(Reflect.loadClass(BASE_NOTICE, cl))
            } else {
                null
            })
            ?: throw NoSuchMethodException("AppVersionTableFetcher.Notice.<init>() not resolved")
        val noticeCtor = context.optionalCtor("notice_ctor")
            ?: (if (context.usingFallback) {
                val baseCls = Reflect.loadClass(BASE_NOTICE, cl)
                Reflect.findConstructorExact(Reflect.loadClass(NOTICE, cl), baseCls)
            } else {
                null
            })
            ?: throw NoSuchMethodException("SpayUpdateManager.Notice.<init>(BaseNotice) not resolved")

        context.hookExecutable(
            pointId = "update_get_available",
            origin = getUpdates,
            onBefore = { chain ->
                val notice = noticeCtor.newInstance(baseNoticeCtor.newInstance())
                onSuccess.invoke(chain.args[1], false, null, notice)
                CircuitBreakerEngine.BeforeResult.ShortCircuit(null)
            },
        )
        HookLog.i("Samsung Pay gear update check disabled (managed)")
    }

    private fun installAccountFixManaged(context: ResolvedHookContext) {
        val cl = context.target.classLoader
        val countryIsoMethod = context.optionalMethod("sa_country_iso_selector")
        var installed = 0

        context.optionalMethod("sa_select_region")?.let { selectRegion ->
            context.hookExecutable(
                pointId = "sa_select_region",
                origin = selectRegion,
                onBefore = {
                    val host = resolveAuthServerHost(cl, countryIsoMethod)
                    if (host != null) {
                        CircuitBreakerEngine.BeforeResult.ShortCircuit(host)
                    } else {
                        CircuitBreakerEngine.BeforeResult.Proceed
                    }
                },
            )
            installed++
        }

        val requestAccessToken = context.requireMethod("sa_non_sec_request_token")
        val hasAccountMethod = context.requireMethod("sa_non_sec_has_account")
        val cachedIdMethod = context.requireMethod("sa_non_sec_cached_id")
        val refreshMethod = context.optionalMethod("sa_non_sec_refresh")
        val notifyMethod = context.requireMethod("sa_non_sec_notify")
        val prefReadMethod = context.optionalMethod("sa_pref_read_token")
        val mainHandler = Handler(Looper.getMainLooper())

        context.hookExecutable(
            pointId = "sa_non_sec_request_token",
            origin = requestAccessToken,
            onAfter = { chain, result ->
                val manager = chain.thisObject ?: return@hookExecutable result
                val hasAccount = hasAccountMethod.invoke(manager) as? Boolean == true
                val cachedLoginId = cachedIdMethod.invoke(manager) as? String
                if (hasAccount && !cachedLoginId.isNullOrEmpty()) {
                    val refreshToken = readRefreshToken(cl, prefReadMethod)
                    if (!refreshToken.isNullOrEmpty() && refreshMethod != null) {
                        HookLog.i("Samsung Pay gear refreshing cached SA token via ${refreshMethod.name}()")
                        refreshMethod.invoke(manager)
                    } else {
                        HookLog.i("Samsung Pay gear completing SA check with cached token")
                        mainHandler.post {
                            safely("pay gear sa cached complete") {
                                notifyMethod.invoke(manager, -1, MSG_GET_ACCESS_TOKEN, Bundle())
                            }
                        }
                    }
                }
                result
            },
        )
        installed++
        HookLog.i("Samsung Pay gear account fixes installed ($installed/2, managed)")
    }

    fun installDeviceUnlock(target: HookTarget) {
        if (target.packageName != PackageNames.SPAY_GEAR) return
        val cl = target.classLoader
        var installed = 0

        safely("pay gear common") {
            val cls = Reflect.loadClass(SPAY_COMMON_UTILS, cl)
            // 8.0.x uses s(); 5.x uses u() (cached Build.MANUFACTURER check).
            val methods = cls.declaredMethods.filter {
                !it.isSynthetic &&
                    it.name in setOf("s", "u") &&
                    Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 0 &&
                    it.returnType == Boolean::class.javaPrimitiveType
            }
            if (methods.isEmpty()) error("SpayCommonUtils device check not found")
            methods.forEach { method ->
                HookRuntime.hook(method).intercept { chain ->
                    if (shouldUseRealDevice(Throwable().stackTrace, method.name)) {
                        chain.proceed()
                    } else {
                        true
                    }
                }
            }
            installed++
        }

        safely("pay gear validity") {
            val cls = Reflect.loadClass(SPAY_VALIDITY, cl)
            val method = Reflect.findMethodExact(cls, "isSamsungDevice")
            HookRuntime.hook(method).intercept { true }
            installed++
        }

        HookLog.i("Samsung Pay gear device checks unlocked ($installed/2, caller-aware)")
    }

    fun installUpdateCheckBypass(target: HookTarget) {
        if (target.packageName != PackageNames.SPAY_GEAR) return
        val cl = target.classLoader

        val manager = Reflect.loadClass(UPDATE_MANAGER, cl)
        val method = Reflect.findMatchingMethod(manager) {
            it.name == "getAvailableUpdates" &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 2
        } ?: error("SpayUpdateManager.getAvailableUpdates not found")

        val listenerCls = Reflect.loadClass(RESULTS_LISTENER, cl)
        val onSuccess = listenerCls.methods.firstOrNull {
            it.name == "onSuccess" && it.parameterCount == 3
        }?.apply { isAccessible = true } ?: error("ResultsListener.onSuccess not found")

        val baseNoticeCls = Reflect.loadClass(BASE_NOTICE, cl)
        val noticeCls = Reflect.loadClass(NOTICE, cl)
        val baseNoticeCtor = Reflect.findConstructorExact(baseNoticeCls)
        val noticeCtor = Reflect.findConstructorExact(noticeCls, baseNoticeCls)

        HookRuntime.hook(method).intercept { chain ->
            safely("pay gear update bypass") {
                val notice = noticeCtor.newInstance(baseNoticeCtor.newInstance())
                onSuccess.invoke(chain.args[1], false, null, notice)
            }
            null
        }
        HookLog.i("Samsung Pay gear update check disabled")
    }

    /**
     * Repairs the two non-Samsung account bugs in Smart Card 5.x without breaking first-time OAuth
     * sign-in:
     *
     * 1. `SamsungAccountUtils.selectSamsungAccountTokenAndUserInfoRegion()` omits China (`CN`) and
     *    falls through to `eu-auth2.samsungosp.com`, causing token exchange, refresh, and userinfo
     *    requests for China Samsung Accounts (`account.samsung.cn`) to hit the wrong region server.
     * 2. `SamsungAccountManagerNonSec.j()` (`requestSAAccessToken`) omits its `else` branch when
     *    `c()` is true (`userId` + `accessToken` exist) and `samsung_account_email` is already
     *    cached, returning silently without invoking `o()` or `n(-1, 18, bundle)` so the
     *    provisioning progress spinner never finishes.
     */
    fun installAccountSkip(target: HookTarget) {
        if (target.packageName != PackageNames.SPAY_GEAR) return
        val cl = target.classLoader
        var installed = 0

        safely("pay gear sa region") {
            val saUtilsCls = Reflect.loadClass(SA_UTILS, cl)
            val selectRegion = Reflect.findMethodExact(
                saUtilsCls,
                "selectSamsungAccountTokenAndUserInfoRegion",
            )
            HookRuntime.hook(selectRegion).intercept { chain ->
                resolveAuthServerHost(cl) ?: chain.proceed()
            }
            installed++
        }

        safely("pay gear sa non-sec callback") {
            val nonSecCls = Reflect.loadClass(SA_MANAGER_NON_SEC, cl)
            val requestAccessToken = Reflect.findMethodExact(nonSecCls, "j")
            val mainHandler = Handler(Looper.getMainLooper())

            HookRuntime.hook(requestAccessToken).intercept { chain ->
                val result = chain.proceed()
                val manager = chain.thisObject ?: return@intercept result
                safely("pay gear sa non-sec else branch") {
                    val hasAccount = Reflect.callMethod(manager, "c") as? Boolean == true
                    val cachedLoginId = Reflect.callMethod(manager, "b") as? String
                    if (hasAccount && !cachedLoginId.isNullOrEmpty()) {
                        val refreshToken = readRefreshToken(cl)
                        if (!refreshToken.isNullOrEmpty()) {
                            HookLog.i("Samsung Pay gear refreshing cached SA token via o()")
                            Reflect.callMethod(manager, "o")
                        } else {
                            HookLog.i("Samsung Pay gear completing SA check with cached token")
                            mainHandler.post {
                                safely("pay gear sa cached complete") {
                                    Reflect.callMethod(
                                        manager,
                                        "n",
                                        -1,
                                        MSG_GET_ACCESS_TOKEN,
                                        Bundle(),
                                    )
                                }
                            }
                        }
                    }
                }
                result
            }
            installed++
        }

        HookLog.i("Samsung Pay gear account fixes installed ($installed/2)")
    }

    /**
     * Resolves the China Samsung Account OAuth / userinfo host when applicable:
     * prefers `MetaManager.getInstance().getDomainResponseData().getAuthServerUrl()` from the
     * active SaSDK checkDomain response, and falls back to `CountryISOSelector.b() == CN`.
     */
    private fun resolveAuthServerHost(
        cl: ClassLoader,
        countryIsoMethod: java.lang.reflect.Method? = null,
    ): String? {
        val sdkHost = runOrNull {
            val metaCls = Reflect.loadClass(SA_SDK_META_MANAGER, cl)
            val meta = Reflect.callStaticMethod(metaCls, "getInstance") ?: return@runOrNull null
            val domain = Reflect.callMethod(meta, "getDomainResponseData") ?: return@runOrNull null
            val raw = Reflect.callMethod(domain, "getAuthServerUrl") as? String
            normalizeHost(raw)
        }
        if (sdkHost != null) return sdkHost

        val isChina = runOrNull {
            val current = if (countryIsoMethod != null) {
                countryIsoMethod.invoke(null) as? Enum<*>
            } else {
                val isoCls = Reflect.loadClass(COUNTRY_ISO_SELECTOR, cl)
                Reflect.callStaticMethod(isoCls, "b") as? Enum<*>
            }
            current?.name.equals("CN", ignoreCase = true)
        } == true
        return if (isChina) CN_AUTH_SERVER else null
    }

    private fun readRefreshToken(
        cl: ClassLoader,
        prefReadMethod: java.lang.reflect.Method? = null,
    ): String? = runOrNull {
        val prefCls = Reflect.loadClass(SA_PREF, cl)
        val pref = Reflect.callStaticMethod(prefCls, "a") ?: return@runOrNull null
        val keyTypeCls = Reflect.loadClass(ABS_PROP_KEY_TYPE, cl)
        val stringKeyType = Reflect.getStaticObjectField(keyTypeCls, "c") ?: return@runOrNull null
        if (prefReadMethod != null && prefReadMethod.parameterCount == 3) {
            prefReadMethod.invoke(pref, "", "samsung_account_refresh_token", stringKeyType) as? String
        } else {
            Reflect.callMethod(pref, "h", "", "samsung_account_refresh_token", stringKeyType) as? String
        }
    }

    internal fun normalizeHost(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val stripped = trimmed
            .removePrefix("https://")
            .removePrefix("HTTPS://")
            .removePrefix("http://")
            .removePrefix("HTTP://")
            .substringBefore('/')
            .trim()
        return stripped.ifEmpty { null }
    }
}
