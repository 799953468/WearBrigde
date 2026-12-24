package com.alfred.wearbridge.data.compat

import com.alfred.wearbridge.core.compat.ApkFileStat
import com.alfred.wearbridge.core.compat.HookSpecRegistry
import com.alfred.wearbridge.core.contract.PackageNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CompatScanOrchestratorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun concurrentScansForSamePackage_coalesceViaPerPackageMutexAndSkipUpToDate() = runBlocking {
        val apk = createDexApk("plugin.apk")
        val catalog = FakeCatalog(
            mutableMapOf(
                PackageNames.PLUGIN to InstalledPackageSnapshot(
                    packageName = PackageNames.PLUGIN,
                    versionName = "2.2.15",
                    longVersionCode = 2215L,
                    lastUpdateTime = 10_000L,
                    sourceDir = apk.absolutePath,
                ),
            ),
        )
        val store = CompatRemoteStore(tempFolder.newFolder("orch_store"), InMemoryKvStore())
        val repo = CompatRepository(store, catalog, registryProvider = { HookSpecRegistry.EMPTY })

        val prepareCalls = AtomicInteger(0)
        val accessProvider = object : ApkAccessProvider {
            override fun prepare(input: InstalledPackageInput): PreparedApkAccess {
                prepareCalls.incrementAndGet()
                Thread.sleep(50L)
                return PreparedApkAccess.Ready(
                    scanApkPaths = input.allApkPaths,
                    originalStats = input.allApkPaths.map { ApkFileStat.fromPath(it) },
                )
            }
        }
        val engine = ApkScannerEngine(
            registry = HookSpecRegistry.EMPTY,
            dexQueryEngine = object : DexQueryEngine {
                override fun open(apkPaths: List<String>): DexSessionOpenResult =
                    error("empty registry skips dex open")
            },
            apkAccessProvider = accessProvider,
            moduleVersionCode = 11,
            androidSdkInt = 35,
        )
        val orchestrator = CompatScanOrchestrator(
            repository = repo,
            scannerEngine = engine,
            packageCatalog = catalog,
            apkAccessProvider = accessProvider,
            moduleVersionCode = 11,
            androidSdkInt = 35,
            registryProvider = { HookSpecRegistry.EMPTY },
            scanDispatcher = Dispatchers.IO,
        )

        val outcomes = listOf(
            async { orchestrator.scanPackage(PackageNames.PLUGIN) },
            async { orchestrator.scanPackage(PackageNames.PLUGIN) },
            async { orchestrator.scanPackage(PackageNames.PLUGIN) },
        ).awaitAll()

        // Exactly 1 scan executed; the other 2 coalesced and hit UpToDate!
        assertEquals(1, prepareCalls.get())
        assertEquals(1, outcomes.count { it is PackageScanOutcome.Scanned })
        assertEquals(2, outcomes.count { it is PackageScanOutcome.UpToDate })
    }

    @Test
    fun midScanApkMutation_retriesOnceAndPublishesNewerVersion() = runBlocking {
        val apkV1 = createDexApk("shealth_v1.apk")
        val apkV2 = createDexApk("shealth_v2.apk", extraByte = 42)
        val catalog = FakeCatalog(
            mutableMapOf(
                PackageNames.SHEALTH to InstalledPackageSnapshot(
                    packageName = PackageNames.SHEALTH,
                    versionName = "7.1.0",
                    longVersionCode = 70100L,
                    lastUpdateTime = 1000L,
                    sourceDir = apkV1.absolutePath,
                ),
            ),
        )
        val store = CompatRemoteStore(tempFolder.newFolder("orch_race"), InMemoryKvStore())
        val repo = CompatRepository(store, catalog, registryProvider = { HookSpecRegistry.EMPTY })

        val scanCount = AtomicInteger(0)
        val accessProvider = object : ApkAccessProvider {
            override fun prepare(input: InstalledPackageInput): PreparedApkAccess {
                if (scanCount.incrementAndGet() == 1) {
                    // Simulate Play Store replacing the APK mid-scan!
                    catalog.installed[PackageNames.SHEALTH] = InstalledPackageSnapshot(
                        packageName = PackageNames.SHEALTH,
                        versionName = "7.1.4",
                        longVersionCode = 70104L,
                        lastUpdateTime = 2000L,
                        sourceDir = apkV2.absolutePath,
                    )
                }
                return PreparedApkAccess.Ready(
                    scanApkPaths = input.allApkPaths,
                    originalStats = input.allApkPaths.map { ApkFileStat.fromPath(it) },
                )
            }
        }
        val engine = ApkScannerEngine(
            registry = HookSpecRegistry.EMPTY,
            dexQueryEngine = object : DexQueryEngine {
                override fun open(apkPaths: List<String>): DexSessionOpenResult =
                    error("empty registry")
            },
            apkAccessProvider = accessProvider,
            moduleVersionCode = 11,
            androidSdkInt = 35,
        )
        val orchestrator = CompatScanOrchestrator(
            repository = repo,
            scannerEngine = engine,
            packageCatalog = catalog,
            apkAccessProvider = accessProvider,
            moduleVersionCode = 11,
            androidSdkInt = 35,
            registryProvider = { HookSpecRegistry.EMPTY },
            scanDispatcher = Dispatchers.IO,
        )

        val outcome = orchestrator.scanPackage(PackageNames.SHEALTH)
        assertTrue(outcome is PackageScanOutcome.Scanned)
        assertEquals(2, scanCount.get())
        assertEquals("7.1.4", repo.manifestFor(PackageNames.SHEALTH)?.fingerprint?.versionName)
    }

    @Test
    fun packageChangeReceiver_ignoresReplacingRemovalAndOutOfScopePackages() = runBlocking {
        val scanned = ArrayList<String>()
        val removed = ArrayList<String>()
        val receiver = PackageChangeReceiver(
            onScanPackage = { scanned.add(it) },
            onRemovePackage = { removed.add(it) },
            debounceMs = 0L,
            scope = this,
        )

        receiver.handlePackageEvent("android.intent.action.PACKAGE_REMOVED", PackageNames.SHEALTH, isReplacing = true)
        receiver.handlePackageEvent("android.intent.action.PACKAGE_ADDED", "com.unrelated.app", isReplacing = false)
        receiver.handlePackageEvent("android.intent.action.PACKAGE_REPLACED", PackageNames.SHEALTH, isReplacing = false)
        receiver.handlePackageEvent("android.intent.action.PACKAGE_REMOVED", PackageNames.SPAY_GEAR, isReplacing = false)

        // Allow launched coroutines to complete.
        kotlinx.coroutines.yield()
        kotlinx.coroutines.delay(20L)

        assertEquals(listOf(PackageNames.SHEALTH), scanned)
        assertEquals(listOf(PackageNames.SPAY_GEAR), removed)
    }

    @Test
    fun skipsDexKitScanForNonXiaomiDeskClockVariant() = runBlocking {
        val apk = createDexApk("aosp_deskclock.apk")
        val catalog = FakeCatalog(
            mutableMapOf(
                PackageNames.DESKCLOCK to InstalledPackageSnapshot(
                    packageName = PackageNames.DESKCLOCK,
                    versionName = "15.0",
                    longVersionCode = 1500L,
                    lastUpdateTime = 1000L,
                    sourceDir = apk.absolutePath,
                    providerClasses = setOf("com.android.deskclock.provider.ClockProvider"),
                    providersInspected = true,
                ),
            ),
        )
        val store = CompatRemoteStore(tempFolder.newFolder("orch_aosp_clock"), InMemoryKvStore())
        val repo = CompatRepository(store, catalog, registryProvider = { HookSpecRegistry.EMPTY })
        val prepareCalls = AtomicInteger(0)
        val accessProvider = object : ApkAccessProvider {
            override fun prepare(input: InstalledPackageInput): PreparedApkAccess {
                prepareCalls.incrementAndGet()
                error("must not prepare APK for unsupported DeskClock variant")
            }
        }
        val engine = ApkScannerEngine(
            registry = HookSpecRegistry.EMPTY,
            dexQueryEngine = object : DexQueryEngine {
                override fun open(apkPaths: List<String>): DexSessionOpenResult =
                    error("must not open DexKit for unsupported DeskClock variant")
            },
            apkAccessProvider = accessProvider,
            moduleVersionCode = 12,
            androidSdkInt = 35,
        )
        val orchestrator = CompatScanOrchestrator(
            repository = repo,
            scannerEngine = engine,
            packageCatalog = catalog,
            apkAccessProvider = accessProvider,
            moduleVersionCode = 12,
            androidSdkInt = 35,
            registryProvider = { HookSpecRegistry.EMPTY },
            scanDispatcher = Dispatchers.IO,
        )

        val outcome = orchestrator.scanPackage(PackageNames.DESKCLOCK)
        assertTrue(orchestrator.isUnsupportedVariant(catalog.installed.getValue(PackageNames.DESKCLOCK)))
        assertEquals(PackageScanOutcome.NotInstalled, outcome)
        assertEquals(0, prepareCalls.get())
    }

    @Test
    fun packageChangeReceiver_notifiesInspectedCompanionWithoutTriggeringDexScan() = runBlocking {
        val scanned = ArrayList<String>()
        val removed = ArrayList<String>()
        val inspectedChanged = ArrayList<String>()
        val receiver = PackageChangeReceiver(
            onScanPackage = { scanned.add(it) },
            onRemovePackage = { removed.add(it) },
            debounceMs = 0L,
            scope = this,
        ).apply {
            onInspectedPackageChanged = { inspectedChanged.add(it) }
        }

        receiver.handlePackageEvent("android.intent.action.PACKAGE_ADDED", PackageNames.WEARABLE, isReplacing = false)
        receiver.handlePackageEvent("android.intent.action.PACKAGE_REPLACED", PackageNames.GOOGLE_BLUETOOTH, isReplacing = false)

        kotlinx.coroutines.yield()
        kotlinx.coroutines.delay(20L)

        assertEquals(listOf(PackageNames.GOOGLE_BLUETOOTH), scanned)
        assertEquals(listOf(PackageNames.WEARABLE, PackageNames.GOOGLE_BLUETOOTH), inspectedChanged)
        assertTrue(removed.isEmpty())
    }

    private fun createDexApk(name: String, extraByte: Byte = 1): File {
        val file = tempFolder.newFile(name)
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write(byteArrayOf(extraByte, 2, 3))
            zos.closeEntry()
        }
        return file
    }

    private class FakeCatalog(
        val installed: MutableMap<String, InstalledPackageSnapshot>,
    ) : TargetPackageCatalog {
        override fun queryInstalled(packageName: String): InstalledPackageSnapshot? = installed[packageName]
    }
}
