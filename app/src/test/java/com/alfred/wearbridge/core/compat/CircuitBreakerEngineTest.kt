package com.alfred.wearbridge.core.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.TimeoutException

class CircuitBreakerEngineTest {

    private class FakeDatabaseLockedException : RuntimeException("database is locked")

    @Test
    fun hostProceedExceptions_propagateUntouchedAndNeverTripBreaker() {
        val engine = CircuitBreakerEngine()
        var tripped = false

        repeat(10) {
            assertThrows(IllegalStateException::class.java) {
                engine.executeManaged<String>(
                    unitId = "plugin.alarm.bridge",
                    pointId = "get_alarms",
                    proceed = { throw IllegalStateException("normal host error") },
                    onBefore = { CircuitBreakerEngine.BeforeResult.Proceed },
                    onAfter = { it },
                    onTrip = { tripped = true },
                )
            }
        }
        assertFalse(tripped)
        assertFalse(engine.isTripped("plugin.alarm.bridge"))
    }

    @Test
    fun transientExceptions_neverTripBreaker() {
        val engine = CircuitBreakerEngine()
        val transients = listOf(
            FakeDatabaseLockedException(),
            RuntimeException("wrapped", FakeDatabaseLockedException()),
            TimeoutException("timeout"),
            SecurityException("missing profileProvider"),
            IOException("pipe closed"),
            InterruptedException("cancelled"),
        )
        for (ex in transients) {
            val outcome = engine.recordFault("shealth.dump.core", "open_db", FaultPhase.INVOCATION, ex)
            assertEquals(FaultSeverity.TRANSIENT_IGNORED, outcome.severity)
            assertFalse(outcome.trippedNow)
        }
        assertFalse(engine.isTripped("shealth.dump.core"))
    }

    @Test
    fun linkageAndInstallErrors_tripImmediatelyAtThresholdOne() {
        val engine = CircuitBreakerEngine()
        val installOutcome = engine.recordFault(
            unitId = "shm.region.core",
            pointId = "root_check",
            phase = FaultPhase.INSTALL,
            throwable = RuntimeException("hook install failed"),
        )
        assertEquals(FaultSeverity.INSTALL_FATAL, installOutcome.severity)
        assertTrue(installOutcome.trippedNow)
        assertTrue(engine.isTripped("shm.region.core"))

        val linkageOutcome = engine.recordFault(
            unitId = "spay.account_fix",
            pointId = "non_sec_j",
            phase = FaultPhase.INVOCATION,
            throwable = InvocationTargetException(NoSuchMethodError("j()V")),
        )
        assertEquals(FaultSeverity.LINKAGE_FATAL, linkageOutcome.severity)
        assertTrue(linkageOutcome.trippedNow)
        assertTrue(engine.isTripped("spay.account_fix"))

        // Reflective missing-member exceptions thrown by Reflect.* also trip immediately at threshold 1.
        val reflectiveFaults = listOf(
            "u.refl.method" to NoSuchMethodException("missingMethod"),
            "u.refl.field" to NoSuchFieldException("missingField"),
            "u.refl.class" to ClassNotFoundException("com.example.Missing"),
            "u.refl.access" to IllegalAccessException("inaccessible"),
        )
        for ((unitId, ex) in reflectiveFaults) {
            val outcome = engine.recordFault(unitId, "p1", FaultPhase.INVOCATION, ex)
            assertEquals(FaultSeverity.LINKAGE_FATAL, outcome.severity)
            assertTrue(outcome.trippedNow)
            assertTrue(engine.isTripped(unitId))
        }
    }

    @Test
    fun structuralAndLogicFaults_respectSlidingWindowAndSuccessReset() {
        var now = 1_000L
        val engine = CircuitBreakerEngine(clockMs = { now })
        val policy = CircuitBreakerPolicy(
            structuralFatalThreshold = 2,
            logicFailureThreshold = 5,
            windowMs = 60_000L,
            resetOnSuccess = true,
        )

        // 1st ClassCastException does not trip; 2nd after window expires does not trip; 3rd inside window trips.
        assertFalse(engine.recordFault("u.struct", "p1", FaultPhase.INVOCATION, ClassCastException(), 0, policy).trippedNow)
        now += 61_000L
        assertFalse(engine.recordFault("u.struct", "p1", FaultPhase.INVOCATION, ClassCastException(), 0, policy).trippedNow)
        now += 1_000L
        assertTrue(engine.recordFault("u.struct", "p1", FaultPhase.INVOCATION, ClassCastException(), 0, policy).trippedNow)

        // Logic fault: 4 failures -> success resets -> 4 more failures still not tripped -> 5th trips.
        repeat(4) {
            assertFalse(engine.recordFault("u.logic", "p1", FaultPhase.INVOCATION, NullPointerException(), 0, policy).trippedNow)
        }
        engine.recordSuccess("u.logic", policy)
        repeat(4) {
            assertFalse(engine.recordFault("u.logic", "p1", FaultPhase.INVOCATION, NullPointerException(), 0, policy).trippedNow)
        }
        assertTrue(engine.recordFault("u.logic", "p1", FaultPhase.INVOCATION, NullPointerException(), 0, policy).trippedNow)
    }

    @Test
    fun executeManaged_supportsProceedOriginalAndCustomFallbackOnFault() {
        val engine = CircuitBreakerEngine()
        var tripCalls = 0

        // PROCEED_ORIGINAL: hook-body linkage fault trips once and delegates to original host proceed().
        val result1 = engine.executeManaged(
            unitId = "u.proceed",
            pointId = "p1",
            failOpenMode = FailOpenMode.PROCEED_ORIGINAL,
            proceed = { "host_original" },
            onBefore = { throw NoSuchFieldError("missing") },
            onTrip = { tripCalls++ },
        )
        assertEquals("host_original", result1)
        assertEquals(1, tripCalls)
        assertTrue(engine.isTripped("u.proceed"))

        // CUSTOM_FALLBACK (synthetic ContentProvider.call): returns fallback WITHOUT calling host proceed().
        var hostCalled = false
        var fallbackTripped = 0
        val result2 = engine.executeManaged(
            unitId = "shealth.dump.core",
            pointId = "sleep_provider_call",
            failOpenMode = FailOpenMode.CUSTOM_FALLBACK,
            proceed = {
                hostCalled = true
                "host_should_not_run"
            },
            onBefore = { throw NoSuchMethodError("synthetic handler drift") },
            onFaultFallback = { err -> "error_bundle:${err.javaClass.simpleName}" },
            onTrip = { fallbackTripped++ },
        )
        assertFalse(hostCalled)
        assertEquals("error_bundle:NoSuchMethodError", result2)
        assertEquals(1, fallbackTripped)
        assertTrue(engine.isTripped("shealth.dump.core"))
    }
}
