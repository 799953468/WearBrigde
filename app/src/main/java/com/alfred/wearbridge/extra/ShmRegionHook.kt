package com.alfred.wearbridge.extra

import com.alfred.wearbridge.hook.HookLog
import com.alfred.wearbridge.hook.HookRuntime
import com.alfred.wearbridge.hook.HookTarget
import com.alfred.wearbridge.hook.Reflect

/**
 * Samsung Health Monitor region-restriction bypass.
 *
 * SHM's `com.samsung.android.shealthmonitor.util.q.j()` reads the CSC and network country,
 * and returns ALL_SUPPORT only when both hit the built-in country table. Xiaomi has no Samsung CSC, so it is rejected.
 * This hook pins that check to ALL_SUPPORT for SHM only.
 *
 * Note: ECG/blood pressure are medical features; using them in unapproved regions carries compliance and accuracy risks.
 */
object ShmRegionHook {
    private const val TAG = "[WatchSleepDnd]"
    private const val PKG = "com.samsung.android.shealthmonitor"
    private const val ONBOARDING_UTIL = "com.samsung.android.shealthmonitor.util.q"

    fun install(target: HookTarget) {
        if (target.packageName != PKG) return
        try {
            val cl = target.classLoader
            val onboardingUtil = Reflect.loadClass(ONBOARDING_UTIL, cl)

            // Field names change with obfuscation, so do not hardcode them; get the enum from the method's return type,
            // then use Enum.name() (string constants are not obfuscated) to find ALL_SUPPORT.
            val method = onboardingUtil.getDeclaredMethod("j")
            val enumClass = method.returnType
            val constants = enumClass.enumConstants ?: error("no enum constants")
            val allSupport = constants.first {
                (it as Enum<*>).name == "ALL_SUPPORT"
            }

            HookRuntime.hook(method).intercept { chain ->
                chain.proceed()
                allSupport
            }
            HookLog.raw("$TAG SHM country check -> ALL_SUPPORT")
            HookLog.raw("$TAG SHM region hook installed")

            // Phone-side ECG initial setup state: v8.d.e() reads encrypted prefs.
            // Force it to return true so the phone tells the watch "set up",
            // otherwise watch ECG keeps showing "set up on your phone".
            val prefCls = Reflect.loadClass("v8.d", cl)
            HookRuntime.hook(Reflect.findMethodExact(prefCls, "e")).intercept { chain ->
                chain.proceed()
                true
            }
            HookLog.raw("$TAG SHM ECG onboarding flag forced true")

            // Phone-side ECG TNC (terms consent) state: d8.b.d().
            // The watch's NEED_TO_CHECK_TERM_AND_CONDITION state keeps asking to "set up on the phone",
            // so report TNC as completed on the phone side.
            val tncCls = Reflect.loadClass("d8.b", cl)
            HookRuntime.hook(Reflect.findMethodExact(tncCls, "d")).intercept { chain ->
                chain.proceed()
                true
            }
            HookLog.raw("$TAG SHM ECG TNC flag forced true")

            // Phone-side ECG sync timing issue: HomeWearableHelper's sync
            // (fb.a.h() in jadx, logs "syncAll()") sends the request before the wearable channel opens,
            // so the request is lost and "unable to complete sync with SM-L350" appears.
            // Re-run the original sync after 1.2 s so the second request lands after the channel opens.
            val helperCls = Reflect.loadClass("fb.a", cl)
            val sync = Reflect.findMethodExact(helperCls, "h")
            HookRuntime.hook(sync).intercept { chain ->
                val result = chain.proceed()
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    runCatching {
                        HookRuntime.invokeOriginal(sync, null)
                        HookLog.raw("$TAG retried syncAll after channel open")
                    }.onFailure {
                        HookLog.raw("$TAG retry syncAll failed: $it")
                    }
                }, 1200)
                result
            }
            HookLog.raw("$TAG SHM sync retry hook installed")

            // The phone-side launcher Activity checks in onCreate that
            // Build.MANUFACTURER contains "samsung", otherwise it finishes immediately,
            // which looks like a crash when the user taps the icon. After it finishes,
            // jump to the real main screen SHealthMonitorMainActivity.
            val launcherCls = Reflect.loadClass(
                "com.samsung.android.shealthmonitor.ui.activity.MainActivity", cl
            )
            val homeCls = Reflect.loadClass(
                "com.samsung.android.shealthmonitor.home.ui.activity.SHealthMonitorMainActivity", cl
            )
            HookRuntime.hook(
                Reflect.findMethodExact(launcherCls, "onCreate", android.os.Bundle::class.java)
            ).intercept { chain ->
                val result = chain.proceed()
                val activity = chain.thisObject as? android.app.Activity
                if (activity != null && activity.isFinishing) {
                    runCatching {
                        activity.startActivity(android.content.Intent(activity, homeCls))
                        HookLog.raw("$TAG launcher redirected to SHM main")
                    }.onFailure {
                        HookLog.raw("$TAG launcher redirect failed: $it")
                    }
                }
                result
            }
            HookLog.raw("$TAG SHM launcher redirect hook installed")
        } catch (t: Throwable) {
            HookLog.raw("$TAG SHM region hook failed: $t")
        }
    }
}
