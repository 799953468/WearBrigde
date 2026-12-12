package com.alfred.wearbridge.hook.runtime

import android.content.SharedPreferences
import android.util.Log
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Executable
import java.lang.reflect.Method

/**
 * Process-wide holder for the libxposed [XposedModule] instance provided to [com.alfred.wearbridge.hook.HookEntry].
 */
internal object HookRuntime {
    @Volatile
    private var module: XposedModule? = null

    @Volatile
    var processName: String = ""
        private set

    fun attach(xposedModule: XposedModule, process: String) {
        module = xposedModule
        processName = process
    }

    fun hook(origin: Executable): XposedInterface.HookBuilder = requireModule().hook(origin)

    fun remotePreferences(): SharedPreferences =
        requireModule().getRemotePreferences(SyncConfig.PREFS_NAME)

    /** Invokes the unhooked original implementation of [method]. */
    fun invokeOriginal(method: Method, receiver: Any?, vararg args: Any?): Any? =
        requireModule().getInvoker(method)
            .setType(XposedInterface.Invoker.Type.ORIGIN)
            .invoke(receiver, *args)

    fun log(msg: String) {
        val m = module
        if (m != null) m.log(Log.INFO, PackageNames.LOG_TAG, msg) else Log.i(PackageNames.LOG_TAG, msg)
    }

    fun logError(msg: String, t: Throwable? = null) {
        val m = module
        if (m != null) {
            m.log(Log.ERROR, PackageNames.LOG_TAG, msg, t)
        } else {
            Log.e(PackageNames.LOG_TAG, msg, t)
        }
    }

    private fun requireModule(): XposedModule =
        module ?: error("HookRuntime is not attached to XposedModule")
}
