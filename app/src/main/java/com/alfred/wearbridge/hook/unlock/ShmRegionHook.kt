package com.alfred.wearbridge.hook.unlock

import android.app.Activity
import android.content.Intent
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

/**
 * Samsung Health Monitor (`com.samsung.android.shealthmonitor`) region-restriction bypass:
 * 1. Launcher redirect on non-Samsung devices so MainActivity doesn't exit immediately,
 * 2. Country check pinned to `SupportedType.ALL_SUPPORT` (resilient across obfuscated renames),
 * 3. ECG onboarding flag forced true,
 * 4. Legacy ECG TNC flag forced true when present,
 * 5. Delayed retry of `syncAll()` after the wearable channel opens.
 */
internal object ShmRegionHook {
    private const val PKG = PackageNames.SHM
    private const val UTIL_PKG = "$PKG.util"
    private const val SUPPORTED_TYPE = "SupportedType"
    private const val ALL_SUPPORT = "ALL_SUPPORT"
    private const val SYNC_RETRY_DELAY_MS = 1_200L

    fun install(target: HookTarget) {
        if (target.packageName != PKG) return

        safely("SHM launcher redirect") { installLauncherRedirect(target) }
        safely("SHM country check") { installCountryCheck(target) }
        safely("SHM ECG onboarding") { installEcgOnboarding(target) }
        safely("SHM ECG TNC") { installEcgTnc(target) }
        safely("SHM sync retry") { installSyncRetry(target) }
    }

    private fun installLauncherRedirect(target: HookTarget) {
        val cl = target.classLoader
        val launcherCls = Reflect.loadClass("$PKG.ui.activity.MainActivity", cl)
        val homeCls = Reflect.loadClass("$PKG.home.ui.activity.SHealthMonitorMainActivity", cl)
        HookRuntime.hook(
            Reflect.findMethodExact(launcherCls, "onCreate", Bundle::class.java),
        ).intercept { chain ->
            val result = chain.proceed()
            val activity = chain.thisObject as? Activity
            if (activity != null && activity.isFinishing) {
                safely("SHM launcher redirect startActivity") {
                    activity.startActivity(Intent(activity, homeCls))
                    HookLog.i("launcher redirected to SHM main")
                }
            }
            result
        }
        HookLog.i("SHM launcher redirect hook installed")
    }

    private fun installCountryCheck(target: HookTarget) {
        val method = findSupportedTypeMethod(target.classLoader)
            ?: error("no SupportedType-returning method in $UTIL_PKG")
        val allSupport = method.returnType.enumConstants
            ?.firstOrNull { (it as? Enum<*>)?.name == ALL_SUPPORT }
            ?: error("no $ALL_SUPPORT constant in ${method.returnType.name}")

        HookDsl.hookProceedThenReturn(method, allSupport)
        HookLog.i("SHM country check ${method.declaringClass.name}.${method.name} -> $ALL_SUPPORT")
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
