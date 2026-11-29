package com.alfred.wearbridge.hook

import android.content.SharedPreferences
import android.util.Log
import com.alfred.wearbridge.core.SyncConfig
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Executable
import java.lang.reflect.Method

/** The package/process a hook is being installed into. */
class HookTarget(
    val packageName: String,
    val processName: String,
    val classLoader: ClassLoader,
)

/**
 * Process-wide state of the loaded module.
 *
 * The libxposed API gives the entry class the [XposedModule] instance; the hook objects in this
 * package and in `extra/` are singletons, so they reach it through here.
 */
internal object HookRuntime {
    private const val TAG = "WearBridge"

    @Volatile
    private lateinit var module: XposedModule

    @Volatile
    var processName: String = ""
        private set

    fun attach(m: XposedModule, process: String) {
        module = m
        processName = process
    }

    fun hook(origin: Executable): XposedInterface.HookBuilder = module.hook(origin)

    fun remotePreferences(): SharedPreferences =
        module.getRemotePreferences(SyncConfig.PREFS_NAME)

    /** Runs the original method, skipping every hook (legacy `XposedBridge.invokeOriginalMethod`). */
    fun invokeOriginal(method: Method, receiver: Any?, vararg args: Any?): Any? =
        module.getInvoker(method)
            .setType(XposedInterface.Invoker.Type.ORIGIN)
            .invoke(receiver, *args)

    fun log(msg: String) {
        if (::module.isInitialized) module.log(Log.INFO, TAG, msg) else Log.i(TAG, msg)
    }

    fun logError(msg: String, t: Throwable? = null) {
        if (::module.isInitialized) module.log(Log.ERROR, TAG, msg, t)
        else Log.e(TAG, msg, t)
    }
}
