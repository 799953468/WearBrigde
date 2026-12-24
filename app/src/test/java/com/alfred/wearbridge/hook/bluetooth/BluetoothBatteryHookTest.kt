package com.alfred.wearbridge.hook.bluetooth

import com.alfred.wearbridge.core.compat.CompatReportCodec
import com.alfred.wearbridge.core.compat.CompatReportType
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.compat.HookCompatReporter
import com.alfred.wearbridge.hook.compat.PendingCompatReport
import com.alfred.wearbridge.hook.runtime.HookTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothBatteryHookTest {

    @Test
    fun installEarly_acceptsAospAndGoogleBluetoothPackagesAndIgnoresOthers() {
        val cl = BluetoothBatteryHookTest::class.java.classLoader!!
        // Unrelated package returns immediately.
        BluetoothBatteryHook.installEarly(
            HookTarget(
                packageName = "com.example.unrelated",
                processName = "com.example.unrelated",
                classLoader = cl,
            ),
        )
        // Both AOSP and Google Mainline Bluetooth packages pass package guard and safely skip when
        // AdapterService class is absent in the pure-JVM test classloader.
        for (pkg in PackageNames.BLUETOOTH_PACKAGES) {
            assertTrue(PackageNames.isBluetoothPackage(pkg))
            BluetoothBatteryHook.installEarly(
                HookTarget(
                    packageName = pkg,
                    processName = pkg,
                    classLoader = cl,
                ),
            )
        }
    }

    @Test
    fun reportAdapterServiceInstalled_emitsFallbackInstallSummaryForBothBluetoothPackages() {
        val cl = BluetoothBatteryHookTest::class.java.classLoader!!
        for (pkg in listOf(PackageNames.BLUETOOTH, PackageNames.GOOGLE_BLUETOOTH)) {
            val sent = ArrayList<PendingCompatReport>()
            val reporter = HookCompatReporter(
                sender = { _, report, _ -> sent.add(report) },
                clockMs = { 42_000L },
            )
            reporter.markReadyForTest(versionCode = 36L)

            val target = HookTarget(
                packageName = pkg,
                processName = pkg,
                classLoader = cl,
                fastKey = "$pkg|abc|m=12|s=1|r=12345678|sdk=36",
            )
            // Zero hooks produces no report.
            BluetoothBatteryHook.reportAdapterServiceInstalled(target, installedHooks = 0, elapsedMs = 2L, reporter = reporter)
            assertEquals(0, sent.size)

            // Non-zero hooks reports AVAILABLE with fallbackUsed=true.
            BluetoothBatteryHook.reportAdapterServiceInstalled(target, installedHooks = 2, elapsedMs = 7L, reporter = reporter)
            assertEquals(1, sent.size)
            val report = sent.single()
            assertEquals(CompatReportType.INSTALL_SUMMARY, report.reportType)
            assertEquals(pkg, report.packageName)
            assertEquals(target.fastKey, report.fastKey)

            val payload = CompatReportCodec.decodeInstallSummary(report.payloadJson)
            assertNotNull(payload)
            assertEquals(1, payload!!.units.size)
            val unit = payload.units.single()
            assertEquals(BluetoothBatteryHook.COMPAT_UNIT_ID, unit.unitId)
            assertEquals(HookAvailabilityState.AVAILABLE, unit.state)
            assertEquals(2, unit.installedHooks)
            assertEquals(7L, unit.elapsedMs)
            assertTrue(unit.fallbackUsed)
        }
    }
}
