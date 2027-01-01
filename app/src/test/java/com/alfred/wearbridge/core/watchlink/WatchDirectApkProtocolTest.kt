package com.alfred.wearbridge.core.watchlink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class WatchDirectApkProtocolTest {

    private fun sha256Hex(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
    }

    @Test
    fun loopbackTcpTransferRejectsWrongTokenThenStreamsFullPayloadAndAcks() {
        val payload = ByteArray(1_536 * 1024) { ((it * 31 + 7) and 0xFF).toByte() }
        val expectedSha = sha256Hex(payload)
        val transferId = "transfer_tcp_0001"
        val token = "a".repeat(64)

        val executor = Executors.newFixedThreadPool(2)
        val serverSocket = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        try {
            val port = serverSocket.localPort
            val progressReports = mutableListOf<Long>()

            val serverTask = executor.submit(
                Callable {
                    // First connection: bad token -> must return false and stay alive
                    val badClient = serverSocket.accept()
                    val badOk = badClient.use { sock ->
                        WatchDirectApkProtocol.serveAuthenticatedStream(
                            input = sock.getInputStream(),
                            output = sock.getOutputStream(),
                            expectedTransferId = transferId,
                            expectedToken = token,
                            sizeBytes = payload.size.toLong(),
                            expectedSha256 = expectedSha,
                            bufferBytes = WatchDirectApkProtocol.TCP_BUFFER_BYTES,
                            openPayload = { ByteArrayInputStream(payload) },
                        )
                    }
                    assertFalse(badOk)

                    // Second connection: valid token -> streams full payload & receives DONE ACK
                    val goodClient = serverSocket.accept()
                    goodClient.use { sock ->
                        WatchDirectApkProtocol.serveAuthenticatedStream(
                            input = sock.getInputStream(),
                            output = sock.getOutputStream(),
                            expectedTransferId = transferId,
                            expectedToken = token,
                            sizeBytes = payload.size.toLong(),
                            expectedSha256 = expectedSha,
                            bufferBytes = WatchDirectApkProtocol.TCP_BUFFER_BYTES,
                            openPayload = { ByteArrayInputStream(payload) },
                            onProgress = { sent, _, _ -> progressReports.add(sent) },
                        )
                    }
                },
            )

            // 1. Rogue client sends invalid token
            Socket("127.0.0.1", port).use { rogue ->
                rogue.getOutputStream().write(
                    WatchDirectApkProtocol.formatClientHello(transferId, "f".repeat(64)).toByteArray(Charsets.UTF_8),
                )
                rogue.getOutputStream().flush()
                val errLine = WatchDirectApkProtocol.readLineBounded(rogue.getInputStream())
                assertTrue(errLine.startsWith("ERR AUTH"))
            }

            // 2. Genuine watch client downloads & verifies SHA-256
            val receivedSink = ByteArrayOutputStream()
            val recvResult = Socket("127.0.0.1", port).use { client ->
                WatchDirectApkProtocol.receiveAuthenticatedStream(
                    input = client.getInputStream(),
                    output = client.getOutputStream(),
                    transferId = transferId,
                    token = token,
                    expectedSizeBytes = payload.size.toLong(),
                    expectedSha256 = expectedSha,
                    bufferBytes = WatchDirectApkProtocol.TCP_BUFFER_BYTES,
                    sinkOutput = receivedSink,
                )
            }

            assertTrue(serverTask.get(15L, TimeUnit.SECONDS))
            assertEquals(payload.size.toLong(), recvResult.bytesTransferred)
            assertEquals(expectedSha, recvResult.sha256)
            assertArrayEquals(payload, receivedSink.toByteArray())
            assertTrue(progressReports.isNotEmpty())
            assertEquals(payload.size.toLong(), progressReports.last())
        } finally {
            serverSocket.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun bidirectionalPipedStreamWorksWithoutHalfCloseForBluetoothRfcomm() {
        val payload = ByteArray(192 * 1024) { ((it * 17 + 3) and 0xFF).toByte() }
        val expectedSha = sha256Hex(payload)
        val transferId = "transfer_bt_0001"
        val token = "b".repeat(64)

        val watchToPhoneOut = PipedOutputStream()
        val watchToPhoneIn = PipedInputStream(watchToPhoneOut, 64 * 1024)
        val phoneToWatchOut = PipedOutputStream()
        val phoneToWatchIn = PipedInputStream(phoneToWatchOut, 64 * 1024)

        val executor = Executors.newSingleThreadExecutor()
        try {
            val serverFuture = executor.submit(
                Callable {
                    WatchDirectApkProtocol.serveAuthenticatedStream(
                        input = watchToPhoneIn,
                        output = phoneToWatchOut,
                        expectedTransferId = transferId,
                        expectedToken = token,
                        sizeBytes = payload.size.toLong(),
                        expectedSha256 = expectedSha,
                        bufferBytes = WatchDirectApkProtocol.RFCOMM_BUFFER_BYTES,
                        openPayload = { ByteArrayInputStream(payload) },
                    )
                },
            )

            val sink = ByteArrayOutputStream()
            val clientResult = WatchDirectApkProtocol.receiveAuthenticatedStream(
                input = phoneToWatchIn,
                output = watchToPhoneOut,
                transferId = transferId,
                token = token,
                expectedSizeBytes = payload.size.toLong(),
                expectedSha256 = expectedSha,
                bufferBytes = WatchDirectApkProtocol.RFCOMM_BUFFER_BYTES,
                sinkOutput = sink,
            )

            assertTrue(serverFuture.get(15L, TimeUnit.SECONDS))
            assertEquals(expectedSha, clientResult.sha256)
            assertArrayEquals(payload, sink.toByteArray())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun selectPhoneCandidateIpv4sAndWatchSubnetSortingFilterTunnelsAndPrioritizeWlan() {
        val candidates = listOf(
            WatchDirectApkProtocol.InterfaceIpv4("lo", "127.0.0.1"),
            WatchDirectApkProtocol.InterfaceIpv4("tun0", "10.0.0.2"),
            WatchDirectApkProtocol.InterfaceIpv4("rmnet_data0", "10.123.45.6"),
            WatchDirectApkProtocol.InterfaceIpv4("wlan0", "169.254.12.3"),
            WatchDirectApkProtocol.InterfaceIpv4("eth0", "8.8.8.8"),
            WatchDirectApkProtocol.InterfaceIpv4("ap0", "192.168.43.1"),
            WatchDirectApkProtocol.InterfaceIpv4("wlan0", "192.168.1.42"),
            WatchDirectApkProtocol.InterfaceIpv4("swlan0", "192.168.137.1"),
        )
        val selected = WatchDirectApkProtocol.selectPhoneCandidateIpv4s(candidates)
        assertEquals(listOf("192.168.1.42", "192.168.43.1", "192.168.137.1"), selected)

        val sortedForHotspotWatch = WatchDirectApkProtocol.sortHostsForWatchSubnet(
            hosts = selected,
            watchWifiIpv4 = "192.168.43.188",
        )
        assertEquals("192.168.43.1", sortedForHotspotWatch.first())
    }

    @Test
    fun transportNamesAndSpeedFormatting() {
        assertEquals("局域网直连", WatchDirectApkProtocol.transportDisplayName(WatchDirectApkProtocol.TRANSPORT_LAN_TCP))
        assertEquals("蓝牙直连", WatchDirectApkProtocol.transportDisplayName(WatchDirectApkProtocol.TRANSPORT_BT_RFCOMM))
        assertEquals("Data Layer", WatchDirectApkProtocol.transportDisplayName(WatchDirectApkProtocol.TRANSPORT_DATA_LAYER))
        assertEquals("", WatchDirectApkProtocol.formatSpeed(0L))
        assertEquals("512 KB/s", WatchDirectApkProtocol.formatSpeed(512L * 1024L))
        assertEquals("12.5 MB/s", WatchDirectApkProtocol.formatSpeed((12.5 * 1024.0 * 1024.0).toLong()))
    }
}
