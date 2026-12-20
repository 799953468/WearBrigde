package com.alfred.wearbridge.hook.runtime

import android.content.SharedPreferences
import android.os.ParcelFileDescriptor
import android.util.Log
import com.alfred.wearbridge.core.compat.CompatIndexKeys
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

    /**
     * Builds a hook with explicit `ExceptionMode.DEFAULT` (never `PROTECTIVE`) so host exceptions
     * thrown inside `chain.proceed()` propagate untouched to host callers while managed hook
     * wrappers isolate WearBridge-side faults.
     */
    fun hook(
        origin: Executable,
        id: String?,
        priority: Int = XposedInterface.PRIORITY_DEFAULT,
    ): XposedInterface.HookBuilder = requireModule().hook(origin)
        .setPriority(priority)
        .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
        .apply {
            if (!id.isNullOrBlank()) {
                setId(id)
            }
        }

    fun remotePreferences(): SharedPreferences =
        requireModule().getRemotePreferences(SyncConfig.PREFS_NAME)

    fun remotePreferencesOrNull(group: String): SharedPreferences? = runOrNull {
        module?.getRemotePreferences(group)
    }

    fun compatIndexPrefs(): SharedPreferences? =
        remotePreferencesOrNull(CompatIndexKeys.PREFS_NAME)

    fun openRemoteFileOrNull(name: String): ParcelFileDescriptor? = runOrNull {
        module?.openRemoteFile(name)
    }

    /** Invokes the unhooked original implementation of [method]. */
    fun invokeOriginal(method: Method, receiver: Any?, vararg args: Any?): Any? =
        requireModule().getInvoker(method)
            .setType(XposedInterface.Invoker.Type.ORIGIN)
            .invoke(receiver, *args)

    fun log(msg: String) {
        val m = module
        if (m != null) {
            m.log(Log.INFO, PackageNames.LOG_TAG, msg)
        } else {
            ignoreErrors { Log.i(PackageNames.LOG_TAG, msg) }
        }
    }

    fun logError(msg: String, t: Throwable? = null) {
        val m = module
        if (m != null) {
            m.log(Log.ERROR, PackageNames.LOG_TAG, msg, t)
        } else {
            ignoreErrors { Log.e(PackageNames.LOG_TAG, msg, t) }
        }
    }

    private fun requireModule(): XposedModule =
        module ?: error("HookRuntime is not attached to XposedModule")
}
