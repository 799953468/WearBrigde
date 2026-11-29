# libxposed API is provided at runtime by the framework
-dontwarn io.github.libxposed.**

# The service provider and its AIDL interfaces are looked up by name and by binder descriptor.
-keep class io.github.libxposed.service.** { *; }

# The entry class is listed in META-INF/xposed/java_init.list; hook code runs in the host process.
-keep class com.alfred.wearbridge.hook.** { *; }
-keep class com.alfred.wearbridge.extra.** { *; }

# Keep the entry list in sync if R8 ever renames the class.
-adaptresourcefilecontents META-INF/xposed/java_init.list

# Methods hooked inside the module itself: must not be inlined or removed
-keep class com.alfred.wearbridge.core.ModuleStatus { *; }
