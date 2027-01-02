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
import com.alfred.wearbridge.core.watchlink.WatchLinkAuth
import com.alfred.wearbridge.core.watchlink.WatchRemoteControlProtocol
import com.alfred.wearbridge.data.shell.RootShell
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Callbacks emitted by an active phone-side [WatchRemoteServerSession]. */
interface WatchRemoteServerCallbacks {
    fun onConnected(transport: String) {}
    fun onMeta(meta: WatchRemoteControlProtocol.MetaPacket) {}
    fun onVideoFrame(frame: WatchRemoteControlProtocol.VideoFramePacket) {}
    fun onStat(stat: WatchRemoteControlProtocol.StatPacket) {}
    fun onPong(clientTimestampMs: Long) {}
    fun onRemoteError(message: String) {}
    fun onDisconnected(reason: String) {}
}

/** Active full-duplex phone-side direct listener/connection for one remote control session. */
interface WatchRemoteServerSession : Closeable {
    val hosts: List<String>
    val tcpPort: Int
    val btReady: Boolean
    val btMac: String

    fun sendFrame(type: Int, flags: Int = 0, payload: ByteArray = ByteArray(0))
    fun sendStopAndClose(reason: String)
}

/** Factory for starting phone-side remote control direct listeners (mockable in JVM tests). */
fun interface WatchRemoteControlServerFactory {
    fun startSession(
        sessionId: String,
        token: String,
        callbacks: WatchRemoteServerCallbacks,
    ): WatchRemoteServerSession?
}

/**
 * Android phone-side dual listener for `WBRC1` full-duplex remote watch screen control:
 * - Tier 1: Ephemeral wildcard TCP `ServerSocket` on phone LAN / hotspot IPv4 interfaces
 * - Tier 2: Insecure Bluetooth RFCOMM `BluetoothServerSocket` on [WatchRemoteControlProtocol.RFCOMM_UUID]
 *
 * Accepts the first authenticated watch connection, closes both listening sockets immediately,
 * and runs concurrent binary frame reader + bounded writer (with `TOUCH_ACTION_MOVE` coalescing
 * so pointer drags stay responsive even over Bluetooth RFCOMM).
 */
