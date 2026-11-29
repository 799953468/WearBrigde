package com.alfred.wearbridge.extra

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * Samsung Health Monitor 地区限制绕过。
 *
 * SHM 的 `com.samsung.android.shealthmonitor.util.q.j()` 会读取 CSC 和网络国家，
 * 必须同时命中内置国家表才返回 ALL_SUPPORT。小米没有三星 CSC，直接判不支持。
 * 这里只针对 SHM 把该判断固定为 ALL_SUPPORT。
 *
 * 注意：ECG/血压是医疗功能，地区未批准时使用有合规与准确性风险。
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

            // 字段名是混淆/反混淆后的，不能硬编码；从方法返回类型取枚举，
            // 再用 Enum.name()（字符串常量不受混淆影响）找 ALL_SUPPORT。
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

            // 手机端 ECG 初始设置状态：v8.d.e() 读加密 prefs。
            // 直接让它返回 true，让手机告诉手表“已设置”，
            // 否则手表 ECG 会一直显示“请在手机上设置”。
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

            // 手机端 ECG 的 TNC（条款同意）状态：d8.b.d()。
            // 手表 NEED_TO_CHECK_TERM_AND_CONDITION 状态会一直要求“在手机上设置”，
            // 这里让手机端报告 TNC 已完成。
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

            // 手机端 ECG 同步时序问题：HomeWearableHelper 的同步
            // （jadx 里是 fb.a.h()，日志打印 "syncAll()"）在 wearable 通道打开前
            // 就发请求，请求丢失导致“无法完成与 SM-L350 的同步”。
            // 这里在 1.2 秒后用原方法再同步一次，让第二次请求落在通道打开之后。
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

            // 手机端启动器 Activity 在 onCreate 里检查
            // Build.MANUFACTURER 必须包含 "samsung"，否则直接 finish()，
            // 用户手动点图标看起来就是“闪退”。这里在它 finish 后
            // 跳到真正的主界面 SHealthMonitorMainActivity。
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
