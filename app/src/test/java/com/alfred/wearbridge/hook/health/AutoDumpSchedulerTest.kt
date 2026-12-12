package com.alfred.wearbridge.hook.health

import com.alfred.wearbridge.core.contract.HealthBridgeContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDumpSchedulerTest {

    private class FakeTimerHarness(initialNowMs: Long = 1_000_000L) {
        var nowMs: Long = initialNowMs
        var fireCount: Int = 0
            private set

        private data class Scheduled(
            val dueAtMs: Long,
            val task: () -> Unit,
            var cancelled: Boolean = false,
        )

        private val queue = ArrayList<Scheduled>()

        val scheduler = AutoDumpScheduler(
            debounceMs = 45_000L,
            cooldownMs = 120_000L,
            nowMs = { nowMs },
            schedule = { delayMs, task ->
                val item = Scheduled(nowMs + delayMs, task)
                queue.add(item)
                val cancel: () -> Unit = { item.cancelled = true }
                cancel
            },
            onFire = { fireCount++ },
        )

        fun advanceTo(targetMs: Long) {
            while (true) {
                val next = queue
                    .filter { !it.cancelled && it.dueAtMs <= targetMs }
                    .minByOrNull { it.dueAtMs }
                    ?: break
                queue.remove(next)
                nowMs = next.dueAtMs
                next.task()
            }
            if (targetMs > nowMs) {
                nowMs = targetMs
            }
        }
    }

    @Test
    fun acceptsAllTrackedSHealthTypesAndIgnoresUntrackedOrBlank() {
        val harness = FakeTimerHarness()
        for (type in HealthBridgeContract.TRACKED_SHEALTH_TYPES) {
            assertTrue("expected tracked: $type", harness.scheduler.isTrackedType(type))
        }
        assertFalse(harness.scheduler.isTrackedType(null))
        assertFalse(harness.scheduler.isTrackedType(""))
        assertFalse(harness.scheduler.isTrackedType("   "))
        assertFalse(harness.scheduler.isTrackedType("com.samsung.health.user_profile"))
        assertFalse(harness.scheduler.isTrackedType("com.samsung.health.food_intake"))

        assertFalse(harness.scheduler.onDataChanged("com.samsung.health.user_profile"))
        harness.advanceTo(harness.nowMs + 300_000L)
        assertEquals(0, harness.fireCount)
    }

    @Test
    fun trailingEdgeDebounceCoalescesMultiTableBurstIntoSingleDump() {
        val harness = FakeTimerHarness(initialNowMs = 0L)
        assertTrue(harness.scheduler.onDataChanged("com.samsung.health.step_count"))
        harness.advanceTo(10_000L)
        assertTrue(harness.scheduler.onDataChanged("com.samsung.health.heart_rate"))
        harness.advanceTo(25_000L)
        assertTrue(harness.scheduler.onDataChanged("com.samsung.health.sleep"))
        // Untracked noise must not extend the debounce window.
        assertFalse(harness.scheduler.onDataChanged("com.samsung.health.device_profile"))

        // 44.9s after last tracked write -> must not have fired yet.
        harness.advanceTo(69_999L)
        assertEquals(0, harness.fireCount)

        // Exactly 45s after last tracked write (t=25_000 + 45_000 = 70_000) -> fires once.
        harness.advanceTo(70_000L)
        assertEquals(1, harness.fireCount)

        // No stray extra fires afterward.
        harness.advanceTo(500_000L)
        assertEquals(1, harness.fireCount)
    }

    @Test
    fun cooldownDefersWriteWithoutDroppingIt() {
        val harness = FakeTimerHarness(initialNowMs = 0L)
        assertTrue(harness.scheduler.onDataChanged("com.samsung.health.heart_rate"))
        harness.advanceTo(45_000L)
        assertEquals(1, harness.fireCount)

        // Write arrives 15s after first dump (t=60_000).
        // Debounce alone would fire at 105_000, but cooldown (120_000) requires >= 165_000.
        harness.advanceTo(60_000L)
        assertTrue(harness.scheduler.onDataChanged("com.samsung.health.oxygen_saturation"))

        harness.advanceTo(164_999L)
        assertEquals(1, harness.fireCount)

        harness.advanceTo(165_000L)
        assertEquals(2, harness.fireCount)
    }

    @Test
    fun onceCooldownElapsesNextWriteUsesNormalDebounce() {
        val harness = FakeTimerHarness(initialNowMs = 0L)
        assertTrue(harness.scheduler.onDataChanged("com.samsung.shealth.stress"))
        harness.advanceTo(45_000L)
        assertEquals(1, harness.fireCount)

        // Advance well past cooldown (t=300_000).
        harness.advanceTo(300_000L)
        assertTrue(harness.scheduler.onDataChanged("com.samsung.health.hrv"))

        harness.advanceTo(344_999L)
        assertEquals(1, harness.fireCount)
        harness.advanceTo(345_000L)
        assertEquals(2, harness.fireCount)
    }

    @Test
    fun externalDumpCancelsPendingAutoDumpAndShiftsCooldown() {
        val harness = FakeTimerHarness(initialNowMs = 0L)
        assertTrue(harness.scheduler.onDataChanged("com.samsung.health.sleep_stage"))

        // Manual/headless dump completes at t=20_000 before debounce timer fires.
        harness.advanceTo(20_000L)
        harness.scheduler.recordExternalDump()

        // Original t=45_000 timer must be cancelled.
        harness.advanceTo(50_000L)
        assertEquals(0, harness.fireCount)

        // New write at t=50_000 must respect cooldown from t=20_000 (earliest t=140_000).
        assertTrue(harness.scheduler.onDataChanged("com.samsung.shealth.activity.day_summary"))
        harness.advanceTo(139_999L)
        assertEquals(0, harness.fireCount)
        harness.advanceTo(140_000L)
        assertEquals(1, harness.fireCount)
    }

    @Test
    fun rawTriggerCoalescesWithSubsequentTrackedWrite() {
        val harness = FakeTimerHarness(initialNowMs = 0L)
        harness.scheduler.scheduleRawTrigger()
        harness.advanceTo(20_000L)
        assertTrue(harness.scheduler.onDataChanged("com.samsung.health.respiratory_rate"))

        harness.advanceTo(64_999L)
        assertEquals(0, harness.fireCount)
        harness.advanceTo(65_000L)
        assertEquals(1, harness.fireCount)
    }

    @Test
    fun cancelPendingSuppressesScheduledDump() {
        val harness = FakeTimerHarness(initialNowMs = 0L)
        assertTrue(harness.scheduler.onDataChanged("com.samsung.health.sleep"))
        harness.advanceTo(10_000L)
        harness.scheduler.cancelPending()

        harness.advanceTo(200_000L)
        assertEquals(0, harness.fireCount)
    }
}
