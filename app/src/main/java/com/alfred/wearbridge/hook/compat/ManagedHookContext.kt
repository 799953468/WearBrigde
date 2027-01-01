package com.alfred.wearbridge.hook.compat

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.alfred.wearbridge.core.compat.BreakerOutcome
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.compat.CircuitBreakerEngine
import com.alfred.wearbridge.core.compat.FailOpenMode
import com.alfred.wearbridge.core.compat.HookUnitSpec
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Constructor
import java.lang.reflect.Executable
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Handle returned for every installed managed hook so circuit-breaker trips can unhook atomically. */
internal interface ManagedHookHandle {
    fun unhook()
}

/** Pure-JVM abstraction over libxposed's `Chain` for managed hook callbacks and unit tests. */
internal interface HookChainInvocation {
    val thisObject: Any?
    val args: List<Any?>
    fun proceed(): Any?
    fun proceedWith(vararg newArgs: Any?): Any?
}

/** Pluggable hook installation backend (live libxposed API 102 or fake JVM test backend). */
internal fun interface HookBackend {
    fun installHook(
        origin: Executable,
        id: String,
        priority: Int,
        interceptor: (HookChainInvocation) -> Any?,
    ): ManagedHookHandle
}

/** Live libxposed API 102 backend using `ExceptionMode.DEFAULT` and `HookHandle.unhook()`. */
internal object XposedHookBackend : HookBackend {
    override fun installHook(
        origin: Executable,
        id: String,
        priority: Int,
        interceptor: (HookChainInvocation) -> Any?,
    ): ManagedHookHandle {
        val handle = HookRuntime.hook(origin, id = id, priority = priority).intercept { chain ->
            val wrapped = object : HookChainInvocation {
                override val thisObject: Any? get() = chain.thisObject
                override val args: List<Any?> get() = chain.args
                override fun proceed(): Any? = chain.proceed()
                override fun proceedWith(vararg newArgs: Any?): Any? = chain.proceed(newArgs)
            }
            interceptor(wrapped)
        }
        return object : ManagedHookHandle {
            override fun unhook() {
                handle.unhook()
            }
        }
    }
}

/**
 * Per-unit execution context supplied to every migrated [ManagedHookModule].
 *
 * Provides typed accessors over pre-bound [BoundPointMembers], circuit-breaker-protected hook
 * installation with automatic `HookHandle` tracking, and lifecycle-managed receiver registration.
 */
internal interface ResolvedHookContext {
    val target: HookTarget
    val unitSpec: HookUnitSpec
    val app: Application?
    val allowRuntimeProbeOnly: Boolean
    val usingFallback: Boolean
    val installedHookCount: Int

    fun requireMethod(pointId: String): Method
    fun optionalMethod(pointId: String): Method?
    fun allMethods(pointId: String): List<Method>
    fun requireCtor(pointId: String): Constructor<*>
    fun optionalCtor(pointId: String): Constructor<*>?
    fun requireField(pointId: String): Field
    fun optionalField(pointId: String): Field?
    fun requireClass(pointId: String): Class<*>
    fun optionalClass(pointId: String): Class<*>?
    fun callerAllowlist(pointId: String): Set<String>

    /**
     * Hooks all bound method(s)/constructor(s) under [pointId] with circuit-breaker protection,
     * host-exception passthrough, and automatic handle tracking for atomic rollback.
     */
    fun hook(
        pointId: String,
        priority: Int = XposedInterface.PRIORITY_DEFAULT,
        failOpenMode: FailOpenMode? = null,
        onBefore: ((HookChainInvocation) -> CircuitBreakerEngine.BeforeResult<Any?>)? = null,
        onAfter: ((HookChainInvocation, Any?) -> Any?)? = null,
        onFaultFallback: ((HookChainInvocation, Throwable) -> Any?)? = null,
    ): List<ManagedHookHandle>

    /**
     * Hooks an explicitly resolved [Executable] (used by `allowInProcessFallback` or
     * `RUNTIME_PROBE` paths) under the same circuit breaker and atomic rollback lifecycle.
     */
    fun hookExecutable(
        pointId: String,
        origin: Executable,
        priority: Int = XposedInterface.PRIORITY_DEFAULT,
        failOpenMode: FailOpenMode? = null,
        onBefore: ((HookChainInvocation) -> CircuitBreakerEngine.BeforeResult<Any?>)? = null,
        onAfter: ((HookChainInvocation, Any?) -> Any?)? = null,
        onFaultFallback: ((HookChainInvocation, Throwable) -> Any?)? = null,
    ): ManagedHookHandle

