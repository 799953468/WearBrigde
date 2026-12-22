# libxposed API is provided at runtime by the framework
-dontwarn io.github.libxposed.**

# The service provider and its AIDL interfaces are looked up by name and by binder descriptor.
-keep class io.github.libxposed.service.** { *; }

# The entry class is listed in META-INF/xposed/java_init.list; all hook code runs in host processes.
-keep class com.alfred.wearbridge.hook.** { *; }

# Keep the entry list in sync if R8 ever renames the class.
-adaptresourcefilecontents META-INF/xposed/java_init.list

# Methods hooked inside the module itself: must not be inlined or removed
-keep class com.alfred.wearbridge.core.ModuleStatus { *; }

# Out-of-process uid-2000 live camera preview daemon invoked by class name via app_process
-keep class com.alfred.wearbridge.data.camera.CameraPreviewStreamerMain {
    public static void main(java.lang.String[]);
}
