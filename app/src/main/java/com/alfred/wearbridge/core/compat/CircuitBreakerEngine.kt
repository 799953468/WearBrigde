package com.alfred.wearbridge.core.compat

import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException

/** Classification of a throwable caught inside WearBridge hook code. */
enum class FaultSeverity {
    /** Install-time hook failure -> immediate trip + atomic unit rollback. */
    INSTALL_FATAL,

    /** Linkage/binary incompatibility in hook body (`NoSuchMethodError`, etc.) -> threshold 1. */
    LINKAGE_FATAL,

    /** Signature/type drift in hook body (`ClassCastException`, `IllegalArgumentException`) -> threshold 2. */
    STRUCTURAL_FATAL,

    /** Unexpected hook-body logic exception (`NullPointerException`, etc.) -> threshold 5, reset on success. */
    LOGIC_FAULT,

    /** Transient or host-expected condition (`SQLiteDatabaseLockedException`, `SecurityException`, etc.) -> NEVER trips. */
    TRANSIENT_IGNORED,
}

/** Outcome of feeding a WearBridge hook fault into [CircuitBreakerEngine]. */
data class BreakerOutcome(
    val trippedNow: Boolean,
    val alreadyTripped: Boolean,
    val severity: FaultSeverity,
    val failureCount: Int,
    val faultPayload: RuntimeFaultPayload,
)

/**
 * Pure-JVM, thread-safe runtime circuit breaker for WearBridge hook units.
 *
 * Key safety guarantees:
 * 1. **Strict host-vs-hook exception separation**: [executeManaged] runs `proceed()` outside the
 *    hook-body catch block so exceptions thrown by original host app methods propagate untouched
 *    to the host caller and are NEVER counted as WearBridge hook faults.
 * 2. **Transient exception whitelist**: `SQLiteDatabaseLockedException`, `TimeoutException`,
 *    `DeadObjectException`, `RemoteException`, `SecurityException`, `IOException`,
 *    `InterruptedException`, and `OutOfMemoryError` never trip the circuit breaker.
 * 3. **Fail-open semantics**: Supports both [FailOpenMode.PROCEED_ORIGINAL] and
 *    [FailOpenMode.CUSTOM_FALLBACK] (for synthetic `ContentProvider.call` hooks).
 */
