package com.alfred.wearbridge.core.apk

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WatchPackageBundleInspectorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun inspectRecognizesStandardSingleApk() {
        val apkFile = writeZip(
            fileName = "demo.apk",
            entries = mapOf(
                "AndroidManifest.xml" to "manifest-bytes".toByteArray(),
                "classes.dex" to "dex-bytes".toByteArray(),
            ),
        )
        val extractBase = tempFolder.newFile("unused_base.apk")
        extractBase.delete()

        val result = WatchPackageBundleInspector.inspect(
            file = apkFile,
            fileNameHint = "demo.apk",
            extractBaseApkTo = extractBase,
        )

        assertTrue(result is WatchPackageBundleInspector.InspectResult.Valid)
        val info = (result as WatchPackageBundleInspector.InspectResult.Valid).info
        assertEquals(WatchPackageFormat.APK, info.format)
        assertFalse(info.isSplitBundle)
        assertEquals(1, info.splitCount)
        assertNull(info.baseEntryName)
        assertTrue(info.abiSplits.isEmpty())
        assertFalse(extractBase.exists())
    }

    @Test
    fun inspectParsesApkmAndExtractsBaseApk() {
        val baseBytes = "fake-base-apk-payload-vending".toByteArray()
        val apkmFile = writeZip(
            fileName = "store_54.8.09.apkm",
            entries = mapOf(
                "info.json" to """{"pname":"com.android.vending"}""".toByteArray(),
                "base.apk" to baseBytes,
                "split_config.armeabi_v7a.apk" to "abi-v7a".toByteArray(),
                "split_config.arm64_v8a.apk" to "abi-v8a".toByteArray(),
                "split_config.zh.apk" to "lang-zh".toByteArray(),
                "split_config.en.apk" to "lang-en".toByteArray(),
            ),
        )
        val extractedBase = File(tempFolder.root, "extracted_base.apk")

        val result = WatchPackageBundleInspector.inspect(
            file = apkmFile,
            fileNameHint = "store_54.8.09.apkm",
            extractBaseApkTo = extractedBase,
        )

        assertTrue(result is WatchPackageBundleInspector.InspectResult.Valid)
        val info = (result as WatchPackageBundleInspector.InspectResult.Valid).info
        assertEquals(WatchPackageFormat.APKM, info.format)
        assertTrue(info.isSplitBundle)
        assertEquals(5, info.splitCount)
        assertEquals("base.apk", info.baseEntryName)
        assertEquals(listOf("armeabi-v7a", "arm64-v8a"), info.abiSplits)
        assertTrue(extractedBase.isFile)
        assertArrayEquals(baseBytes, extractedBase.readBytes())
    }

    @Test
    fun inspectParsesXapkMainPackageAndConfigSplits() {
        val mainBytes = "xapk-main-apk-bytes".toByteArray()
        val xapkFile = writeZip(
            fileName = "watch_app.xapk",
            entries = mapOf(
                "manifest.json" to """{"package_name":"com.example.watch"}""".toByteArray(),
                "com.example.watch.apk" to mainBytes,
                "config.armeabi_v7a.apk" to "abi".toByteArray(),
                "config.zh.apk" to "zh".toByteArray(),
            ),
        )
        val extractedBase = File(tempFolder.root, "xapk_base.apk")

        val result = WatchPackageBundleInspector.inspect(
            file = xapkFile,
            fileNameHint = "download_without_ext",
            extractBaseApkTo = extractedBase,
        )

        assertTrue(result is WatchPackageBundleInspector.InspectResult.Valid)
        val info = (result as WatchPackageBundleInspector.InspectResult.Valid).info
        assertEquals(WatchPackageFormat.XAPK, info.format)
        assertEquals(3, info.splitCount)
        assertEquals("com.example.watch.apk", info.baseEntryName)
        assertEquals(listOf("armeabi-v7a"), info.abiSplits)
        assertArrayEquals(mainBytes, extractedBase.readBytes())
    }

    @Test
    fun inspectParsesBundletoolApksPreferringSplitsOverStandalones() {
        val masterBytes = "bundletool-base-master".toByteArray()
        val apksFile = writeZip(
            fileName = "release.apks",
            entries = mapOf(
                "splits/base-master.apk" to masterBytes,
                "splits/base-armeabi_v7a.apk" to "abi-v7a".toByteArray(),
                "splits/base-xxhdpi.apk" to "dpi".toByteArray(),
                "splits/base-zh.apk" to "zh".toByteArray(),
                "standalones/standalone-arm64_v8a_xxhdpi.apk" to "standalone".toByteArray(),
            ),
        )
        val extractedBase = File(tempFolder.root, "apks_base.apk")

        val result = WatchPackageBundleInspector.inspect(
            file = apksFile,
            fileNameHint = "release.apks",
            extractBaseApkTo = extractedBase,
        )

        assertTrue(result is WatchPackageBundleInspector.InspectResult.Valid)
        val info = (result as WatchPackageBundleInspector.InspectResult.Valid).info
        assertEquals(WatchPackageFormat.APKS, info.format)
        assertEquals(4, info.splitCount)
        assertEquals("splits/base-master.apk", info.baseEntryName)
        assertEquals(listOf("armeabi-v7a"), info.abiSplits)
        assertArrayEquals(masterBytes, extractedBase.readBytes())
    }

    @Test
    fun inspectRejectsZipSlipNonZipAndEmptyArchives() {
        val textFile = tempFolder.newFile("not_a_zip.apkm").apply {
            writeText("<html>403 Forbidden</html>")
        }
        val nonZipResult = WatchPackageBundleInspector.inspect(textFile, textFile.name)
        assertTrue(nonZipResult is WatchPackageBundleInspector.InspectResult.Invalid)

        val zipSlipFile = writeZip(
            fileName = "evil.apkm",
            entries = mapOf(
                "base.apk" to "ok".toByteArray(),
                "../evil.apk" to "bad".toByteArray(),
            ),
        )
        val zipSlipResult = WatchPackageBundleInspector.inspect(zipSlipFile, zipSlipFile.name)
        assertTrue(zipSlipResult is WatchPackageBundleInspector.InspectResult.Invalid)

        val noApkZip = writeZip(
            fileName = "docs.zip",
            entries = mapOf(
                "readme.txt" to "hello".toByteArray(),
            ),
        )
        val noApkResult = WatchPackageBundleInspector.inspect(noApkZip, noApkZip.name)
        assertTrue(noApkResult is WatchPackageBundleInspector.InspectResult.Invalid)
    }

    private fun writeZip(fileName: String, entries: Map<String, ByteArray>): File {
        val file = File(tempFolder.root, fileName)
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return file
    }
}
