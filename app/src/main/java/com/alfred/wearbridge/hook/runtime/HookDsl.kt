package com.alfred.wearbridge.hook.runtime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Process
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.ipc.BridgeSenderValidator
import com.alfred.wearbridge.core.ipc.SenderValidationResult
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Concise declarative helpers for common hook patterns and receiver registration. */
internal object HookDsl {

    /** Replaces a static 0-arg boolean/Boolean method with a constant [value]. */
    fun hookStaticBool(
        cl: ClassLoader,
        className: String,
        methodName: String,
        value: Boolean,
    ): Method? {
        val cls = Reflect.loadClassOrNull(className, cl) ?: return null
        val method = Reflect.findMatchingMethod(cls) {
            it.name == methodName &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                Reflect.isBooleanType(it.returnType)
        } ?: return null
        HookRuntime.hook(method).intercept { value }
        return method
    }

    /**
     * Replaces a 0-arg boolean/Boolean method (static or instance, e.g. Kotlin `object` / `Companion`)
     * with a constant [value].
     */
    fun hookNoArgBool(
        cl: ClassLoader,
        className: String,
        methodName: String,
        value: Boolean,
    ): Method? {
        val method = findNoArgBool(cl, className, methodName) ?: return null
        HookRuntime.hook(method).intercept { value }
        return method
    }

    /** Finds a 0-arg boolean/Boolean method (static or instance) on [className]. */
    fun findNoArgBool(cl: ClassLoader, className: String, methodName: String): Method? {
        val cls = Reflect.loadClassOrNull(className, cl) ?: return null
        return Reflect.findMatchingMethod(cls) {
            it.name == methodName &&
                it.parameterCount == 0 &&
                Reflect.isBooleanType(it.returnType)
        }
    }

    /** Finds a static 0-arg method on [className]. */
    fun findStaticNoArg(cl: ClassLoader, className: String, methodName: String): Method? {
        val cls = Reflect.loadClassOrNull(className, cl) ?: return null
        return Reflect.findMatchingMethod(cls) {
            Modifier.isStatic(it.modifiers) &&
                it.name == methodName &&
                it.parameterCount == 0
        }
    }

    /** Runs the original method, then returns `true` when [isEnabled] holds. */
    fun hookForceTrueWhen(method: Method, isEnabled: () -> Boolean) {
        HookRuntime.hook(method).intercept { chain ->
            val result = chain.proceed()
            if (isEnabled()) true else result
        }
    }

    /** Runs the original method, then overrides its return value with [value]. */
    fun hookProceedThenReturn(method: Method, value: Any?) {
        HookRuntime.hook(method).intercept { chain ->
            chain.proceed()
            value
        }
    }

    /** Registers a sender-authenticated dynamically exported receiver (minSdk 34+). */
    fun registerExportedReceiver(
        context: Context,
        action: String,
        logLabel: String,
        allowedPackages: Set<String> = setOf(PackageNames.MODULE),
        allowSelf: Boolean = false,
        allowPrivilegedShell: Boolean = false,
        onReceive: (Context?, Intent?) -> Unit,
    ) {
        registerExportedReceiverHandle(
            context = context,
            filter = IntentFilter(action),
            logLabel = logLabel,
            allowedPackages = allowedPackages,
            allowSelf = allowSelf,
            allowPrivilegedShell = allowPrivilegedShell,
        ) { _, ctx, intent ->
            onReceive(ctx, intent)
        }
    }

    /**
     * Registers a sender-authenticated dynamically exported receiver and returns the handle so
     * managed hook units can unregister it cleanly upon circuit-breaker rollback.
     */
    fun registerExportedReceiverHandle(
        context: Context,
        action: String,
        logLabel: String,
        allowedPackages: Set<String> = setOf(PackageNames.MODULE),
        allowSelf: Boolean = false,
        allowPrivilegedShell: Boolean = false,
        onReceive: (Context?, Intent?) -> Unit,
    ): BroadcastReceiver? = registerExportedReceiverHandle(
        context = context,
        filter = IntentFilter(action),
        logLabel = logLabel,
        allowedPackages = allowedPackages,
        allowSelf = allowSelf,
        allowPrivilegedShell = allowPrivilegedShell,
    ) { _, ctx, intent ->
        onReceive(ctx, intent)
    }

    /**
     * Multi-action / `goAsync()`-capable sender-authenticated dynamically exported receiver.
     *
     * Verifies `sentFromUid` / `sentFromPackage` synchronously inside `onReceive()` before
     * invoking [onReceive].
     */
    fun registerExportedReceiverHandle(
        context: Context,
        filter: IntentFilter,
        logLabel: String,
        allowedPackages: Set<String> = setOf(PackageNames.MODULE),
        allowSelf: Boolean = false,
        allowPrivilegedShell: Boolean = false,
        onReceive: (BroadcastReceiver, Context?, Intent?) -> Unit,
    ): BroadcastReceiver? {
        val appContext = context.applicationContext ?: context
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val pm = (ctx?.applicationContext ?: appContext).packageManager
                val verdict = BridgeSenderValidator.validate(
                    sentFromUid = sentFromUid,
                    sentFromPackage = sentFromPackage,
                    allowedPackages = allowedPackages,
                    resolvePackageUid = { pkg ->
                        try {
                            pm.getPackageUid(pkg, 0)
                        } catch (_: Throwable) {
                            null
                        }
                    },
                    selfUid = Process.myUid(),
                    allowSelf = allowSelf,
                    allowPrivilegedShell = allowPrivilegedShell,
                )
                if (verdict is SenderValidationResult.Rejected) {
                    HookLog.i("rejected $logLabel broadcast (${intent?.action}): ${verdict.reason}")
                    return
                }
                onReceive(this, ctx, intent)
            }
        }
        return try {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            receiver
        } catch (t: Throwable) {
            HookLog.e("register $logLabel receiver failed", t)
            null
        }
    }
}
