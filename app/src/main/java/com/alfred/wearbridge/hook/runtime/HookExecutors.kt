package com.alfred.wearbridge.hook.runtime

import android.app.Application
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Shared lazy per-process thread pools and single-shot `Application.onCreate` hook bus for
 * hooked host processes.
 *
 * Replaces 8+ eager per-hook `Executors.newSingleThread*` instances inside the watch plugin
 * process with 3 lazily initialized daemon threads while keeping blocking file/APK transfers
 * isolated on [transferWorker] so fast alarm/timer/camera callbacks are never starved.
 */
internal object HookExecutors {

    val worker: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "WearBridge-HookWorker").apply { isDaemon = true }
        }
    }

    val scheduler: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "WearBridge-HookSched").apply { isDaemon = true }
        }
    }

    val transferWorker: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "WearBridge-HookTransfer").apply { isDaemon = true }
        }
    }
}

/**
 * Process-wide coalescer for `Application.onCreate()` callbacks shared by `HookEntry` and
 * `HookOrchestrator`, ensuring `Application.onCreate` is hooked at most once per host process
 * and unhooked immediately after the `Application` instance is created.
 */
internal object AppCreateBus {
    private val hooked = AtomicBoolean(false)
    private val deliveredApp = AtomicReference<Application?>(null)
    private val listeners = CopyOnWriteArrayList<(Application) -> Unit>()
    private val hookHandle = AtomicReference<XposedInterface.HookHandle?>(null)

    fun whenCreated(onReady: (Application) -> Unit) {
        deliveredApp.get()?.let { existing ->
            safely("AppCreateBus immediate deliver") { onReady(existing) }
            return
        }
        listeners.add(onReady)
        // Re-check in case Application.onCreate finished racing with listeners.add().
        deliveredApp.get()?.let { existing ->
            if (listeners.remove(onReady)) {
                safely("AppCreateBus race deliver") { onReady(existing) }
            }
            return
        }
        if (hooked.compareAndSet(false, true)) {
            val onCreate = runOrNull { Application::class.java.getDeclaredMethod("onCreate") } ?: return
            val handle = runOrNull {
                HookRuntime.hook(onCreate).intercept { chain ->
                    val result = chain.proceed()
                    val app = chain.thisObject as? Application
                    if (app != null && deliveredApp.compareAndSet(null, app)) {
                        ignoreErrors { hookHandle.getAndSet(null)?.unhook() }
                        val pending = ArrayList(listeners)
                        listeners.clear()
                        for (cb in pending) {
                            safely("AppCreateBus callback") { cb(app) }
                        }
                    }
                    result
                }
            }
            if (handle != null) {
                if (deliveredApp.get() != null) {
                    ignoreErrors { handle.unhook() }
                } else {
                    hookHandle.set(handle)
                }
            }
        }
    }
}
