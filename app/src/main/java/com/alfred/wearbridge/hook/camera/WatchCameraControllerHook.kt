package com.alfred.wearbridge.hook.camera

import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.alfred.wearbridge.core.camera.CameraProtocolCodec
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.compat.CircuitBreakerEngine
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.ipc.BridgeBroadcasts
import com.alfred.wearbridge.hook.compat.ManagedHookModule
import com.alfred.wearbridge.hook.compat.ResolvedHookContext
import com.alfred.wearbridge.hook.runtime.AppCreateBus
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.lang.reflect.Constructor
import java.lang.reflect.Modifier
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Galaxy Wearable plugin (`watchuniteplugin` / `watch7plugin` / `waterplugin`) Watch Camera
 * Controller Tier A hook verified against `_re/jadx_all`:
 *
 * 1. Respects `WearableDeviceHook` Guard 7 (`SupportApi.initialize()` skips SEM reads) and
 *    Guard 17 (keeps foldable checks & `SupportApi.isSupportApi()` pinned `false` so
 *    `WifiDisplayCtrl` never calls missing `DisplayManager.semGetWifiDisplayStatus()`).
 * 2. When `"camera_controller_enabled"` is `true`:
 *    - Hooks `SupportApi.isSupportWatch() -> true`, `SupportApi.getOneUiVersion() -> 70000`,
 *      and `SupportApi.isSamsungDevice() -> true`.
 *    - Hooks `CamCtrlEnableSender.sendMessage$lambda$0(Context, Task)` so the non-Samsung
 *      `/camera_controller_oobe` disable callback transparently redirects to
 *      `CamCtrlEnableSender.sendMessage$lambda$1(Context, Task)`, pushing OneUI `"70000"`
 *      over the plugin's native GMS `MessageClient` without touching `SemFloatingFeature` or
 *      any obfuscated GMS class names!
 *    - Hooks `ServiceConnection.parseReceivedMessageFromConsumer(String, String)` to intercept
 *      Tier A commands (`/camera_controller`), swallow unsafe `SemWifiDisplay` commands
 *      (`request-wfd-on`/`request-wfd-disconnect`), and forward commands to WearBridge over
 *      [MediaBridgeContract.ACTION_CAMERA_COMMAND].
 *    - Registers an async `BroadcastReceiver` (using `goAsync()`) for
 *      [MediaBridgeContract.ACTION_CAMERA_THUMBNAIL] and
 *      [MediaBridgeContract.ACTION_CAMERA_STATE_PUSH], pushing scaled JPEG thumbnails back to
 *      the watch over `/camera_controller_image` (`on-update-thumbnail2` + `sendBitmap`) and
 *      syncing camera state changes.
 */
internal object WatchCameraControllerHook {
    private const val SUPPORT_API_CLASS =
        "com.samsung.android.companionapps.cameracontroller.event.SupportApi"
    private const val ENABLE_SENDER_CLASS =
        "com.samsung.android.companionapps.cameracontroller.interfaceconnection.CamCtrlEnableSender"
    private const val SERVICE_CONNECTION_CLASS =
        "com.samsung.android.companionapps.cameracontroller.datalayer.ServiceConnection"
    private const val NODE_MANAGER_CLASS =
        "com.samsung.android.companionapps.cameracontroller.datalayer.NodeManager"
    private const val PROVIDER_SERVICE_IMPL_CLASS =
        "com.samsung.android.companionapps.cameracontroller.connections.ProviderServiceImpl"
    private const val COMPANION_APPS_APP_CLASS =
        "com.samsung.android.companionapps.CompanionAppsApplication"

    private const val MEMORY_CHECK_FALLBACK_DELAY_MS = 1_500L
    private const val HANDSHAKE_DEBOUNCE_MS = 2_500L
    private const val PRESENTATION_SETTLE_MS = 250L

    private data class PendingThumbnail(
        val bitmap: Bitmap,
        val type: Int,
        val fallbackTask: ScheduledFuture<*>?,
    )

    private val receiverRegistered = AtomicBoolean(false)
    private val cachedContextRef = AtomicReference<Context?>(null)
    private val serviceConnectionRef = AtomicReference<Any?>(null)
    private val pendingThumbnailRef = AtomicReference<PendingThumbnail?>(null)
    private val lastHandshakeElapsedMs = AtomicLong(Long.MIN_VALUE)
    @Volatile
    private var hostPackageName: String = PackageNames.PLUGIN

    @Volatile
    private var resolvedNodeManagerCtor: Constructor<*>? = null

