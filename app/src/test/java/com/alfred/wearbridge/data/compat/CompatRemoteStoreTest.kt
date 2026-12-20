package com.alfred.wearbridge.data.compat

import com.alfred.wearbridge.core.compat.ApkFingerprint
import com.alfred.wearbridge.core.compat.CompatIndexKeys
import com.alfred.wearbridge.core.compat.CompatManifestCodec
import com.alfred.wearbridge.core.compat.PackageScanManifest
import com.alfred.wearbridge.core.compat.ScanMode
import com.alfred.wearbridge.core.compat.ScannedUnitResult
import com.alfred.wearbridge.core.compat.StaticUnitStatus
import com.alfred.wearbridge.core.compat.TrippedRecord
import com.alfred.wearbridge.core.compat.UnitOverride
import com.alfred.wearbridge.core.contract.PackageNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.StandardCharsets

class CompatRemoteStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun atomicGenerationalPublish_keepsGenMinus1Grace_deletesGenMinus2_andPrunesStaleTrips() {
        val localKv = InMemoryKvStore()
        val backend = FakeRemoteBackend()
        val store = CompatRemoteStore(tempFolder.newFolder("compat"), localKv).apply {
            attachRemoteBackend(backend)
        }
        val pkg = PackageNames.SHEALTH

        // Seed a stale trip for fp_v1.
        store.saveTrippedRecord(pkg, "shealth.region", TrippedRecord("fp_v1", 0, "ERR", 100L))
        assertNotNull(backend.prefs(CompatIndexKeys.PREFS_NAME).getString(CompatIndexKeys.trippedKey(pkg, "shealth.region")))

        // Publish gen 1, 2, 3.
        val r1 = store.saveAndPublishManifest(sampleManifest(pkg, gen = 1L, fastKey = "fp_v1"))
        assertTrue(r1.remotePublished)
        assertFalse(r1.usedPrefsFallback)
        assertEquals("compat_${pkg}_1.json", r1.filePointer)

        store.saveAndPublishManifest(sampleManifest(pkg, gen = 2L, fastKey = "fp_v2"))
        // Stale trip from fp_v1 was pruned when fp_v2 committed!
        assertNull(backend.prefs(CompatIndexKeys.PREFS_NAME).getString(CompatIndexKeys.trippedKey(pkg, "shealth.region")))
        assertTrue(backend.files.containsKey("compat_${pkg}_1.json"))
        assertTrue(backend.files.containsKey("compat_${pkg}_2.json"))

