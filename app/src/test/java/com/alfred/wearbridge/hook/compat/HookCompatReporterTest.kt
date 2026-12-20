package com.alfred.wearbridge.hook.compat

import com.alfred.wearbridge.core.compat.CacheMissReason
import com.alfred.wearbridge.core.compat.CompatReportType
import com.alfred.wearbridge.core.compat.FaultPhase
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.InstallSummaryUnit
import com.alfred.wearbridge.core.compat.RuntimeFaultPayload
import org.junit.Assert.assertEquals
import org.junit.Test

class HookCompatReporterTest {

    @Test
    fun buffersEarlyEventsAndFlushesOnceContextAttaches() {
        val sent = ArrayList<Pair<PendingCompatReport, Long>>()
        val reporter = HookCompatReporter(
            sender = { _, report, ver -> sent.add(report to ver) },
            clockMs = { 1234L },
        )

        reporter.reportCacheMiss("com.pkg", "com.pkg", "fk1", CacheMissReason.MISSING_INDEX)
        reporter.reportInstallSummary(
            packageName = "com.pkg",
            processName = "com.pkg",
            fastKey = "fk1",
            phaseTag = "EARLY",
            units = listOf(InstallSummaryUnit("u1", HookAvailabilityState.AVAILABLE, 1, 2L, true)),
        )
        assertEquals(0, sent.size)
        assertEquals(2, reporter.pendingCount())

        reporter.markReadyForTest(versionCode = 777L)
        assertEquals(0, reporter.pendingCount())
        assertEquals(2, sent.size)
        assertEquals(CompatReportType.CACHE_MISS, sent[0].first.reportType)
        assertEquals(777L, sent[0].second)
        assertEquals(CompatReportType.INSTALL_SUMMARY, sent[1].first.reportType)
    }

    @Test
    fun deduplicatesPerBootAndEnforcesBoundedQueueCap() {
        val sent = ArrayList<PendingCompatReport>()
        val reporter = HookCompatReporter(
            sender = { _, report, _ -> sent.add(report) },
            clockMs = { 100L },
            maxQueueSize = 4,
        )

        // Duplicate CACHE_MISS for same (pkg, fastKey) is ignored.
        reporter.reportCacheMiss("com.pkg", "com.pkg", "fk1", CacheMissReason.FP_MISMATCH)
        reporter.reportCacheMiss("com.pkg", "com.pkg", "fk1", CacheMissReason.FP_MISMATCH)
        assertEquals(1, reporter.pendingCount())

        // Distinct phases (EARLY vs APP_CREATE) both enqueue, duplicates do not.
        val unit = listOf(InstallSummaryUnit("u1", HookAvailabilityState.AVAILABLE, 1, 1L, false))
        reporter.reportInstallSummary("com.pkg", "com.pkg", "fk1", "EARLY", unit)
        reporter.reportInstallSummary("com.pkg", "com.pkg", "fk1", "EARLY", unit)
        reporter.reportInstallSummary("com.pkg", "com.pkg", "fk1", "APP_CREATE", unit)
        assertEquals(3, reporter.pendingCount())

        // Push 3 more distinct faults -> cap 4 retains newest 4.
        for (i in 1..3) {
            reporter.reportRuntimeFault(
                packageName = "com.pkg",
                processName = "com.pkg",
                fastKey = "fk1",
                fault = RuntimeFaultPayload(
                    unitId = "u$i",
                    pointId = "p$i",
                    phase = FaultPhase.INVOCATION,
                    tripped = true,
                    errorClass = "java.lang.NoSuchMethodError",
                    errorMessage = "err$i",
                    stackTop = "top",
                    failureCount = 1,
                    resetGen = 0,
                ),
            )
        }
        assertEquals(4, reporter.pendingCount())

        reporter.markReadyForTest(1L)
        assertEquals(4, sent.size)
        // Oldest 2 (CACHE_MISS and EARLY summary) were evicted by cap=4.
        assertEquals(CompatReportType.INSTALL_SUMMARY, sent[0].reportType)
        assertEquals(CompatReportType.RUNTIME_FAULT, sent[1].reportType)
        assertEquals(CompatReportType.RUNTIME_FAULT, sent[2].reportType)
        assertEquals(CompatReportType.RUNTIME_FAULT, sent[3].reportType)
    }
}
