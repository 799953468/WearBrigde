package com.alfred.wearbridge.extra

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.alfred.wearbridge.hook.HookLog
import com.alfred.wearbridge.hook.HookRuntime
import com.alfred.wearbridge.hook.HookTarget
import com.alfred.wearbridge.hook.Reflect
import com.alfred.wearbridge.hook.safely
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Samsung Health Monitor region-restriction bypass.
 *
 * SHM checks the CSC and network country and only reports ALL_SUPPORT when both hit its
 * built-in country table. Xiaomi has no Samsung CSC, so it is rejected. This pins that check
 * to ALL_SUPPORT for SHM only.
 *
 * The target names below are obfuscated and change between SHM releases (1.5.2.002 moved the
 * country check from `util.q.j()` to `util.o.H()`), so every step runs independently and the
 * country check also searches the util package when the known name is gone. A failed lookup in
 * one step must never prevent the launcher redirect from installing, otherwise the app just
 * closes itself on non-Samsung devices.
 *
 * Note: ECG/blood pressure are medical features; using them in unapproved regions carries compliance and accuracy risks.
 */
object ShmRegionHook {
    private const val TAG = "[WatchSleepDnd]"
    private const val PKG = "com.samsung.android.shealthmonitor"
    private const val UTIL_PKG = "$PKG.util"
    private const val SUPPORTED_TYPE = "SupportedType"
    private const val ALL_SUPPORT = "ALL_SUPPORT"

    fun install(target: HookTarget) {
        if (target.packageName != PKG) return

        // The launcher redirect is what keeps the app usable on a non-Samsung phone: without it
        // MainActivity finishes itself in onCreate and the launch looks like a crash.
        safely("SHM launcher redirect") { installLauncherRedirect(target) }
        safely("SHM country check") { installCountryCheck(target) }
        safely("SHM ECG onboarding") { installEcgOnboarding(target) }
        safely("SHM ECG TNC") { installEcgTnc(target) }
        safely("SHM sync retry") { installSyncRetry(target) }
    }

    /**
     * Phone-side launcher Activity checks in onCreate that Build.MANUFACTURER contains
     * "samsung", otherwise it finishes immediately, which looks like a crash when the user taps
     * the icon. After it finishes, jump to the real main screen SHealthMonitorMainActivity.
     */
    private fun installLauncherRedirect(target: HookTarget) {
        val cl = target.classLoader
        val launcherCls = Reflect.loadClass("$PKG.ui.activity.MainActivity", cl)
        val homeCls = Reflect.loadClass(
            "$PKG.home.ui.activity.SHealthMonitorMainActivity", cl
        )
        HookRuntime.hook(
            Reflect.findMethodExact(launcherCls, "onCreate", Bundle::class.java)
        ).intercept { chain ->
            val result = chain.proceed()
            val activity = chain.thisObject as? Activity
            if (activity != null && activity.isFinishing) {
                runCatching {
                    activity.startActivity(Intent(activity, homeCls))
                    HookLog.raw("$TAG launcher redirected to SHM main")
                }.onFailure {
                    HookLog.raw("$TAG launcher redirect failed: $it")
                }
            }
            result
        }
        HookLog.raw("$TAG SHM launcher redirect hook installed")
    }

    /**
     * `OnboardingUtil.isSupportCountry()` returns the SupportedType enum. It lives in an
     * obfuscated class of the util package, so resolve by shape: a static no-arg method whose
     * return type is the SupportedType enum.
     */
    private fun installCountryCheck(target: HookTarget) {
        val method = findSupportedTypeMethod(target.classLoader)
            ?: error("no SupportedType-returning method in $UTIL_PKG")
        val allSupport = method.returnType.enumConstants
            ?.firstOrNull { (it as? Enum<*>)?.name == ALL_SUPPORT }
            ?: error("no $ALL_SUPPORT constant in ${method.returnType.name}")

        HookRuntime.hook(method).intercept { chain ->
            chain.proceed()
            allSupport
        }
        HookLog.raw(
            "$TAG SHM country check ${method.declaringClass.name}.${method.name} -> $ALL_SUPPORT"
        )
    }

