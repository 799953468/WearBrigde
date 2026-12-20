package com.alfred.wearbridge.hook.compat

import com.alfred.wearbridge.core.compat.ApkFingerprint
import com.alfred.wearbridge.core.compat.CacheMissReason
import com.alfred.wearbridge.core.compat.CompatIndexKeys
import com.alfred.wearbridge.core.compat.CompatManifestCodec
import com.alfred.wearbridge.core.compat.MemberKind
import com.alfred.wearbridge.core.compat.PackageScanManifest
import com.alfred.wearbridge.core.compat.PointResolveStatus
import com.alfred.wearbridge.core.compat.ResolvedMemberDescriptor
import com.alfred.wearbridge.core.compat.ResolvedPointRecord
import com.alfred.wearbridge.core.compat.ScanMode
import com.alfred.wearbridge.core.compat.ScannedUnitResult
import com.alfred.wearbridge.core.compat.StaticUnitStatus
import com.alfred.wearbridge.core.compat.StrategyKind
import com.alfred.wearbridge.core.compat.TrippedRecord
import com.alfred.wearbridge.core.compat.UnitOverride
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FastManifestLoaderTest {

    @Suppress("unused")
    class FakeTargetApp(val tag: String) {
        var flag: Boolean = false
        fun isRestricted(): Boolean = true
    }

    private class FakeRemoteReader : CompatRemoteReader {
        val indexInts = HashMap<String, Int>()
        val indexStrings = HashMap<String, String>()
        val remoteFiles = HashMap<String, String>()
        val prefsFallbacks = HashMap<String, String>()

        override fun readIndexInt(key: String, defaultValue: Int): Int = indexInts[key] ?: defaultValue
        override fun readIndexString(key: String): String? = indexStrings[key]
        override fun readRemoteFileText(fileName: String): String? = remoteFiles[fileName]
        override fun readPrefsFallbackText(groupName: String): String? = prefsFallbacks[groupName]
    }

    private val pkg = "com.example.target"
    private val fastKey = "$pkg|0123456789abcdef|m=11|s=1|r=a1b2c3d4|sdk=36"

    private fun sampleManifest(fk: String = fastKey): PackageScanManifest {
        val owner = FakeTargetApp::class.java.name
        return PackageScanManifest(
            schemaVersion = CompatIndexKeys.SCHEMA_VERSION,
            generation = 2L,
            scannedAtMs = 1_760_000_000_000L,
            scanDurationMs = 50L,
            scanMode = ScanMode.DEXKIT_STATIC,
            fingerprint = ApkFingerprint(
                packageName = pkg,
                longVersionCode = 100L,
                versionName = "1.0.0",
                lastUpdateTime = 1_760_000_000_000L,
                apkSetHash = "0123456789abcdef",
                splitNames = emptyList(),
                moduleVersionCode = 11,
                scanSchemaVersion = CompatIndexKeys.SCHEMA_VERSION,
                specRevision = "a1b2c3d4",
                androidSdkInt = 36,
                fastKey = fk,
            ),
            units = mapOf(
                "unit.core" to ScannedUnitResult(
                    unitId = "unit.core",
                    featureId = "feat.core",
                    status = StaticUnitStatus.AVAILABLE,
                    points = mapOf(
                        "method_check" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(
                                ResolvedMemberDescriptor(
                                    kind = MemberKind.METHOD,
                                    owner = owner,
                                    name = "isRestricted",
                                    descriptor = "()Z",
                                    isStatic = false,
                                ),
                            ),
                        ),
                        "ctor_target" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(
                                ResolvedMemberDescriptor(
                                    kind = MemberKind.CONSTRUCTOR,
                                    owner = owner,
                                    name = "<init>",
                                    descriptor = "(Ljava/lang/String;)V",
                                    isStatic = false,
                                ),
                            ),
                        ),
                        "field_flag" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(
                                ResolvedMemberDescriptor(
                                    kind = MemberKind.FIELD,
                                    owner = owner,
                                    name = "flag",
                                    descriptor = "Z",
                                    isStatic = false,
                                ),
                            ),
                        ),
                        "caller_allow" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.DEX_SIGNATURE,
                            candidatesFound = 1,
                            members = listOf(
                                ResolvedMemberDescriptor(kind = MemberKind.CLASS, owner = owner),
                            ),
                        ),
                    ),
                ),
            ),
        )
    }

    @Test
    fun loadManifest_hitsRemoteFileAndBindsJvmDescriptors() {
        val reader = FakeRemoteReader()
        val manifest = sampleManifest()
        val fileName = CompatIndexKeys.remoteFileName(pkg, 2L)
        reader.indexInts[CompatIndexKeys.KEY_SCHEMA_VERSION] = CompatIndexKeys.SCHEMA_VERSION
        reader.indexStrings[CompatIndexKeys.fpKey(pkg)] = fastKey
        reader.indexStrings[CompatIndexKeys.fileKey(pkg)] = fileName
        reader.remoteFiles[fileName] = CompatManifestCodec.encode(manifest)

        val loader = FastManifestLoader(reader)
        val outcome = loader.loadManifest(pkg, fastKey)
        assertTrue(outcome is ManifestLoadOutcome.Hit)
        val hit = outcome as ManifestLoadOutcome.Hit
        assertFalse(hit.fromPrefsFallback)
        assertEquals(manifest, hit.manifest)

        val cl = FakeTargetApp::class.java.classLoader!!
        val unit = hit.manifest.units.getValue("unit.core")
        val methodBound = loader.bindPoint(unit.points.getValue("method_check"), cl)
        assertEquals(1, methodBound.methods.size)
        assertEquals("isRestricted", methodBound.methods[0].name)

        val ctorBound = loader.bindPoint(unit.points.getValue("ctor_target"), cl)
        assertEquals(1, ctorBound.constructors.size)

        val fieldBound = loader.bindPoint(unit.points.getValue("field_flag"), cl)
        assertEquals(1, fieldBound.fields.size)
        assertEquals("flag", fieldBound.fields[0].name)

        val callerBound = loader.bindPoint(unit.points.getValue("caller_allow"), cl)
        assertEquals(setOf(FakeTargetApp::class.java.name), callerBound.classNames)
        assertEquals(listOf(FakeTargetApp::class.java), callerBound.classes)
    }

    @Test
    fun loadManifest_supportsPrefsFallback() {
        val reader = FakeRemoteReader()
        val manifest = sampleManifest()
        val group = CompatIndexKeys.prefsFallbackGroup(pkg)
        reader.indexInts[CompatIndexKeys.KEY_SCHEMA_VERSION] = CompatIndexKeys.SCHEMA_VERSION
        reader.indexStrings[CompatIndexKeys.fpKey(pkg)] = fastKey
        reader.indexStrings[CompatIndexKeys.fileKey(pkg)] = "${CompatIndexKeys.PREFS_FALLBACK_PREFIX}$group"
        reader.prefsFallbacks[group] = CompatManifestCodec.encode(manifest)

        val outcome = FastManifestLoader(reader).loadManifest(pkg, fastKey)
        assertTrue(outcome is ManifestLoadOutcome.Hit)
        assertTrue((outcome as ManifestLoadOutcome.Hit).fromPrefsFallback)
    }

    @Test
    fun loadManifest_reportsMissingIndexFpMismatchAndCorruptFile() {
        val reader = FakeRemoteReader()
        val loader = FastManifestLoader(reader)

        // Missing index.
        val miss1 = loader.loadManifest(pkg, fastKey) as ManifestLoadOutcome.Miss
        assertEquals(CacheMissReason.MISSING_INDEX, miss1.reason)

        // Fingerprint mismatch.
        reader.indexInts[CompatIndexKeys.KEY_SCHEMA_VERSION] = CompatIndexKeys.SCHEMA_VERSION
        reader.indexStrings[CompatIndexKeys.fpKey(pkg)] = "stale_fp"
        reader.indexStrings[CompatIndexKeys.fileKey(pkg)] = "compat_pkg_1.json"
        val miss2 = loader.loadManifest(pkg, fastKey) as ManifestLoadOutcome.Miss
        assertEquals(CacheMissReason.FP_MISMATCH, miss2.reason)

        // Corrupt JSON file.
        reader.indexStrings[CompatIndexKeys.fpKey(pkg)] = fastKey
        reader.remoteFiles["compat_pkg_1.json"] = "{corrupt"
        val miss3 = loader.loadManifest(pkg, fastKey) as ManifestLoadOutcome.Miss
        assertEquals(CacheMissReason.FILE_OPEN_ERROR, miss3.reason)
    }

    @Test
    fun readUnitControl_parsesTrippedOverrideAndResetGen() {
        val reader = FakeRemoteReader()
        val trip = TrippedRecord(fastKey, 2, "LINKAGE_FATAL", 1_760_000_000L)
        reader.indexStrings[CompatIndexKeys.trippedKey(pkg, "u1")] = trip.encode()
        reader.indexStrings[CompatIndexKeys.overrideKey(pkg, "u1")] = UnitOverride.FORCE_ENABLE.name
        reader.indexInts[CompatIndexKeys.resetGenKey(pkg, "u1")] = 2

        val ctrl = FastManifestLoader(reader).readUnitControl(pkg, "u1")
        assertNotNull(ctrl.trippedRecord)
        assertEquals(trip, ctrl.trippedRecord)
        assertEquals(UnitOverride.FORCE_ENABLE, ctrl.override)
        assertEquals(2, ctrl.resetGen)
    }
}
