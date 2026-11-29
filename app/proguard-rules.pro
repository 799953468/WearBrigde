# Xposed API is provided at runtime by LSPosed
-dontwarn de.robv.android.xposed.**

# The entry class is loaded by name from assets/xposed_init; hook code runs in the host process, so keeping it intact is safest
-keep class com.alfred.wearbridge.hook.** { *; }
-keep class com.alfred.wearbridge.extra.** { *; }

# Methods hooked inside the module itself: must not be inlined or removed
-keep class com.alfred.wearbridge.core.ModuleStatus { *; }
