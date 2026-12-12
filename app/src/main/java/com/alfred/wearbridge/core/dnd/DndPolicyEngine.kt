package com.alfred.wearbridge.core.dnd

import android.app.NotificationManager
import com.alfred.wearbridge.core.config.SyncConfig

/** Outcome of evaluating/applying a watch sleep -> phone DND transition. */
enum class DndApplyResult {
    TURNED_ON,
    TURNED_OFF,
    UNCHANGED,
    NO_ACCESS,
    ;

    companion object {
        fun fromName(name: String?): DndApplyResult? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Persisted ownership marker tracking whether WearBridge turned on the current DND session. */
data class ManagedDndState(
    val managed: Boolean = false,
    val managedFilter: Int = UNSET_FILTER,
) {
    companion object {
        const val UNSET_FILTER = -1
    }
}

/** Pure decision output produced by [DndPolicyEngine.decide]. */
data class DndDecision(
    val result: DndApplyResult,
    val targetFilter: Int? = null,
    val nextState: ManagedDndState,
    val shouldMarkReverseSuppress: Boolean = false,
)

/**
 * Pure JVM-testable DND transition policy and reverse-sync echo-suppression helper.
 * Contains no Android framework calls.
 */
object DndPolicyEngine {
    const val FILTER_ALL: Int = NotificationManager.INTERRUPTION_FILTER_ALL
    const val FILTER_UNKNOWN: Int = NotificationManager.INTERRUPTION_FILTER_UNKNOWN

    fun decide(
        sleeping: Boolean,
        config: SyncConfig,
        hasAccess: Boolean,
        currentFilter: Int,
        currentState: ManagedDndState,
    ): DndDecision {
        if (!config.syncEnabled) {
            return DndDecision(result = DndApplyResult.UNCHANGED, nextState = currentState)
        }
        if (!hasAccess) {
            return DndDecision(result = DndApplyResult.NO_ACCESS, nextState = currentState)
        }

        if (sleeping) {
            // User already enabled DND manually: do not take over and do not turn it off on wake.
            if (currentFilter != FILTER_ALL) {
                return DndDecision(result = DndApplyResult.UNCHANGED, nextState = currentState)
            }
            val target = config.dndLevel.filter
            return DndDecision(
                result = DndApplyResult.TURNED_ON,
                targetFilter = target,
                nextState = ManagedDndState(managed = true, managedFilter = target),
                shouldMarkReverseSuppress = true,
            )
        }

        val clearedState = if (currentState.managed) {
            currentState.copy(managed = false)
        } else {
            currentState
        }

        if (currentFilter == FILTER_ALL) {
            return DndDecision(result = DndApplyResult.UNCHANGED, nextState = clearedState)
        }

        val shouldTurnOff = if (config.onlyRestoreOwn) {
            // If user modified the DND level during sleep, treat it as manual takeover.
            currentState.managed &&
                (currentState.managedFilter == ManagedDndState.UNSET_FILTER ||
                    currentState.managedFilter == currentFilter)
        } else {
            true
        }

        if (!shouldTurnOff) {
            return DndDecision(result = DndApplyResult.UNCHANGED, nextState = clearedState)
        }

        return DndDecision(
            result = DndApplyResult.TURNED_OFF,
            targetFilter = FILTER_ALL,
            nextState = clearedState,
            shouldMarkReverseSuppress = true,
        )
    }

    /** Computes the epoch-ms deadline until which reverse phone->watch DND pushes are suppressed. */
    fun suppressUntilEpochMs(nowMs: Long, windowMs: Long): Long =
        if (windowMs <= 0L) 0L else nowMs + windowMs

    /** Returns true if either local or remote suppression deadline is still active at [nowMs]. */
    fun isReverseSuppressed(
        nowMs: Long,
        localSuppressUntilMs: Long,
        remoteSuppressUntilMs: Long = 0L,
    ): Boolean {
        val until = maxOf(localSuppressUntilMs, remoteSuppressUntilMs)
        return until > 0L && nowMs <= until
    }
}
