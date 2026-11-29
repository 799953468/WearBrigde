package com.alfred.wearbridge.extra

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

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

    fun install(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != PKG) return
        try {
            val cl = lpparam.classLoader
            val onboardingUtil = XposedHelpers.findClass(ONBOARDING_UTIL, cl)

            // Field names change with obfuscation, so do not hardcode them; get the enum from the method's return type,
            // then use Enum.name() (string constants are not obfuscated) to find ALL_SUPPORT.
            val method = onboardingUtil.getDeclaredMethod("j")
            val enumClass = method.returnType
            val constants = enumClass.enumConstants ?: error("no enum constants")
            val allSupport = constants.first {
                (it as Enum<*>).name == "ALL_SUPPORT"
            }

            XposedHelpers.findAndHookMethod(
                onboardingUtil, "j",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        param.result = allSupport
                        XposedBridge.log("$TAG SHM country check -> ALL_SUPPORT")
                    }
                }
            )
            XposedBridge.log("$TAG SHM region hook installed")

            // Phone-side ECG initial setup state: v8.d.e() reads encrypted prefs.
            // Force it to return true so the phone tells the watch "set up",
            // otherwise watch ECG keeps showing "set up on your phone".
            val prefCls = XposedHelpers.findClass("v8.d", cl)
            XposedHelpers.findAndHookMethod(
                prefCls, "e",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        param.result = true
                    }
                }
            )
            XposedBridge.log("$TAG SHM ECG onboarding flag forced true")

            // Phone-side ECG TNC (terms consent) state: d8.b.d().
            // The watch's NEED_TO_CHECK_TERM_AND_CONDITION state keeps asking to "set up on the phone",
            // so report TNC as completed on the phone side.
            val tncCls = XposedHelpers.findClass("d8.b", cl)
            XposedHelpers.findAndHookMethod(
                tncCls, "d",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        param.result = true
                    }
                }
            )
            XposedBridge.log("$TAG SHM ECG TNC flag forced true")

            // Phone-side ECG sync timing issue: HomeWearableHelper's sync
            // (fb.a.h() in jadx, logs "syncAll()") sends the request before the wearable channel opens,
            // so the request is lost and "unable to complete sync with SM-L350" appears.
            // Re-run the original sync after 1.2 s so the second request lands after the channel opens.
            val helperCls = XposedHelpers.findClass("fb.a", cl)
            XposedHelpers.findAndHookMethod(
                helperCls, "h",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val method = param.method ?: return
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            runCatching {
                                XposedBridge.invokeOriginalMethod(
                                    method, null, arrayOf<Any?>()
                                )
                                XposedBridge.log("$TAG retried syncAll after channel open")
                            }.onFailure {
                                XposedBridge.log("$TAG retry syncAll failed: $it")
                            }
                        }, 1200)
                    }
                }
            )
            XposedBridge.log("$TAG SHM sync retry hook installed")

            // The phone-side launcher Activity checks in onCreate that
            // Build.MANUFACTURER contains "samsung", otherwise it finishes immediately,
            // which looks like a crash when the user taps the icon. After it finishes,
            // jump to the real main screen SHealthMonitorMainActivity.
            val launcherCls = XposedHelpers.findClass(
                "com.samsung.android.shealthmonitor.ui.activity.MainActivity", cl
            )
            val homeCls = XposedHelpers.findClass(
                "com.samsung.android.shealthmonitor.home.ui.activity.SHealthMonitorMainActivity", cl
            )
            XposedHelpers.findAndHookMethod(
                launcherCls, "onCreate", android.os.Bundle::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val activity = param.thisObject as? android.app.Activity ?: return
                        if (!activity.isFinishing) return
                        runCatching {
                            activity.startActivity(
                                android.content.Intent(activity, homeCls)
                            )
                            XposedBridge.log("$TAG launcher redirected to SHM main")
                        }.onFailure {
                            XposedBridge.log("$TAG launcher redirect failed: $it")
                        }
                    }
                }
            )
            XposedBridge.log("$TAG SHM launcher redirect hook installed")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG SHM region hook failed: $t")
        }
    }
}