    private fun findSupportedTypeMethod(cl: ClassLoader): Method? {
        // Known names for 1.5.x, plus every single-letter class the obfuscator has used and the
        // unobfuscated name, so a rename does not require a rebuild.
        val candidates = buildList {
            add("$UTIL_PKG.o") // 1.5.2.002
            add("$UTIL_PKG.q") // older releases
            for (c in 'a'..'z') add("$UTIL_PKG.$c")
            add("$UTIL_PKG.OnboardingUtil")
        }
        for (name in candidates) {
            val cls = Reflect.loadClassOrNull(name, cl) ?: continue
            val method = cls.declaredMethods.firstOrNull {
                Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 0 &&
                    // Use the binary name: getSimpleName() can be empty for R8-renamed nested classes.
                    it.returnType.name.endsWith(SUPPORTED_TYPE) &&
                    it.returnType.enumConstants?.any { e ->
                        (e as? Enum<*>)?.name == ALL_SUPPORT
                    } == true
            }
            if (method != null) return method.apply { isAccessible = true }
        }
        return null
    }

    /**
     * Phone-side ECG initial setup state: EcgSharedPreferenceHelper reads encrypted prefs.
     * Force it to return true so the phone tells the watch "set up",
     * otherwise watch ECG keeps showing "set up on your phone".
     */
    private fun installEcgOnboarding(target: HookTarget) {
        val cl = target.classLoader
        val method = findNoArgBoolean(cl, "fb.f", "e") // 1.5.x
            ?: findNoArgBoolean(cl, "v8.d", "e") // older releases
            ?: error("no ECG onboarding flag method")
        HookRuntime.hook(method).intercept { chain ->
            chain.proceed()
            true
        }
        HookLog.raw(
            "$TAG SHM ECG onboarding forced true (${method.declaringClass.name}.${method.name})"
        )
    }

    /**
     * Phone-side ECG TNC (terms consent) state: the watch's NEED_TO_CHECK_TERM_AND_CONDITION
     * state keeps asking to "set up on the phone", so report TNC as completed on the phone side.
     *
     * In 1.5.2.002 EcgBroadcastReceiver answers `terms_and_condition` with "complete"
     * unconditionally, so there is nothing left to hook; keep the old target as a fallback.
     */
    private fun installEcgTnc(target: HookTarget) {
        val method = findNoArgBoolean(target.classLoader, "d8.b", "d")
        if (method == null) {
            HookLog.raw("$TAG SHM ECG TNC flag target absent (host answers TNC itself)")
            return
        }
        HookRuntime.hook(method).intercept { chain ->
            chain.proceed()
            true
        }
        HookLog.raw(
            "$TAG SHM ECG TNC flag forced true (${method.declaringClass.name}.${method.name})"
        )
    }

    /**
     * Phone-side ECG sync timing issue: HomeWearableHelper's syncAll() sends the request before
     * the wearable channel opens, so the request is lost and "unable to complete sync with
     * SM-L350" appears. Re-run the original sync after 1.2 s so the second request lands after
     * the channel opens.
     */
    private fun installSyncRetry(target: HookTarget) {
        val cl = target.classLoader
        val sync = findStaticNoArg(cl, "td.a", "c") // 1.5.x, logs "syncAll()"
            ?: findStaticNoArg(cl, "fb.a", "h") // older releases
            ?: error("no syncAll method")
        HookRuntime.hook(sync).intercept { chain ->
            val result = chain.proceed()
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching {
                    HookRuntime.invokeOriginal(sync, null)
                    HookLog.raw("$TAG retried syncAll after channel open")
                }.onFailure {
                    HookLog.raw("$TAG retry syncAll failed: $it")
                }
            }, 1200)
            result
        }
        HookLog.raw(
            "$TAG SHM sync retry hook installed (${sync.declaringClass.name}.${sync.name})"
        )
    }

    private fun findNoArgBoolean(cl: ClassLoader, className: String, methodName: String): Method? {
        val cls = Reflect.loadClassOrNull(className, cl) ?: return null
        return cls.declaredMethods.firstOrNull {
            it.name == methodName &&
                it.parameterCount == 0 &&
                (it.returnType == Boolean::class.javaPrimitiveType ||
                    it.returnType == Boolean::class.javaObjectType)
        }?.apply { isAccessible = true }
    }

    private fun findStaticNoArg(cl: ClassLoader, className: String, methodName: String): Method? {
        val cls = Reflect.loadClassOrNull(className, cl) ?: return null
        return cls.declaredMethods.firstOrNull {
            Modifier.isStatic(it.modifiers) &&
                it.name == methodName &&
                it.parameterCount == 0
        }?.apply { isAccessible = true }
    }
}
