package com.alfred.wearbridge.core.diagnostics

import com.alfred.wearbridge.core.health.PureJson
import com.alfred.wearbridge.core.watchlink.WatchLogTransferMeta
import com.alfred.wearbridge.data.diagnostics.PhoneLogCollector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class LogExportCoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun logRedactor_scrubsMacEmailsSecretsAndSensitiveProps() {
        val raw = "12:34:56 Watch AA:BB:CC:DD:EE:FF user=alice@example.com " +
            "password=TopSecret123 preSharedKey=MyWifiPass token=abc_999"
        val cleaned = LogRedactor.redactText(raw)
        assertTrue(cleaned.contains("12:34:56"))
        assertFalse(cleaned.contains("AA:BB:CC:DD:EE:FF"))
        assertFalse(cleaned.contains("alice@example.com"))
        assertFalse(cleaned.contains("TopSecret123"))
        assertFalse(cleaned.contains("MyWifiPass"))
        assertFalse(cleaned.contains("abc_999"))
        assertTrue(cleaned.contains("[REDACTED_MAC]"))
        assertTrue(cleaned.contains("[REDACTED_EMAIL]"))
        assertTrue(cleaned.contains("password=[REDACTED]"))
        assertTrue(cleaned.contains("preSharedKey=[REDACTED]"))
        assertTrue(cleaned.contains("token=[REDACTED]"))

        val props = """
            [ro.product.model]: [Xiaomi 15]
            [ro.serialno]: [SN123456789]
            [ro.boot.serialno]: [BOOTSN987]
            [persist.radio.imei]: [860000111122223]
            [ro.build.version.release]: [16]
        """.trimIndent()
        val redactedProps = LogRedactor.redactGetprop(props)
        assertTrue(redactedProps.contains("[ro.product.model]: [Xiaomi 15]"))
        assertTrue(redactedProps.contains("[ro.build.version.release]: [16]"))
        assertFalse(redactedProps.contains("SN123456789"))
        assertFalse(redactedProps.contains("BOOTSN987"))
        assertFalse(redactedProps.contains("860000111122223"))
        assertTrue(redactedProps.contains("[ro.serialno]: [[REDACTED]]"))
    }

    @Test
    fun sanitizeZipFileName_blocksTraversalAndNormalizesExtension() {
        assertEquals("evil.zip", LogRedactor.sanitizeZipFileName("../../etc/evil.zip"))
        assertEquals("my_logs.zip", LogRedactor.sanitizeZipFileName("dir\\my logs"))
        assertEquals("wearbridge_logs.zip", LogRedactor.sanitizeZipFileName("..."))
        assertEquals("wearbridge_watch_logs_20270102.zip", LogRedactor.sanitizeZipFileName("wearbridge_watch_logs_20270102.zip"))
    }

    @Test
    fun logZipWriter_packsRedactsTruncatesTailMergesWatchAndBlocksZipSlip() {
        val outDir = tempFolder.newFolder("exports")
        val childZip = File(tempFolder.root, "child_watch.zip")
        ZipOutputStream(FileOutputStream(childZip)).use { zos ->
            zos.putNextEntry(ZipEntry("summary.txt"))
            zos.write("watch ok summary".toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            // Malicious Zip-Slip entry must be ignored during merge
            zos.putNextEntry(ZipEntry("../escape.txt"))
            zos.write("should not appear".toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("sub/kernel.txt"))
            zos.write("kernel line".toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }

        val longText = "HEAD_OLD_" + "x".repeat(4000) + "_TAIL_NEW"
        val artifact = LogZipWriter(
            outputDir = outDir,
            fileName = "wearbridge_bundle_logs_20270102_010000.zip",
            prunePrefix = "wearbridge_bundle_logs_",
        ).use { writer ->
            writer.addTextEntry(
                entryName = "phone/secret.txt",
                content = "mac=11:22:33:44:55:66 secret=hidden99",
                maxBytes = 4096,
                redact = true,
            )
            writer.addTextEntry(
                entryName = "phone/tail.txt",
                content = longText,
                maxBytes = 512,
                redact = false,
            )
            writer.mergeZipUnderPrefix(childZip, "watch")

            val manifestJson = LogZipWriter.buildManifestJson(
                schemaVersion = 1,
                bundleType = "phone_and_watch",
                generatedAtMs = 1_735_000_000_000L,
                metadata = mapOf("rootGranted" to true, "device" to "Xiaomi 15"),
                entries = writer.entriesSnapshot(),
            )
            writer.addTextEntry("manifest.json", manifestJson, redact = false)
            writer.finish()
        }

        assertTrue(artifact.file.isFile)
        assertEquals(64, artifact.sha256.length)
        assertEquals(artifact.file.length(), artifact.sizeBytes)

        ZipFile(artifact.file).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertTrue("phone/secret.txt" in names)
            assertTrue("phone/tail.txt" in names)
            assertTrue("watch/summary.txt" in names)
            assertTrue("watch/sub/kernel.txt" in names)
            assertTrue("manifest.json" in names)
            assertFalse(names.any { it.contains("escape.txt") || it.contains("..") })

            val secretContent = zip.getInputStream(zip.getEntry("phone/secret.txt")).readBytes().toString(StandardCharsets.UTF_8)
            assertFalse(secretContent.contains("11:22:33:44:55:66"))
            assertFalse(secretContent.contains("hidden99"))
            assertTrue(secretContent.contains("[REDACTED_MAC]"))

            val tailContent = zip.getInputStream(zip.getEntry("phone/tail.txt")).readBytes().toString(StandardCharsets.UTF_8)
            assertTrue(tailContent.contains("truncated oldest"))
            assertTrue(tailContent.endsWith("_TAIL_NEW"))
            assertFalse(tailContent.contains("HEAD_OLD_"))

            val manifestText = zip.getInputStream(zip.getEntry("manifest.json")).readBytes().toString(StandardCharsets.UTF_8)
            val parsed = PureJson.parse(manifestText)
            assertTrue(parsed is Map<*, *>)
        }
    }

    @Test
    fun logZipWriter_prunesOldArchivesKeepingLatestFive() {
        val outDir = tempFolder.newFolder("prune_dir")
        for (i in 1..7) {
            val artifact = LogZipWriter(
                outputDir = outDir,
                fileName = "wearbridge_phone_logs_20270102_00000$i.zip",
                prunePrefix = "wearbridge_phone_logs_",
                maxStoredArchives = 5,
            ).use { writer ->
                writer.addTextEntry("hello.txt", "run $i")
                writer.finish()
            }
            artifact.file.setLastModified(1_735_000_000_000L + i * 1_000L)
        }
        val remaining = outDir.listFiles { f -> f.isFile && f.name.endsWith(".zip") }?.toList().orEmpty()
        assertEquals(5, remaining.size)
    }

    @Test
    fun watchLogTransferMeta_roundTripsAndRejectsMalformedValues() {
        val sha = "a".repeat(64)
        val meta = WatchLogTransferMeta(
            transferId = "tx_1234567890abcd",
            fileName = "wearbridge_watch_logs_20270102_010000.zip",
            sizeBytes = 123_456L,
            sha256 = sha,
            privileged = true,
            entryCount = 9,
        )
        val formatted = WatchLogTransferMeta.format(meta) + "\n\ntrace line 1\ntrace line 2"
        val parsed = WatchLogTransferMeta.parse(formatted)
        assertNotNull(parsed)
        assertEquals(meta, parsed)

        assertNull(WatchLogTransferMeta.parse("[log.zip] transferId=../bad size=100 sha256=$sha"))
        assertNull(WatchLogTransferMeta.parse("[log.zip] transferId=tx_12345678 size=0 sha256=$sha"))
        assertNull(WatchLogTransferMeta.parse("[log.zip] transferId=tx_12345678 size=100 sha256=deadbeef"))
        assertNull(WatchLogTransferMeta.parse("plain text without header"))

        assertTrue(WatchLogTransferMeta.hasValidZipMagic(byteArrayOf(0x50, 0x4B, 0x03, 0x04)))
        assertFalse(WatchLogTransferMeta.hasValidZipMagic(byteArrayOf(0x7F, 0x45, 0x4C, 0x46)))
    }

    @Test
    fun phoneLogCollectorFiltersKeepWearBridgeAndStackTraceContinuations() {
        val sample = """
            === /data/adb/lspd/log/modules_test.log ===
            [ 2027-01-02 ] (com.unrelated.app) noise line
            [ 2027-01-02 ] (com.sec.android.app.shealth)[cn.com.nameidi.wearbridge,WearBridge] hook failed
              java.lang.IllegalStateException: boom
                at com.alfred.wearbridge.Test.run(Test.kt:12)
            Caused by: java.io.IOException: io
            [ 2027-01-02 ] (com.other.pkg) unrelated tail
        """.trimIndent()

        val filtered = PhoneLogCollector.filterLsposedModuleLines(sample)
        assertTrue(filtered.contains("=== /data/adb/lspd/log/modules_test.log ==="))
        assertTrue(filtered.contains("hook failed"))
        assertTrue(filtered.contains("java.lang.IllegalStateException: boom"))
        assertTrue(filtered.contains("at com.alfred.wearbridge.Test.run"))
        assertTrue(filtered.contains("Caused by: java.io.IOException: io"))
        assertFalse(filtered.contains("noise line"))
        assertFalse(filtered.contains("unrelated tail"))

        val eventsSample = """
            01-02 01:00:01 I am_proc_died: [0,1234,com.samsung.wearable.watchuniteplugin]
            01-02 01:00:02 I am_activity_launch_time: [0,5678,com.unrelated.game]
            01-02 01:00:03 I notification_zen_mode: [1,0]
        """.trimIndent()
        val filteredEvents = PhoneLogCollector.filterRelevantEventLines(eventsSample)
        assertTrue(filteredEvents.contains("watchuniteplugin"))
        assertTrue(filteredEvents.contains("notification_zen_mode"))
        assertFalse(filteredEvents.contains("com.unrelated.game"))
    }
}