    val managedModule: ManagedHookModule = object : ManagedHookModule {
        override val unitId: String = WearBridgeHookCatalog.UNIT_PLUGIN_CAMERA_CONTROLLER

        override fun install(context: ResolvedHookContext) {
            installManaged(context)
        }
    }

    private val worker
        get() = com.alfred.wearbridge.hook.runtime.HookExecutors.scheduler

    // Dedicated lazy FIFO executor for synchronous ContentProvider.call() IPC to WearBridge so
    // camera launch commands stay strictly ordered without stalling shared hook schedulers.
    private val cameraIpcWorker: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "WearBridge-CamIpc").apply { isDaemon = true }
        }
    }

    private val commandProviderUri: Uri by lazy {
        Uri.parse(MediaBridgeContract.COMMAND_PROVIDER_URI)
    }

    private val bridgeReceiverComponent = ComponentName(
        PackageNames.MODULE,
        "${PackageNames.MODULE_CLASS}.BridgeReceiver",
    )

    private fun isEnabled(): Boolean = runOrNull {
        HookRuntime.remotePreferences().getBoolean(
            MediaBridgeContract.KEY_CAMERA_CONTROLLER_ENABLED,
            MediaBridgeContract.DEFAULT_CAMERA_CONTROLLER_ENABLED,
        )
    } ?: MediaBridgeContract.DEFAULT_CAMERA_CONTROLLER_ENABLED


    /**
     * Declarative managed install backed by [ResolvedHookContext] and DexKit-resolved
     * `CamCtrlEnableSender` OOBE lambdas (`sender_lambda_disable` -> `sender_lambda_enable`),
     * avoiding brittle Kotlin synthetic `$lambda$0` / `$lambda$1` renumbering across plugin builds.
     */
    internal fun installManaged(context: ResolvedHookContext) {
        val target = context.target
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (target.processName != target.packageName) return

        hostPackageName = target.packageName
        val cl = target.classLoader
        resolvedNodeManagerCtor = context.optionalCtor("node_manager_ctor")

        // 1. SupportApi capability flags (all REQUIRED -> fail-fast & atomic rollback if unbound).
        context.hookExecutable(
            pointId = "support_is_watch",
            origin = context.requireMethod("support_is_watch"),
            onBefore = {
                if (isEnabled()) {
                    CircuitBreakerEngine.BeforeResult.ShortCircuit(true)
                } else {
                    CircuitBreakerEngine.BeforeResult.Proceed
                }
            },
        )
        context.hookExecutable(
            pointId = "support_oneui_version",
            origin = context.requireMethod("support_oneui_version"),
            onAfter = { _, original ->
                if (isEnabled()) {
                    val v = (original as? Int) ?: 0
                    if (v > 0) v else MediaBridgeContract.OOBE_ENABLE_ONE_UI_VERSION
                } else {
                    original
                }
            },
        )
        context.hookExecutable(
            pointId = "support_is_samsung",
            origin = context.requireMethod("support_is_samsung"),
            onBefore = {
                if (isEnabled()) {
                    CircuitBreakerEngine.BeforeResult.ShortCircuit(true)
                } else {
                    CircuitBreakerEngine.BeforeResult.Proceed
                }
            },
        )

        // 2. CamCtrlEnableSender.sendMessage + DexKit-resolved OOBE disable -> enable lambda redirect.
        context.hookExecutable(
            pointId = "sender_send_message",
            origin = context.requireMethod("sender_send_message"),
            onBefore = { chain ->
                val ctx = chain.args.getOrNull(0) as? Context
                if (ctx != null) {
                    captureContext(ctx)
                    ensureReceiverRegistered(context, ctx, cl)
                }
                if (isEnabled()) {
                    applySupportApiOneUiVersion(cl)
                }
                CircuitBreakerEngine.BeforeResult.Proceed
            },
        )

        val disableLambda = context.requireMethod("sender_lambda_disable")
        val enableLambda = context.requireMethod("sender_lambda_enable")
        context.hookExecutable(
            pointId = "sender_lambda_disable",
            origin = disableLambda,
            onBefore = { chain ->
                if (!isEnabled()) return@hookExecutable CircuitBreakerEngine.BeforeResult.Proceed
                val ctx = chain.args.getOrNull(0) as? Context
                    ?: return@hookExecutable CircuitBreakerEngine.BeforeResult.Proceed
                val task = chain.args.getOrNull(1)
                    ?: return@hookExecutable CircuitBreakerEngine.BeforeResult.Proceed
                applySupportApiOneUiVersion(cl)
                HookLog.i(
                    "camera controller: redirecting /camera_controller_oobe from app_disable " +
                        "to OneUI ${MediaBridgeContract.OOBE_ENABLE_ONE_UI_VERSION_STR} " +
                        "(${enableLambda.declaringClass.simpleName}.${enableLambda.name})",
                )
                enableLambda.invoke(null, ctx, task)
                CircuitBreakerEngine.BeforeResult.ShortCircuit(null)
            },
        )

        // 3. Optional CameraControllerCompanion.initialize.
        context.optionalMethod("companion_initialize")?.let { method ->
            context.hookExecutable(
                pointId = "companion_initialize",
                origin = method,
                onBefore = { chain ->
                    val ctx = chain.args.getOrNull(0) as? Context
                    if (ctx != null) {
                        captureContext(ctx)
                        ensureReceiverRegistered(context, ctx, cl)
                    }
                    if (isEnabled()) {
                        applySupportApiOneUiVersion(cl)
                    }
                    CircuitBreakerEngine.BeforeResult.Proceed
                },
            )
        }

        // 4. Optional ServiceConnection.initialization.
        context.optionalMethod("service_conn_init")?.let { method ->
            context.hookExecutable(
                pointId = "service_conn_init",
                origin = method,
                onAfter = { chain, result ->
                    chain.thisObject?.let { sc ->
                        serviceConnectionRef.set(sc)
                        (runOrNull { Reflect.callMethod(sc, "getMContext") as? Context })?.let { ctx ->
                            captureContext(ctx)
                            ensureReceiverRegistered(context, ctx, cl)
                        }
                    }
                    result
                },
            )
        }

        // 5. Required ServiceConnection.parseReceivedMessageFromConsumer.
        context.hookExecutable(
            pointId = "service_conn_parse_msg",
            origin = context.requireMethod("service_conn_parse_msg"),
            onBefore = { chain ->
                val sc = chain.thisObject
                if (sc != null) {
                    serviceConnectionRef.set(sc)
                }
                val ctx = (sc?.let { runOrNull { Reflect.callMethod(it, "getMContext") as? Context } })
                    ?: resolveContext(cl)
                if (ctx != null) {
                    captureContext(ctx)
                    ensureReceiverRegistered(context, ctx, cl)
                    if (sc != null) {
                        ensureNodeManagerInitialized(sc, ctx, cl)
                    }
                }

                if (!isEnabled()) return@hookExecutable CircuitBreakerEngine.BeforeResult.Proceed

                val msgId = chain.args.getOrNull(0) as? String
                    ?: return@hookExecutable CircuitBreakerEngine.BeforeResult.Proceed
                val value = (chain.args.getOrNull(1) as? String).orEmpty()

                if (msgId == "notify-camera-controller-mirroring-type") {
                    HookLog.i("camera controller: watch mirroring type=$value")
                }

                if (CameraProtocolCodec.isUnsafeWfdCommand(msgId)) {
                    HookLog.i("camera controller: swallowed unsupported WFD command $msgId")
                    return@hookExecutable CircuitBreakerEngine.BeforeResult.ShortCircuit(null)
                }

                if (msgId == MediaBridgeContract.CMD_NOTIFY_IS_WATCH_MEMORY_FULL) {
                    handleWatchMemoryReply(sc, value)
                    return@hookExecutable CircuitBreakerEngine.BeforeResult.ShortCircuit(null)
                }

                if (CameraProtocolCodec.isBridgedCommand(msgId)) {
                    val normalizedCmd = CameraProtocolCodec.normalizeIncomingCommand(msgId)
                    if (msgId == MediaBridgeContract.CMD_NOTIFY_APP_PAUSED ||
                        msgId == MediaBridgeContract.CMD_REQUEST_CAMERA_TERMINATE ||
                        msgId == MediaBridgeContract.CMD_NOTIFY_APP_TERMINATED
                    ) {
                        lastHandshakeElapsedMs.set(Long.MIN_VALUE)
                    } else if (sc != null && ctx != null) {
                        val isExplicitLaunch =
                            msgId == MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED ||
                                msgId == MediaBridgeContract.CMD_REQUEST_CAMERA_START
                        val isResumeNeedingHandshake =
                            msgId == MediaBridgeContract.CMD_NOTIFY_APP_RESUMED &&
                                isHandshakeStale()
                        if (isExplicitLaunch || isResumeNeedingHandshake) {
                            sendLaunchHandshakeToWatch(sc, ctx)
                            lastHandshakeElapsedMs.set(SystemClock.elapsedRealtime())
                        }
                    }
                    forwardCommandToWearBridge(ctx, cl, normalizedCmd, value)
                    return@hookExecutable if (
                        msgId == MediaBridgeContract.CMD_NOTIFY_APP_PAUSED ||
                        msgId == MediaBridgeContract.CMD_NOTIFY_APP_RESUMED
                    ) {
                        CircuitBreakerEngine.BeforeResult.Proceed
                    } else {
                        CircuitBreakerEngine.BeforeResult.ShortCircuit(null)
                    }
                }

                CircuitBreakerEngine.BeforeResult.Proceed
            },
        )

        val initialCtx = context.app ?: resolveContext(cl)
        if (initialCtx != null) {
            captureContext(initialCtx)
            ensureReceiverRegistered(context, initialCtx, cl)
        } else {
            AppCreateBus.whenCreated { app ->
                captureContext(app)
                ensureReceiverRegistered(context, app, cl)
            }
        }
        HookLog.i("watch camera controller managed hooks installed in ${target.processName}")
    }

    private fun ensureReceiverRegistered(
        resolvedContext: ResolvedHookContext,
        context: Context,
        cl: ClassLoader,
    ) {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val appContext = context.applicationContext ?: context
        val filter = IntentFilter().apply {
            addAction(MediaBridgeContract.ACTION_CAMERA_THUMBNAIL)
            addAction(MediaBridgeContract.ACTION_CAMERA_STATE_PUSH)
        }
        val registered = resolvedContext.registerReceiver(
            context = appContext,
            filter = filter,
            logLabel = "watch camera controller",
            allowedPackages = setOf(PackageNames.MODULE),
            onRollback = { receiverRegistered.set(false) },
        ) { receiver, _, intent ->
            val action = intent?.action ?: return@registerReceiver
            if (!isEnabled() && action != MediaBridgeContract.ACTION_CAMERA_STATE_PUSH) {
                return@registerReceiver
            }
            val pending = receiver.goAsync()
            try {
                worker.execute {
                    try {
                        when (action) {
                            MediaBridgeContract.ACTION_CAMERA_THUMBNAIL -> {
                                handleIncomingThumbnail(appContext, cl, intent)
                            }
                            MediaBridgeContract.ACTION_CAMERA_STATE_PUSH -> {
                                handleIncomingStatePush(appContext, cl, intent)
                            }
                        }
                    } catch (t: Throwable) {
                        HookLog.e("camera controller receiver failed for $action", t)
                    } finally {
                        ignoreErrors { pending.finish() }
                    }
                }
            } catch (t: Throwable) {
                HookLog.e("camera controller worker rejected $action", t)
                ignoreErrors { pending.finish() }
            }
        }
        if (registered == null) {
            receiverRegistered.set(false)
        } else {
            HookLog.i("watch camera controller receiver registered")
        }
    }

    private fun handleIncomingThumbnail(context: Context, cl: ClassLoader, intent: Intent) {
        val bytes = intent.getByteArrayExtra(MediaBridgeContract.EXTRA_THUMBNAIL_BYTES) ?: return
        if (bytes.isEmpty()) return

        val bitmap = decodeBoundedBitmap(bytes) ?: run {
            HookLog.e("camera controller: failed to decode thumbnail bytes (${bytes.size}B)")
            return
        }
        val sc = resolveServiceConnection(context, cl) ?: run {
            bitmap.recycle()
            HookLog.e("camera controller: ServiceConnection unavailable for thumbnail reply")
            return
        }
        val mime = intent.getStringExtra(MediaBridgeContract.EXTRA_MIME_TYPE).orEmpty()
        val thumbType = if (mime.startsWith("video/", ignoreCase = true)) {
            MediaBridgeContract.THUMBNAIL_TYPE_VIDEO
        } else {
            MediaBridgeContract.THUMBNAIL_TYPE_PHOTO
        }

        val watchVersion = runOrNull {
            Reflect.callMethod(sc, "getCameraControllerAppVersion") as? String
        }
        val major = CameraProtocolCodec.parseWatchMajorVersion(watchVersion)
        if (major >= 3) {
            // Match AidlStubBinder.onUpdateThumbnail2 (v3+): query watch memory first, with a
            // short fallback flush so the thumbnail always lands even if watch skips the reply.
            val fallbackTask = worker.schedule(
                {
                    flushPendingThumbnail(sc)
                },
                MEMORY_CHECK_FALLBACK_DELAY_MS,
                TimeUnit.MILLISECONDS,
            )
            val previous = pendingThumbnailRef.getAndSet(
                PendingThumbnail(bitmap = bitmap, type = thumbType, fallbackTask = fallbackTask),
            )
            previous?.fallbackTask?.cancel(false)
            previous?.bitmap?.let { if (!it.isRecycled) it.recycle() }
            sendStringMessageToWatch(sc, MediaBridgeContract.EVT_REQUEST_IS_WATCH_MEMORY_FULL, null)
        } else {
            pushThumbnailBitmapNow(sc, bitmap, thumbType)
        }
    }

    private fun handleWatchMemoryReply(sc: Any?, value: String) {
        if (sc == null) return
        if (value.equals("false", ignoreCase = true)) {
            flushPendingThumbnail(sc)
        } else {
            val discarded = pendingThumbnailRef.getAndSet(null)
            discarded?.fallbackTask?.cancel(false)
            discarded?.bitmap?.let { if (!it.isRecycled) it.recycle() }
            HookLog.i("camera controller: watch reported memory full, skipped thumbnail push")
        }
    }

    private fun flushPendingThumbnail(sc: Any) {
        val pending = pendingThumbnailRef.getAndSet(null) ?: return
        pending.fallbackTask?.cancel(false)
        if (pending.bitmap.isRecycled) return
        pushThumbnailBitmapNow(sc, pending.bitmap, pending.type)
    }

    private fun pushThumbnailBitmapNow(sc: Any, bitmap: Bitmap, type: Int) {
        try {
            sendIntMessageToWatch(sc, MediaBridgeContract.EVT_ON_UPDATE_THUMBNAIL2, type)
            val sendBitmapMethod = Reflect.findMethodExact(
                sc.javaClass,
                "sendBitmap",
                Bitmap::class.java,
                Int::class.javaPrimitiveType!!,
            )
            sendBitmapMethod.invoke(sc, bitmap, type)
            HookLog.i("camera controller: pushed thumbnail (${bitmap.width}x${bitmap.height}, type=$type)")
        } catch (t: Throwable) {
            HookLog.e("camera controller: sendBitmap failed", t)
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    private fun handleIncomingStatePush(context: Context, cl: ClassLoader, intent: Intent) {
        val command = intent.getStringExtra(MediaBridgeContract.EXTRA_COMMAND)?.trim().orEmpty()
        if (command.isEmpty()) {
            return
        }
        val value = intent.getStringExtra(MediaBridgeContract.EXTRA_VALUE)
        deliverStatePushToWatch(context, cl, command, value)
    }

    private fun deliverStatePushToWatch(
        context: Context,
        cl: ClassLoader,
        command: String,
        value: String?,
    ) {
        if (command == MediaBridgeContract.EVT_ENABLE_WATCH_APP) {
            triggerWatchAppOobeSync(context, cl)
            return
        }

        if (!isEnabled()) {
            return
        }
        if (command == MediaBridgeContract.EVT_ON_CAMERA_TERMINATED) {
            lastHandshakeElapsedMs.set(Long.MIN_VALUE)
        }
        val sc = resolveServiceConnection(context, cl) ?: return
        when (command) {
            MediaBridgeContract.EVT_ON_SET_SUPPORTED -> {
                sendBooleanMessageToWatch(sc, command, value.equals("true", ignoreCase = true))
            }
            MediaBridgeContract.EVT_ON_SUPPORT_PHOTO_VIDEO_MODE_CHANGE -> {
                sendStringMessageToWatch(sc, command, null)
            }
            MediaBridgeContract.EVT_ON_SET_ZOOM_LEVEL -> {
                val zoom = value?.toDoubleOrNull()
                if (zoom != null) {
                    sendDoubleMessageToWatch(sc, command, zoom)
                } else {
                    sendStringMessageToWatch(sc, command, value?.takeIf { it.isNotEmpty() })
                }
            }
            else -> {
                val payload = value?.takeIf { it.isNotEmpty() }
                sendStringMessageToWatch(sc, command, payload)
            }
        }
    }

    private fun isHandshakeStale(): Boolean {
        val last = lastHandshakeElapsedMs.get()
        if (last == Long.MIN_VALUE) {
            return true
        }
        val elapsed = SystemClock.elapsedRealtime() - last
        return elapsed < 0L || elapsed >= HANDSHAKE_DEBOUNCE_MS
    }

    private fun triggerWatchAppOobeSync(context: Context, cl: ClassLoader) {
        safely("trigger CamCtrlEnableSender.sendMessage") {
            if (isEnabled()) {
                applySupportApiOneUiVersion(cl)
            }
            val senderCls = Reflect.loadClassOrNull(ENABLE_SENDER_CLASS, cl) ?: return@safely
            val sender = Reflect.getStaticFieldByType(
                senderCls,
                setOf(ENABLE_SENDER_CLASS),
                "INSTANCE",
            ) ?: return@safely
            val addr = runOrNull { Reflect.callMethod(sender, "getDeviceAddress") as? String }
            if (addr.isNullOrBlank()) {
                runOrNull { Reflect.callMethod(sender, "setDeviceAddress", "wearbridge") }
            }
            Reflect.callMethod(sender, "sendMessage", context)
            HookLog.i("camera controller: triggered /camera_controller_oobe sync (enabled=${isEnabled()})")
        }
    }

    private fun sendLaunchHandshakeToWatch(sc: Any, context: Context) {
        safely("camera controller launch handshake") {
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            val locked = km != null && km.isKeyguardLocked && km.isKeyguardSecure
            sendStringMessageToWatch(
                sc,
                if (locked) MediaBridgeContract.EVT_SCREEN_LOCKED else MediaBridgeContract.EVT_SCREEN_UNLOCKED,
                null,
            )
            sendBooleanMessageToWatch(sc, MediaBridgeContract.EVT_ON_SET_SUPPORTED, true)
            sendStringMessageToWatch(
                sc,
                MediaBridgeContract.EVT_ON_SUPPORT_PHOTO_VIDEO_MODE_CHANGE,
                null,
            )
        }
    }

    private fun forwardCommandToWearBridge(
        context: Context?,
        cl: ClassLoader,
        command: String,
        value: String,
    ) {
        if (context == null) {
            HookLog.e("camera controller: context unavailable, cannot forward $command")
            return
        }
        val appContext = context.applicationContext ?: context
        val watchBtMac = resolveWatchBluetoothMac(cl)
        try {
            cameraIpcWorker.execute {
                val deliveredViaProvider = tryForwardCommandViaProvider(
                    context = appContext,
                    cl = cl,
                    command = command,
                    value = value,
                    watchBtMac = watchBtMac,
                )
                if (!deliveredViaProvider) {
                    forwardCommandViaBroadcastFallback(
                        context = appContext,
                        command = command,
                        value = value,
                        watchBtMac = watchBtMac,
                    )
                }
            }
        } catch (t: Throwable) {
            HookLog.e("camera controller: cameraIpcWorker rejected command=$command", t)
            forwardCommandViaBroadcastFallback(appContext, command, value, watchBtMac)
        }
    }

    private fun tryForwardCommandViaProvider(
        context: Context,
        cl: ClassLoader,
        command: String,
        value: String,
        watchBtMac: String?,
    ): Boolean {
        val extras = Bundle().apply {
            putString(MediaBridgeContract.EXTRA_COMMAND, command)
            putString(MediaBridgeContract.EXTRA_VALUE, value)
            putString(MediaBridgeContract.EXTRA_PLUGIN_PACKAGE, hostPackageName)
            if (watchBtMac != null) {
                putString(MediaBridgeContract.EXTRA_WATCH_BT_MAC, watchBtMac)
            }
        }
        val response = try {
            context.contentResolver.call(
                commandProviderUri,
                MediaBridgeContract.METHOD_CAMERA_COMMAND,
                null,
                extras,
            )
        } catch (t: Throwable) {
            HookLog.i(
                "camera controller: provider call failed for command=$command " +
                    "(${t.javaClass.simpleName}: ${t.message}); falling back to broadcast",
            )
            return false
        }

        if (response == null || !response.getBoolean(MediaBridgeContract.EXTRA_HANDLED, false)) {
            HookLog.i(
                "camera controller: provider did not handle command=$command; falling back to broadcast",
            )
            return false
        }

        val replyCommands = response.getStringArrayList(MediaBridgeContract.EXTRA_REPLY_COMMANDS).orEmpty()
        val replyValues = response.getStringArrayList(MediaBridgeContract.EXTRA_REPLY_VALUES).orEmpty()
        HookLog.i(
            "camera controller: delivered command=$command via provider (replies=${replyCommands.size})",
        )
        for (index in replyCommands.indices) {
            val replyCmd = replyCommands[index]
            val replyVal = replyValues.getOrNull(index)
            deliverStatePushToWatch(context, cl, replyCmd, replyVal)
            if (replyCmd == MediaBridgeContract.EVT_ON_PRESENTATION_INITIALIZED &&
                index < replyCommands.lastIndex
            ) {
                try {
                    Thread.sleep(PRESENTATION_SETTLE_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
        return true
    }

    private fun forwardCommandViaBroadcastFallback(
        context: Context,
        command: String,
        value: String,
        watchBtMac: String?,
    ) {
        try {
            BridgeBroadcasts.send(
                context = context,
                intent = Intent(MediaBridgeContract.ACTION_CAMERA_COMMAND).apply {
                    component = bridgeReceiverComponent
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    putExtra(MediaBridgeContract.EXTRA_COMMAND, command)
                    putExtra(MediaBridgeContract.EXTRA_VALUE, value)
                    putExtra(MediaBridgeContract.EXTRA_PLUGIN_PACKAGE, hostPackageName)
                    if (watchBtMac != null) {
                        putExtra(MediaBridgeContract.EXTRA_WATCH_BT_MAC, watchBtMac)
                    }
                },
                foreground = true,
            )
            HookLog.i("camera controller: forwarded command=$command to WearBridge via broadcast fallback")
        } catch (t: Throwable) {
            HookLog.e("camera controller: failed to forward command=$command", t)
        }
    }

    private fun resolveWatchBluetoothMac(cl: ClassLoader): String? = runOrNull {
        val senderCls = Reflect.loadClassOrNull(ENABLE_SENDER_CLASS, cl)
        val fromSender = senderCls?.let { cls ->
            val sender = Reflect.getStaticFieldByType(
                cls,
                setOf(ENABLE_SENDER_CLASS),
                "INSTANCE",
            ) ?: return@let null
            (Reflect.callMethod(sender, "getDeviceAddress") as? String)?.trim()
                ?.takeIf { CameraProtocolCodec.isValidBluetoothMac(it) }
        }
        if (fromSender != null) return@runOrNull fromSender

        val sc = serviceConnectionRef.get() ?: return@runOrNull null
        val fromSc = (runOrNull { Reflect.callMethod(sc, "getGearMacAddress") as? String }
            ?: runOrNull { Reflect.callMethod(sc, "getMacAddressOfPeer") as? String })
            ?.trim()
        fromSc?.takeIf { CameraProtocolCodec.isValidBluetoothMac(it) }
    }

    private fun applySupportApiOneUiVersion(cl: ClassLoader) {
        safely("configure SupportApi flags") {
            val cls = Reflect.loadClassOrNull(SUPPORT_API_CLASS, cl) ?: return@safely
            val instance = Reflect.getStaticFieldByType(
                cls,
                setOf(SUPPORT_API_CLASS),
                "INSTANCE",
            ) ?: return@safely
            runOrNull {
                Reflect.callMethod(
                    instance,
                    "setOneUiVersion",
                    MediaBridgeContract.OOBE_ENABLE_ONE_UI_VERSION,
                )
            }
            runOrNull { Reflect.callMethod(instance, "setSamsungDevice", true) }
        }
    }

    private fun resolveServiceConnection(context: Context, cl: ClassLoader): Any? {
        serviceConnectionRef.get()?.let { existing ->
            ensureNodeManagerInitialized(existing, context, cl)
            return existing
        }
        val lookup = {
            runOrNull {
                val scCls = Reflect.loadClassOrNull(SERVICE_CONNECTION_CLASS, cl) ?: return@runOrNull null
                val companion = Reflect.getStaticFieldByType(
                    scCls,
                    setOf("$SERVICE_CONNECTION_CLASS\$Companion"),
                    "Companion",
                    "INSTANCE",
                ) ?: return@runOrNull null
                Reflect.callMethod(companion, "getInstance")
            } ?: runOrNull {
                val providerCls = Reflect.loadClassOrNull(PROVIDER_SERVICE_IMPL_CLASS, cl)
                    ?: return@runOrNull null
                val provider = Reflect.getStaticFieldByType(
                    providerCls,
                    setOf(PROVIDER_SERVICE_IMPL_CLASS),
                    "INSTANCE",
                ) ?: return@runOrNull null
                Reflect.callMethod(provider, "getServiceConnection")
            }
        }
        // ServiceConnection.<init>() constructs a no-arg Handler(), which requires a Looper.
        val sc = if (Looper.myLooper() != null) {
            lookup()
        } else {
            runOrNull {
                val task = FutureTask<Any?> { lookup() }
                if (Handler(Looper.getMainLooper()).post(task)) {
                    task.get(3L, TimeUnit.SECONDS)
                } else {
                    null
                }
            }
        } ?: return null

        serviceConnectionRef.set(sc)
        ensureNodeManagerInitialized(sc, context, cl)
        return sc
    }

    private fun ensureNodeManagerInitialized(sc: Any, context: Context, cl: ClassLoader) {
        safely("ensure ServiceConnection.nodeManager") {
            val appContext = context.applicationContext ?: context
            if (runOrNull { Reflect.callMethod(sc, "getMContext") } == null) {
                runOrNull { Reflect.callMethod(sc, "setMContext", appContext) }
            }
            if (runOrNull { Reflect.callMethod(sc, "getNodeManager") } == null) {
                val ctor = resolvedNodeManagerCtor ?: run {
                    val nmCls = Reflect.loadClassOrNull(NODE_MANAGER_CLASS, cl) ?: return@safely
                    Reflect.findConstructorExact(nmCls, Context::class.java)
                }
                val nodeManager = ctor.newInstance(appContext)
                Reflect.callMethod(sc, "setNodeManager", nodeManager)
            }
        }
    }

    private fun sendStringMessageToWatch(sc: Any, msgId: String, value: String?) {
        safely("sendMessageToConsumer(String, String) $msgId") {
            val method = Reflect.findMethodExact(
                sc.javaClass,
                "sendMessageToConsumer",
                String::class.java,
                String::class.java,
            )
            method.invoke(sc, msgId, value)
        }
    }

    private fun sendIntMessageToWatch(sc: Any, msgId: String, value: Int) {
        safely("sendMessageToConsumer(String, Int) $msgId") {
            val method = Reflect.findMethodExact(
                sc.javaClass,
                "sendMessageToConsumer",
                String::class.java,
                Int::class.javaPrimitiveType!!,
            )
            method.invoke(sc, msgId, value)
        }
    }

    private fun sendDoubleMessageToWatch(sc: Any, msgId: String, value: Double) {
        safely("sendMessageToConsumer(String, Double) $msgId") {
            val method = Reflect.findMethodExact(
                sc.javaClass,
                "sendMessageToConsumer",
                String::class.java,
                Double::class.javaPrimitiveType!!,
            )
            method.invoke(sc, msgId, value)
        }
    }

    private fun sendBooleanMessageToWatch(sc: Any, msgId: String, value: Boolean) {
        safely("sendMessageToConsumer(String, Boolean) $msgId") {
            val method = Reflect.findMethodExact(
                sc.javaClass,
                "sendMessageToConsumer",
                String::class.java,
                Boolean::class.javaPrimitiveType!!,
            )
            method.invoke(sc, msgId, value)
        }
    }

    private fun decodeBoundedBitmap(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val target = CameraProtocolCodec.computeThumbnailSize(
            sourceWidth = bounds.outWidth,
            sourceHeight = bounds.outHeight,
            maxEdgePx = MediaBridgeContract.THUMBNAIL_MAX_EDGE_PX,
        )
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = target.inSampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        if (decoded.width <= MediaBridgeContract.THUMBNAIL_MAX_EDGE_PX &&
            decoded.height <= MediaBridgeContract.THUMBNAIL_MAX_EDGE_PX
        ) {
            return decoded
        }
        return Bitmap.createScaledBitmap(decoded, target.width, target.height, true).also {
            if (it !== decoded) decoded.recycle()
        }
    }

    private fun captureContext(context: Context) {
        cachedContextRef.set(context.applicationContext ?: context)
    }

    private fun resolveContext(cl: ClassLoader): Context? {
        cachedContextRef.get()?.let { return it }
        val appFromCompanion = runOrNull {
            val cls = Reflect.loadClassOrNull(COMPANION_APPS_APP_CLASS, cl) ?: return@runOrNull null
            val instance = Reflect.getStaticFieldByType(
                cls,
                setOf(COMPANION_APPS_APP_CLASS),
                "INSTANCE",
            ) ?: return@runOrNull null
            Reflect.callMethod(instance, "getMApplication") as? Application
        }
        if (appFromCompanion != null) {
            captureContext(appFromCompanion)
            return appFromCompanion
        }
        val appFromActivityThread = runOrNull {
            val atCls = Class.forName("android.app.ActivityThread")
            Reflect.callStaticMethod(atCls, "currentApplication") as? Application
        }
        if (appFromActivityThread != null) {
            captureContext(appFromActivityThread)
        }
        return appFromActivityThread
    }
}
