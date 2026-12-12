package com.alfred.wearbridge.core.dnd

import com.alfred.wearbridge.core.config.DndLevel
import com.alfred.wearbridge.core.config.SyncConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DndPolicyEngineTest {

    @Test
    fun syncDisabledIsNoOp() {
        val state = ManagedDndState(managed = true, managedFilter = DndLevel.PRIORITY.filter)
        val decision = DndPolicyEngine.decide(
            sleeping = true,
            config = SyncConfig(syncEnabled = false),
            hasAccess = true,
            currentFilter = DndPolicyEngine.FILTER_ALL,
            currentState = state,
        )
        assertEquals(DndApplyResult.UNCHANGED, decision.result)
        assertNull(decision.targetFilter)
        assertEquals(state, decision.nextState)
        assertFalse(decision.shouldMarkReverseSuppress)
    }

    @Test
    fun missingDndAccessReturnsNoAccess() {
        val decision = DndPolicyEngine.decide(
            sleeping = true,
            config = SyncConfig(),
            hasAccess = false,
            currentFilter = DndPolicyEngine.FILTER_ALL,
            currentState = ManagedDndState(),
        )
        assertEquals(DndApplyResult.NO_ACCESS, decision.result)
        assertNull(decision.targetFilter)
        assertFalse(decision.shouldMarkReverseSuppress)
    }

    @Test
    fun sleepingTurnsOnTargetDndAndMarksManaged() {
        val config = SyncConfig(dndLevel = DndLevel.ALARMS)
        val decision = DndPolicyEngine.decide(
            sleeping = true,
            config = config,
            hasAccess = true,
            currentFilter = DndPolicyEngine.FILTER_ALL,
            currentState = ManagedDndState(),
        )
        assertEquals(DndApplyResult.TURNED_ON, decision.result)
        assertEquals(DndLevel.ALARMS.filter, decision.targetFilter)
        assertEquals(ManagedDndState(managed = true, managedFilter = DndLevel.ALARMS.filter), decision.nextState)
        assertTrue(decision.shouldMarkReverseSuppress)
    }

    @Test
    fun sleepingDoesNotTakeOverManualDnd() {
        val decision = DndPolicyEngine.decide(
            sleeping = true,
            config = SyncConfig(),
            hasAccess = true,
            currentFilter = DndLevel.NONE.filter,
            currentState = ManagedDndState(),
        )
        assertEquals(DndApplyResult.UNCHANGED, decision.result)
        assertNull(decision.targetFilter)
        assertFalse(decision.nextState.managed)
        assertFalse(decision.shouldMarkReverseSuppress)
    }

    @Test
    fun wakingTurnsOffWhenManagedAndFilterUnchanged() {
        val state = ManagedDndState(managed = true, managedFilter = DndLevel.PRIORITY.filter)
        val decision = DndPolicyEngine.decide(
            sleeping = false,
            config = SyncConfig(onlyRestoreOwn = true),
            hasAccess = true,
            currentFilter = DndLevel.PRIORITY.filter,
            currentState = state,
        )
        assertEquals(DndApplyResult.TURNED_OFF, decision.result)
        assertEquals(DndPolicyEngine.FILTER_ALL, decision.targetFilter)
        assertFalse(decision.nextState.managed)
        assertTrue(decision.shouldMarkReverseSuppress)
    }

    @Test
    fun wakingLeavesAloneWhenUserChangedLevelAndOnlyRestoreOwnIsTrue() {
        val state = ManagedDndState(managed = true, managedFilter = DndLevel.PRIORITY.filter)
        val decision = DndPolicyEngine.decide(
            sleeping = false,
            config = SyncConfig(onlyRestoreOwn = true),
            hasAccess = true,
            currentFilter = DndLevel.NONE.filter,
            currentState = state,
        )
        assertEquals(DndApplyResult.UNCHANGED, decision.result)
        assertNull(decision.targetFilter)
        assertFalse(decision.nextState.managed)
        assertFalse(decision.shouldMarkReverseSuppress)
    }

    @Test
    fun wakingTurnsOffUnmanagedDndWhenOnlyRestoreOwnIsFalse() {
        val decision = DndPolicyEngine.decide(
            sleeping = false,
            config = SyncConfig(onlyRestoreOwn = false),
            hasAccess = true,
            currentFilter = DndLevel.NONE.filter,
            currentState = ManagedDndState(managed = false),
        )
        assertEquals(DndApplyResult.TURNED_OFF, decision.result)
        assertEquals(DndPolicyEngine.FILTER_ALL, decision.targetFilter)
        assertTrue(decision.shouldMarkReverseSuppress)
    }

    @Test
    fun wakingWhenAlreadyAllClearsManagedWithoutToggling() {
        val state = ManagedDndState(managed = true, managedFilter = DndLevel.PRIORITY.filter)
        val decision = DndPolicyEngine.decide(
            sleeping = false,
            config = SyncConfig(onlyRestoreOwn = false),
            hasAccess = true,
            currentFilter = DndPolicyEngine.FILTER_ALL,
            currentState = state,
        )
        assertEquals(DndApplyResult.UNCHANGED, decision.result)
        assertNull(decision.targetFilter)
        assertFalse(decision.nextState.managed)
        assertFalse(decision.shouldMarkReverseSuppress)
    }

    @Test
    fun echoSuppressionWindowCalculationAndChecks() {
        assertEquals(0L, DndPolicyEngine.suppressUntilEpochMs(nowMs = 1_000L, windowMs = 0L))
        assertEquals(0L, DndPolicyEngine.suppressUntilEpochMs(nowMs = 1_000L, windowMs = -500L))
        val until = DndPolicyEngine.suppressUntilEpochMs(nowMs = 1_000L, windowMs = 10_000L)
        assertEquals(11_000L, until)

        assertTrue(DndPolicyEngine.isReverseSuppressed(nowMs = 11_000L, localSuppressUntilMs = until))
        assertFalse(DndPolicyEngine.isReverseSuppressed(nowMs = 11_001L, localSuppressUntilMs = until))
        assertTrue(
            DndPolicyEngine.isReverseSuppressed(
                nowMs = 12_000L,
                localSuppressUntilMs = until,
                remoteSuppressUntilMs = 15_000L,
            ),
        )
        assertFalse(DndPolicyEngine.isReverseSuppressed(nowMs = 0L, localSuppressUntilMs = 0L))
    }
}
