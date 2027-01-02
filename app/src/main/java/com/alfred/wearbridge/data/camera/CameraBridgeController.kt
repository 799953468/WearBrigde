package com.alfred.wearbridge.data.camera

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.os.Messenger
import android.os.PowerManager
import android.os.RemoteException
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import com.alfred.wearbridge.WearBridgeApp
import com.alfred.wearbridge.core.camera.CameraPreviewForegroundGuard
import com.alfred.wearbridge.core.camera.CameraProtocolCodec
import com.alfred.wearbridge.core.camera.LiteMirroringProtocol
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.camera.WatchCameraProtocolProfile
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.ipc.BridgeBroadcasts
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.data.platform.CameraAdapterRegistry
import com.alfred.wearbridge.data.platform.CameraLaunchAdapter
import com.alfred.wearbridge.data.platform.DefaultSystemCameraAdapter
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.shell.ShellResult
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Result returned to synchronous IPC callers (`BridgeCommandProvider`). */
data class CameraCommandCallResult(
    val handled: Boolean,
    val replies: List<Pair<String, String>> = emptyList(),
)

/** Snapshot of phone-side Tier A Camera Controller state. */
data class CameraControllerState(
    val modeName: String = "Photo",
    val lensState: String = "back",
    val flashState: String = "off",
    val motionPhotoState: String = "off",
    val timerSeconds: Int = 0,
    val zoomLevel: Double = CameraProtocolCodec.MIN_ZOOM_LEVEL,
    val isRecording: Boolean = false,
    val watchAppVersion: String? = null,
    val watchMirroringType: String? = null,
)

/** Thumbnail payload captured from MediaStore and scaled to `<= 320px` JPEG. */
data class CapturedThumbnail(
    val jpegBytes: ByteArray,
    val mimeType: String = MediaBridgeContract.MIME_IMAGE_JPEG,
    val timestampMs: Long,
)

/**
 * Phone-side Tier A controller for Galaxy Watch Camera Controller.
 *
 * Receives [MediaBridgeContract.ACTION_CAMERA_COMMAND] intents from `WatchCameraControllerHook`,
 * launches the active phone camera via [CameraAdapterRegistry] (standard implicit camera intents
 * on generic Android 14+ ROMs or Xiaomi Camera adapter on MIUI/HyperOS) + Root keyevent shutter
 * fallbacks (`KEYCODE_CAMERA = 27` / `KEYCODE_VOLUME_DOWN = 25`), supports timer countdowns,
 * fetches the newest `DCIM/` photo from MediaStore, scales it to `<= 320px` JPEG, and broadcasts
 * [MediaBridgeContract.ACTION_CAMERA_THUMBNAIL] and [MediaBridgeContract.ACTION_CAMERA_STATE_PUSH]
 * back to the watch plugin.
 */