        store.saveAndPublishManifest(sampleManifest(pkg, gen = 3L, fastKey = "fp_v3"))
        // gen 1 (<= gen - 2) is deleted; gen 2 (grace) and gen 3 (active) remain.
        assertFalse(backend.files.containsKey("compat_${pkg}_1.json"))
        assertTrue(backend.files.containsKey("compat_${pkg}_2.json"))
        assertTrue(backend.files.containsKey("compat_${pkg}_3.json"))
        assertEquals("compat_${pkg}_3.json", backend.prefs(CompatIndexKeys.PREFS_NAME).getString(CompatIndexKeys.fileKey(pkg)))
        assertEquals("fp_v3", backend.prefs(CompatIndexKeys.PREFS_NAME).getString(CompatIndexKeys.fpKey(pkg)))
    }

    @Test
    fun openRemoteFileFailure_fallsBackToPerPackageRemotePreferences() {
        val localKv = InMemoryKvStore()
        val backend = FakeRemoteBackend(failRemoteFileWrites = true)
        val store = CompatRemoteStore(tempFolder.newFolder("compat_fb"), localKv).apply {
            attachRemoteBackend(backend)
        }
        val pkg = PackageNames.SHM
        val manifest = sampleManifest(pkg, gen = 1L, fastKey = "fp_shm_1")

        val result = store.saveAndPublishManifest(manifest)
        assertTrue(result.remotePublished)
        assertTrue(result.usedPrefsFallback)
        val expectedGroup = CompatIndexKeys.prefsFallbackGroup(pkg)
        assertEquals("${CompatIndexKeys.PREFS_FALLBACK_PREFIX}$expectedGroup", result.filePointer)

        val storedJson = backend.prefs(expectedGroup).getString(CompatRemoteStore.KEY_FALLBACK_MANIFEST_JSON)
        assertNotNull(storedJson)
        assertEquals(manifest, CompatManifestCodec.decode(storedJson!!))
    }

    @Test
    fun gcOrphanRemoteFiles_removesOrphansAndUninstalledWhilePreservingActiveAndGrace() {
        val localKv = InMemoryKvStore()
        val backend = FakeRemoteBackend()
        val store = CompatRemoteStore(tempFolder.newFolder("compat_gc"), localKv).apply {
            attachRemoteBackend(backend)
        }
        val pkg = PackageNames.PLUGIN
        store.saveAndPublishManifest(sampleManifest(pkg, gen = 5L, fastKey = "fp_5"))

        // Inject grace gen 4, orphan gen 2, uninstalled package file, and unrelated non-compat file.
        backend.files["compat_${pkg}_4.json"] = "{}".toByteArray(StandardCharsets.UTF_8)
        backend.files["compat_${pkg}_2.json"] = "{}".toByteArray(StandardCharsets.UTF_8)
        backend.files["compat_${PackageNames.SPAY_GEAR}_1.json"] = "{}".toByteArray(StandardCharsets.UTF_8)
        backend.files["other_unrelated.dat"] = "x".toByteArray(StandardCharsets.UTF_8)

        val deleted = store.gcOrphanRemoteFiles(installedPackages = setOf(pkg))
        assertEquals(2, deleted)
        assertTrue(backend.files.containsKey("compat_${pkg}_5.json"))
        assertTrue(backend.files.containsKey("compat_${pkg}_4.json"))
        assertFalse(backend.files.containsKey("compat_${pkg}_2.json"))
        assertFalse(backend.files.containsKey("compat_${PackageNames.SPAY_GEAR}_1.json"))
        assertTrue(backend.files.containsKey("other_unrelated.dat"))
    }

    @Test
    fun resetCircuitBreaker_andSyncAllToRemote_replayControlPlaneAndManifests() {
        val localKv = InMemoryKvStore()
        val store = CompatRemoteStore(tempFolder.newFolder("compat_sync"), localKv)
        val pkg = PackageNames.DESKCLOCK

        // Save while unbound (local only).
        val r = store.saveAndPublishManifest(sampleManifest(pkg, gen = 1L, fastKey = "fp_dc"))
        assertFalse(r.remotePublished)
        store.saveTrippedRecord(pkg, "dc.alarm", TrippedRecord("fp_dc", 0, "ERR", 10L))
        store.setUnitOverride(pkg, "dc.timer", UnitOverride.FORCE_DISABLE)
        assertEquals(1, store.resetCircuitBreaker(pkg, "dc.alarm"))

        // Attach remote backend (simulating onServiceBind) and sync.
        val backend = FakeRemoteBackend()
        store.attachRemoteBackend(backend)
        store.syncAllToRemote(installedPackages = setOf(pkg))

        val index = backend.prefs(CompatIndexKeys.PREFS_NAME)
        assertEquals("compat_${pkg}_1.json", index.getString(CompatIndexKeys.fileKey(pkg)))
        assertEquals("fp_dc", index.getString(CompatIndexKeys.fpKey(pkg)))
        assertEquals(1, index.getInt(CompatIndexKeys.resetGenKey(pkg, "dc.alarm"), 0))
        assertNull(index.getString(CompatIndexKeys.trippedKey(pkg, "dc.alarm")))
        assertEquals("FORCE_DISABLE", index.getString(CompatIndexKeys.overrideKey(pkg, "dc.timer")))
    }

    private fun sampleManifest(pkg: String, gen: Long, fastKey: String): PackageScanManifest =
        PackageScanManifest(
            generation = gen,
            scannedAtMs = 1000L * gen,
            scanDurationMs = 120L,
            scanMode = ScanMode.DEXKIT_STATIC,
            fingerprint = ApkFingerprint(
                packageName = pkg,
                longVersionCode = 100L + gen,
                versionName = "1.0.$gen",
                lastUpdateTime = 5000L,
                apkSetHash = "0123456789abcdef",
                splitNames = emptyList(),
                moduleVersionCode = 11,
                scanSchemaVersion = 1,
                specRevision = "deadbeef",
                androidSdkInt = 35,
                fastKey = fastKey,
            ),
            units = mapOf(
                "unit.a" to ScannedUnitResult("unit.a", "feat.a", StaticUnitStatus.AVAILABLE),
            ),
        )
}

internal class InMemoryKvStore : CompatKeyValueStore {
    private val map = LinkedHashMap<String, Any?>()

    override fun allEntries(): Map<String, Any?> = LinkedHashMap(map)
    override fun getString(key: String): String? = map[key] as? String
    override fun getInt(key: String, defaultValue: Int): Int = (map[key] as? Int) ?: defaultValue
    override fun getLong(key: String, defaultValue: Long): Long = (map[key] as? Long) ?: defaultValue

    override fun edit(block: CompatKeyValueEditor.() -> Unit) {
        val editor = object : CompatKeyValueEditor {
            override fun putString(key: String, value: String) {
                map[key] = value
            }

            override fun putInt(key: String, value: Int) {
                map[key] = value
            }

            override fun putLong(key: String, value: Long) {
                map[key] = value
            }

            override fun remove(key: String) {
                map.remove(key)
            }
        }
        editor.block()
    }
}

internal class FakeRemoteBackend(
    private val failRemoteFileWrites: Boolean = false,
    private val scopeList: List<String> = emptyList(),
) : RemoteCompatBackend {
    private val prefGroups = LinkedHashMap<String, InMemoryKvStore>()
    val files = LinkedHashMap<String, ByteArray>()

    fun prefs(group: String): InMemoryKvStore =
        prefGroups.getOrPut(group) { InMemoryKvStore() }

    override fun remotePreferences(group: String): CompatKeyValueStore = prefs(group)

    override fun writeRemoteFile(name: String, bytes: ByteArray) {
        if (failRemoteFileWrites) throw UnsupportedOperationException("openRemoteFile unsupported")
        files[name] = bytes.copyOf()
    }

    override fun listRemoteFiles(): List<String> = files.keys.toList()

    override fun deleteRemoteFile(name: String): Boolean = files.remove(name) != null

    override fun getScope(): List<String> = scopeList
}
