# Xposed API 由 LSPosed 在运行时提供
-dontwarn de.robv.android.xposed.**

# 入口类在 assets/xposed_init 里按类名加载；Hook 代码跑在宿主进程，保持原样最稳妥
-keep class com.alfred.wearbridge.hook.** { *; }
-keep class com.alfred.wearbridge.extra.** { *; }

# 模块自身被 Hook 的方法：不能被内联或移除
-keep class com.alfred.wearbridge.core.ModuleStatus { *; }