    /** Registers an exported receiver tracked for automatic unregistration on unit rollback. */
    fun registerReceiver(
        context: Context,
        action: String,
        logLabel: String,
        allowedPackages: Set<String> = setOf(PackageNames.MODULE),
        allowSelf: Boolean = false,
        allowPrivilegedShell: Boolean = false,
        onReceive: (Context?, Intent?) -> Unit,
    ): BroadcastReceiver?

    /** Registers a multi-action exported receiver tracked for automatic unregistration on rollback. */
    fun registerReceiver(
        context: Context,
        filter: IntentFilter,
        logLabel: String,
        allowedPackages: Set<String> = setOf(PackageNames.MODULE),
        allowSelf: Boolean = false,
        allowPrivilegedShell: Boolean = false,
        onRollback: (() -> Unit)? = null,
        onReceive: (BroadcastReceiver, Context?, Intent?) -> Unit,
    ): BroadcastReceiver?
}

/**
 * Per-`(packageName, unitId)` resource ledger shared across `EARLY` and `AFTER_APP_CREATE` phases
 * for [InstallPhase.BOTH] units so `rollbackAll()` atomically unhooks handles and unregisters
 * receivers installed in BOTH phases.
 */
internal class UnitResourceTracker {
    private val handles = CopyOnWriteArrayList<ManagedHookHandle>()
    private val receivers = CopyOnWriteArrayList<Pair<Context, BroadcastReceiver>>()
    private val rollbackCallbacks = CopyOnWriteArrayList<() -> Unit>()
    private val hookCount = AtomicInteger(0)

    val installedHookCount: Int
        get() = hookCount.get()

    fun addHandle(handle: ManagedHookHandle) {
        handles.add(handle)
        hookCount.incrementAndGet()
    }

    fun addReceiver(context: Context, receiver: BroadcastReceiver, onRollback: (() -> Unit)? = null) {
        receivers.add(context to receiver)
        if (onRollback != null) {
            rollbackCallbacks.add(onRollback)
        }
    }

    /** Unhooks all tracked handles and unregisters all tracked receivers idempotently. */
    fun rollbackAll() {
        val pendingHandles = ArrayList(handles)
        handles.clear()
        for (handle in pendingHandles) {
            ignoreErrors { handle.unhook() }
        }
        val pendingReceivers = ArrayList(receivers)
        receivers.clear()
        for ((ctx, receiver) in pendingReceivers) {
            ignoreErrors { ctx.unregisterReceiver(receiver) }
        }
        val pendingCallbacks = ArrayList(rollbackCallbacks)
        rollbackCallbacks.clear()
        for (cb in pendingCallbacks) {
            ignoreErrors { cb() }
        }
    }
}

