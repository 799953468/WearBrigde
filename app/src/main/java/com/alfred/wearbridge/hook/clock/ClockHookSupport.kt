package com.alfred.wearbridge.hook.clock

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.ipc.BridgeBroadcasts
import com.alfred.wearbridge.hook.runtime.HookCapabilities
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.lang.reflect.Proxy
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared runtime helpers for the Timer, World Clock, and Calendar hooks.
 */
internal object ClockHookSupport {

    val ALLOWED_BRIDGE_CALLERS: Set<String> = PackageNames.PLUGIN_PACKAGES.toSet() + setOf(
        PackageNames.MODULE,
        PackageNames.DESKCLOCK,
    )

    fun isFeatureEnabled(key: String, defaultValue: Boolean = true): Boolean =
        runOrNull { HookRuntime.remotePreferences().getBoolean(key, defaultValue) } ?: defaultValue

    fun resolveCurrentApplication(): Application? = runOrNull {
        val activityThreadCls = Class.forName("android.app.ActivityThread")
        Reflect.callStaticMethod(activityThreadCls, "currentApplication") as? Application
    }

    /**
     * Runs [onReady] once an [Application] instance is available, whether `install(target)` was
     * invoked before `Application.onCreate()` (during `onPackageReady`) or afterwards.
     */
    fun onApplicationReady(label: String, onReady: (Application) -> Unit) {
        val delivered = AtomicBoolean(false)
        val existing = resolveCurrentApplication()
        if (existing != null && delivered.compareAndSet(false, true)) {
            safely("$label immediate app ready") { onReady(existing) }
            return
        }
        val onCreate = runOrNull { Application::class.java.getDeclaredMethod("onCreate") } ?: return
        safely("hook Application.onCreate for $label") {
            HookRuntime.hook(onCreate).intercept { chain ->
                val result = chain.proceed()
                val app = chain.thisObject as? Application
                if (app != null && delivered.compareAndSet(false, true)) {
                    safely("$label post-onCreate app ready") { onReady(app) }
                }
                result
            }
        }
    }

    fun callDeskClockBridge(
        context: Context,
        method: String,
        arg: String? = null,
        extras: Bundle? = null,
    ): Bundle? {
        val target = HookCapabilities.resolveClockBridge(context) ?: return null
        return try {
            context.contentResolver.call(
                Uri.parse(target.bridgeUri),
                method,
                arg,
                extras,
            )
        } catch (t: Throwable) {
            HookLog.e(
                "clock bridge IPC call failed ($method, authority=${target.authority}): " +
                    "ensure ${target.packageName} is in LSPosed scope",
                t,
            )
            null
        }
    }

    fun sendToPlugins(
        context: Context,
        action: String,
        highPriority: Boolean = false,
        extras: Intent.() -> Unit = {},
    ) {
        for (pluginPkg in PackageNames.PLUGIN_PACKAGES) {
            safely("send DeskClock broadcast $action -> $pluginPkg") {
                val intent = Intent(action).apply {
                    setPackage(pluginPkg)
                    if (highPriority) {
                        addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    }
                    extras()
                }
                BridgeBroadcasts.send(context, intent)
            }
        }
    }

    fun dispatchBroadcastAsync(
        executor: ExecutorService,
        pendingResult: BroadcastReceiver.PendingResult,
        label: String,
        block: () -> Unit,
    ) {
        try {
            executor.execute {
                try {
                    safely(label, block)
                } finally {
                    ignoreErrors { pendingResult.finish() }
                }
            }
        } catch (t: Throwable) {
            HookLog.e("$label dispatch failed", t)
            ignoreErrors { pendingResult.finish() }
        }
    }

    fun createTaskSuccessListener(
        cl: ClassLoader,
        listenerInterface: Class<*>,
        label: String,
    ): Any = Proxy.newProxyInstance(cl, arrayOf(listenerInterface)) { proxy, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> "WearBridgeClockTaskListener($label)"
            "onSuccess" -> {
                HookLog.i("$label delivered result=${args?.firstOrNull()}")
                null
            }
            else -> null
        }
    }
}