class AndroidWatchRemoteControlServerFactory(
    private val appContext: Context,
) : WatchRemoteControlServerFactory {

    private val btRootGrantAttempted = AtomicBoolean(false)

    override fun startSession(
        sessionId: String,
        token: String,
        callbacks: WatchRemoteServerCallbacks,
    ): WatchRemoteServerSession? {
        val hosts = discoverPhoneCandidateIpv4s()
        val tcpServer = if (hosts.isNotEmpty()) openTcpServer() else null
        val (btServer, btMac) = openBluetoothRfcommServer()

        if (tcpServer == null && btServer == null) {
            return null
        }

        return DualRemoteServerSession(
            hosts = if (tcpServer != null) hosts else emptyList(),
            tcpServer = tcpServer,
            btServer = btServer,
            btMac = btMac,
            sessionId = sessionId,
            token = token,
            callbacks = callbacks,
        )
    }

    private fun discoverPhoneCandidateIpv4s(): List<String> {
        val collected = ArrayList<WatchDirectApkProtocol.InterfaceIpv4>()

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
                receiveBufferSize = TCP_BUFFER_BYTES
                bind(InetSocketAddress(0))
            }
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "remote control TCP server bind failed: ${t.message}")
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
                WatchRemoteControlProtocol.RFCOMM_SERVICE_NAME,
                WatchRemoteControlProtocol.RFCOMM_UUID,
            )
            val rawMac = runCatching { adapter.address.orEmpty().trim() }.getOrDefault("")
            val safeMac = if (rawMac.equals("02:00:00:00:00:00", ignoreCase = true)) "" else rawMac
            server to safeMac
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "remote control BT RFCOMM listen failed: ${t.message}")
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

    private class DualRemoteServerSession(
        override val hosts: List<String>,
        private val tcpServer: ServerSocket?,
        private val btServer: BluetoothServerSocket?,
        override val btMac: String,
        private val sessionId: String,
        private val token: String,
        private val callbacks: WatchRemoteServerCallbacks,
    ) : WatchRemoteServerSession {

        private data class OutboundPacket(
            val type: Int,
            val flags: Int,
            val seq: Int,
            val payload: ByteArray,
        )

        override val tcpPort: Int = tcpServer?.localPort ?: 0
        override val btReady: Boolean = btServer != null

        private val closed = AtomicBoolean(false)
        private val connectedClaimed = AtomicBoolean(false)
        private val disconnectedNotified = AtomicBoolean(false)
        private val outboundSeq = AtomicInteger(0)

        private val writeLock = ReentrantLock()
        private val writeNotEmpty = writeLock.newCondition()
        private val writeQueue = ArrayDeque<OutboundPacket>(64)
        private val activeClientRef = AtomicReference<Closeable?>(null)
        private val pingScheduler: ScheduledExecutorService =
            Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "WearBridge-RcPing").apply { isDaemon = true }
            }

        init {
            if (tcpServer != null) {
                Thread({ runTcpAcceptLoop(tcpServer) }, "WearBridge-RcTcpAccept").apply {
                    isDaemon = true
                    start()
                }
            }
            if (btServer != null) {
                Thread({ runBtAcceptLoop(btServer) }, "WearBridge-RcBtAccept").apply {
                    isDaemon = true
                    start()
                }
            }
        }

        override fun sendFrame(type: Int, flags: Int, payload: ByteArray) {
            if (closed.get() || !connectedClaimed.get()) {
                return
            }
            val pkt = OutboundPacket(
                type = type,
                flags = flags,
                seq = outboundSeq.getAndIncrement() and 0xFFFF,
                payload = payload,
            )
            writeLock.withLock {
                if (closed.get()) {
                    return
                }
                // Coalesce back-to-back MOVE updates for the same pointer so drags stay zero-lag.
                if (type == WatchRemoteControlProtocol.TYPE_TOUCH &&
                    payload.size >= 2 &&
                    (payload[0].toInt() and 0xFF) == WatchRemoteControlProtocol.TOUCH_ACTION_MOVE
                ) {
                    val last = writeQueue.peekLast()
                    if (last != null &&
                        last.type == WatchRemoteControlProtocol.TYPE_TOUCH &&
                        last.payload.size >= 2 &&
                        (last.payload[0].toInt() and 0xFF) == WatchRemoteControlProtocol.TOUCH_ACTION_MOVE &&
                        last.payload[1] == payload[1]
                    ) {
                        writeQueue.removeLast()
                    }
                }
                if (writeQueue.size >= MAX_OUTBOUND_QUEUE) {
                    writeQueue.pollFirst()
                }
                writeQueue.addLast(pkt)
                writeNotEmpty.signalAll()
            }
        }

        override fun sendStopAndClose(reason: String) {
            if (connectedClaimed.get() && !closed.get()) {
                sendFrame(
                    type = WatchRemoteControlProtocol.TYPE_STOP,
                    payload = WatchRemoteControlProtocol.encodeUtf8(reason),
                )
                try {
                    Thread.sleep(60L)
                } catch (_: InterruptedException) {
                }
            }
            closeWithReason(reason, notifyDisconnect = false)
        }

        override fun close() {
            closeWithReason("连接已关闭", notifyDisconnect = false)
        }

        private fun closeWithReason(reason: String, notifyDisconnect: Boolean) {
            val firstClose = closed.compareAndSet(false, true)
            if (firstClose) {
                try {
                    pingScheduler.shutdownNow()
                } catch (_: Throwable) {
                }
                closeQuietly(tcpServer)
                closeQuietly(btServer)
                closeQuietly(activeClientRef.getAndSet(null))
                writeLock.withLock {
                    writeQueue.clear()
                    writeNotEmpty.signalAll()
                }
            }
            if (notifyDisconnect && disconnectedNotified.compareAndSet(false, true)) {
                callbacks.onDisconnected(reason)
            }
        }

        private fun runTcpAcceptLoop(server: ServerSocket) {
            while (!closed.get() && !connectedClaimed.get()) {
                val client: Socket = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                handleAcceptedClient(
                    client = client,
                    expectedTransport = WatchRemoteControlProtocol.TRANSPORT_LAN_TCP,
                    bufferBytes = TCP_BUFFER_BYTES,
                    configure = {
                        client.tcpNoDelay = true
                        client.receiveBufferSize = TCP_BUFFER_BYTES
                        client.sendBufferSize = 64 * 1024
                        client.soTimeout = HANDSHAKE_TIMEOUT_MS
                    },
                    afterHandshake = {
                        client.soTimeout = 0
                    },
                    input = client.getInputStream(),
                    output = client.getOutputStream(),
                )
            }
        }

        private fun runBtAcceptLoop(server: BluetoothServerSocket) {
            while (!closed.get() && !connectedClaimed.get()) {
                val client: BluetoothSocket = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                handleAcceptedClient(
                    client = client,
                    expectedTransport = WatchRemoteControlProtocol.TRANSPORT_BT_RFCOMM,
                    bufferBytes = RFCOMM_BUFFER_BYTES,
                    configure = {},
                    afterHandshake = {},
                    input = client.inputStream,
                    output = client.outputStream,
                )
            }
        }

        private fun handleAcceptedClient(
            client: Closeable,
            expectedTransport: String,
            bufferBytes: Int,
            configure: () -> Unit,
            afterHandshake: () -> Unit,
            input: InputStream,
            output: OutputStream,
        ) {
            var claimed = false
            try {
                configure()
                val helloLine = WatchRemoteControlProtocol.readLineBounded(input)
                val hello = WatchRemoteControlProtocol.parseClientHello(helloLine)
                if (hello == null ||
                    hello.sessionId != sessionId ||
                    !WatchLinkAuth.constantTimeEquals(hello.token, token)
                ) {
                    try {
                        output.write(WatchRemoteControlProtocol.formatError("AUTH").toByteArray(StandardCharsets.UTF_8))
                        output.flush()
                    } catch (_: Throwable) {
                    }
                    closeQuietly(client)
                    return
                }
                if (!connectedClaimed.compareAndSet(false, true)) {
                    try {
                        output.write(WatchRemoteControlProtocol.formatError("ALREADY_CONNECTED").toByteArray(StandardCharsets.UTF_8))
                        output.flush()
                    } catch (_: Throwable) {
                    }
                    closeQuietly(client)
                    return
                }
                claimed = true
                activeClientRef.set(client)
                closeQuietly(tcpServer)
                closeQuietly(btServer)

                output.write(WatchRemoteControlProtocol.formatServerOk().toByteArray(StandardCharsets.UTF_8))
                output.flush()
                afterHandshake()

                val transport = expectedTransport
                Log.i(PackageNames.LOG_TAG, "remote control connected transport=$transport sid=$sessionId")
                callbacks.onConnected(transport)

                startWriterThread(output, bufferBytes)
                startPingLoop()
                runReaderLoop(input, bufferBytes)
            } catch (t: Throwable) {
                if (!closed.get()) {
                    Log.w(PackageNames.LOG_TAG, "remote control socket ended ($expectedTransport): ${t.message}")
                    if (claimed) {
                        closeWithReason(
                            reason = "直连通道断开：${t.message ?: t.javaClass.simpleName}",
                            notifyDisconnect = true,
                        )
                    }
                }
            } finally {
                if (!claimed) {
                    closeQuietly(client)
                }
            }
        }

        private fun startWriterThread(rawOutput: OutputStream, bufferBytes: Int) {
            Thread({
                val out = BufferedOutputStream(rawOutput, minOf(bufferBytes, 64 * 1024))
                while (!closed.get()) {
                    val pkt = writeLock.withLock {
                        while (!closed.get() && writeQueue.isEmpty()) {
                            try {
                                writeNotEmpty.await(250L, TimeUnit.MILLISECONDS)
                            } catch (_: InterruptedException) {
                                return@Thread
                            }
                        }
                        if (closed.get()) null else writeQueue.pollFirst()
                    } ?: break

                    try {
                        WatchRemoteControlProtocol.writeFrame(
                            output = out,
                            type = pkt.type,
                            flags = pkt.flags,
                            seq = pkt.seq,
                            payload = pkt.payload,
                            flush = true,
                        )
                    } catch (t: Throwable) {
                        if (!closed.get()) {
                            Log.w(PackageNames.LOG_TAG, "remote control write failed: ${t.message}")
                            closeWithReason("发送控制指令失败，连接已断开", notifyDisconnect = true)
                        }
                        break
                    }
                }
            }, "WearBridge-RcWriter").apply {
                isDaemon = true
                start()
            }
        }

        private fun startPingLoop() {
            pingScheduler.scheduleWithFixedDelay(
                {
                    if (!closed.get() && connectedClaimed.get()) {
                        sendFrame(
                            type = WatchRemoteControlProtocol.TYPE_PING,
                            payload = WatchRemoteControlProtocol.encodeTimestamp(System.currentTimeMillis()),
                        )
                    }
                },
                1_500L,
                PING_INTERVAL_MS,
                TimeUnit.MILLISECONDS,
            )
        }

        private fun runReaderLoop(rawInput: InputStream, bufferBytes: Int) {
            val input = BufferedInputStream(rawInput, bufferBytes)
            while (!closed.get()) {
                val frame = WatchRemoteControlProtocol.readFrame(input) ?: break
                when (frame.type) {
                    WatchRemoteControlProtocol.TYPE_META -> {
                        WatchRemoteControlProtocol.decodeMeta(frame.payload)?.let { meta ->
                            callbacks.onMeta(meta)
                        }
                    }

                    WatchRemoteControlProtocol.TYPE_VIDEO_FRAME -> {
                        WatchRemoteControlProtocol.decodeVideoFrame(frame)?.let { video ->
                            callbacks.onVideoFrame(video)
                        }
                    }

                    WatchRemoteControlProtocol.TYPE_STAT -> {
                        WatchRemoteControlProtocol.decodeStat(frame.payload)?.let { stat ->
                            callbacks.onStat(stat)
                        }
                    }

                    WatchRemoteControlProtocol.TYPE_PONG -> {
                        WatchRemoteControlProtocol.decodeTimestamp(frame.payload)?.let { ts ->
                            callbacks.onPong(ts)
                        }
                    }

                    WatchRemoteControlProtocol.TYPE_ERROR -> {
                        val msg = WatchRemoteControlProtocol.decodeUtf8(frame.payload)
                            .ifBlank { "手表端控屏异常" }
                        callbacks.onRemoteError(msg)
                    }

                    WatchRemoteControlProtocol.TYPE_STOP -> {
                        val reason = WatchRemoteControlProtocol.decodeUtf8(frame.payload)
                            .ifBlank { "手表端已结束控屏" }
                        closeWithReason(reason, notifyDisconnect = true)
                        return
                    }
                }
            }
            if (!closed.get()) {
                closeWithReason("与手表的直连通道已断开", notifyDisconnect = true)
            }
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
    }

    companion object {
        private const val TCP_BUFFER_BYTES = 128 * 1024
        private const val RFCOMM_BUFFER_BYTES = 32 * 1024
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val PING_INTERVAL_MS = 3_000L
        private const val MAX_OUTBOUND_QUEUE = 96
    }
}
