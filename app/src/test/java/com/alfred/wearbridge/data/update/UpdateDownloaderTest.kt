package com.alfred.wearbridge.data.update

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean

class UpdateDownloaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun fakeApkPayload(totalSize: Int = 64 * 1024): ByteArray {
        val bytes = ByteArray(totalSize) { (it % 251).toByte() }
        // PKZIP local file header magic (`PK\x03\x04`)
        bytes[0] = 0x50
        bytes[1] = 0x4B
        bytes[2] = 0x03
        bytes[3] = 0x04
        return bytes
    }

    private fun withServer(
        configure: (HttpServer) -> Unit,
        block: (baseUrl: String) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        configure(server)
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun downloadsApkThroughRedirectReportsProgressAndPrunesOldApks() {
        val payload = fakeApkPayload(totalSize = 96 * 1024)
        val updatesDir = tempFolder.newFolder("updates")
        val staleApk = File(updatesDir, "WearBridge-v0.8.0.apk").apply { writeBytes(fakeApkPayload(1024)) }
        assertTrue(staleApk.exists())

        withServer(
            configure = { server ->
                server.createContext("/releases/download/v0.9.0/WearBridge-v0.9.0.apk") { exchange ->
                    exchange.responseHeaders.add("Location", "/cdn/final.apk")
                    exchange.sendResponseHeaders(302, -1)
                    exchange.close()
                }
                server.createContext("/cdn/final.apk") { exchange ->
                    exchange.responseHeaders.add("Content-Type", "application/vnd.android.package-archive")
                    exchange.sendResponseHeaders(200, payload.size.toLong())
                    exchange.responseBody.use { out ->
                        var offset = 0
                        while (offset < payload.size) {
                            val chunk = minOf(8192, payload.size - offset)
                            out.write(payload, offset, chunk)
                            offset += chunk
                        }
                    }
                }
            },
        ) { baseUrl ->
            var clock = 1_000L
            val downloader = UpdateDownloader(
                updatesDir = updatesDir,
                userAgent = "WearBridge/test",
                nowMs = {
                    clock += 150L
                    clock
                },
            )
            val info = UpdateInfo(
                tag = "v0.9.0",
                version = "0.9.0",
                releaseUrl = "$baseUrl/releases/tag/v0.9.0",
                notes = "Test",
                publishedAt = "2026-12-18T12:00:00Z",
                apkDownloadUrl = "$baseUrl/releases/download/v0.9.0/WearBridge-v0.9.0.apk",
                apkFileName = "WearBridge-v0.9.0.apk",
                apkSizeBytes = payload.size.toLong(),
            )

            val progressEvents = mutableListOf<Pair<Long, Long>>()
            val result = downloader.download(
                info = info,
                onProgress = { downloaded, total, _ ->
                    progressEvents.add(downloaded to total)
                },
            )

            assertTrue("Expected Success, got $result", result is UpdateDownloadResult.Success)
            val success = result as UpdateDownloadResult.Success
            assertEquals(payload.size.toLong(), success.fileSizeBytes)
            assertTrue(success.file.isFile)
            assertEquals("WearBridge-v0.9.0.apk", success.file.name)
            assertTrue(UpdateDownloader.hasZipHeader(success.file))
            assertFalse("Stale APK should be pruned", staleApk.exists())
            assertTrue("Progress should report initial and final states", progressEvents.size >= 2)
            assertEquals(0L, progressEvents.first().first)
            assertEquals(payload.size.toLong(), progressEvents.last().first)
            assertEquals(payload.size.toLong(), progressEvents.last().second)

            // Cached lookup should reuse the verified file
            val cached = downloader.findCachedApk(info)
            assertNotNull(cached)
            assertEquals(success.file.absolutePath, cached?.absolutePath)

            // Size mismatch invalidates cache lookup
            assertNull(downloader.findCachedApk(info.copy(apkSizeBytes = payload.size.toLong() + 1L)))
        }
    }

    @Test
    fun rejectsNonApkHtmlResponseAndCleansUpPartFile() {
        val html = "<html><body>Captive portal login</body></html>".toByteArray()
        val updatesDir = tempFolder.newFolder("updates_html")

        withServer(
            configure = { server ->
                server.createContext("/fake.apk") { exchange ->
                    exchange.sendResponseHeaders(200, html.size.toLong())
                    exchange.responseBody.use { it.write(html) }
                }
            },
        ) { baseUrl ->
            val downloader = UpdateDownloader(updatesDir = updatesDir, userAgent = "WearBridge/test")
            val info = UpdateInfo(
                tag = "v0.9.1",
                version = "0.9.1",
                releaseUrl = "$baseUrl/tag",
                notes = "",
                publishedAt = "",
                apkDownloadUrl = "$baseUrl/fake.apk",
            )

            val result = downloader.download(info)
            assertTrue(result is UpdateDownloadResult.Failed)
            assertFalse(downloader.apkFileForTag("v0.9.1").exists())
            assertTrue(updatesDir.listFiles().orEmpty().isEmpty())
        }
    }

    @Test
    fun reportsHttpNotFoundWithoutSavingFile() {
        val updatesDir = tempFolder.newFolder("updates_404")

        withServer(
            configure = { server ->
                server.createContext("/missing.apk") { exchange ->
                    exchange.sendResponseHeaders(404, -1)
                    exchange.close()
                }
            },
        ) { baseUrl ->
            val downloader = UpdateDownloader(updatesDir = updatesDir, userAgent = "WearBridge/test")
            val info = UpdateInfo(
                tag = "v0.9.2",
                version = "0.9.2",
                releaseUrl = "$baseUrl/tag",
                notes = "",
                publishedAt = "",
                apkDownloadUrl = "$baseUrl/missing.apk",
            )

            val result = downloader.download(info)
            assertTrue(result is UpdateDownloadResult.Failed)
            assertTrue((result as UpdateDownloadResult.Failed).message.contains("404"))
            assertTrue(updatesDir.listFiles().orEmpty().isEmpty())
        }
    }

    @Test
    fun cancellationStopsDownloadAndDeletesPartialFile() {
        val payload = fakeApkPayload(totalSize = 256 * 1024)
        val updatesDir = tempFolder.newFolder("updates_cancel")

        withServer(
            configure = { server ->
                server.createContext("/slow.apk") { exchange ->
                    exchange.sendResponseHeaders(200, payload.size.toLong())
                    exchange.responseBody.use { out ->
                        var offset = 0
                        while (offset < payload.size) {
                            val chunk = minOf(16 * 1024, payload.size - offset)
                            out.write(payload, offset, chunk)
                            out.flush()
                            offset += chunk
                        }
                    }
                }
            },
        ) { baseUrl ->
            val cancelled = AtomicBoolean(false)
            val downloader = UpdateDownloader(
                updatesDir = updatesDir,
                userAgent = "WearBridge/test",
                nowMs = { System.currentTimeMillis() },
            )
            val info = UpdateInfo(
                tag = "v0.9.3",
                version = "0.9.3",
                releaseUrl = "$baseUrl/tag",
                notes = "",
                publishedAt = "",
                apkDownloadUrl = "$baseUrl/slow.apk",
            )

            val result = downloader.download(
                info = info,
                isCancelled = { cancelled.get() },
                onProgress = { downloaded, _, _ ->
                    if (downloaded >= 0L) cancelled.set(true)
                },
            )

            assertEquals(UpdateDownloadResult.Cancelled, result)
            assertFalse(downloader.apkFileForTag("v0.9.3").exists())
            assertTrue(updatesDir.listFiles().orEmpty().isEmpty())
        }
    }

    @Test
    fun formatsByteSizesAndSanitizesTagFileNames() {
        assertEquals("512 B", UpdateDownloader.formatByteSize(512L))
        assertEquals("2.0 KB", UpdateDownloader.formatByteSize(2048L))
        assertEquals("5.50 MB", UpdateDownloader.formatByteSize((5.5 * 1024 * 1024).toLong()))
        assertEquals("WearBridge-v0.9.0-beta.8.apk", UpdateDownloader.apkFileNameForTag("v0.9.0-beta.8"))
        assertEquals("WearBridge-v1.0_rc_1.apk", UpdateDownloader.apkFileNameForTag("v1.0/rc:1"))

        val atomInfo = UpdateInfo(
            tag = "v0.9.0-beta.8",
            version = "0.9.0-beta.8",
            releaseUrl = "https://github.com/799953468/WearBrigde/releases/tag/v0.9.0-beta.8",
            notes = "",
            publishedAt = "",
            apkDownloadUrl = null,
        )
        assertEquals(
            "https://github.com/799953468/WearBrigde/releases/download/v0.9.0-beta.8/WearBridge-v0.9.0-beta.8.apk",
            atomInfo.resolvedApkDownloadUrl,
        )
    }
}