class CameraBridgeController internal constructor(
    private val context: Context?,
    private val shell: ShellExecutor,
    private val executor: Executor,
    private val launchCameraIntent: (mode: String, frontLens: Boolean) -> Boolean,
    private val fetchLatestThumbnail: (sinceEpochMs: Long) -> CapturedThumbnail?,
    private val broadcastThumbnail: (pluginPackage: String, thumbnail: CapturedThumbnail) -> Unit,
    private val broadcastStatePush: (pluginPackage: String, command: String, value: String) -> Unit,
    private val sleepMs: (Long) -> Unit,
    private val nowMs: () -> Long,
    private val logger: (String) -> Unit,
    private val previewStreamer: CameraPreviewStreamer = NoOpCameraPreviewStreamer,
    private val isScreenInteractive: () -> Boolean = { true },
    private val isKeyguardLocked: () -> Boolean = { false },
    private val isAppInForeground: () -> Boolean = { true },
    private val resolveDisplaySize: () -> Pair<Int, Int> = {
        DEFAULT_DISPLAY_WIDTH to DEFAULT_DISPLAY_HEIGHT
    },
    private val cameraAdapterProvider: () -> CameraLaunchAdapter = { DefaultSystemCameraAdapter() },
    private val onStatusEvent: ((String) -> Unit)? = null,
    private val sendStatePushViaBinder: ((pluginPackage: String, command: String, value: String) -> Boolean)? = null,
    private val sendThumbnailViaBinder: ((pluginPackage: String, thumbnail: CapturedThumbnail) -> Boolean)? = null,
) {
    /** Production constructor used by `AppContainer` and `BridgeReceiver`. */
    constructor(
        context: Context,
        shell: ShellExecutor,
        capabilitiesProvider: (() -> DeviceCapabilities)? = null,
        onPreviewStatus: ((String) -> Unit)? = null,
    ) : this(
        context = context.applicationContext,
        shell = shell,
        executor = defaultExecutor,
        launchCameraIntent = { mode, frontLens ->
            val appCtx = context.applicationContext
            val adapter = CameraAdapterRegistry.resolve(
                capabilities = capabilitiesProvider?.invoke() ?: DeviceCapabilities.unknown(),
                context = appCtx,
            )
            launchCameraViaAdapterIntents(
                context = appCtx,
                adapter = adapter,
                mode = mode,
                frontLens = frontLens,
                secureLockscreen = isDeviceKeyguardLocked(appCtx),
            )
        },
        fetchLatestThumbnail = { sinceMs ->
            val appCtx = context.applicationContext
            val adapter = CameraAdapterRegistry.resolve(
                capabilities = capabilitiesProvider?.invoke() ?: DeviceCapabilities.unknown(),
                context = appCtx,
            )
            loadLatestCameraThumbnail(appCtx, sinceMs, adapter.mediaStorePathPrefix)
        },
        broadcastThumbnail = { pluginPkg, thumb ->
            sendThumbnailBroadcast(context.applicationContext, pluginPkg, thumb)
        },
        broadcastStatePush = { pluginPkg, cmd, value ->
            sendStatePushBroadcast(context.applicationContext, pluginPkg, cmd, value)
        },
        sleepMs = { ms -> Thread.sleep(ms) },
        nowMs = { System.currentTimeMillis() },
        logger = { msg -> Log.i(PackageNames.LOG_TAG, "CameraBridgeController: $msg") },
        previewStreamer = ProcessCameraPreviewStreamer(
            context = context.applicationContext,
            shell = shell,
            onStatusEvent = onPreviewStatus,
        ),
        isScreenInteractive = { isDeviceInteractive(context.applicationContext) },
        isKeyguardLocked = { isDeviceKeyguardLocked(context.applicationContext) },
        isAppInForeground = { WearBridgeApp.isForegroundActivityResumed() },
        resolveDisplaySize = { queryActiveDisplaySize(context.applicationContext) },
        cameraAdapterProvider = {
            CameraAdapterRegistry.resolve(
                capabilities = capabilitiesProvider?.invoke() ?: DeviceCapabilities.unknown(),
                context = context.applicationContext,
            )
        },
        onStatusEvent = onPreviewStatus,
    )

    private val stateLock = Any()
    @Volatile
    private var state: CameraControllerState = CameraControllerState()
    @Volatile
    private var lastSessionStartMs: Long = Long.MIN_VALUE
    @Volatile
    private var sessionActive: Boolean = false
    @Volatile
    private var activePluginPackage: String = PackageNames.PLUGIN

    private val activeSessionGeneration = AtomicLong(0L)
    private val activeTimerGeneration = AtomicInteger(0)
    private val timerCancelled = AtomicBoolean(false)
    private val replyMessengers = ConcurrentHashMap<String, Messenger>()

    /** Returns the current tracked camera controller state. */
    fun currentState(): CameraControllerState = state

    /** Returns the resolved multi-version watch protocol profile based on latest watch metadata. */
    fun currentProtocolProfile(): WatchCameraProtocolProfile {
        val snap = state
        return WatchCameraProtocolProfile.resolve(
            rawVersion = snap.watchAppVersion,
            rawMirroringType = snap.watchMirroringType,
        )
    }

    /**
     * Pushes a state/event message to [pluginPackage], preferring a live Binder [Messenger]
     * callback (to thaw OEM-frozen plugin processes immediately) and falling back to broadcast.
     */
    fun pushStateToPlugin(pluginPackage: String, command: String, value: String) {
        val targetPlugin = resolveTargetPluginPackage(pluginPackage)
        deliverAsyncStatePush(targetPlugin, command, value)
    }

    /**
     * Dispatches an incoming watch camera command asynchronously onto the camera worker thread.
     */
    fun handleCameraCommand(
        command: String,
        value: String,
        pluginPackage: String,
        watchBtMac: String? = null,
        watchAppVersion: String? = null,
        watchMirroringType: String? = null,
    ) {
        val normalizedCmd = CameraProtocolCodec.normalizeIncomingCommand(command.trim())
        if (normalizedCmd.isEmpty()) {
            return
        }

        cancelTimerIfRequested(normalizedCmd)
        recordWatchMetadata(watchAppVersion, watchMirroringType)

        val safePlugin = resolveTargetPluginPackage(pluginPackage)
        executor.execute {
            try {
                executeCommandSync(
                    command = normalizedCmd,
                    value = value,
                    pluginPackage = safePlugin,
                    watchBtMac = watchBtMac,
                    watchAppVersion = watchAppVersion,
                    watchMirroringType = watchMirroringType,
                )
            } catch (t: Throwable) {
                logger("command '$normalizedCmd' failed: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    /**
     * Dispatches an incoming watch camera command and awaits completion for fast interactive
     * commands (bounded by [maxWaitMs]) so `BroadcastReceiver.goAsync()` stays active until
     * camera launch and preview startup finish.
     */
    fun handleCameraCommandAndAwait(
        command: String,
        value: String,
        pluginPackage: String,
        watchBtMac: String? = null,
        watchAppVersion: String? = null,
        watchMirroringType: String? = null,
        maxWaitMs: Long = RECEIVER_SYNC_WAIT_MS,
    ) {
        val normalizedCmd = CameraProtocolCodec.normalizeIncomingCommand(command.trim())
        if (normalizedCmd.isEmpty()) {
            return
        }
        if (isLongRunningCommand(normalizedCmd)) {
            handleCameraCommand(
                command = normalizedCmd,
                value = value,
                pluginPackage = pluginPackage,
                watchBtMac = watchBtMac,
                watchAppVersion = watchAppVersion,
                watchMirroringType = watchMirroringType,
            )
            return
        }

        cancelTimerIfRequested(normalizedCmd)
        recordWatchMetadata(watchAppVersion, watchMirroringType)

        val safePlugin = resolveTargetPluginPackage(pluginPackage)
        val task = FutureTask {
            try {
                executeCommandSync(
                    command = normalizedCmd,
                    value = value,
                    pluginPackage = safePlugin,
                    watchBtMac = watchBtMac,
                    watchAppVersion = watchAppVersion,
                    watchMirroringType = watchMirroringType,
                )
            } catch (t: Throwable) {
                logger("command '$normalizedCmd' failed: ${t.message ?: t.javaClass.simpleName}")
            }
        }
        executor.execute(task)
        try {
            task.get(maxWaitMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            logger("command '$normalizedCmd' exceeded receiver await window (${maxWaitMs}ms); continuing in background")
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (t: Throwable) {
            logger("command '$normalizedCmd' await failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    /**
     * Dispatches a command arriving over synchronous `BridgeCommandProvider` Binder IPC.
     *
     * Fast interactive commands (launch, resume, mode switch, zoom, timer, lens, flash, state
     * query) execute on [executor] and return emitted state pushes directly in
     * [CameraCommandCallResult.replies] so `WatchCameraControllerHook` can deliver them to the
     * watch immediately without hopping back through `BroadcastQueue`. If execution exceeds
     * [maxWaitMs], any already-collected and subsequent replies seamlessly fall back to
     * Binder [Messenger] callback or [broadcastStatePush].
     */
    fun handleCameraCommandForProvider(
        command: String,
        value: String,
        pluginPackage: String,
        watchBtMac: String? = null,
        watchAppVersion: String? = null,
        watchMirroringType: String? = null,
        replyMessenger: Messenger? = null,
        maxWaitMs: Long = PROVIDER_SYNC_WAIT_MS,
    ): CameraCommandCallResult {
        val normalizedCmd = CameraProtocolCodec.normalizeIncomingCommand(command.trim())
        if (normalizedCmd.isEmpty()) {
            return CameraCommandCallResult(handled = false)
        }
        val safePlugin = resolveTargetPluginPackage(pluginPackage)
        if (replyMessenger != null) {
            replyMessengers[safePlugin] = replyMessenger
        }
        recordWatchMetadata(watchAppVersion, watchMirroringType)

        if (isLongRunningCommand(normalizedCmd)) {
            handleCameraCommand(
                command = normalizedCmd,
                value = value,
                pluginPackage = safePlugin,
                watchBtMac = watchBtMac,
                watchAppVersion = watchAppVersion,
                watchMirroringType = watchMirroringType,
            )
            return CameraCommandCallResult(handled = true, replies = emptyList())
        }

        cancelTimerIfRequested(normalizedCmd)

        val replyLock = Any()
        val collectedReplies = mutableListOf<Pair<String, String>>()
        var callerTimedOut = false

        val statePushSink: (String, String, String) -> Unit = { pkg, cmd, replyVal ->
            var fallbackAsync = false
            synchronized(replyLock) {
                if (callerTimedOut) {
                    fallbackAsync = true
                } else {
                    collectedReplies.add(cmd to replyVal)
                }
            }
            if (fallbackAsync) {
                deliverAsyncStatePush(pkg, cmd, replyVal)
            }
        }

        val task = FutureTask {
            try {
                executeCommandSync(
                    command = normalizedCmd,
                    value = value,
                    pluginPackage = safePlugin,
                    watchBtMac = watchBtMac,
                    watchAppVersion = watchAppVersion,
                    watchMirroringType = watchMirroringType,
                    statePushSink = statePushSink,
                    deferPresentationSettle = true,
                )
            } catch (t: Throwable) {
                logger("provider command '$normalizedCmd' failed: ${t.message ?: t.javaClass.simpleName}")
            }
        }
        executor.execute(task)

        return try {
            task.get(maxWaitMs, TimeUnit.MILLISECONDS)
            val replies = synchronized(replyLock) {
                collectedReplies.toList()
            }
            CameraCommandCallResult(handled = true, replies = replies)
        } catch (_: TimeoutException) {
            logger("provider command '$normalizedCmd' exceeded ${maxWaitMs}ms; falling back to async push for replies")
            val toFlush = synchronized(replyLock) {
                callerTimedOut = true
                val copy = collectedReplies.toList()
                collectedReplies.clear()
                copy
            }
            for ((replyCmd, replyVal) in toFlush) {
                deliverAsyncStatePush(safePlugin, replyCmd, replyVal)
            }
            CameraCommandCallResult(handled = true, replies = emptyList())
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            val toFlush = synchronized(replyLock) {
                callerTimedOut = true
                val copy = collectedReplies.toList()
                collectedReplies.clear()
                copy
            }
            for ((replyCmd, replyVal) in toFlush) {
                deliverAsyncStatePush(safePlugin, replyCmd, replyVal)
            }
            CameraCommandCallResult(handled = true, replies = emptyList())
        } catch (t: Throwable) {
            logger("provider command '$normalizedCmd' wait failed: ${t.message ?: t.javaClass.simpleName}")
            CameraCommandCallResult(handled = true, replies = emptyList())
        }
    }

    private fun cancelTimerIfRequested(normalizedCmd: String) {
        // Cancel any in-flight countdown immediately on the caller thread so `request-cancel-timer`
        // interrupts a sleeping capture worker promptly.
        if (normalizedCmd == MediaBridgeContract.CMD_REQUEST_CANCEL_TIMER ||
            normalizedCmd == MediaBridgeContract.CMD_REQUEST_CAMERA_TERMINATE
        ) {
            timerCancelled.set(true)
            activeTimerGeneration.incrementAndGet()
        }
    }

    /** Synchronous command execution exposed internally for deterministic pure-JVM unit tests. */
    internal fun executeCommandSync(
        command: String,
        value: String,
        pluginPackage: String,
        watchBtMac: String? = null,
        watchAppVersion: String? = null,
        watchMirroringType: String? = null,
        statePushSink: (String, String, String) -> Unit = ::deliverAsyncStatePush,
        deferPresentationSettle: Boolean = false,
    ) {
        val normalizedCmd = CameraProtocolCodec.normalizeIncomingCommand(command.trim())
        val targetPlugin = resolveTargetPluginPackage(pluginPackage)
        val profile = recordWatchMetadata(watchAppVersion, watchMirroringType)
        when (normalizedCmd) {
            MediaBridgeContract.CMD_REQUEST_CAMERA_START -> {
                startOrRecoverSession(
                    targetPlugin = targetPlugin,
                    watchBtMac = watchBtMac,
                    profile = profile,
                    statePushSink = statePushSink,
                    deferPresentationSettle = deferPresentationSettle,
                )
            }

            MediaBridgeContract.CMD_NOTIFY_APP_RESUMED -> {
                val startedAt = lastSessionStartMs
                val elapsedSinceStart = if (startedAt == Long.MIN_VALUE) {
                    Long.MAX_VALUE
                } else {
                    nowMs() - startedAt
                }
                val recentlyStarted = sessionActive && elapsedSinceStart in 0L until RESUME_DEBOUNCE_MS
                if (recentlyStarted) {
                    ensureScreenAwakeForCamera()
                    if (profile.supportsBtMirroring) {
                        val adapter = cameraAdapterProvider()
                        previewStreamer.startOrReconnect(
                            watchBtMac = watchBtMac,
                            portraitCropCenterY = adapter.portraitCropCenterY,
                            cameraPackages = resolveAllowedCameraPackages(adapter),
                            pluginPackage = targetPlugin,
                            sessionGeneration = activeSessionGeneration.get(),
                        )
                    }
                } else {
                    logger("resumed without recent active launch; recovering phone camera and watch state handshake")
                    startOrRecoverSession(
                        targetPlugin = targetPlugin,
                        watchBtMac = watchBtMac,
                        profile = profile,
                        statePushSink = statePushSink,
                        deferPresentationSettle = deferPresentationSettle,
                    )
                }
            }

            MediaBridgeContract.CMD_NOTIFY_APP_PAUSED -> {
                // Watch pauses/resumes H.264 frames directly over the BT control socket (PAUS/RESU),
                // but leaving the watch app means a later resume should recover the phone camera & handshake.
                sessionActive = false
            }

            MediaBridgeContract.CMD_REQUEST_SWITCH_TO_PHOTO -> {
                val snap = updateState { it.copy(modeName = "Photo", isRecording = false) }
                launchCameraWithFallback(mode = "Photo", frontLens = snap.lensState == "front")
                pushCameraModeState(targetPlugin, "Photo", statePushSink)
                pushCurrentStates(targetPlugin, profile, statePushSink)
            }

            MediaBridgeContract.CMD_REQUEST_SWITCH_TO_VIDEO -> {
                val snap = updateState { it.copy(modeName = "Video") }
                launchCameraWithFallback(mode = "Video", frontLens = snap.lensState == "front")
                pushCameraModeState(targetPlugin, "Video", statePushSink)
                pushCurrentStates(targetPlugin, profile, statePushSink)
            }

            MediaBridgeContract.CMD_REQUEST_TAKE_PICTURE -> {
                handleTakePicture(targetPlugin, statePushSink)
            }

            MediaBridgeContract.CMD_REQUEST_START_BURST -> {
                triggerShutterKeyEvent()
            }

            MediaBridgeContract.CMD_REQUEST_STOP_BURST -> {
                val baselineMs = nowMs()
                statePushSink(targetPlugin, MediaBridgeContract.EVT_ON_STOP_BURST, "")
                pollAndBroadcastThumbnail(targetPlugin, baselineMs)
            }

            MediaBridgeContract.CMD_REQUEST_STOP_SINGLE_TAKE -> {
                statePushSink(targetPlugin, MediaBridgeContract.EVT_ON_STOP_CAPTURE, "")
            }

            MediaBridgeContract.CMD_REQUEST_START_RECORDING -> {
                val prev = state
                val updated = updateState { it.copy(modeName = "Video", isRecording = true) }
                if (prev.modeName != "Video") {
                    launchCameraWithFallback(mode = "Video", frontLens = updated.lensState == "front")
                    safeSleep(MODE_SWITCH_SETTLE_MS)
                }
                triggerShutterKeyEvent()
                statePushSink(targetPlugin, MediaBridgeContract.EVT_ON_START_RECORDING, "")
            }

            MediaBridgeContract.CMD_REQUEST_STOP_RECORDING -> {
                val baselineMs = nowMs()
                triggerShutterKeyEvent()
                updateState { it.copy(isRecording = false) }
                statePushSink(targetPlugin, MediaBridgeContract.EVT_ON_STOP_RECORDING, "")
                pollAndBroadcastThumbnail(targetPlugin, baselineMs)
            }

            MediaBridgeContract.CMD_REQUEST_PAUSE_RECORDING -> {
                statePushSink(targetPlugin, MediaBridgeContract.EVT_ON_PAUSE_RECORDING, "")
            }

            MediaBridgeContract.CMD_REQUEST_RESUME_RECORDING -> {
                statePushSink(targetPlugin, MediaBridgeContract.EVT_ON_RESUME_RECORDING, "")
            }

            MediaBridgeContract.CMD_SET_TIMER_STATE -> {
                val seconds = CameraProtocolCodec.parseTimerSeconds(value)
                updateState { it.copy(timerSeconds = seconds) }
                statePushSink(
                    targetPlugin,
                    MediaBridgeContract.EVT_ON_SET_TIMER_STATE,
                    CameraProtocolCodec.timerSecondsToProtocolValue(seconds),
                )
            }

            MediaBridgeContract.CMD_REQUEST_CANCEL_TIMER -> {
                timerCancelled.set(true)
                activeTimerGeneration.incrementAndGet()
                statePushSink(targetPlugin, MediaBridgeContract.EVT_ON_CANCEL_TIMER, "")
            }

            MediaBridgeContract.CMD_SET_ZOOM_LEVEL -> {
                val prevZoom = state.zoomLevel
                val nextZoom = CameraProtocolCodec.parseZoomLevel(value, fallback = prevZoom)
                updateState { it.copy(zoomLevel = nextZoom) }
                if (nextZoom > prevZoom) {
                    shell.exec(CMD_KEYEVENT_ZOOM_IN, timeoutSec = 5L)
                } else if (nextZoom < prevZoom) {
                    shell.exec(CMD_KEYEVENT_ZOOM_OUT, timeoutSec = 5L)
                }
                statePushSink(
                    targetPlugin,
                    MediaBridgeContract.EVT_ON_SET_ZOOM_LEVEL,
                    CameraProtocolCodec.zoomMultiplierToProtocolValue(nextZoom).toString(),
                )
            }

            MediaBridgeContract.CMD_INCREASE_ZOOM_VALUE -> {
                val nextZoom = updateState {
                    it.copy(zoomLevel = CameraProtocolCodec.stepZoom(it.zoomLevel, increase = true))
                }.zoomLevel
                shell.exec(CMD_KEYEVENT_ZOOM_IN, timeoutSec = 5L)
                statePushSink(
                    targetPlugin,
                    MediaBridgeContract.EVT_ON_SET_ZOOM_LEVEL,
                    CameraProtocolCodec.zoomMultiplierToProtocolValue(nextZoom).toString(),
                )
            }

            MediaBridgeContract.CMD_DECREASE_ZOOM_VALUE -> {
                val nextZoom = updateState {
                    it.copy(zoomLevel = CameraProtocolCodec.stepZoom(it.zoomLevel, increase = false))
                }.zoomLevel
                shell.exec(CMD_KEYEVENT_ZOOM_OUT, timeoutSec = 5L)
                statePushSink(
                    targetPlugin,
                    MediaBridgeContract.EVT_ON_SET_ZOOM_LEVEL,
                    CameraProtocolCodec.zoomMultiplierToProtocolValue(nextZoom).toString(),
                )
            }

            MediaBridgeContract.CMD_SET_LENS_STATE -> {
                val nextState = updateState {
                    it.copy(lensState = CameraProtocolCodec.resolveNextLensState(it.lensState, value))
                }
                launchCameraWithFallback(
                    mode = nextState.modeName,
                    frontLens = nextState.lensState == "front",
                )
                statePushSink(
                    targetPlugin,
                    MediaBridgeContract.EVT_ON_SET_LENS_STATE,
                    nextState.lensState,
                )
            }

            MediaBridgeContract.CMD_SET_FLASH_STATE -> {
                val nextFlash = updateState {
                    it.copy(flashState = CameraProtocolCodec.normalizeFlashState(value, it.flashState))
                }.flashState
                statePushSink(targetPlugin, MediaBridgeContract.EVT_ON_SET_FLASH_STATE, nextFlash)
            }

            MediaBridgeContract.CMD_REQUEST_MOTION_PHOTO -> {
                val nextMotion = updateState {
                    it.copy(
                        motionPhotoState = CameraProtocolCodec.normalizeMotionPhotoState(
                            requested = value,
                            current = it.motionPhotoState,
                        ),
                    )
                }.motionPhotoState
                statePushSink(
                    targetPlugin,
                    MediaBridgeContract.EVT_ON_SET_SPECIAL_STATES,
                    CameraProtocolCodec.buildSpecialStatesMotionPhotoJson(nextMotion),
                )
            }

            MediaBridgeContract.CMD_REQUEST_CURRENT_STATES -> {
                pushCurrentStates(targetPlugin, profile, statePushSink)
            }

            MediaBridgeContract.CMD_SET_TOUCH_FOCUS -> {
                val coords = CameraProtocolCodec.parseTouchFocusCoordinates(value)
                if (coords != null) {
                    val (dispW, dispH) = resolveDisplaySize()
                    val adapter = cameraAdapterProvider()
                    val point = LiteMirroringProtocol.ViewfinderCropPolicy.mapWatchTouchToDisplayPx(
                        touchX = coords.first,
                        touchY = coords.second,
                        previewWidth = CameraProtocolCodec.DEFAULT_PREVIEW_WIDTH,
                        previewHeight = CameraProtocolCodec.DEFAULT_PREVIEW_HEIGHT,
                        displayWidth = dispW,
                        displayHeight = dispH,
                        portraitCenterFromTop = adapter.portraitCropCenterY,
                    )
                    shell.exec("input tap ${point.xPx} ${point.yPx}", timeoutSec = 3L)
                }
            }

            MediaBridgeContract.CMD_REQUEST_CAMERA_TERMINATE -> {
                synchronized(stateLock) {
                    timerCancelled.set(true)
                    activeTimerGeneration.incrementAndGet()
                    activeSessionGeneration.incrementAndGet()
                    sessionActive = false
                    lastSessionStartMs = Long.MIN_VALUE
                    state = state.copy(isRecording = false)
                }
                previewStreamer.stop()
            }

            else -> {
                logger("ignored unsupported camera command: $normalizedCmd")
            }
        }
    }

    /**
     * Handles an out-of-process notification from `CameraPreviewStreamerMain` (`uid 2000`) that
     * the phone camera app left the foreground (or screen turned off / launch timed out) and live
     * preview streaming has been stopped.
     *
     * Runs immediately on the caller thread so any sleeping shutter countdown timer is cancelled
     * promptly without queuing behind a long-running capture task.
     */
    fun handlePreviewStoppedByBackground(
        sessionGeneration: Long,
        pluginPackage: String?,
        reason: String,
    ): Boolean {
        val targetPlugin: String
        synchronized(stateLock) {
            val currentGen = activeSessionGeneration.get()
            if (sessionGeneration > 0L && currentGen > 0L && sessionGeneration != currentGen) {
                logger(
                    "ignored stale preview-stopped callback " +
                        "(callbackGen=$sessionGeneration, currentGen=$currentGen, reason=$reason)",
                )
                return false
            }
            if (currentGen > 0L) {
                activeSessionGeneration.compareAndSet(currentGen, currentGen + 1L)
            } else if (sessionGeneration > 0L) {
                activeSessionGeneration.compareAndSet(0L, sessionGeneration + 1L)
            }
            timerCancelled.set(true)
            activeTimerGeneration.incrementAndGet()
            sessionActive = false
            lastSessionStartMs = Long.MIN_VALUE
            state = state.copy(isRecording = false)
            targetPlugin = if (!pluginPackage.isNullOrBlank()) {
                resolveTargetPluginPackage(pluginPackage)
            } else {
                resolveTargetPluginPackage(activePluginPackage)
            }
        }

        deliverAsyncStatePush(targetPlugin, MediaBridgeContract.EVT_ON_CAMERA_TERMINATED, "")
        val statusMsg = when (reason) {
            MediaBridgeContract.REASON_SCREEN_OFF -> "手机已息屏，已停止手表预览推送"
            MediaBridgeContract.REASON_CAMERA_LAUNCH_TIMEOUT -> "未检测到相机进入前台，已停止手表预览推送"
            else -> "相机已切至后台，已停止手表预览推送"
        }
        logger("preview stopped by foreground guard (gen=$sessionGeneration, reason=$reason, plugin=$targetPlugin)")
        onStatusEvent?.invoke(statusMsg)
        return true
    }

    private fun startOrRecoverSession(
        targetPlugin: String,
        watchBtMac: String?,
        profile: WatchCameraProtocolProfile,
        statePushSink: (String, String, String) -> Unit,
        deferPresentationSettle: Boolean,
    ) {
        val snap = state
        val adapter = cameraAdapterProvider()
        val sessionGen = synchronized(stateLock) {
            activePluginPackage = targetPlugin
            activeSessionGeneration.incrementAndGet()
        }
        ensureScreenAwakeForCamera()
        launchCameraWithFallback(mode = snap.modeName, frontLens = snap.lensState == "front")
        if (profile.supportsBtMirroring) {
            previewStreamer.startOrReconnect(
                watchBtMac = watchBtMac,
                portraitCropCenterY = adapter.portraitCropCenterY,
                cameraPackages = resolveAllowedCameraPackages(adapter),
                pluginPackage = targetPlugin,
                sessionGeneration = sessionGen,
            )
        } else {
            logger(
                "skipping BT RFCOMM preview streamer for watch profile " +
                    "(version=${profile.version?.raw ?: "unknown"}, mirroring=${profile.mirroringMode})",
            )
        }
        lastSessionStartMs = nowMs()
        sessionActive = true
        statePushSink(targetPlugin, MediaBridgeContract.EVT_ON_CAMERA_STARTED, "")
        // Cancel the watch's 30s mirroring timeout and hide the connecting spinner
        // before pushing CurrentStates (ServiceConnection delays ON_PRESENTATION_INITIALIZED by 200ms).
        statePushSink(targetPlugin, MediaBridgeContract.EVT_ON_PRESENTATION_INITIALIZED, "")
        if (!deferPresentationSettle) {
            safeSleep(PRESENTATION_SETTLE_MS)
        }
        pushCurrentStates(targetPlugin, profile, statePushSink)
        statePushSink(
            targetPlugin,
            MediaBridgeContract.EVT_ON_SET_SPECIAL_STATES,
            CameraProtocolCodec.buildSpecialStatesZoomJson(
                oneUiVersion = profile.effectiveOneUiVersion,
                mirroringType = profile.specialStatesMirroringType,
            ),
        )
    }

    private fun resolveAllowedCameraPackages(adapter: CameraLaunchAdapter): Set<String> {
        val packages = LinkedHashSet<String>()
        val target = adapter.targetPackage?.trim()
        if (target != null && target != "android" && CameraPreviewForegroundGuard.isSafePackageName(target)) {
            packages.add(target)
        }
        val appCtx = context
        if (appCtx != null) {
            packages.addAll(queryInstalledCameraPackages(appCtx))
        }
        return packages
    }

    private fun handleTakePicture(
        pluginPackage: String,
        statePushSink: (String, String, String) -> Unit = broadcastStatePush,
    ) {
        val timerSec = state.timerSeconds
        if (timerSec > 0) {
            val generation = activeTimerGeneration.incrementAndGet()
            timerCancelled.set(false)
            statePushSink(pluginPackage, MediaBridgeContract.EVT_ON_TIMER_START, "")
            val totalMs = timerSec * 1000L
            var elapsed = 0L
            while (elapsed < totalMs) {
                if (timerCancelled.get() || activeTimerGeneration.get() != generation) {
                    statePushSink(pluginPackage, MediaBridgeContract.EVT_ON_CANCEL_TIMER, "")
                    return
                }
                val chunk = minOf(TIMER_POLL_SLICE_MS, totalMs - elapsed)
                safeSleep(chunk)
                elapsed += chunk
            }
            if (timerCancelled.get() || activeTimerGeneration.get() != generation) {
                statePushSink(pluginPackage, MediaBridgeContract.EVT_ON_CANCEL_TIMER, "")
                return
            }
        }

        val captureBaselineMs = nowMs()
        statePushSink(pluginPackage, MediaBridgeContract.EVT_ON_START_CAPTURE, "")
        triggerShutterKeyEvent()
        statePushSink(pluginPackage, MediaBridgeContract.EVT_ON_STOP_CAPTURE, "")
        statePushSink(pluginPackage, MediaBridgeContract.EVT_ON_PICTURE_TAKEN, "")
        pollAndBroadcastThumbnail(pluginPackage, captureBaselineMs)
    }

    private fun ensureScreenAwakeForCamera() {
        if (!isScreenInteractive()) {
            shell.exec(CMD_KEYEVENT_WAKEUP, timeoutSec = 3L)
            safeSleep(SCREEN_WAKE_SETTLE_MS)
        }
    }

    private fun launchCameraWithFallback(mode: String, frontLens: Boolean) {
        // Android 14+ BAL and OEM background-popup restrictions silently abort `startActivity()`
        // without throwing when WearBridge has no resumed foreground activity (or on lockscreen).
        // Prefer Root `am start` first in background/locked state so the camera reliably launches,
        // and fall back to intent launch only if Root fails.
        val preferRootFirst = !isAppInForeground() || isKeyguardLocked()
        if (preferRootFirst) {
            if (launchCameraViaRoot(mode, frontLens)) {
                return
            }
            if (!launchCameraIntent(mode, frontLens)) {
                val msg = "拉起手机相机失败（Root 与 Intent 均失败，mode=$mode）"
                logger("camera launch failed via both root and intent (mode=$mode, frontLens=$frontLens)")
                onStatusEvent?.invoke(msg)
            }
            return
        }
        if (launchCameraIntent(mode, frontLens)) {
            return
        }
        if (!launchCameraViaRoot(mode, frontLens)) {
            val msg = "拉起手机相机失败（Intent 与 Root 均失败，mode=$mode）"
            logger("camera launch failed via both intent and root (mode=$mode, frontLens=$frontLens)")
            onStatusEvent?.invoke(msg)
        }
    }

    private fun launchCameraViaRoot(mode: String, frontLens: Boolean): Boolean {
        val adapter = cameraAdapterProvider()
        val commands = adapter.buildRootLaunchCommands(
            mode = mode,
            frontLens = frontLens,
            secureLockscreen = isKeyguardLocked(),
        )
        for (cmd in commands) {
            val result = shell.exec(cmd, timeoutSec = 10L)
            if (isAmStartSucceeded(result)) {
                return true
            }
            logger("root camera launch failed for '$cmd': code=${result.code} out=${result.text.take(120)}")
        }
        return false
    }

    private fun triggerShutterKeyEvent(): Boolean {
        val primary = shell.exec(CMD_KEYEVENT_CAMERA, timeoutSec = 5L)
        if (primary.ok) return true
        val fallback = shell.exec(CMD_KEYEVENT_VOLUME_DOWN, timeoutSec = 5L)
        return fallback.ok
    }

    private fun pollAndBroadcastThumbnail(pluginPackage: String, baselineMs: Long) {
        for (attempt in 0 until THUMBNAIL_POLL_ATTEMPTS) {
            safeSleep(THUMBNAIL_POLL_INTERVAL_MS)
            val thumb = fetchLatestThumbnail(baselineMs)
            if (thumb != null && thumb.jpegBytes.isNotEmpty()) {
                deliverAsyncThumbnail(pluginPackage, thumb)
                return
            }
        }
    }

    private fun pushCameraModeState(
        pluginPackage: String,
        modeName: String,
        statePushSink: (String, String, String) -> Unit = ::deliverAsyncStatePush,
    ) {
        val payload = CameraProtocolCodec.buildCameraStateJson(
            modeName = modeName,
            isSupported = true,
            timestampMs = nowMs(),
        )
        statePushSink(pluginPackage, MediaBridgeContract.EVT_ON_SET_CAMERA_STATE, payload)
    }

    private fun pushCurrentStates(
        pluginPackage: String,
        profile: WatchCameraProtocolProfile = currentProtocolProfile(),
        statePushSink: (String, String, String) -> Unit = ::deliverAsyncStatePush,
    ) {
        val snap = state
        val payload = CameraProtocolCodec.buildCurrentStatesJson(
            modeName = snap.modeName,
            lensState = snap.lensState,
            timerSeconds = snap.timerSeconds,
            flashState = snap.flashState,
            zoomLevel = snap.zoomLevel,
            isRecording = snap.isRecording,
            motionPhotoState = snap.motionPhotoState,
            profile = profile,
        )
        statePushSink(pluginPackage, MediaBridgeContract.EVT_ON_SET_CURRENT_STATES, payload)
    }

    private fun recordWatchMetadata(
        watchAppVersion: String?,
        watchMirroringType: String?,
    ): WatchCameraProtocolProfile {
        val parsedVersion = CameraProtocolCodec.parseWatchVersionPayload(watchAppVersion)
        val parsedMirroring = CameraProtocolCodec.parseMirroringTypePayload(watchMirroringType)
        val updated = if (parsedVersion != null || parsedMirroring != null) {
            updateState { current ->
                current.copy(
                    watchAppVersion = parsedVersion ?: current.watchAppVersion,
                    watchMirroringType = parsedMirroring ?: current.watchMirroringType,
                )
            }
        } else {
            state
        }
        return WatchCameraProtocolProfile.resolve(
            rawVersion = updated.watchAppVersion,
            rawMirroringType = updated.watchMirroringType,
        )
    }

    private fun deliverAsyncStatePush(pluginPackage: String, command: String, value: String) {
        val deliveredViaBinder = sendStatePushViaBinder?.invoke(pluginPackage, command, value)
            ?: trySendStatePushViaMessenger(pluginPackage, command, value)
        if (!deliveredViaBinder) {
            broadcastStatePush(pluginPackage, command, value)
        }
    }

    private fun deliverAsyncThumbnail(pluginPackage: String, thumbnail: CapturedThumbnail) {
        val deliveredViaBinder = sendThumbnailViaBinder?.invoke(pluginPackage, thumbnail)
            ?: trySendThumbnailViaMessenger(pluginPackage, thumbnail)
        if (!deliveredViaBinder) {
            broadcastThumbnail(pluginPackage, thumbnail)
        }
    }

    private fun trySendStatePushViaMessenger(
        pluginPackage: String,
        command: String,
        value: String,
    ): Boolean {
        val messenger = replyMessengers[pluginPackage] ?: return false
        return try {
            val msg = Message.obtain(null, MediaBridgeContract.MSG_CAMERA_STATE_PUSH).apply {
                data = Bundle().apply {
                    putString(MediaBridgeContract.EXTRA_COMMAND, command)
                    putString(MediaBridgeContract.EXTRA_VALUE, value)
                }
            }
            messenger.send(msg)
            true
        } catch (_: RemoteException) {
            replyMessengers.remove(pluginPackage, messenger)
            false
        } catch (t: Throwable) {
            logger("messenger state push failed for $command: ${t.message ?: t.javaClass.simpleName}")
            false
        }
    }

    private fun trySendThumbnailViaMessenger(
        pluginPackage: String,
        thumbnail: CapturedThumbnail,
    ): Boolean {
        val messenger = replyMessengers[pluginPackage] ?: return false
        return try {
            val msg = Message.obtain(null, MediaBridgeContract.MSG_CAMERA_THUMBNAIL_PUSH).apply {
                data = Bundle().apply {
                    putByteArray(MediaBridgeContract.EXTRA_THUMBNAIL_BYTES, thumbnail.jpegBytes)
                    putString(MediaBridgeContract.EXTRA_MIME_TYPE, thumbnail.mimeType)
                    putLong(MediaBridgeContract.EXTRA_TIMESTAMP, thumbnail.timestampMs)
                }
            }
            messenger.send(msg)
            true
        } catch (_: RemoteException) {
            replyMessengers.remove(pluginPackage, messenger)
            false
        } catch (t: Throwable) {
            logger("messenger thumbnail push failed: ${t.message ?: t.javaClass.simpleName}")
            false
        }
    }

    private fun updateState(transform: (CameraControllerState) -> CameraControllerState): CameraControllerState {
        synchronized(stateLock) {
            val next = transform(state)
            state = next
            return next
        }
    }

    private fun safeSleep(ms: Long) {
        if (ms <= 0L) return
        try {
            sleepMs(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    internal companion object {
        internal const val CMD_KEYEVENT_CAMERA = "input keyevent 27"
        internal const val CMD_KEYEVENT_VOLUME_DOWN = "input keyevent 25"
        internal const val CMD_KEYEVENT_ZOOM_IN = "input keyevent 168"
        internal const val CMD_KEYEVENT_ZOOM_OUT = "input keyevent 169"
        internal const val CMD_KEYEVENT_WAKEUP = "input keyevent 224"
        internal const val CMD_LAUNCH_XIAOMI_CAMERA_COMPONENT =
            "am start -n ${MediaBridgeContract.XIAOMI_CAMERA_ACTIVITY}"

        private const val DEFAULT_DISPLAY_WIDTH = 1080
        private const val DEFAULT_DISPLAY_HEIGHT = 2400
        private const val SCREEN_WAKE_SETTLE_MS = 150L
        private const val PRESENTATION_SETTLE_MS = 250L
        private const val RESUME_DEBOUNCE_MS = 2_500L
        private const val PROVIDER_SYNC_WAIT_MS = 6_000L
        private const val RECEIVER_SYNC_WAIT_MS = 5_000L
        private const val MODE_SWITCH_SETTLE_MS = 600L
        private const val TIMER_POLL_SLICE_MS = 200L
        private const val THUMBNAIL_POLL_ATTEMPTS = 8
        private const val THUMBNAIL_POLL_INTERVAL_MS = 450L

        internal fun isLongRunningCommand(normalizedCmd: String): Boolean {
            return normalizedCmd == MediaBridgeContract.CMD_REQUEST_TAKE_PICTURE ||
                normalizedCmd == MediaBridgeContract.CMD_REQUEST_STOP_RECORDING ||
                normalizedCmd == MediaBridgeContract.CMD_REQUEST_STOP_BURST
        }

        private val defaultExecutor: Executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "WearBridge-CameraBridge").apply { isDaemon = true }
        }

        internal fun resolveTargetPluginPackage(pluginPackage: String?): String {
            val clean = pluginPackage?.trim().orEmpty()
            return if (PackageNames.isWatchPlugin(clean)) clean else PackageNames.PLUGIN
        }

        /**
         * Builds a constant, injection-free Root `am start` command using the given [adapter].
         */
        internal fun buildRootCameraLaunchCommand(
            mode: String,
            frontLens: Boolean,
            secureLockscreen: Boolean = false,
            adapter: CameraLaunchAdapter = DefaultSystemCameraAdapter(),
        ): String = adapter.buildRootLaunchCommands(
            mode = mode,
            frontLens = frontLens,
            secureLockscreen = secureLockscreen,
        ).first()

        internal fun isAmStartSucceeded(result: ShellResult): Boolean {
            if (!result.ok) {
                return false
            }
            val output = result.text
            if (output.contains("Error:", ignoreCase = true) ||
                output.contains("Exception", ignoreCase = true) ||
                output.contains("Permission Denial", ignoreCase = true) ||
                output.contains("Unable to resolve", ignoreCase = true)
            ) {
                return false
            }
            return true
        }

        @SuppressLint("QueryPermissionsNeeded")
        private fun queryInstalledCameraPackages(context: Context): Set<String> {
            val packages = LinkedHashSet<String>()
            val pm = context.packageManager
            val actions = arrayOf(
                MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA,
                MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE,
                MediaStore.INTENT_ACTION_VIDEO_CAMERA,
            )
            for (action in actions) {
                try {
                    val resolved = pm.queryIntentActivities(Intent(action), 0)
                    for (info in resolved) {
                        val pkg = info.activityInfo?.packageName?.trim()
                        if (pkg != null &&
                            pkg != "android" &&
                            CameraPreviewForegroundGuard.isSafePackageName(pkg)
                        ) {
                            packages.add(pkg)
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            return packages
        }

        private fun launchCameraViaAdapterIntents(
            context: Context,
            adapter: CameraLaunchAdapter,
            mode: String,
            frontLens: Boolean,
            secureLockscreen: Boolean = false,
        ): Boolean {
            for (intent in adapter.buildLaunchIntents(mode, frontLens, secureLockscreen)) {
                val started = try {
                    context.startActivity(intent)
                    true
                } catch (_: Throwable) {
                    false
                }
                if (started) return true
            }
            return false
        }

        private fun isDeviceInteractive(context: Context): Boolean = try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isInteractive ?: true
        } catch (_: Throwable) {
            true
        }

        private fun isDeviceKeyguardLocked(context: Context): Boolean = try {
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            km?.isKeyguardLocked == true
        } catch (_: Throwable) {
            false
        }

        private fun queryActiveDisplaySize(context: Context): Pair<Int, Int> = try {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val displays = dm?.displays?.toList().orEmpty()
            val chosen = displays.firstOrNull {
                it.displayId == Display.DEFAULT_DISPLAY && it.state == Display.STATE_ON
            } ?: displays.firstOrNull {
                it.state == Display.STATE_ON && it.name != "WearBridgeWatchPreview"
            } ?: dm?.getDisplay(Display.DEFAULT_DISPLAY)
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            chosen?.getRealMetrics(metrics)
            val w = metrics.widthPixels.takeIf { it > 0 } ?: DEFAULT_DISPLAY_WIDTH
            val h = metrics.heightPixels.takeIf { it > 0 } ?: DEFAULT_DISPLAY_HEIGHT
            w to h
        } catch (_: Throwable) {
            DEFAULT_DISPLAY_WIDTH to DEFAULT_DISPLAY_HEIGHT
        }

        private fun loadLatestCameraThumbnail(
            context: Context,
            sinceEpochMs: Long,
            relativePathLike: String = "DCIM/%",
        ): CapturedThumbnail? = try {
            val minDateAddedSec = ((sinceEpochMs - 2_000L) / 1000L).coerceAtLeast(0L)
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.RELATIVE_PATH,
            )
            val selection = "${MediaStore.Images.Media.DATE_ADDED} >= ? AND " +
                "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
            val selectionArgs = arrayOf(minDateAddedSec.toString(), relativePathLike)
            val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

            var matchedUri: Uri? = null
            var matchedTimeMs = System.currentTimeMillis()
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                    val takenIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                    val addedIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                    val id = cursor.getLong(idIdx)
                    matchedUri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        id,
                    )
                    val taken = if (takenIdx >= 0) cursor.getLong(takenIdx) else 0L
                    val added = if (addedIdx >= 0) cursor.getLong(addedIdx) * 1000L else 0L
                    matchedTimeMs = when {
                        taken > 0L -> taken
                        added > 0L -> added
                        else -> System.currentTimeMillis()
                    }
                }
            }

            val uri = matchedUri ?: return null
            val jpegBytes = decodeAndScaleThumbnailJpeg(context, uri) ?: return null
            CapturedThumbnail(
                jpegBytes = jpegBytes,
                mimeType = MediaBridgeContract.MIME_IMAGE_JPEG,
                timestampMs = matchedTimeMs,
            )
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "CameraBridgeController: MediaStore thumbnail query failed", t)
            null
        }

        private fun decodeAndScaleThumbnailJpeg(context: Context, uri: Uri): ByteArray? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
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
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val scaled = if (decoded.width != target.width || decoded.height != target.height) {
                Bitmap.createScaledBitmap(decoded, target.width, target.height, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            return try {
                val out = ByteArrayOutputStream()
                var quality = MediaBridgeContract.THUMBNAIL_JPEG_QUALITY
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                while (out.size() > MediaBridgeContract.THUMBNAIL_MAX_BYTES && quality > 35) {
                    out.reset()
                    quality -= 15
                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                }
                out.toByteArray()
            } finally {
                scaled.recycle()
            }
        }

        private fun sendThumbnailBroadcast(
            context: Context,
            pluginPackage: String,
            thumbnail: CapturedThumbnail,
        ) {
            try {
                BridgeBroadcasts.send(
                    context = context,
                    intent = Intent(MediaBridgeContract.ACTION_CAMERA_THUMBNAIL).apply {
                        setPackage(pluginPackage)
                        putExtra(MediaBridgeContract.EXTRA_THUMBNAIL_BYTES, thumbnail.jpegBytes)
                        putExtra(MediaBridgeContract.EXTRA_MIME_TYPE, thumbnail.mimeType)
                        putExtra(MediaBridgeContract.EXTRA_TIMESTAMP, thumbnail.timestampMs)
                    },
                    foreground = true,
                )
            } catch (t: Throwable) {
                Log.w(PackageNames.LOG_TAG, "CameraBridgeController: thumbnail broadcast failed", t)
            }
        }

        private fun sendStatePushBroadcast(
            context: Context,
            pluginPackage: String,
            command: String,
            value: String,
        ) {
            try {
                BridgeBroadcasts.send(
                    context = context,
                    intent = Intent(MediaBridgeContract.ACTION_CAMERA_STATE_PUSH).apply {
                        setPackage(pluginPackage)
                        putExtra(MediaBridgeContract.EXTRA_COMMAND, command)
                        putExtra(MediaBridgeContract.EXTRA_VALUE, value)
                        putExtra(MediaBridgeContract.EXTRA_PLUGIN_PACKAGE, pluginPackage)
                    },
                    foreground = true,
                )
            } catch (t: Throwable) {
                Log.w(PackageNames.LOG_TAG, "CameraBridgeController: state push broadcast failed", t)
            }
        }
    }
}
