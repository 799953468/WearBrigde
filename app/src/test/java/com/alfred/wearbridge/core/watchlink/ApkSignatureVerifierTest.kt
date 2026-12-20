package com.alfred.wearbridge.core.watchlink

import com.alfred.wearbridge.BuildConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class ApkSignatureVerifierTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun rejectsNonApkAndInvalidExpectedCert() {
        val dummy = tempFolder.newFile("fake.apk").apply { writeBytes(ByteArray(1024) { 0x42 }) }
        assertFalse(ApkSignatureVerifier.verifyApkFile(dummy, "a".repeat(64)).ok)
        assertFalse(ApkSignatureVerifier.verifyApkFile(dummy, "short").ok)
        assertFalse(ApkSignatureVerifier.verifyApkFile(File(tempFolder.root, "missing.apk"), "a".repeat(64)).ok)
    }

    @Test
    fun verifiesRealBuiltApkAndRejectsSingleBitTamperingOrWrongCert() {
        val expectedCert = BuildConfig.WATCHLINK_CERT_SHA256
        val apkCandidates = listOf(
            File("build/outputs/apk/debug/app-debug.apk"),
            File("app/build/outputs/apk/debug/app-debug.apk"),
        )
        val builtApk = apkCandidates.firstOrNull { it.isFile }
        if (expectedCert.length != 64 || builtApk == null) {
            // Skip only on clean CI runs before assembleDebug or when no debug.keystore exists yet.
            return
        }

        // 1. Genuine freshly built APK MUST pass full v2/v3 signature + chunked digest verification.
        val okResult = ApkSignatureVerifier.verifyApkFile(builtApk, expectedCert)
        assertTrue("Expected genuine APK to verify, got: $okResult", okResult.ok)

        // 2. Wrong expected cert fingerprint MUST fail.
        val wrongCert = if (expectedCert.startsWith("0")) "1" + expectedCert.drop(1) else "0" + expectedCert.drop(1)
        val wrongCertResult = ApkSignatureVerifier.verifyApkFile(builtApk, wrongCert)
        assertFalse("Expected wrong cert to fail", wrongCertResult.ok)

        // 3. Flipping a single bit inside the APK payload MUST fail content digest verification!
        val tampered = tempFolder.newFile("tampered.apk")
        builtApk.copyTo(tampered, overwrite = true)
        RandomAccessFile(tampered, "rw").use { raf ->
            val pos = minOf(4096L, raf.length() / 4)
            raf.seek(pos)
            val original = raf.readByte().toInt()
            raf.seek(pos)
            raf.writeByte(original xor 0x01)
        }
        val tamperedResult = ApkSignatureVerifier.verifyApkFile(tampered, expectedCert)
        assertFalse("Expected 1-bit tampered APK to fail verification", tamperedResult.ok)
    }
}
