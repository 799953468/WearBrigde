package com.alfred.wearbridge.data.watchlink

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.util.Log
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.watchlink.WatchDirectApkProtocol
import com.alfred.wearbridge.data.shell.RootShell
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Final outcome of waiting on a phone-side direct APK transfer session. */
sealed interface WatchDirectTransferOutcome {
    data class Completed(val transport: String) : WatchDirectTransferOutcome
    data class FallbackToDataLayer(val reason: String) : WatchDirectTransferOutcome
}

/** Handle representing an active phone-side direct APK listener (LAN TCP and/or Bluetooth RFCOMM). */
interface WatchDirectApkSession : Closeable {
    val hosts: List<String>
    val tcpPort: Int
    val btReady: Boolean
    val btMac: String

    fun awaitOutcome(acceptTimeoutMs: Long): WatchDirectTransferOutcome

    fun signalFallback(reason: String)
}

/** Factory for starting phone-side direct APK listener sessions (mockable in JVM tests). */
fun interface WatchDirectApkServerFactory {
    fun startSession(
        transferId: String,
        token: String,
        sizeBytes: Long,
        sha256: String,
        openPayload: () -> InputStream,
        onConnected: (transport: String) -> Unit,
        onProgress: (transport: String, fraction: Float?, bytesPerSecond: Long) -> Unit,
    ): WatchDirectApkSession?
}

/**
 * Android phone-side dual listener for direct WatchLink APK transfers:
 * - Tier 1: Ephemeral wildcard TCP `ServerSocket` serving LAN (`wlan*`) and Hotspot (`ap*`/`swlan*`)
 * - Tier 2: Insecure Bluetooth RFCOMM `BluetoothServerSocket` on [WatchDirectApkProtocol.RFCOMM_UUID]
 *
 * Both listeners remain open concurrently so if Tier 1 fails or drops mid-stream, the watch can
 * seamlessly reconnect over Tier 2 without an extra handshake round-trip.
 */
