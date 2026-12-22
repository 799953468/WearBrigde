package com.alfred.wearbridge.hook.apk

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pDeviceList
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.alfred.wearbridge.core.apk.WifiDirectTransferPolicy
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Fixes Samsung watch-plugin (`watchuniteplugin` / `watch7plugin` / `waterplugin`) Wi-Fi Direct
 * handshake failures, state-machine deadlocks, and socket streaming bottlenecks:
 *
 * 1. Prevents premature `-4 (DEVICE_NOT_FOUND)` aborts on initial empty `PEERS_CHANGED` broadcasts,
 *    normalizes MAC case comparisons, and escalates API 33+ social-channel scans to full-band scans.
 * 2. Fixes cold-init `mIsWifiP2pEnabled` sticky-broadcast race (`-9` / `-5`), background plugin
 *    permission gate false-negatives, null `btAddress` on `P2P_FEATURE`, leaked `"watchface"`
 *    callers in `WiFiDirectManager.disconnect()`, non-Group-Owner 30 s hangs, and null
 *    `WiFiDirectMessenger.connectedNode` message drops.
 * 3. Eliminates permanent `AppPackageTransferJob` queue deadlocks when watch Wi-Fi fails to enable,
 *    when `watchface_wifi_flag_request` times out (12 s vs 60 s), or when `WATCHFACE_WIFI_SERVER_READY`
 *    fails/stalls, falling back immediately to Bluetooth `ChannelClient`.
 * 4. Replaces unbuffered 8 KB TCP streaming and broken 1-shot connect loops in `FileTransferSender`
 *    with P2P interface binding (VPN-safe), fast 6x connect retries, 512 KB `SO_SNDBUF`, 256 KB
 *    buffered output, 128 KB read chunks, `File.length()`, and a 15 s `"done"` ACK read window.
 */
internal object WatchWifiDirectTurboHook {
    private const val CONTENT_EXT_CLASS =
        "com.samsung.android.companionservice.watchface.resource.ContentExtensionKt"
    private const val TRANSPORTING_CACHE_CLASS =
        "com.samsung.android.companionservice.watchface.resource.data.WatchFaceTransportingCache"
    private const val DATAMAP_EXT_CLASS =
        "com.samsung.android.companionservice.watchface.resource.data.WatchFaceDataMapFavoriteExtension"
    private const val WIFI_DIRECT_UTILS_COMPANION_CLASS =
        "com.samsung.android.companionservice.connection.wifip2p.utils.WiFiDirectUtils\$Companion"
    private const val WIFI_DIRECT_MANAGER_CLASS =
        "com.samsung.android.companionservice.connection.wifip2p.WiFiDirectManager"
    private const val WIFI_DIRECT_MESSENGER_CLASS =
        "com.samsung.android.companionservice.connection.wifip2p.WiFiDirectMessenger"
    private const val SHARED_PREF_UTIL_CLASS =
        "com.samsung.android.companionservice.connection.bluetooth.util.SharedPrefUtil"
    private const val WATCH_DATA_CLASS =
        "com.samsung.android.companionservice.connection.bluetooth.watch.WatchData"
    private const val WIFI_DIRECT_DATA_HELPER_CLASS =
        "com.samsung.android.companionservice.watchface.filetransfer.wifi.WifiDirectDataHelper"
    private const val WIFI_DIRECT_DATA_SENDER_CLASS =
        "com.samsung.android.companionservice.watchface.filetransfer.wifi.sender.WifiDirectDataSender"
    private const val FILE_TRANSFER_SENDER_CLASS =
        "com.samsung.android.companionservice.watchface.filetransfer.wifi.sender.FileTransferSender"
    private const val WATCHFACE_WIFI_UTIL_CLASS =
        "com.samsung.android.companionservice.watchface.util.WatchFaceWifiDirectUtil"
    private const val WATCHFACE_TIMER_CLASS =
        "com.samsung.android.companionservice.watchface.util.WatchFaceTimer"

    private const val VAL_APPLICATION_PACKAGE = "application_package"
    private const val APP_PACKAGE_JOB_ID = "AppPackageTransferJob"
    private const val CALLER_WATCHFACE = "watchface"
    private const val MAX_QUEUED_P2P_MESSAGES = 4
    private const val SETUP_CLIENT_REFRESH_COOLDOWN_MS = 1_500L

    private data class FlagTimerContext(
        val classLoader: ClassLoader,
        val helper: Any,
        val fileName: String,
    )

    private val installed = AtomicBoolean(false)
    private val copyUriFastPathActive = AtomicBoolean(false)
    private val discoveryStartedAtMs = AtomicLong(0L)
    private val discoverySessionToken = AtomicLong(0L)
    private val fullChannelScanEscalated = AtomicBoolean(false)
    private val lastSetupClientRefreshMs = AtomicLong(0L)
    private val pendingP2pMessages = ConcurrentLinkedQueue<JSONObject>()
    private val flagTimerContext = ThreadLocal<FlagTimerContext?>()

