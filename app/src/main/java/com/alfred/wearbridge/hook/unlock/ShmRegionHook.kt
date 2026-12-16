package com.alfred.wearbridge.hook.unlock

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.safely
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Samsung Health Monitor (`com.samsung.android.shealthmonitor`) device, root, and region bypass:
 * 1. Launcher redirect on non-Samsung devices so MainActivity doesn't exit immediately (preserving
 *    BP / Sleep Apnea deeplinks),
 * 2. Root & APK signature check bypass (`ll.a.j()` in 1.5.x / `eg.a.e()` in older builds) so
 *    rooted non-Samsung devices don't get blocked by `RootingDetectedDialog`,
 * 3. Country check pinned to `SupportedType.ALL_SUPPORT` (resilient across obfuscated renames),
 * 4. Saved SIM/network country spoofed to `"SG"` (in BP, ECG2+IHRN, and Sleep Apnea allowlists,
 *    with no country-specific branching) so CN/unsupported SIMs unlock Sleep Apnea, IHRN, ECG2,
 *    and BP simultaneously without duplicate ECG controllers,
 * 5. ECG onboarding flag forced true,
 * 6. Legacy ECG TNC flag forced true when present,
 * 7. Delayed retry of `syncAll()` after the wearable channel opens.
 */
internal object ShmRegionHook {
    private const val PKG = PackageNames.SHM
    private const val UTIL_PKG = "$PKG.util"
    private const val SUPPORTED_TYPE = "SupportedType"
    private const val ALL_SUPPORT = "ALL_SUPPORT"
    private const val SYNC_RETRY_DELAY_MS = 1_200L

    /**
     * Country ISO present in Blood Pressure (`o.i`), ECG2 + IHRN (`o.l`), and Sleep Apnea (`o.m`),
     * absent from legacy ECG-only lists (`o.j`/`o.k`), and free of country-specific UI branches.
     */
    internal const val SPOOFED_SIM_COUNTRY = "SG"

    private val rootCheckCandidates = listOf(
        "ll.a" to "j", // 1.5.x
        "eg.a" to "e", // 1.3.x / 1.4.x
    )

    private val savedCountryMethodNames = listOf(
        "D", // 1.5.x (util.o)
        "h", // 1.3.x / 1.4.x (util.q)
        "getSavedSimNetworkCountry",
    )

    fun install(target: HookTarget) {
        if (target.packageName != PKG) return

        safely("SHM launcher redirect") { installLauncherRedirect(target) }
        safely("SHM root check bypass") { installRootCheckBypass(target) }
        var onboardingClass: Class<*>? = null
        safely("SHM country check") { onboardingClass = installCountryCheck(target) }
        safely("SHM feature country spoof") {
            installSavedCountrySpoof(target.classLoader, onboardingClass)
        }
        safely("SHM ECG onboarding") { installEcgOnboarding(target) }
        safely("SHM ECG TNC") { installEcgTnc(target) }
        safely("SHM sync retry") { installSyncRetry(target) }
    }

    private fun installLauncherRedirect(target: HookTarget) {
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
                    if (!dispatchDeepLinkIfPresent(activity, bpDeepLinkCls)) {
                        activity.startActivity(Intent(activity, homeCls))
                        HookLog.i("launcher redirected to SHM main")
                    }
                }
            }
            result
        }
        HookLog.i("SHM launcher redirect hook installed")
    }

    private fun dispatchDeepLinkIfPresent(activity: Activity, bpDeepLinkCls: Class<*>?): Boolean {
        val dataString = activity.intent?.dataString ?: return false
        val uri = Uri.parse(dataString)
        val type = uri.getQueryParameter("type")
        if ("BP".equals(type, ignoreCase = true)) {
            val target = uri.getQueryParameter("target")
            val isDetailTarget = "SHealthMonitorBpHowToUseDetailActivity".equals(target, ignoreCase = true) ||
                "SHealthMonitorBpCalibrateFirstPrerequisiteActivity".equals(target, ignoreCase = true)
            if (isDetailTarget && bpDeepLinkCls != null) {
                activity.startActivity(
                    Intent(activity, bpDeepLinkCls).putExtra("parameter", dataString),
                )
                HookLog.i("launcher redirected BP deeplink ($target)")
                return true
            }
        } else if ("SLEEP".equals(type, ignoreCase = true)) {
            val action = uri.getQueryParameter("action")
            if (!action.isNullOrEmpty()) {
                val uuid = if ("RESULT".equals(action, ignoreCase = true)) {
                    uri.getQueryParameter("uuid").orEmpty()
                } else {
                    ""
                }
                val broadcast = Intent("$PKG.sleep.deeplink").apply {
                    setPackage(activity.packageName)
                    putExtra("uuid", uuid)
                }
                activity.sendBroadcast(broadcast)
                HookLog.i("launcher dispatched SLEEP deeplink broadcast ($action)")
                return true
            }
        }
        return false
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

    private fun installSavedCountrySpoof(cl: ClassLoader, onboardingClass: Class<*>?) {
        val targetClass = onboardingClass
            ?: Reflect.loadClassOrNull("$UTIL_PKG.o", cl)
            ?: Reflect.loadClassOrNull("$UTIL_PKG.q", cl)
            ?: return
        val method = findSavedCountryMethod(targetClass)
            ?: error("no getSavedSimNetworkCountry method in ${targetClass.name}")
        HookRuntime.hook(method).intercept { SPOOFED_SIM_COUNTRY }
        HookLog.i(
            "SHM feature country spoofed ${targetClass.name}.${method.name} -> $SPOOFED_SIM_COUNTRY " +
                "(unlocks BP + ECG2 + IHRN + Sleep Apnea)",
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
        val method = HookDsl.findNoArgBool(cl, "fb.f", "e") // 1.5.x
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
        val sync = HookDsl.findStaticNoArg(cl, "td.a", "c") // 1.5.x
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
