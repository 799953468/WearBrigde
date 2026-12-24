package com.alfred.wearbridge.data.compat

import com.alfred.wearbridge.core.compat.CompatIndexKeys
import com.alfred.wearbridge.core.compat.CompatReportCodec
import com.alfred.wearbridge.core.compat.CompatReportType
import com.alfred.wearbridge.core.compat.FaultPhase
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.HookSpecRegistry
import com.alfred.wearbridge.core.compat.InstallSummaryPayload
import com.alfred.wearbridge.core.compat.InstallSummaryUnit
import com.alfred.wearbridge.core.compat.RuntimeFaultPayload
import com.alfred.wearbridge.core.compat.adaptation.AppAdaptationState
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.platform.RomFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CompatReportValidatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun rejectsSpoofedUid_wrongPackage_outOfScope_oversizedPayload_andStaleFastKey() {
        val btUid = 1002
        val shealthUid = 10200
        val selfUid = 10300

        val faultJson = CompatReportCodec.encodeRuntimeFault(
            RuntimeFaultPayload(
                unitId = "shealth.region",
                pointId = "china_acc",
                phase = FaultPhase.INVOCATION,
                tripped = true,
                errorClass = "java.lang.NoSuchMethodError",
                errorMessage = "missing z",
                stackTop = "at SHealthRegionHook",
                failureCount = 1,
                resetGen = 0,
            ),
        )

        // 1. Spoofed third-party UID claiming to be SHEALTH -> REJECTED.
        val spoofed = CompatReportValidator.validate(
            incoming = IncomingCompatReport(
                reportTypeRaw = CompatReportType.RUNTIME_FAULT.name,
                packageName = PackageNames.SHEALTH,
                processName = PackageNames.SHEALTH,
                fastKey = "fp_current",
                versionCode = 1L,
                timestampMs = 1000L,
                payloadJson = faultJson,
                sentFromUid = 10999,
                sentFromPackage = "com.evil.spoofer",
            ),
            selfUid = selfUid,
            resolvePackageUid = { if (it == PackageNames.SHEALTH) shealthUid else null },
            resolveCurrentFastKey = { "fp_current" },
        )
        assertTrue(spoofed is ValidatedCompatReport.Rejected)

        // 2. Stale fastKey from pre-update process -> REJECTED.
        val stale = CompatReportValidator.validate(
            incoming = IncomingCompatReport(
                reportTypeRaw = CompatReportType.RUNTIME_FAULT.name,
                packageName = PackageNames.SHEALTH,
                processName = PackageNames.SHEALTH,
                fastKey = "fp_old",
                versionCode = 1L,
                timestampMs = 1000L,
                payloadJson = faultJson,
                sentFromUid = shealthUid,
                sentFromPackage = PackageNames.SHEALTH,
            ),
            selfUid = selfUid,
            resolvePackageUid = { shealthUid },
            resolveCurrentFastKey = { "fp_new" },
        )
        assertTrue(stale is ValidatedCompatReport.Rejected)

        // 3. Oversized payload (> 32 KB) -> REJECTED.
        val oversized = CompatReportValidator.validate(
            incoming = IncomingCompatReport(
                reportTypeRaw = CompatReportType.INSTALL_SUMMARY.name,
                packageName = PackageNames.SHEALTH,
                processName = PackageNames.SHEALTH,
                fastKey = "fp_current",
                versionCode = 1L,
                timestampMs = 1000L,
                payloadJson = "x".repeat(CompatIndexKeys.MAX_REPORT_PAYLOAD_BYTES + 1),
                sentFromUid = shealthUid,
                sentFromPackage = PackageNames.SHEALTH,
            ),
            selfUid = selfUid,
            resolvePackageUid = { shealthUid },
            resolveCurrentFastKey = { "fp_current" },
        )
        assertTrue(oversized is ValidatedCompatReport.Rejected)

        // 4. Out-of-scope package -> REJECTED.
        val outOfScope = CompatReportValidator.validate(
            incoming = IncomingCompatReport(
                reportTypeRaw = CompatReportType.RUNTIME_FAULT.name,
                packageName = "com.example.not_in_scope",
                processName = "com.example.not_in_scope",
                fastKey = "fp",
                versionCode = 1L,
                timestampMs = 1000L,
                payloadJson = faultJson,
                sentFromUid = selfUid,
                sentFromPackage = PackageNames.MODULE,
            ),
            selfUid = selfUid,
            resolvePackageUid = { selfUid },
            resolveCurrentFastKey = { "fp" },
        )
        assertTrue(outOfScope is ValidatedCompatReport.Rejected)

        // 5. Legitimate UID 1002 com.android.bluetooth -> ACCEPTED.
        val btSummaryJson = CompatReportCodec.encodeInstallSummary(
            InstallSummaryPayload(
                units = listOf(InstallSummaryUnit("bt.battery", HookAvailabilityState.AVAILABLE, 2, 1L, true)),
            ),
        )
        val validBt = CompatReportValidator.validate(
            incoming = IncomingCompatReport(
                reportTypeRaw = CompatReportType.INSTALL_SUMMARY.name,
                packageName = PackageNames.BLUETOOTH,
                processName = PackageNames.BLUETOOTH,
                fastKey = "fp_bt",
                versionCode = 35L,
                timestampMs = 2000L,
                payloadJson = btSummaryJson,
                sentFromUid = btUid,
                sentFromPackage = PackageNames.BLUETOOTH,
            ),
            selfUid = selfUid,
            resolvePackageUid = { if (it == PackageNames.BLUETOOTH) btUid else null },
            resolveCurrentFastKey = { "fp_bt" },
        )
        assertTrue(validBt is ValidatedCompatReport.InstallSummary)

        // 6. Legitimate UID 1002 com.google.android.bluetooth (Pixel/Mainline APEX) -> ACCEPTED.
        val validGoogleBt = CompatReportValidator.validate(
            incoming = IncomingCompatReport(
                reportTypeRaw = CompatReportType.INSTALL_SUMMARY.name,
                packageName = PackageNames.GOOGLE_BLUETOOTH,
                processName = PackageNames.GOOGLE_BLUETOOTH,
                fastKey = "fp_gbt",
                versionCode = 35L,
                timestampMs = 2001L,
                payloadJson = btSummaryJson,
                sentFromUid = btUid,
                sentFromPackage = PackageNames.GOOGLE_BLUETOOTH,
            ),
            selfUid = selfUid,
            resolvePackageUid = { if (it == PackageNames.GOOGLE_BLUETOOTH) btUid else null },
            resolveCurrentFastKey = { "fp_gbt" },
        )
        assertTrue(validGoogleBt is ValidatedCompatReport.InstallSummary)
    }

    @Test
    fun multiProcessInstallSummaryMerge_preservesDisjointUnitsAcrossProcessesAndCapsFaultsAt50() {
        val store = CompatRemoteStore(tempFolder.newFolder("repo_merge"), InMemoryKvStore())
        val repo = CompatRepository(
            remoteStore = store,
            packageCatalog = object : TargetPackageCatalog {
                override fun queryInstalled(packageName: String): InstalledPackageSnapshot? = null
            },
            registryProvider = { HookSpecRegistry.EMPTY },
        )

        // Main process reports region unit; :remote process reports dump unit.
        repo.recordInstallSummary(
            packageName = PackageNames.SHEALTH,
            processName = PackageNames.SHEALTH,
            fastKey = "fp_sh",
            timestampMs = 100L,
            payload = InstallSummaryPayload(
                listOf(InstallSummaryUnit("shealth.region", HookAvailabilityState.AVAILABLE, 3, 2L, false)),
            ),
        )
        repo.recordInstallSummary(
            packageName = PackageNames.SHEALTH,
            processName = "${PackageNames.SHEALTH}:remote",
            fastKey = "fp_sh",
            timestampMs = 200L,
            payload = InstallSummaryPayload(
                listOf(InstallSummaryUnit("shealth.dump", HookAvailabilityState.DEGRADED, 2, 4L, false)),
            ),
        )

        val observations = repo.currentRuntimeObservations()
        assertEquals(2, observations.size)
        assertEquals(PackageNames.SHEALTH, observations[PackageNames.SHEALTH to "shealth.region"]?.processName)
        assertEquals("${PackageNames.SHEALTH}:remote", observations[PackageNames.SHEALTH to "shealth.dump"]?.processName)

        // Verify fault ring buffer caps strictly at 50 entries.
        for (i in 1..60) {
            repo.recordRuntimeFault(
                packageName = PackageNames.SHEALTH,
                processName = PackageNames.SHEALTH,
                fastKey = "fp_sh",
                timestampMs = i.toLong(),
                payload = RuntimeFaultPayload(
                    unitId = "shealth.region",
                    pointId = "p$i",
                    phase = FaultPhase.INVOCATION,
                    tripped = i == 60,
                    errorClass = "java.lang.IllegalStateException",
                    errorMessage = "err $i",
                    stackTop = "at Foo.bar",
                    failureCount = i,
                    resetGen = 0,
                ),
            )
        }
        val faults = repo.currentRecentFaults()
        assertEquals(CompatRepository.MAX_RECENT_FAULTS, faults.size)
        assertEquals("p60", faults.first().payload.pointId)
    }

    @Test
    fun evaluateAdaptations_projectsGroupsAndHidesXiaomiItemsOnPixel() {
        val baselineCandidates = listOf(
            File("src/main/assets/compat/supported_apps_v1.json"),
            File("app/src/main/assets/compat/supported_apps_v1.json"),
        )
        val raw = baselineCandidates.first { it.isFile }.readText(Charsets.UTF_8)
        val catalogRepo = AdaptationCatalogRepository(
            baselineJsonProvider = { raw },
            moduleVersionCode = 12,
        )
        val store = CompatRemoteStore(tempFolder.newFolder("repo_adapt"), InMemoryKvStore())
        val installed = mapOf(
            PackageNames.WEARABLE to InstalledPackageSnapshot(
                packageName = PackageNames.WEARABLE,
                versionName = "2.2.60",
                longVersionCode = 2260L,
                lastUpdateTime = 100L,
                sourceDir = "/data/app/wearable.apk",
            ),
            PackageNames.PLUGIN to InstalledPackageSnapshot(
                packageName = PackageNames.PLUGIN,
                versionName = "2.2.15",
                longVersionCode = 2215L,
                lastUpdateTime = 100L,
                sourceDir = "/data/app/plugin.apk",
            ),
            PackageNames.GMS to InstalledPackageSnapshot(
                packageName = PackageNames.GMS,
                versionName = "24.48.0",
                longVersionCode = 244800L,
                lastUpdateTime = 100L,
                sourceDir = "/data/app/gms.apk",
            ),
        )
        val repo = CompatRepository(
            remoteStore = store,
            packageCatalog = object : TargetPackageCatalog {
                override fun queryInstalled(packageName: String): InstalledPackageSnapshot? = installed[packageName]
            },
            adaptationCatalogRepository = catalogRepo,
        )
        repo.updateLspScope(setOf(PackageNames.PLUGIN))

        val pixelCaps = DeviceCapabilities(
            profile = DeviceProfile(
                romFamily = RomFamily.PIXEL_AOSP,
                manufacturer = "Google",
                model = "Pixel 9",
                sdkInt = 35,
            ),
            items = emptyMap(),
        )
        val ui = repo.evaluateAdaptations(
            capabilities = pixelCaps,
            watchPluginInstalledVersion = "0.5.0",
            watchPluginConnected = false,
            moduleActive = true,
        )

        assertTrue(ui.catalogVersion.isNotBlank())
        assertEquals(5, ui.watchPluginGroup.size)
        assertTrue(ui.systemAndOemGroup.none { it.appId == "xiaomi_deskclock" })
        assertTrue(ui.systemAndOemGroup.none { it.appId == "mi_health" })
        assertTrue(ui.systemAndOemGroup.none { it.appId == "milink_service" })
        assertEquals(AppAdaptationState.COMPATIBLE_VERIFIED, ui.evaluationById("galaxy_wearable")?.state)
        assertEquals(AppAdaptationState.WATCH_NOT_CONNECTED, ui.evaluationById("watchlink_wear")?.state)
        assertFalse(ui.notes.isEmpty())
    }
}