    private val watchdogExecutor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "WearBridge-WifiDirectWatchdog").apply { isDaemon = true }
        }

    fun install(cl: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        installContentCopyFastHook(cl)
        installWifiDirectUtilsHook(cl)
        installWifiDirectMessengerHooks(cl)
        installWifiDirectManagerHooks(cl)
        installWifiDirectDataHelperHooks(cl)
        installFileTransferTurboHooks(cl)
        HookLog.i("watch wifi direct turbo & reliability hooks installed")
    }

    fun isCopyUriFastPathActive(): Boolean = copyUriFastPathActive.get()

    /**
     * Unsticks any wedged `AppPackageTransferJob`, orphaned `WifiDirectDataHelper` state, or leaked
     * `"watchface"` P2P caller before starting a fresh Wi-Fi Direct push.
     */
    fun resetStaleTransferState(cl: ClassLoader, messenger: Any) {
        ignoreErrors {
            val jobLauncher = runOrNull { Reflect.getObjectField(messenger, "jobLauncher") }
            val helper = runOrNull { Reflect.getObjectField(messenger, "wifiDirectDataHelper") }

            if (jobLauncher != null) {
                ignoreErrors { Reflect.callMethod(jobLauncher, "removeJobInQueue", APP_PACKAGE_JOB_ID) }
                val isAppPkgCurrent =
                    runOrNull { Reflect.callMethod(jobLauncher, "isCurrentJob", APP_PACKAGE_JOB_ID) as? Boolean } ?: false
                if (isAppPkgCurrent) {
                    HookLog.i("watch wifi direct clearing wedged AppPackageTransferJob before new push")
                    ignoreErrors { Reflect.callMethod(messenger, "clearWifiDirectDataHelper") }
                    ignoreErrors { Reflect.callMethod(jobLauncher, "finishThenLaunchNext", APP_PACKAGE_JOB_ID) }
                } else if (helper != null) {
                    val currentJob = runOrNull { Reflect.getObjectField(jobLauncher, "currentDataJob") }
                    val flagTimer = runOrNull { Reflect.getObjectField(helper, "flagResponseTimer") }
                    val dataSender = runOrNull { Reflect.getObjectField(helper, "dataSender") }
                    val dataReceiver = runOrNull { Reflect.getObjectField(helper, "dataReceiver") }
                    if (currentJob != null && flagTimer == null && dataSender == null && dataReceiver == null) {
                        val currentJobId = runOrNull { Reflect.callMethod(currentJob, "getId") as? String }.orEmpty()
                        HookLog.i("watch wifi direct clearing orphaned job '$currentJobId' before push")
                        ignoreErrors { Reflect.callMethod(messenger, "clearWifiDirectDataHelper") }
                        if (currentJobId.isNotEmpty()) {
                            ignoreErrors { Reflect.callMethod(jobLauncher, "finishThenLaunchNext", currentJobId) }
                        } else {
                            ignoreErrors { Reflect.callMethod(jobLauncher, "clear") }
                        }
                    }
                }
            }

            // Also prune a stale idle "watchface" entry in WiFiDirectManager.mCaller if state == 0.
            val mgrCls = Reflect.loadClassOrNull(WIFI_DIRECT_MANAGER_CLASS, cl)
            val mgrInstance = mgrCls?.let { runOrNull { Reflect.getStaticObjectField(it, "instance") } }
            if (mgrInstance != null) {
                val state = getManagerState(mgrInstance)
                val callers = runOrNull { Reflect.getObjectField(mgrInstance, "mCaller") as? MutableMap<*, *> }
                if (state == 0 && callers != null && callers.containsKey(CALLER_WATCHFACE)) {
                    @Suppress("UNCHECKED_CAST")
                    (callers as MutableMap<Any?, Any?>).remove(CALLER_WATCHFACE)
                    HookLog.i("watch wifi direct pruned stale idle '$CALLER_WATCHFACE' P2P caller")
                }
            }
        }
    }

    private fun installContentCopyFastHook(cl: ClassLoader) {
        val extCls = Reflect.loadClassOrNull(CONTENT_EXT_CLASS, cl) ?: return
        val method = Reflect.findMatchingMethod(extCls) {
            it.name == "copyUriToFile" &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 2 &&
                it.parameterTypes[0] == Uri::class.java &&
                it.parameterTypes[1] == Context::class.java
        } ?: return

        safely("hook ContentExtensionKt.copyUriToFile") {
            HookRuntime.hook(method).intercept { chain ->
                val uri = chain.args.getOrNull(0) as? Uri ?: return@intercept false
                val context = chain.args.getOrNull(1) as? Context ?: return@intercept false
                fastCopyUriToPluginFiles(extCls, uri, context)
            }
            copyUriFastPathActive.set(true)
        }
    }

    private fun fastCopyUriToPluginFiles(extCls: Class<*>, uri: Uri, context: Context): Boolean {
        return try {
            val fileName = when (uri.scheme) {
                "file" -> uri.path?.let(::File)?.name.orEmpty()
                else -> runOrNull {
                    Reflect.callStaticMethod(extCls, "getFileName", uri, context) as? String
                }.orEmpty()
            }
            if (fileName.isBlank()) return false
            val targetFile = File(context.filesDir, fileName)

            if (uri.scheme == "file") {
                val sourceFile = uri.path?.let(::File)
                if (sourceFile != null &&
                    sourceFile.isFile &&
                    sourceFile.length() > 0L &&
                    sourceFile.canonicalPath == targetFile.canonicalPath
                ) {
                    return true
                }
            }

            val input = context.contentResolver.openInputStream(uri) ?: return false
            input.use { rawIn ->
                BufferedInputStream(rawIn, WifiDirectTransferPolicy.FILE_STAGE_BUFFER_BYTES).use { bufferedIn ->
                    BufferedOutputStream(
                        FileOutputStream(targetFile),
                        WifiDirectTransferPolicy.FILE_STAGE_BUFFER_BYTES,
                    ).use { bufferedOut ->
                        val buf = ByteArray(WifiDirectTransferPolicy.FILE_STAGE_BUFFER_BYTES)
                        while (true) {
                            val n = bufferedIn.read(buf)
                            if (n < 0) break
                            if (n > 0) bufferedOut.write(buf, 0, n)
                        }
                        bufferedOut.flush()
                    }
                }
            }
            targetFile.isFile && targetFile.length() > 0L
        } catch (t: Throwable) {
            HookLog.e("fastCopyUriToPluginFiles failed for $uri", t)
            false
        }
    }

    private fun installWifiDirectUtilsHook(cl: ClassLoader) {
        val companionCls = Reflect.loadClassOrNull(WIFI_DIRECT_UTILS_COMPANION_CLASS, cl) ?: return
        for (method in Reflect.findMethods(companionCls, "isAvailableUsingWiFiDirect")) {
            if (method.parameterCount == 3) {
                safely("hook WiFiDirectUtils\$Companion.isAvailableUsingWiFiDirect") {
                    HookRuntime.hook(method).intercept { chain ->
                        val original = (chain.proceed() as? Boolean) ?: false
                        if (original) return@intercept true
                        val context = chain.args.getOrNull(0) as? Context ?: return@intercept false
                        if (hasRuntimeP2pPermission(context)) {
                            HookLog.i("watch wifi p2p allowed in background (runtime Wi-Fi Direct permission granted)")
                            return@intercept true
                        }
                        false
                    }
                }
            }
        }
    }

    private fun hasRuntimeP2pPermission(context: Context): Boolean {
        val hasNearby = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) == PackageManager.PERMISSION_GRANTED
        if (hasNearby) return true
        return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun installWifiDirectMessengerHooks(cl: ClassLoader) {
        val messengerCls = Reflect.loadClassOrNull(WIFI_DIRECT_MESSENGER_CLASS, cl) ?: return

        for (method in Reflect.findMethods(messengerCls, "checkConnectedNode")) {
            if (method.parameterCount == 1) {
                safely("hook WiFiDirectMessenger.checkConnectedNode") {
                    HookRuntime.hook(method).intercept { chain ->
                        val result = chain.proceed()
                        val messenger = chain.thisObject ?: return@intercept result
                        var node = runOrNull { Reflect.getObjectField(messenger, "connectedNode") }
                        if (node == null) {
                            val nodes = chain.args.getOrNull(0) as? List<*>
                            val fallback = nodes?.firstOrNull { it != null }
                            if (fallback != null) {
                                ignoreErrors {
                                    Reflect.setObjectField(messenger, "connectedNode", fallback)
                                    node = fallback
                                    HookLog.i("watch wifi p2p messenger adopted connected watch node (non-nearby fallback)")
                                }
                            }
                        }
                        if (node != null) {
                            flushPendingP2pMessages(messenger)
                        }
                        result
                    }
                }
            }
        }

        for (method in Reflect.findMethods(messengerCls, "sendMessage")) {
            if (method.parameterCount == 1) {
                safely("hook WiFiDirectMessenger.sendMessage") {
                    HookRuntime.hook(method).intercept { chain ->
                        val messenger = chain.thisObject ?: return@intercept chain.proceed()
                        val json = chain.args.getOrNull(0) as? JSONObject ?: return@intercept chain.proceed()
                        val node = runOrNull { Reflect.getObjectField(messenger, "connectedNode") }
                        if (node != null) {
                            return@intercept chain.proceed()
                        }

                        enqueuePendingP2pMessage(json)
                        val now = SystemClock.elapsedRealtime()
                        val prev = lastSetupClientRefreshMs.get()
                        if (now - prev >= SETUP_CLIENT_REFRESH_COOLDOWN_MS &&
                            lastSetupClientRefreshMs.compareAndSet(prev, now)
                        ) {
                            val context = runOrNull {
                                val mgr = Reflect.getObjectField(messenger, "manager")
                                mgr?.let { Reflect.getObjectField(it, "mContext") as? Context }
                            }
                            if (context != null) {
                                HookLog.i("watch wifi p2p connectedNode is null; refreshing setupClient & queuing msg")
                                ignoreErrors { Reflect.callMethod(messenger, "setupClient", context) }
                            }
                        }
                        null
                    }
                }
            }
        }
    }

    private fun enqueuePendingP2pMessage(json: JSONObject) {
        pendingP2pMessages.offer(json)
        while (pendingP2pMessages.size > MAX_QUEUED_P2P_MESSAGES) {
            pendingP2pMessages.poll()
        }
    }

    private fun flushPendingP2pMessages(messenger: Any) {
        while (true) {
            val msg = pendingP2pMessages.poll() ?: break
            ignoreErrors {
                HookLog.i("watch wifi p2p flushing queued P2P control message: ${msg.optString("msgId")}")
                Reflect.callMethod(messenger, "sendMessage", msg)
            }
        }
    }

    private fun installWifiDirectManagerHooks(cl: ClassLoader) {
        val mgrCls = Reflect.loadClassOrNull(WIFI_DIRECT_MANAGER_CLASS, cl) ?: return

        for (method in Reflect.findMethods(mgrCls, "connect")) {
            if (method.parameterCount == 0) {
                safely("hook WiFiDirectManager.connect") {
                    HookRuntime.hook(method).intercept { chain ->
                        chain.thisObject?.let(::syncP2pEnabledWithSystemWifi)
                        chain.proceed()
                    }
                }
            }
        }

        for (method in Reflect.findMethods(mgrCls, "discoverPeers")) {
            if (method.parameterCount == 0) {
                safely("hook WiFiDirectManager.discoverPeers") {
                    HookRuntime.hook(method).intercept { chain ->
                        val mgr = chain.thisObject ?: return@intercept chain.proceed()
                        syncP2pEnabledWithSystemWifi(mgr)
                        val token = discoverySessionToken.incrementAndGet()
                        discoveryStartedAtMs.set(SystemClock.elapsedRealtime())
                        fullChannelScanEscalated.set(false)

                        val result = chain.proceed()
                        if (getManagerState(mgr) == 4) {
                            scheduleDiscoveryWatchdogs(mgr, token)
                        }
                        result
                    }
                }
            }
        }

        for (method in Reflect.findMethods(mgrCls, "handlePeerList")) {
            if (method.parameterCount == 1) {
                safely("hook WiFiDirectManager.handlePeerList") {
                    HookRuntime.hook(method).intercept { chain ->
                        val mgr = chain.thisObject ?: return@intercept chain.proceed()
                        if (getManagerState(mgr) != 4) return@intercept null

                        val peerList = chain.args.getOrNull(0) as? WifiP2pDeviceList
                        val devices: Collection<WifiP2pDevice> = peerList?.deviceList ?: emptyList()
                        val expectedMacs = resolveExpectedWatchP2pMacs(mgr, cl)

                        if (expectedMacs.isNotEmpty() && devices.isNotEmpty()) {
                            val matched = devices.firstOrNull { device ->
                                expectedMacs.any { expected ->
                                    WifiDirectTransferPolicy.matchesPeerMac(expected, device.deviceAddress)
                                }
                            }
                            if (matched != null) {
                                HookLog.i("watch wifi p2p found watch peer: ${matched.deviceName} [${matched.deviceAddress}]")
                                Reflect.setObjectField(mgr, "mRemoteWifiP2pDevice", matched)
                                Reflect.callMethod(mgr, "doNextStep")
                                return@intercept null
                            }
                        }

                        val now = SystemClock.elapsedRealtime()
                        val started = discoveryStartedAtMs.get()
                        if (!WifiDirectTransferPolicy.shouldAbortPeerDiscovery(started, now)) {
                            if (WifiDirectTransferPolicy.shouldEscalateToFullChannelDiscovery(
                                    discoveryStartedAtMs = started,
                                    alreadyEscalated = fullChannelScanEscalated.get(),
                                    nowMs = now,
                                ) && fullChannelScanEscalated.compareAndSet(false, true)
                            ) {
                                triggerFullChannelDiscovery(mgr)
                            }
                            return@intercept null
                        }

                        stopDiscoveryAndNotifyNotFound(mgr)
                        null
                    }
                }
            }
        }

        for (method in Reflect.findMethods(mgrCls, "onWifiP2pFeatureExchange")) {
            if (method.parameterCount == 3) {
                safely("hook WiFiDirectManager.onWifiP2pFeatureExchange") {
                    HookRuntime.hook(method).intercept { chain ->
                        val mgr = chain.thisObject ?: return@intercept chain.proceed()
                        val btAddr = chain.args.getOrNull(0) as? String
                        if (btAddr.isNullOrBlank()) {
                            val fallbackBt = resolveFallbackWatchBtAddress(mgr, cl)
                            if (!fallbackBt.isNullOrBlank()) {
                                HookLog.i("watch wifi p2p recovered missing btAddress=$fallbackBt on feature exchange")
                                return@intercept chain.proceed(
                                    arrayOf(fallbackBt, chain.args[1], chain.args[2]),
                                )
                            }
                        }
                        chain.proceed()
                    }
                }
            }
        }

        for (method in Reflect.findMethods(mgrCls, "onConnectionInfoAvailable")) {
            if (method.parameterCount == 1) {
                safely("hook WiFiDirectManager.onConnectionInfoAvailable") {
                    HookRuntime.hook(method).intercept { chain ->
                        val mgr = chain.thisObject ?: return@intercept chain.proceed()
                        val info = chain.args.getOrNull(0) as? WifiP2pInfo ?: return@intercept chain.proceed()
                        val goAddr = info.groupOwnerAddress?.hostAddress
                        if (info.groupFormed && !info.isGroupOwner && !goAddr.isNullOrBlank() && getManagerState(mgr) == 5) {
                            val resolvedIp = resolveLocalP2pIpv4(goAddr) ?: goAddr
                            HookLog.i("watch wifi p2p connected with watch as GroupOwner (go=$goAddr, local=$resolvedIp)")
                            Reflect.setObjectField(mgr, "mWifiP2pInfo", info)
                            Reflect.callMethod(mgr, "cancelTimer")
                            val callers = runOrNull { Reflect.getObjectField(mgr, "mCaller") as? Map<*, *> }
                            if (callers.isNullOrEmpty()) {
                                Reflect.callMethod(mgr, "increaseRequestCount")
                            } else {
                                Reflect.callMethod(mgr, "setConnectionTimer", 600_000L)
                                Reflect.callMethod(mgr, "setWifiP2pState", 6)
                                Reflect.callMethod(mgr, "callbackWifiP2pConnected", resolvedIp)
                            }
                            return@intercept null
                        }
                        chain.proceed()
                    }
                }
            }
        }

        for (method in Reflect.findMethods(mgrCls, "disconnect")) {
            if (method.parameterCount == 1) {
                safely("hook WiFiDirectManager.disconnect") {
                    HookRuntime.hook(method).intercept { chain ->
                        val mgr = chain.thisObject ?: return@intercept chain.proceed()
                        val caller = chain.args.getOrNull(0) as? String
                        val result = chain.proceed()
                        if (!caller.isNullOrBlank()) {
                            val state = getManagerState(mgr)
                            val callers = runOrNull { Reflect.getObjectField(mgr, "mCaller") as? MutableMap<*, *> }
                            if (callers != null && callers.containsKey(caller) && state != 6 && state != 7) {
                                @Suppress("UNCHECKED_CAST")
                                (callers as MutableMap<Any?, Any?>).remove(caller)
                                HookLog.i("watch wifi p2p removed leaked caller '$caller' in state=$state")
                                if (callers.isEmpty() && state in 1..5) {
                                    postStopDiscovery(mgr)
                                    ignoreErrors { Reflect.callMethod(mgr, "initialize") }
                                }
                            }
                        }
                        result
                    }
                }
            }
        }

        for (method in Reflect.findMethods(mgrCls, "requestConnect")) {
            if (method.parameterCount == 2) {
                safely("hook WiFiDirectManager.requestConnect") {
                    HookRuntime.hook(method).intercept { chain ->
                        val mgr = chain.thisObject ?: return@intercept chain.proceed()
                        val caller = chain.args.getOrNull(0) as? String
                        if (!caller.isNullOrBlank() && getManagerState(mgr) == 0) {
                            val callers = runOrNull { Reflect.getObjectField(mgr, "mCaller") as? MutableMap<*, *> }
                            if (callers != null && callers.containsKey(caller)) {
                                @Suppress("UNCHECKED_CAST")
                                (callers as MutableMap<Any?, Any?>).remove(caller)
                                HookLog.i("watch wifi p2p cleared stale idle caller '$caller' before requestConnect")
                            }
                        }
                        chain.proceed()
                    }
                }
            }
        }

        for (method in Reflect.findMethods(mgrCls, "setConnectionTimer")) {
            if (method.parameterCount == 1) {
                safely("hook WiFiDirectManager.setConnectionTimer") {
                    HookRuntime.hook(method).intercept { chain ->
                        val rawTimeout = chain.args.getOrNull(0) as? Long ?: return@intercept chain.proceed()
                        val clamped = WifiDirectTransferPolicy.clampP2pHandshakeTimeoutMs(
                            originalTimeoutMs = rawTimeout,
                            activeApkPush = WatchApkInstallHook.hasLiveWifiDirectPush(),
                        )
                        if (clamped != rawTimeout) {
                            return@intercept chain.proceed(arrayOf(clamped))
                        }
                        chain.proceed()
                    }
                }
            }
        }
    }

    private fun syncP2pEnabledWithSystemWifi(mgr: Any) {
        ignoreErrors {
            val currentFlag = Reflect.getObjectField(mgr, "mIsWifiP2pEnabled") as? Boolean ?: false
            if (!currentFlag) {
                val context = Reflect.getObjectField(mgr, "mContext") as? Context ?: return
                val wifiMgr = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                if (wifiMgr?.isWifiEnabled == true) {
                    Reflect.setObjectField(mgr, "mIsWifiP2pEnabled", true)
                    HookLog.i("watch wifi p2p synced mIsWifiP2pEnabled=true with active system Wi-Fi")
                }
            }
        }
    }

    private fun scheduleDiscoveryWatchdogs(mgr: Any, token: Long) {
        val handler = runOrNull { Reflect.getObjectField(mgr, "mInnerHandler") as? Handler }
            ?: Handler(Looper.getMainLooper())

        handler.postDelayed(
            {
                if (discoverySessionToken.get() == token &&
                    getManagerState(mgr) == 4 &&
                    fullChannelScanEscalated.compareAndSet(false, true)
                ) {
                    triggerFullChannelDiscovery(mgr)
                }
            },
            WifiDirectTransferPolicy.SOCIAL_TO_FULL_SCAN_ESCALATION_MS,
        )

        handler.postDelayed(
            {
                if (discoverySessionToken.get() == token && getManagerState(mgr) == 4) {
                    HookLog.i("watch wifi p2p peer discovery grace expired (${WifiDirectTransferPolicy.PEER_DISCOVERY_GRACE_MS}ms)")
                    stopDiscoveryAndNotifyNotFound(mgr)
                }
            },
            WifiDirectTransferPolicy.PEER_DISCOVERY_GRACE_MS,
        )
    }

    @SuppressLint("MissingPermission")
    private fun triggerFullChannelDiscovery(mgr: Any) {
        ignoreErrors {
            val p2pMgr = Reflect.getStaticObjectField(mgr.javaClass, "mWifiP2pManager") as? WifiP2pManager ?: return
            val p2pChannel =
                Reflect.getStaticObjectField(mgr.javaClass, "mWifiP2pChannel") as? WifiP2pManager.Channel ?: return
            HookLog.i("watch wifi p2p escalating social-channel discovery to full-band discoverPeers()")
            p2pMgr.discoverPeers(
                p2pChannel,
                object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        HookLog.i("watch wifi p2p full-band discoverPeers initiated")
                    }

                    override fun onFailure(reason: Int) {
                        HookLog.i("watch wifi p2p full-band discoverPeers failed: reason=$reason")
                    }
                },
            )
        }
    }

    private fun postStopDiscovery(mgr: Any) {
        ignoreErrors {
            val handler = Reflect.getObjectField(mgr, "mInnerHandler") as? Handler ?: return
            val stopRunnable = Reflect.getObjectField(mgr, "stopDiscoveryRunnable") as? Runnable ?: return
            handler.post(stopRunnable)
        }
    }

    private fun stopDiscoveryAndNotifyNotFound(mgr: Any) {
        postStopDiscovery(mgr)
        ignoreErrors { Reflect.callMethod(mgr, "onNotify", -4) }
    }

    private fun getManagerState(mgr: Any): Int =
        runOrNull { Reflect.getObjectField(mgr, "mCurrentState") as? Int } ?: -1

    private fun resolveExpectedWatchP2pMacs(mgr: Any, cl: ClassLoader): List<String> {
        val context = runOrNull { Reflect.getObjectField(mgr, "mContext") as? Context } ?: return emptyList()
        val requested = runOrNull { Reflect.getObjectField(mgr, "mRequestedAddress") as? Iterable<*> } ?: return emptyList()
        val prefUtilCls = Reflect.loadClassOrNull(SHARED_PREF_UTIL_CLASS, cl) ?: return emptyList()
        val prefUtilInstance = runOrNull { Reflect.getStaticObjectField(prefUtilCls, "INSTANCE") } ?: return emptyList()
        val addressMap = runOrNull {
            Reflect.callMethod(prefUtilInstance, "getPrefWifiP2pAddressMap", context) as? Map<*, *>
        }
        return WifiDirectTransferPolicy.lookupExpectedPeerMacs(addressMap, requested)
    }

    private fun resolveFallbackWatchBtAddress(mgr: Any, cl: ClassLoader): String? {
        val requested = runOrNull { Reflect.getObjectField(mgr, "mRequestedAddress") as? Iterable<*> }
        val fromRequested = requested
            ?.mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }
            ?.firstOrNull()
        if (!fromRequested.isNullOrBlank()) return fromRequested

        val context = runOrNull { Reflect.getObjectField(mgr, "mContext") as? Context } ?: return null
        val watchDataCls = Reflect.loadClassOrNull(WATCH_DATA_CLASS, cl) ?: return null
        val watchDataInstance = runOrNull { Reflect.getStaticObjectField(watchDataCls, "INSTANCE") } ?: return null
        return runOrNull {
            Reflect.callMethod(watchDataInstance, "getActivatedDevice", context) as? String
        }?.trim()?.takeIf(String::isNotEmpty)
    }

    private fun installWifiDirectDataHelperHooks(cl: ClassLoader) {
        val helperCls = Reflect.loadClassOrNull(WIFI_DIRECT_DATA_HELPER_CLASS, cl)
        if (helperCls != null) {
            for (method in Reflect.findMethods(helperCls, "handleFileTransferConnectionFailed")) {
                if (method.parameterCount == 2) {
                    safely("hook WifiDirectDataHelper.handleFileTransferConnectionFailed") {
                        HookRuntime.hook(method).intercept { chain ->
                            val helper = chain.thisObject ?: return@intercept chain.proceed()
                            val senderBefore = runOrNull { Reflect.getObjectField(helper, "dataSender") }
                            val result = chain.proceed()
                            if (senderBefore == null) {
                                val senderType = runOrNull {
                                    Reflect.callMethod(helper, "getCurrentSenderResourceType") as? String
                                }.orEmpty()
                                val configPkg = resolveDataMapPackageName(cl, chain.args.getOrNull(1))
                                if (senderType == VAL_APPLICATION_PACKAGE ||
                                    configPkg == VAL_APPLICATION_PACKAGE ||
                                    WatchApkInstallHook.hasLiveWifiDirectPush()
                                ) {
                                    fallbackAppPackageFromHelper(
                                        cl = cl,
                                        helper = helper,
                                        explicitFileName = null,
                                        sendFlagFalse = false,
                                        reason = "watch wifi flag or socket connection failed before sender init",
                                    )
                                }
                            }
                            result
                        }
                    }
                }
            }

            for (method in Reflect.findMethods(helperCls, "startFlagResponseTimer")) {
                if (method.parameterCount == 3) {
                    safely("hook WifiDirectDataHelper.startFlagResponseTimer") {
                        HookRuntime.hook(method).intercept { chain ->
                            val helper = chain.thisObject ?: return@intercept chain.proceed()
                            val pkg = chain.args.getOrNull(0) as? String
                            val clsName = (chain.args.getOrNull(1) as? String).orEmpty()
                            val status = chain.args.getOrNull(2) as? Boolean ?: false
                            if (pkg == VAL_APPLICATION_PACKAGE && status) {
                                flagTimerContext.set(FlagTimerContext(cl, helper, clsName))
                                return@intercept try {
                                    chain.proceed()
                                } finally {
                                    flagTimerContext.remove()
                                }
                            }
                            chain.proceed()
                        }
                    }
                }
            }
        }

        val timerCls = Reflect.loadClassOrNull(WATCHFACE_TIMER_CLASS, cl)
        if (timerCls != null) {
            for (method in Reflect.findMethods(timerCls, "start")) {
                if (method.parameterCount == 2 && method.parameterTypes[1].isInterface) {
                    val listenerIface = method.parameterTypes[1]
                    safely("hook WatchFaceTimer.start") {
                        HookRuntime.hook(method).intercept { chain ->
                            val captured = flagTimerContext.get() ?: return@intercept chain.proceed()
                            val rawDelay = chain.args.getOrNull(0) as? Long ?: return@intercept chain.proceed()
                            val origListener = chain.args.getOrNull(1) ?: return@intercept chain.proceed()
                            val fastDelay = WifiDirectTransferPolicy.clampWifiFlagTimeoutMs(
                                originalDelayMs = rawDelay,
                                isAppPackageTransfer = true,
                            )
                            val wrappedListener = Proxy.newProxyInstance(
                                captured.classLoader,
                                arrayOf(listenerIface),
                            ) { proxy, invokedMethod, args ->
                                when (invokedMethod.name) {
                                    "hashCode" -> System.identityHashCode(proxy)
                                    "equals" -> proxy === args?.firstOrNull()
                                    "toString" -> "WearBridgeFlagTimerListener"
                                    "onTimerExpired" -> {
                                        if (!isHelperSenderCompleted(captured.helper) &&
                                            isHelperSettingFlagTrue(captured.helper)
                                        ) {
                                            fallbackAppPackageFromHelper(
                                                cl = captured.classLoader,
                                                helper = captured.helper,
                                                explicitFileName = captured.fileName,
                                                sendFlagFalse = true,
                                                reason = "watch wifi flag response timed out (${fastDelay}ms)",
                                            )
                                        } else {
                                            ignoreErrors { Reflect.callMethod(origListener, "onTimerExpired") }
                                        }
                                        null
                                    }
                                    else -> null
                                }
                            }
                            chain.proceed(arrayOf(fastDelay, wrappedListener))
                        }
                    }
                }
            }
        }

        val dataSenderCls = Reflect.loadClassOrNull(WIFI_DIRECT_DATA_SENDER_CLASS, cl)
        if (dataSenderCls != null) {
            for (method in Reflect.findMethods(dataSenderCls, "handleWifiPeerReady")) {
                if (method.parameterCount == 1) {
                    safely("hook WifiDirectDataSender.handleWifiPeerReady") {
                        HookRuntime.hook(method).intercept { chain ->
                            val sender = chain.thisObject ?: return@intercept chain.proceed()
                            val result = chain.proceed()
                            if (isAppPackageSender(sender)) {
                                val finished = runOrNull { Reflect.getObjectField(sender, "isFinished") as? Boolean } ?: false
                                val fileSender = runOrNull { Reflect.getObjectField(sender, "fileSender") }
                                if (!finished && fileSender == null) {
                                    HookLog.i("watch wifi peer server ready rejected/empty, falling back to BT")
                                    ignoreErrors { Reflect.callMethod(sender, "handleFileSendingError") }
                                }
                            }
                            result
                        }
                    }
                }
            }

            for (method in Reflect.findMethods(dataSenderCls, "requestWifiServerInfo")) {
                if (method.parameterCount == 2) {
                    safely("hook WifiDirectDataSender.requestWifiServerInfo") {
                        HookRuntime.hook(method).intercept { chain ->
                            val sender = chain.thisObject ?: return@intercept chain.proceed()
                            val result = chain.proceed()
                            if (isAppPackageSender(sender)) {
                                watchdogExecutor.schedule(
                                    {
                                        ignoreErrors {
                                            val finished =
                                                runOrNull { Reflect.getObjectField(sender, "isFinished") as? Boolean } ?: true
                                            val fileSender = runOrNull { Reflect.getObjectField(sender, "fileSender") }
                                            if (!finished && fileSender == null) {
                                                HookLog.i(
                                                    "watch wifi peer server ready timed out " +
                                                        "(${WifiDirectTransferPolicy.PEER_SERVER_READY_TIMEOUT_MS}ms), falling back to BT",
                                                )
                                                Reflect.callMethod(sender, "handleFileSendingError")
                                            }
                                        }
                                    },
                                    WifiDirectTransferPolicy.PEER_SERVER_READY_TIMEOUT_MS,
                                    TimeUnit.MILLISECONDS,
                                )
                            }
                            result
                        }
                    }
                }
            }
        }
    }

    private fun isAppPackageSender(sender: Any): Boolean {
        if (sender.javaClass.name.endsWith("WifiDirectAppPackageSender")) return true
        val pkg = runOrNull { Reflect.callMethod(sender, "getPackageName") as? String }
        return pkg == VAL_APPLICATION_PACKAGE
    }

    private fun isHelperSenderCompleted(helper: Any): Boolean {
        val retry = runOrNull { Reflect.getObjectField(helper, "senderRetry") } ?: return false
        return runOrNull { Reflect.callMethod(retry, "isCompleted") as? Boolean } ?: false
    }

    private fun isHelperSettingFlagTrue(helper: Any): Boolean {
        val flag = runOrNull { Reflect.getObjectField(helper, "watchWifiFlag") } ?: return false
        return runOrNull { Reflect.callMethod(flag, "isSettingFlagTrue") as? Boolean } ?: false
    }

    private fun resolveDataMapPackageName(cl: ClassLoader, config: Any?): String {
        if (config == null) return ""
        val extCls = Reflect.loadClassOrNull(DATAMAP_EXT_CLASS, cl) ?: return ""
        val instance = runOrNull { Reflect.getStaticObjectField(extCls, "INSTANCE") } ?: return ""
        return runOrNull { Reflect.callMethod(instance, "getPackageName", config) as? String }.orEmpty()
    }

    private fun fallbackAppPackageFromHelper(
        cl: ClassLoader,
        helper: Any,
        explicitFileName: String? = null,
        sendFlagFalse: Boolean = false,
        reason: String,
    ) {
        ignoreErrors {
            HookLog.i("watch wifi direct -> instant BT fallback ($reason)")
            ignoreErrors { Reflect.callMethod(helper, "cancelFlagResponseTimer") }
            runOrNull { Reflect.getObjectField(helper, "senderRetry") }?.let { retry ->
                ignoreErrors { Reflect.callMethod(retry, "clear") }
            }
            runOrNull { Reflect.getObjectField(helper, "watchWifiFlag") }?.let { flag ->
                ignoreErrors { Reflect.callMethod(flag, "set", 0) }
            }

            val context = runOrNull { Reflect.getObjectField(helper, "context") as? Context }
            val fileName = explicitFileName?.takeIf(String::isNotBlank)
                ?: WatchApkInstallHook.currentActiveFileName()?.takeIf(String::isNotBlank)
                ?: resolveCachedAppPackageFileName(cl, context)
            if (fileName.isBlank()) {
                HookLog.i("watch wifi direct BT fallback skipped: empty fileName")
                return
            }

            val eventRequest = runOrNull { Reflect.getObjectField(helper, "eventRequest") } ?: return
            if (sendFlagFalse && context != null) {
                val deviceId = WatchApkInstallHook.queryWatchDeviceIdOrEmpty(context, cl)
                if (deviceId.isNotBlank()) {
                    ignoreErrors {
                        Reflect.callMethod(
                            eventRequest,
                            "requestWifiFlagToWatch",
                            deviceId,
                            false,
                            VAL_APPLICATION_PACKAGE,
                            fileName,
                            false,
                            null,
                        )
                    }
                }
            }
            Reflect.callMethod(eventRequest, "sendApplicationPackageViaBT", VAL_APPLICATION_PACKAGE, fileName)
        }
    }

    private fun resolveCachedAppPackageFileName(cl: ClassLoader, context: Context?): String {
        val cacheCls = Reflect.loadClassOrNull(TRANSPORTING_CACHE_CLASS, cl) ?: return ""
        val cacheInstance = runOrNull { Reflect.getStaticObjectField(cacheCls, "INSTANCE") } ?: return ""
        val uri = runOrNull { Reflect.callMethod(cacheInstance, "getAppPackageUri") as? Uri } ?: return ""
        if (uri.scheme == "file") {
            return uri.path?.let(::File)?.name.orEmpty()
        }
        if (context == null) return ""
        val extCls = Reflect.loadClassOrNull(CONTENT_EXT_CLASS, cl) ?: return ""
        return runOrNull { Reflect.callStaticMethod(extCls, "getFileName", uri, context) as? String }.orEmpty()
    }

    private fun installFileTransferTurboHooks(cl: ClassLoader) {
        val senderCls = Reflect.loadClassOrNull(FILE_TRANSFER_SENDER_CLASS, cl)
        if (senderCls != null) {
            for (method in Reflect.findMethods(senderCls, "run")) {
                if (method.parameterCount == 3 &&
                    method.parameterTypes[0] == String::class.java &&
                    method.parameterTypes[1] == String::class.java &&
                    method.parameterTypes[2] == String::class.java
                ) {
                    safely("hook FileTransferSender.run") {
                        HookRuntime.hook(method).intercept { chain ->
                            val sender = chain.thisObject ?: return@intercept chain.proceed()
                            val packageName = chain.args.getOrNull(0) as? String ?: return@intercept chain.proceed()
                            val filePath = chain.args.getOrNull(1) as? String ?: return@intercept chain.proceed()
                            val fileName = chain.args.getOrNull(2) as? String ?: return@intercept chain.proceed()
                            val peerIp = runOrNull { Reflect.getObjectField(sender, "peerIp") as? String }
                            val peerPort = runOrNull { Reflect.getObjectField(sender, "peerPort") as? Int }
                            val sourceFile = File(filePath)
                            if (peerIp.isNullOrBlank() || peerPort == null || peerPort <= 0 || !sourceFile.isFile) {
                                return@intercept chain.proceed()
                            }
                            turboSendFileOverSocket(
                                sender = sender,
                                packageName = packageName,
                                sourceFile = sourceFile,
                                fileName = fileName,
                                peerIp = peerIp,
                                peerPort = peerPort,
                            )
                        }
                    }
                }
            }
        }

        val wifiUtilCls = Reflect.loadClassOrNull(WATCHFACE_WIFI_UTIL_CLASS, cl)
        if (wifiUtilCls != null) {
            for (method in Reflect.findMethods(wifiUtilCls, "streamCopy")) {
                if (method.parameterCount == 2 &&
                    method.parameterTypes[0] == InputStream::class.java &&
                    method.parameterTypes[1] == OutputStream::class.java
                ) {
                    safely("hook WatchFaceWifiDirectUtil.streamCopy") {
                        HookRuntime.hook(method).intercept { chain ->
                            val source = chain.args.getOrNull(0) as? InputStream ?: return@intercept false
                            val target = chain.args.getOrNull(1) as? OutputStream ?: return@intercept false
                            fastStreamCopy(source, target)
                        }
                    }
                }
            }
        }
    }

    private fun turboSendFileOverSocket(
        sender: Any,
        packageName: String,
        sourceFile: File,
        fileName: String,
        peerIp: String,
        peerPort: Int,
    ): Boolean {
        ignoreErrors { Reflect.setObjectField(sender, "interrupted", false) }
        val listener = runOrNull { Reflect.getObjectField(sender, "listener") }
        ignoreErrors { listener?.let { Reflect.callMethod(it, "startSendingFile") } }

        var localP2pIp = resolveLocalP2pIpv4(peerIp)
        var connectedSocket: Socket? = null
        var usedAttempt = 0
        val targetAddress = InetSocketAddress(peerIp, peerPort)

        for (attempt in 1..WifiDirectTransferPolicy.SOCKET_MAX_CONNECT_ATTEMPTS) {
            if (isSenderInterrupted(sender)) return false
            usedAttempt = attempt
            val socket = createConfiguredP2pSocket(localP2pIp)
            ignoreErrors { Reflect.setObjectField(sender, "socket", socket) }
            try {
                socket.connect(targetAddress, WifiDirectTransferPolicy.SOCKET_CONNECT_TIMEOUT_MS)
                connectedSocket = socket
                break
            } catch (e: IOException) {
                ignoreErrors { socket.close() }
                ignoreErrors { Reflect.setObjectField(sender, "socket", null) }
                if (isSenderInterrupted(sender) || attempt >= WifiDirectTransferPolicy.SOCKET_MAX_CONNECT_ATTEMPTS) {
                    HookLog.e(
                        "watch wifi direct TCP connect failed after $attempt attempts ($peerIp:$peerPort, local=$localP2pIp)",
                        e,
                    )
                    return false
                }
                try {
                    Thread.sleep(WifiDirectTransferPolicy.SOCKET_RETRY_BACKOFF_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
                if (localP2pIp.isNullOrBlank()) {
                    localP2pIp = resolveLocalP2pIpv4(peerIp)
                }
            }
        }

        val socket = connectedSocket ?: return false
        val totalBytes = sourceFile.length()
        val startNs = System.nanoTime()

        return try {
            val out = DataOutputStream(
                BufferedOutputStream(
                    socket.getOutputStream(),
                    WifiDirectTransferPolicy.SOCKET_OUTPUT_BUFFER_BYTES,
                ),
            )
            out.writeUTF(packageName)
            out.writeUTF(fileName)
            out.writeLong(totalBytes)

            FileInputStream(sourceFile).use { rawIn ->
                val buf = ByteArray(WifiDirectTransferPolicy.WIFI_STREAM_BUFFER_BYTES)
                while (true) {
                    if (isSenderInterrupted(sender)) {
                        throw IOException("FileTransferSender interrupted during stream")
                    }
                    val read = rawIn.read(buf)
                    if (read < 0) break
                    if (read > 0) {
                        out.write(buf, 0, read)
                    }
                }
            }
            out.flush()
            socket.shutdownOutput()

            socket.soTimeout = WifiDirectTransferPolicy.SOCKET_READ_ACK_TIMEOUT_MS
            val ack = DataInputStream(BufferedInputStream(socket.getInputStream(), 4 * 1024)).readUTF()
            val ok = ack == "done"
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            val speedKBps = (totalBytes * 1000L / 1024L) / elapsedMs
            HookLog.i(
                "watch wifi direct turbo sent '$fileName' ($totalBytes B) in ${elapsedMs}ms " +
                    "(${speedKBps} KB/s, attempt=$usedAttempt, local=${localP2pIp ?: "default"}, ack=$ack)",
            )
            ok
        } catch (t: Throwable) {
            HookLog.e("watch wifi direct turbo stream failed ($fileName -> $peerIp:$peerPort)", t)
            false
        } finally {
            ignoreErrors { socket.close() }
            ignoreErrors { Reflect.setObjectField(sender, "socket", null) }
        }
    }

    private fun createConfiguredP2pSocket(localP2pIp: String?): Socket {
        fun configure(sock: Socket): Socket {
            ignoreErrors { sock.tcpNoDelay = true }
            ignoreErrors { sock.keepAlive = true }
            ignoreErrors { sock.sendBufferSize = WifiDirectTransferPolicy.SOCKET_SEND_BUFFER_BYTES }
            ignoreErrors { sock.receiveBufferSize = WifiDirectTransferPolicy.SOCKET_RECV_BUFFER_BYTES }
            return sock
        }

        if (!localP2pIp.isNullOrBlank()) {
            val bound = Socket()
            try {
                configure(bound)
                bound.bind(InetSocketAddress(InetAddress.getByName(localP2pIp), 0))
                return bound
            } catch (t: Throwable) {
                ignoreErrors { bound.close() }
                HookLog.i("watch wifi direct local P2P bind ($localP2pIp) skipped: ${t.message}")
            }
        }
        return configure(Socket())
    }

    private fun isSenderInterrupted(sender: Any): Boolean =
        runOrNull { Reflect.getObjectField(sender, "interrupted") as? Boolean } ?: false

    private fun fastStreamCopy(source: InputStream, target: OutputStream): Boolean = try {
        val buf = ByteArray(WifiDirectTransferPolicy.WIFI_STREAM_BUFFER_BYTES)
        while (true) {
            val read = source.read(buf)
            if (read < 0) break
            if (read > 0) {
                target.write(buf, 0, read)
            }
        }
        target.flush()
        true
    } catch (t: Throwable) {
        HookLog.e("fastStreamCopy failed", t)
        false
    }

    private fun resolveLocalP2pIpv4(peerOrGoIpv4: String?): String? = runOrNull {
        val candidates = ArrayList<WifiDirectTransferPolicy.InterfaceIpv4Candidate>()
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runOrNull null
        while (interfaces.hasMoreElements()) {
            val nif = interfaces.nextElement() ?: continue
            if (!nif.isUp || nif.isLoopback) continue
            val addrs = nif.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val host = addr.hostAddress
                    if (!host.isNullOrBlank()) {
                        candidates.add(
                            WifiDirectTransferPolicy.InterfaceIpv4Candidate(
                                interfaceName = nif.name.orEmpty(),
                                hostAddress = host,
                            ),
                        )
                    }
                }
            }
        }
        WifiDirectTransferPolicy.selectLocalP2pIpv4ForPeer(candidates, peerOrGoIpv4)
    }
}