internal class ManagedHookContextImpl(
    override val target: HookTarget,
    override val unitSpec: HookUnitSpec,
    override val app: Application?,
    override val allowRuntimeProbeOnly: Boolean,
    override val usingFallback: Boolean,
    private val boundPoints: Map<String, BoundPointMembers>,
    private val resetGen: Int,
    private val breaker: CircuitBreakerEngine,
    private val reporter: HookCompatReporter,
    private val hookBackend: HookBackend = XposedHookBackend,
    private val resourceTracker: UnitResourceTracker = UnitResourceTracker(),
) : ResolvedHookContext {

    override val installedHookCount: Int
        get() = resourceTracker.installedHookCount

    override fun requireMethod(pointId: String): Method =
        optionalMethod(pointId) ?: throw NoSuchMethodException("${unitSpec.unitId}.$pointId")

    override fun optionalMethod(pointId: String): Method? =
        boundPoints[pointId]?.methods?.firstOrNull()

    override fun allMethods(pointId: String): List<Method> =
        boundPoints[pointId]?.methods.orEmpty()

    override fun requireCtor(pointId: String): Constructor<*> =
        optionalCtor(pointId) ?: throw NoSuchMethodException("${unitSpec.unitId}.$pointId.<init>")

    override fun optionalCtor(pointId: String): Constructor<*>? =
        boundPoints[pointId]?.constructors?.firstOrNull()

    override fun requireField(pointId: String): Field =
        optionalField(pointId) ?: throw NoSuchFieldException("${unitSpec.unitId}.$pointId")

    override fun optionalField(pointId: String): Field? =
        boundPoints[pointId]?.fields?.firstOrNull()

    override fun requireClass(pointId: String): Class<*> =
        optionalClass(pointId) ?: throw ClassNotFoundException("${unitSpec.unitId}.$pointId")

    override fun optionalClass(pointId: String): Class<*>? =
        boundPoints[pointId]?.classes?.firstOrNull()

    override fun callerAllowlist(pointId: String): Set<String> =
        boundPoints[pointId]?.classNames.orEmpty()

    override fun hook(
        pointId: String,
        priority: Int,
        failOpenMode: FailOpenMode?,
        onBefore: ((HookChainInvocation) -> CircuitBreakerEngine.BeforeResult<Any?>)?,
        onAfter: ((HookChainInvocation, Any?) -> Any?)?,
        onFaultFallback: ((HookChainInvocation, Throwable) -> Any?)?,
    ): List<ManagedHookHandle> {
        val bound = boundPoints[pointId] ?: return emptyList()
        val executables: List<Executable> = buildList {
            addAll(bound.methods)
            addAll(bound.constructors)
        }
        return executables.map { exec ->
            hookExecutable(
                pointId = pointId,
                origin = exec,
                priority = priority,
                failOpenMode = failOpenMode,
                onBefore = onBefore,
                onAfter = onAfter,
                onFaultFallback = onFaultFallback,
            )
        }
    }

    override fun hookExecutable(
        pointId: String,
        origin: Executable,
        priority: Int,
        failOpenMode: FailOpenMode?,
        onBefore: ((HookChainInvocation) -> CircuitBreakerEngine.BeforeResult<Any?>)?,
        onAfter: ((HookChainInvocation, Any?) -> Any?)?,
        onFaultFallback: ((HookChainInvocation, Throwable) -> Any?)?,
    ): ManagedHookHandle {
        val effectiveFailOpen = failOpenMode
            ?: unitSpec.points.firstOrNull { it.pointId == pointId }?.failOpenMode
            ?: FailOpenMode.PROCEED_ORIGINAL
        val hookId = "${unitSpec.unitId}:$pointId"

        val handle = hookBackend.installHook(origin, hookId, priority) { chain ->
            breaker.executeManaged(
                unitId = unitSpec.unitId,
                pointId = pointId,
                resetGen = resetGen,
                policy = unitSpec.breakerPolicy,
                failOpenMode = effectiveFailOpen,
                proceed = { chain.proceed() },
                onBefore = onBefore?.let { cb -> { cb(chain) } },
                onAfter = onAfter?.let { cb -> { res -> cb(chain, res) } },
                onFaultFallback = onFaultFallback?.let { fb -> { err -> fb(chain, err) } },
                onTrip = { outcome -> onUnitTripped(outcome) },
            )
        }
        resourceTracker.addHandle(handle)
        return handle
    }

    override fun registerReceiver(
        context: Context,
        action: String,
        logLabel: String,
        allowedPackages: Set<String>,
        allowSelf: Boolean,
        allowPrivilegedShell: Boolean,
        onReceive: (Context?, Intent?) -> Unit,
    ): BroadcastReceiver? {
        val appCtx = context.applicationContext ?: context
        val receiver = HookDsl.registerExportedReceiverHandle(
            context = appCtx,
            action = action,
            logLabel = logLabel,
            allowedPackages = allowedPackages,
            allowSelf = allowSelf,
            allowPrivilegedShell = allowPrivilegedShell,
            onReceive = onReceive,
        ) ?: return null
        resourceTracker.addReceiver(appCtx, receiver)
        return receiver
    }

    override fun registerReceiver(
        context: Context,
        filter: IntentFilter,
        logLabel: String,
        allowedPackages: Set<String>,
        allowSelf: Boolean,
        allowPrivilegedShell: Boolean,
        onRollback: (() -> Unit)?,
        onReceive: (BroadcastReceiver, Context?, Intent?) -> Unit,
    ): BroadcastReceiver? {
        val appCtx = context.applicationContext ?: context
        val receiver = HookDsl.registerExportedReceiverHandle(
            context = appCtx,
            filter = filter,
            logLabel = logLabel,
            allowedPackages = allowedPackages,
            allowSelf = allowSelf,
            allowPrivilegedShell = allowPrivilegedShell,
            onReceive = onReceive,
        ) ?: return null
        resourceTracker.addReceiver(appCtx, receiver, onRollback)
        return receiver
    }

    /** Atomically unhooks all installed handles and unregisters all receivers owned by this unit. */
    fun rollbackAll() {
        resourceTracker.rollbackAll()
    }

    private fun onUnitTripped(outcome: BreakerOutcome) {
        HookLog.e(
            "circuit breaker tripped for ${unitSpec.unitId} " +
                "(${outcome.severity}, count=${outcome.failureCount}): ${outcome.faultPayload.errorClass}",
        )
        rollbackAll()
        reporter.reportRuntimeFault(
            packageName = target.packageName,
            processName = target.processName,
            fastKey = target.fastKey,
            fault = outcome.faultPayload,
        )
    }
}