class AndroidWatchDirectApkServerFactory(
    private val appContext: Context,
) : WatchDirectApkServerFactory {

    private val btRootGrantAttempted = AtomicBoolean(false)

    override fun startSession(
        transferId: String,
        token: String,
        sizeBytes: Long,
        sha256: String,
        openPayload: () -> InputStream,
        onConnected: (transport: String) -> Unit,
        onProgress: (transport: String, fraction: Float?, bytesPerSecond: Long) -> Unit,
    ): WatchDirectApkSession? {
        val hosts = discoverPhoneCandidateIpv4s()
        val tcpServer = if (hosts.isNotEmpty()) openTcpServer() else null
        val (btServer, btMac) = openBluetoothRfcommServer()

        if (tcpServer == null && btServer == null) {
            return null
        }

        return DualDirectApkSession(
            hosts = if (tcpServer != null) hosts else emptyList(),
            tcpServer = tcpServer,
            btServer = btServer,
            btMac = btMac,
            transferId = transferId,
            token = token,
            sizeBytes = sizeBytes,
            sha256 = sha256,
            openPayload = openPayload,
            onConnected = onConnected,
            onProgress = onProgress,
        )
    }

    private fun discoverPhoneCandidateIpv4s(): List<String> {
        val collected = ArrayList<WatchDirectApkProtocol.InterfaceIpv4>()

        // 1. Collect active ConnectivityManager link addresses (fast path for active Wi-Fi).
        try {
            val cm = appContext.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            val networks = cm?.allNetworks.orEmpty()
            for (network in networks) {
                val lp = cm?.getLinkProperties(network) ?: continue
                val iface = lp.interfaceName.orEmpty()
                for (linkAddr in lp.linkAddresses) {
                    val addr = linkAddr.address as? Inet4Address ?: continue
                    val host = addr.hostAddress ?: continue
                    collected.add(WatchDirectApkProtocol.InterfaceIpv4(iface, host))
                }
            }
        } catch (_: Throwable) {
        }

        // 2. Enumerate NetworkInterfaces (essential for SoftAP / phone hotspot interfaces ap0/swlan0).
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback) {
                    continue
                }
                val name = nif.name.orEmpty()
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement() as? Inet4Address ?: continue
                    val host = addr.hostAddress ?: continue
                    collected.add(WatchDirectApkProtocol.InterfaceIpv4(name, host))
                }
            }
        } catch (_: Throwable) {
        }

        return WatchDirectApkProtocol.selectPhoneCandidateIpv4s(collected)
    }

    private fun openTcpServer(): ServerSocket? {
        return try {
            ServerSocket().apply {
                reuseAddress = true
                receiveBufferSize = WatchDirectApkProtocol.TCP_BUFFER_BYTES
                bind(InetSocketAddress(0))
            }
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "direct apk TCP server bind failed: ${t.message}")
            null
        }
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    private fun openBluetoothRfcommServer(): Pair<BluetoothServerSocket?, String> {
        if (!ensureBluetoothConnectPermission()) {
            return null to ""
        }
        return try {
            val btManager = appContext.getSystemService(BluetoothManager::class.java)
            val adapter = btManager?.adapter ?: return null to ""
            if (!adapter.isEnabled) {
                return null to ""
            }
            val server = adapter.listenUsingInsecureRfcommWithServiceRecord(
                WatchDirectApkProtocol.RFCOMM_SERVICE_NAME,
                WatchDirectApkProtocol.RFCOMM_UUID,
            )
            val rawMac = runCatching { adapter.address.orEmpty().trim() }.getOrDefault("")
            val safeMac = if (rawMac.equals("02:00:00:00:00:00", ignoreCase = true)) "" else rawMac
            server to safeMac
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "direct apk BT RFCOMM listen failed: ${t.message}")
            null to ""
        }
    }

    private fun ensureBluetoothConnectPermission(): Boolean {
        if (appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
            return true
        }
        if (btRootGrantAttempted.compareAndSet(false, true)) {
            try {
                RootShell.exec(
                    "pm grant ${appContext.packageName} ${Manifest.permission.BLUETOOTH_CONNECT}",
                    timeoutSec = 5L,
                )
            } catch (_: Throwable) {
            }
        }
        return appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }

    private class DualDirectApkSession(
        override val hosts: List<String>,
        private val tcpServer: ServerSocket?,
        private val btServer: BluetoothServerSocket?,
        override val btMac: String,
        private val transferId: String,
        private val token: String,
        private val sizeBytes: Long,
        private val sha256: String,
        private val openPayload: () -> InputStream,
        private val onConnected: (transport: String) -> Unit,
        private val onProgress: (transport: String, fraction: Float?, bytesPerSecond: Long) -> Unit,
    ) : WatchDirectApkSession {

        override val tcpPort: Int = tcpServer?.localPort ?: 0
        override val btReady: Boolean = btServer != null

        private val closed = AtomicBoolean(false)
        private val streamingActive = AtomicBoolean(false)
        private val completedLatch = CountDownLatch(1)
        private val outcomeRef = AtomicReference<WatchDirectTransferOutcome?>(null)
        private val activeClientCloseable = AtomicReference<Closeable?>(null)

        init {
            if (tcpServer != null) {
                Thread({ runTcpAcceptLoop(tcpServer) }, "WearBridge-DirectTcp-$transferId").apply {
                    isDaemon = true
                    start()
                }
            }
            if (btServer != null) {
                Thread({ runBtAcceptLoop(btServer) }, "WearBridge-DirectBt-$transferId").apply {
                    isDaemon = true
                    start()
                }
            }
        }

        override fun awaitOutcome(acceptTimeoutMs: Long): WatchDirectTransferOutcome {
            val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(acceptTimeoutMs)
            while (!closed.get()) {
                val existing = outcomeRef.get()
                if (existing != null) {
                    close()
                    return existing
                }
                if (streamingActive.get()) {
                    // Actively streaming on an authenticated direct socket; keep waiting until finish or I/O error.
                    completedLatch.await(250L, TimeUnit.MILLISECONDS)
                    continue
                }
                val remainingNs = deadlineNs - System.nanoTime()
                if (remainingNs <= 0L) {
                    val timeoutOutcome = WatchDirectTransferOutcome.FallbackToDataLayer("直连等待超时")
                    outcomeRef.compareAndSet(null, timeoutOutcome)
                    close()
                    return outcomeRef.get() ?: timeoutOutcome
                }
                val waitMs = minOf(250L, TimeUnit.NANOSECONDS.toMillis(remainingNs).coerceAtLeast(1L))
                completedLatch.await(waitMs, TimeUnit.MILLISECONDS)
            }
            close()
            return outcomeRef.get() ?: WatchDirectTransferOutcome.FallbackToDataLayer("直连通道已关闭")
        }

        override fun signalFallback(reason: String) {
            if (streamingActive.get()) {
                return
            }
            if (outcomeRef.compareAndSet(null, WatchDirectTransferOutcome.FallbackToDataLayer(reason))) {
                completedLatch.countDown()
                closeServersOnly()
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) {
                return
            }
            completedLatch.countDown()
            closeServersOnly()
            closeQuietly(activeClientCloseable.getAndSet(null))
        }

        private fun closeServersOnly() {
            closeQuietly(tcpServer)
            closeQuietly(btServer)
        }

        private fun closeQuietly(target: Closeable?) {
            if (target == null) {
                return
            }
            try {
                target.close()
            } catch (_: Throwable) {
            }
        }

        private fun runTcpAcceptLoop(server: ServerSocket) {
            while (!closed.get() && outcomeRef.get() == null) {
                val client: Socket = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                handleClient(
                    client = client,
                    transport = WatchDirectApkProtocol.TRANSPORT_LAN_TCP,
                    bufferBytes = WatchDirectApkProtocol.TCP_BUFFER_BYTES,
                    configure = {
                        client.tcpNoDelay = true
                        client.sendBufferSize = WatchDirectApkProtocol.TCP_BUFFER_BYTES * 2
                        client.soTimeout = CLIENT_SO_TIMEOUT_MS
                    },
                    input = client.getInputStream(),
                    output = client.getOutputStream(),
                )
            }
        }

        private fun runBtAcceptLoop(server: BluetoothServerSocket) {
            while (!closed.get() && outcomeRef.get() == null) {
                val client: BluetoothSocket = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                handleClient(
                    client = client,
                    transport = WatchDirectApkProtocol.TRANSPORT_BT_RFCOMM,
                    bufferBytes = WatchDirectApkProtocol.RFCOMM_BUFFER_BYTES,
                    configure = {},
                    input = client.inputStream,
                    output = client.outputStream,
                )
            }
        }

        private fun handleClient(
            client: Closeable,
            transport: String,
            bufferBytes: Int,
            configure: () -> Unit,
            input: InputStream,
            output: java.io.OutputStream,
        ) {
            var claimedStream = false
            try {
                configure()
                val ok = WatchDirectApkProtocol.serveAuthenticatedStream(
                    input = input,
                    output = output,
                    expectedTransferId = transferId,
                    expectedToken = token,
                    sizeBytes = sizeBytes,
                    expectedSha256 = sha256,
                    bufferBytes = bufferBytes,
                    openPayload = openPayload,
                    onAuthenticated = {
                        if (!streamingActive.compareAndSet(false, true)) {
                            throw IOException("另一条直连通道正在传输")
                        }
                        claimedStream = true
                        activeClientCloseable.set(client)
                        Log.i(PackageNames.LOG_TAG, "direct apk authenticated transport=$transport id=$transferId")
                        onConnected(transport)
                    },
                    onProgress = { sent, total, bps ->
                        val frac = if (total > 0L) {
                            (sent.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        } else {
                            null
                        }
                        onProgress(transport, frac, bps)
                    },
                )
                if (ok) {
                    Log.i(PackageNames.LOG_TAG, "direct apk completed transport=$transport id=$transferId")
                    if (outcomeRef.compareAndSet(null, WatchDirectTransferOutcome.Completed(transport))) {
                        completedLatch.countDown()
                        closeServersOnly()
                    }
                }
            } catch (t: Throwable) {
                if (!closed.get()) {
                    Log.w(PackageNames.LOG_TAG, "direct apk stream failed ($transport): ${t.message}")
                }
            } finally {
                if (claimedStream) {
                    activeClientCloseable.compareAndSet(client, null)
                    streamingActive.set(false)
                }
                closeQuietly(client)
            }
        }
    }

    companion object {
        private const val CLIENT_SO_TIMEOUT_MS = 20_000
    }
}