class CircuitBreakerEngine(
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private class UnitState {
        var tripped: Boolean = false
        val structuralTimestamps = ArrayDeque<Long>()
        val logicTimestamps = ArrayDeque<Long>()
        var installFailures: Int = 0
        var linkageFailures: Int = 0
    }

    private val states = ConcurrentHashMap<String, UnitState>()

    fun isTripped(unitId: String): Boolean = states[unitId]?.let { state ->
        synchronized(state) { state.tripped }
    } == true

    fun recordSuccess(
        unitId: String,
        policy: CircuitBreakerPolicy = CircuitBreakerPolicy.DEFAULT,
    ) {
        if (!policy.resetOnSuccess) return
        val state = states[unitId] ?: return
        synchronized(state) {
            if (!state.tripped) {
                state.logicTimestamps.clear()
            }
        }
    }

    fun recordFault(
        unitId: String,
        pointId: String?,
        phase: FaultPhase,
        throwable: Throwable,
        resetGen: Int = 0,
        policy: CircuitBreakerPolicy = CircuitBreakerPolicy.DEFAULT,
    ): BreakerOutcome {
        val unwrapped = unwrapTarget(throwable)
        val severity = classifyException(unwrapped, phase)
        val now = clockMs()
        val state = states.computeIfAbsent(unitId) { UnitState() }

        var trippedNow = false
        var alreadyTripped: Boolean
        var failureCount = 0

        synchronized(state) {
            alreadyTripped = state.tripped
            if (!alreadyTripped) {
                when (severity) {
                    FaultSeverity.TRANSIENT_IGNORED -> {
                        failureCount = 0
                    }
                    FaultSeverity.INSTALL_FATAL -> {
                        state.installFailures++
                        failureCount = state.installFailures
                        if (failureCount >= policy.installFailureThreshold) {
                            state.tripped = true
                            trippedNow = true
                        }
                    }
                    FaultSeverity.LINKAGE_FATAL -> {
                        state.linkageFailures++
                        failureCount = state.linkageFailures
                        if (failureCount >= policy.linkageFatalThreshold) {
                            state.tripped = true
                            trippedNow = true
                        }
                    }
                    FaultSeverity.STRUCTURAL_FATAL -> {
                        pruneWindow(state.structuralTimestamps, now, policy.windowMs)
                        state.structuralTimestamps.addLast(now)
                        failureCount = state.structuralTimestamps.size
                        if (failureCount >= policy.structuralFatalThreshold) {
                            state.tripped = true
                            trippedNow = true
                        }
                    }
                    FaultSeverity.LOGIC_FAULT -> {
                        pruneWindow(state.logicTimestamps, now, policy.windowMs)
                        state.logicTimestamps.addLast(now)
                        failureCount = state.logicTimestamps.size
                        if (failureCount >= policy.logicFailureThreshold) {
                            state.tripped = true
                            trippedNow = true
                        }
                    }
                }
            }
        }

        val payload = RuntimeFaultPayload(
            unitId = unitId,
            pointId = pointId,
            phase = phase,
            tripped = trippedNow || alreadyTripped,
            errorClass = unwrapped.javaClass.name,
            errorMessage = (unwrapped.message ?: unwrapped.javaClass.simpleName).take(256),
            stackTop = formatStackTop(unwrapped),
            failureCount = failureCount,
            resetGen = resetGen,
        )
        return BreakerOutcome(
            trippedNow = trippedNow,
            alreadyTripped = alreadyTripped,
            severity = severity,
            failureCount = failureCount,
            faultPayload = payload,
        )
    }

    /**
     * Executes a managed hook invocation with strict host-vs-hook exception separation:
     * - [proceed] exceptions are ALWAYS rethrown untouched to the host caller (never recorded).
     * - [onBefore] / [onAfter] exceptions are caught, classified, recorded, and handled via
     *   [failOpenMode] (`PROCEED_ORIGINAL` or `CUSTOM_FALLBACK`).
     * - If the fault trips the breaker, [onTrip] is invoked exactly once (e.g. to call
     *   `HookHandle.unhook()` on all handles of the unit and emit `RUNTIME_FAULT`).
     */
    fun <R> executeManaged(
        unitId: String,
        pointId: String,
        resetGen: Int = 0,
        policy: CircuitBreakerPolicy = CircuitBreakerPolicy.DEFAULT,
        failOpenMode: FailOpenMode = FailOpenMode.PROCEED_ORIGINAL,
        proceed: () -> R,
        onBefore: (() -> BeforeResult<R>)? = null,
        onAfter: ((R) -> R)? = null,
        onFaultFallback: ((Throwable) -> R)? = null,
        onTrip: ((BreakerOutcome) -> Unit)? = null,
    ): R {
        if (isTripped(unitId)) {
            return proceed()
        }

        if (onBefore != null) {
            val beforeOutcome = try {
                onBefore()
            } catch (t: Throwable) {
                val outcome = recordFault(unitId, pointId, FaultPhase.INVOCATION, t, resetGen, policy)
                if (outcome.trippedNow) onTrip?.invoke(outcome)
                return applyFailOpen(failOpenMode, t, proceed, onFaultFallback)
            }
            if (beforeOutcome is BeforeResult.ShortCircuit<R>) {
                recordSuccess(unitId, policy)
                return beforeOutcome.value
            }
        }

        // Host original execution: NEVER catch host exceptions into the circuit breaker!
        val originalResult = proceed()

        if (onAfter == null) {
            recordSuccess(unitId, policy)
            return originalResult
        }

        return try {
            val replaced = onAfter(originalResult)
            recordSuccess(unitId, policy)
            replaced
        } catch (t: Throwable) {
            val outcome = recordFault(unitId, pointId, FaultPhase.INVOCATION, t, resetGen, policy)
            if (outcome.trippedNow) onTrip?.invoke(outcome)
            when (failOpenMode) {
                FailOpenMode.PROCEED_ORIGINAL -> originalResult
                FailOpenMode.CUSTOM_FALLBACK ->
                    onFaultFallback?.invoke(t) ?: originalResult
            }
        }
    }

    /** Result returned by an `onBefore` hook callback in [executeManaged]. */
    sealed interface BeforeResult<out R> {
        data object Proceed : BeforeResult<Nothing>
        data class ShortCircuit<R>(val value: R) : BeforeResult<R>
    }

    private fun <R> applyFailOpen(
        failOpenMode: FailOpenMode,
        error: Throwable,
        proceed: () -> R,
        onFaultFallback: ((Throwable) -> R)?,
    ): R = when (failOpenMode) {
        FailOpenMode.PROCEED_ORIGINAL -> proceed()
        FailOpenMode.CUSTOM_FALLBACK ->
            onFaultFallback?.invoke(error)
                ?: throw IllegalStateException("CUSTOM_FALLBACK requires onFaultFallback handler", error)
    }

    private fun pruneWindow(timestamps: ArrayDeque<Long>, now: Long, windowMs: Long) {
        val cutoff = now - windowMs
        while (true) {
            val head = timestamps.peekFirst() ?: break
            if (head >= cutoff) break
            timestamps.removeFirst()
        }
    }

    companion object {
        private val TRANSIENT_CLASS_NAMES = setOf(
            "android.database.sqlite.SQLiteDatabaseLockedException",
            "android.os.DeadObjectException",
            "android.os.RemoteException",
            "android.os.TransactionTooLargeException",
        )

        fun classifyException(throwable: Throwable, phase: FaultPhase): FaultSeverity {
            val root = unwrapTarget(throwable)
            if (isTransient(root)) return FaultSeverity.TRANSIENT_IGNORED

            if (phase == FaultPhase.INSTALL) {
                return FaultSeverity.INSTALL_FATAL
            }

            return when (root) {
                is NoSuchMethodError,
                is NoSuchFieldError,
                is NoClassDefFoundError,
                is VerifyError,
                is IncompatibleClassChangeError,
                is AbstractMethodError,
                is IllegalAccessError,
                is NoSuchMethodException,
                is NoSuchFieldException,
                is ClassNotFoundException,
                is IllegalAccessException,
                -> FaultSeverity.LINKAGE_FATAL

                is ClassCastException,
                is IllegalArgumentException,
                -> FaultSeverity.STRUCTURAL_FATAL

                else -> FaultSeverity.LOGIC_FAULT
            }
        }

        fun isTransient(throwable: Throwable): Boolean =
            generateSequence(throwable) { it.cause?.takeIf { c -> c !== it } }
                .take(8)
                .any { cause ->
                    cause is TimeoutException ||
                        cause is SecurityException ||
                        cause is IOException ||
                        cause is InterruptedException ||
                        cause is OutOfMemoryError ||
                        cause.javaClass.name in TRANSIENT_CLASS_NAMES ||
                        cause.javaClass.simpleName.contains("DatabaseLocked", ignoreCase = true)
                }

        private fun unwrapTarget(throwable: Throwable): Throwable =
            if (throwable is InvocationTargetException && throwable.targetException != null) {
                throwable.targetException
            } else {
                throwable
            }

        private fun formatStackTop(throwable: Throwable): String =
            throwable.stackTrace.take(3).joinToString(" <- ") { frame ->
                "${frame.className}.${frame.methodName}:${frame.lineNumber}"
            }.take(256)
    }
}
