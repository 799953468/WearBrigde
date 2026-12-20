package com.alfred.wearbridge.core.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApkFingerprintCalculatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun apkSetHash_isOrderIndependentAcrossSplits() {
        val base = ApkFileStat("/data/app/~~a/pkg/base.apk", 50_000_000L, 1_760_000_000L)
        val splitA = ApkFileStat("/data/app/~~a/pkg/split_config.arm64_v8a.apk", 12_000_000L, 1_760_000_000L)
        val splitB = ApkFileStat("/data/app/~~a/pkg/split_config.zh.apk", 500_000L, 1_760_000_000L)

        val h1 = ApkFingerprintCalculator.computeApkSetHash(listOf(base, splitA, splitB))
        val h2 = ApkFingerprintCalculator.computeApkSetHash(listOf(splitB, base, splitA))
        assertEquals(16, h1.length)
        assertEquals(h1, h2)
        assertTrue(h1.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun mtimeCanonicalization_matchesWholeUnixSecondsParityWithStat() {
        val apk = tempFolder.newFile("base.apk")
        apk.writeBytes(ByteArray(128) { it.toByte() })
        val sec = 1_760_123_456L
        // Even if filesystem stores sub-second ms (e.g. 789ms), ApkFileStat truncates to whole seconds.
        apk.setLastModified(sec * 1000L + 789L)

        val fromJvmFile = ApkFileStat.fromFile(apk)
        val fromRootStat = ApkFileStat(path = apk.path, sizeBytes = 128L, mtimeSec = apk.lastModified() / 1000L)
        assertEquals(fromRootStat, fromJvmFile)
        assertEquals(
            ApkFingerprintCalculator.computeApkSetHash(listOf(fromRootStat)),
            ApkFingerprintCalculator.computeApkSetHash(listOf(fromJvmFile)),
        )
    }

    @Test
    fun fastKey_invalidatesOnUpgradeDowngradeSplitModuleSpecOrSdkChange() {
        val baseV1 = ApkFileStat("/data/app/~~v1/spay/base.apk", 40_000_000L, 1_760_000_000L)
        val baseV2 = ApkFileStat("/data/app/~~v2/spay/base.apk", 42_000_000L, 1_760_001_000L)
        val split = ApkFileStat("/data/app/~~v1/spay/split_config.arm64_v8a.apk", 5_000_000L, 1_760_000_000L)

        val fpV1 = ApkFingerprintCalculator.buildFingerprint(
            packageName = "com.samsung.android.samsungpay.gear",
            longVersionCode = 800000L,
            versionName = "8.0.0",
            lastUpdateTime = 1_760_000_000_000L,
            apkStats = listOf(baseV1),
            splitNames = emptyList(),
            moduleVersionCode = 11,
            scanSchemaVersion = 1,
            specRevision = "aaaa1111",
            androidSdkInt = 35,
        )

        // Downgrade (e.g., SPay 8.x -> 5.x) changes APK path/size/mtime -> new fastKey.
        val fpDowngrade = ApkFingerprintCalculator.buildFingerprint(
            packageName = "com.samsung.android.samsungpay.gear",
            longVersionCode = 500000L,
            versionName = "5.0.0",
            lastUpdateTime = 1_760_001_000_000L,
            apkStats = listOf(baseV2),
            splitNames = emptyList(),
            moduleVersionCode = 11,
            scanSchemaVersion = 1,
            specRevision = "aaaa1111",
            androidSdkInt = 35,
        )
        assertNotEquals(fpV1.fastKey, fpDowngrade.fastKey)

        // Added split APK changes fastKey.
        val fpWithSplit = ApkFingerprintCalculator.buildFingerprint(
            packageName = "com.samsung.android.samsungpay.gear",
            longVersionCode = 800000L,
            versionName = "8.0.0",
            lastUpdateTime = 1_760_000_000_000L,
            apkStats = listOf(baseV1, split),
            splitNames = listOf("split_config.arm64_v8a"),
            moduleVersionCode = 11,
            scanSchemaVersion = 1,
            specRevision = "aaaa1111",
            androidSdkInt = 35,
        )
        assertNotEquals(fpV1.fastKey, fpWithSplit.fastKey)

        // Dev build keeping versionCode=11 but changing specRevision invalidates cache.
        val fpSpecBump = ApkFingerprintCalculator.computeFastKey(
            packageName = fpV1.packageName,
            apkSetHash = fpV1.apkSetHash,
            moduleVersionCode = 11,
            scanSchemaVersion = 1,
            specRevision = "bbbb2222",
            androidSdkInt = 35,
        )
        assertNotEquals(fpV1.fastKey, fpSpecBump)

        // Module update invalidates cache.
        val fpModuleBump = ApkFingerprintCalculator.computeFastKey(
            packageName = fpV1.packageName,
            apkSetHash = fpV1.apkSetHash,
            moduleVersionCode = 12,
            scanSchemaVersion = 1,
            specRevision = "aaaa1111",
            androidSdkInt = 35,
        )
        assertNotEquals(fpV1.fastKey, fpModuleBump)

        // Android OS OTA (SDK 35 -> 36) invalidates cache.
        val fpSdkBump = ApkFingerprintCalculator.computeFastKey(
            packageName = fpV1.packageName,
            apkSetHash = fpV1.apkSetHash,
            moduleVersionCode = 11,
            scanSchemaVersion = 1,
            specRevision = "aaaa1111",
            androidSdkInt = 36,
        )
        assertNotEquals(fpV1.fastKey, fpSdkBump)
        assertEquals(
            "com.samsung.android.samsungpay.gear|${fpV1.apkSetHash}|m=11|s=1|r=aaaa1111|sdk=36",
            fpSdkBump,
        )
    }
}
