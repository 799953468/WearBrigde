package com.alfred.wearbridge.data.camera

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import com.alfred.wearbridge.core.camera.CameraProtocolCodec
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.shell.ShellExecutor
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Snapshot of phone-side Tier A Camera Controller state. */
data class CameraControllerState(
    val modeName: String = "Photo",
    val lensState: String = "back",
    val flashState: String = "off",
    val timerSeconds: Int = 0,
    val zoomLevel: Double = CameraProtocolCodec.MIN_ZOOM_LEVEL,
    val isRecording: Boolean = false,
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
 * controls Xiaomi Camera (`com.android.camera`) via standard camera intents + Root keyevent
 * fallbacks (`KEYCODE_CAMERA = 27` / `KEYCODE_VOLUME_DOWN = 25`), supports 0s/3s/5s/10s timer
 * countdowns, fetches the newest `DCIM/Camera` photo from MediaStore, scales it to `<= 320px`
 * JPEG, and broadcasts [MediaBridgeContract.ACTION_CAMERA_THUMBNAIL] and
 * [MediaBridgeContract.ACTION_CAMERA_STATE_PUSH] back to the watch plugin.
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
) {
    /** Production constructor used by `AppContainer` and `BridgeReceiver`. */
    constructor(context: Context, shell: ShellExecutor) : this(
        context = context.applicationContext,
        shell = shell,
        executor = defaultExecutor,
        launchCameraIntent = { mode, frontLens ->
            launchXiaomiCameraViaIntent(context.applicationContext, mode, frontLens)
        },
        fetchLatestThumbnail = { sinceMs ->
            loadLatestCameraThumbnail(context.applicationContext, sinceMs)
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
    )

    private val stateLock = Any()
    @Volatile
    private var state: CameraControllerState = CameraControllerState()

    private val activeTimerGeneration = AtomicInteger(0)
    private val timerCancelled = AtomicBoolean(false)

    /** Returns the current tracked camera controller state. */
    fun currentState(): CameraControllerState = state

    /**
     * Dispatches an incoming watch camera command asynchronously onto the camera worker thread.
     */
    fun handleCameraCommand(command: String, value: String, pluginPackage: String) {
        val normalizedCmd = CameraProtocolCodec.normalizeIncomingCommand(command.trim())
        if (normalizedCmd.isEmpty()) return

        // Cancel any in-flight countdown immediately on the caller thread so `request-cancel-timer`
        // interrupts a sleeping capture worker promptly.
        if (normalizedCmd == MediaBridgeContract.CMD_REQUEST_CANCEL_TIMER ||
            normalizedCmd == MediaBridgeContract.CMD_REQUEST_CAMERA_TERMINATE
        ) {
            timerCancelled.set(true)
            activeTimerGeneration.incrementAndGet()
        }

        val safePlugin = resolveTargetPluginPackage(pluginPackage)
        executor.execute {
            try {
                executeCommandSync(normalizedCmd, value, safePlugin)
            } catch (t: Throwable) {
                logger("command '$normalizedCmd' failed: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    /** Synchronous command execution exposed internally for deterministic pure-JVM unit tests. */
    internal fun executeCommandSync(
        command: String,
        value: String,
        pluginPackage: String,
    ) {
        val normalizedCmd = CameraProtocolCodec.normalizeIncomingCommand(command.trim())
        val targetPlugin = resolveTargetPluginPackage(pluginPackage)
        when (normalizedCmd) {
            MediaBridgeContract.CMD_REQUEST_CAMERA_START -> {
                val snap = state
                launchCameraWithFallback(mode = snap.modeName, frontLens = snap.lensState == "front")
                broadcastStatePush(targetPlugin, MediaBridgeContract.EVT_ON_CAMERA_STARTED, "")
                // Cancel the watch's 30s WFD mirroring timeout and hide the connecting spinner
                // before pushing CurrentStates (ServiceConnection delays ON_PRESENTATION_INITIALIZED by 200ms).
                broadcastStatePush(targetPlugin, MediaBridgeContract.EVT_ON_PRESENTATION_INITIALIZED, "")
                safeSleep(PRESENTATION_SETTLE_MS)
                pushCurrentStates(targetPlugin)
                broadcastStatePush(
                    targetPlugin,
                    MediaBridgeContract.EVT_ON_SET_SPECIAL_STATES,
                    CameraProtocolCodec.buildSpecialStatesZoomJson(),
                )
            }

            MediaBridgeContract.CMD_REQUEST_SWITCH_TO_PHOTO -> {
                val snap = updateState { it.copy(modeName = "Photo", isRecording = false) }
                launchCameraWithFallback(mode = "Photo", frontLens = snap.lensState == "front")
                pushCameraModeState(targetPlugin, "Photo")
                pushCurrentStates(targetPlugin)
            }

            MediaBridgeContract.CMD_REQUEST_SWITCH_TO_VIDEO -> {
                val snap = updateState { it.copy(modeName = "Video") }
                launchCameraWithFallback(mode = "Video", frontLens = snap.lensState == "front")
                pushCameraModeState(targetPlugin, "Video")
                pushCurrentStates(targetPlugin)
            }

            MediaBridgeContract.CMD_REQUEST_TAKE_PICTURE -> {
                handleTakePicture(targetPlugin)
            }

            MediaBridgeContract.CMD_REQUEST_START_RECORDING -> {
                val prev = state
                val updated = updateState { it.copy(modeName = "Video", isRecording = true) }
                if (prev.modeName != "Video") {
                    launchCameraWithFallback(mode = "Video", frontLens = updated.lensState == "front")
                    safeSleep(MODE_SWITCH_SETTLE_MS)
                }
                triggerShutterKeyEvent()
                broadcastStatePush(targetPlugin, MediaBridgeContract.EVT_ON_START_RECORDING, "")
            }

            MediaBridgeContract.CMD_REQUEST_STOP_RECORDING -> {
                val baselineMs = nowMs()
                triggerShutterKeyEvent()
                updateState { it.copy(isRecording = false) }
                broadcastStatePush(targetPlugin, MediaBridgeContract.EVT_ON_STOP_RECORDING, "")
                pollAndBroadcastThumbnail(targetPlugin, baselineMs)
            }

            MediaBridgeContract.CMD_REQUEST_PAUSE_RECORDING -> {
                broadcastStatePush(targetPlugin, MediaBridgeContract.EVT_ON_PAUSE_RECORDING, "")
            }

            MediaBridgeContract.CMD_REQUEST_RESUME_RECORDING -> {
                broadcastStatePush(targetPlugin, MediaBridgeContract.EVT_ON_RESUME_RECORDING, "")
            }

            MediaBridgeContract.CMD_SET_TIMER_STATE -> {
                val seconds = CameraProtocolCodec.parseTimerSeconds(value)
                updateState { it.copy(timerSeconds = seconds) }
                broadcastStatePush(
                    targetPlugin,
                    MediaBridgeContract.EVT_ON_SET_TIMER_STATE,
                    CameraProtocolCodec.timerSecondsToProtocolValue(seconds),
                )
            }

            MediaBridgeContract.CMD_REQUEST_CANCEL_TIMER -> {
                timerCancelled.set(true)
                activeTimerGeneration.incrementAndGet()
                broadcastStatePush(targetPlugin, MediaBridgeContract.EVT_ON_CANCEL_TIMER, "")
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
                broadcastStatePush(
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
                broadcastStatePush(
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
                broadcastStatePush(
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
                broadcastStatePush(
                    targetPlugin,
                    MediaBridgeContract.EVT_ON_SET_LENS_STATE,
                    nextState.lensState,
                )
            }

            MediaBridgeContract.CMD_SET_FLASH_STATE -> {
                val nextFlash = updateState {
                    it.copy(flashState = CameraProtocolCodec.normalizeFlashState(value, it.flashState))
                }.flashState
                broadcastStatePush(targetPlugin, MediaBridgeContract.EVT_ON_SET_FLASH_STATE, nextFlash)
            }

            MediaBridgeContract.CMD_REQUEST_CURRENT_STATES -> {
                pushCurrentStates(targetPlugin)
            }

            MediaBridgeContract.CMD_REQUEST_CAMERA_TERMINATE -> {
                timerCancelled.set(true)
                activeTimerGeneration.incrementAndGet()
                updateState { it.copy(isRecording = false) }
            }

            else -> {
                logger("ignored unsupported camera command: $normalizedCmd")
            }
        }
    }

    private fun handleTakePicture(pluginPackage: String) {
        val timerSec = state.timerSeconds
        if (timerSec > 0) {
            val generation = activeTimerGeneration.incrementAndGet()
            timerCancelled.set(false)
            broadcastStatePush(pluginPackage, MediaBridgeContract.EVT_ON_TIMER_START, "")
            val totalMs = timerSec * 1000L
            var elapsed = 0L
            while (elapsed < totalMs) {
                if (timerCancelled.get() || activeTimerGeneration.get() != generation) {
                    broadcastStatePush(pluginPackage, MediaBridgeContract.EVT_ON_CANCEL_TIMER, "")
                    return
                }
                val chunk = minOf(TIMER_POLL_SLICE_MS, totalMs - elapsed)
                safeSleep(chunk)
                elapsed += chunk
            }
            if (timerCancelled.get() || activeTimerGeneration.get() != generation) {
                broadcastStatePush(pluginPackage, MediaBridgeContract.EVT_ON_CANCEL_TIMER, "")
                return
            }
        }

        val captureBaselineMs = nowMs()
        broadcastStatePush(pluginPackage, MediaBridgeContract.EVT_ON_START_CAPTURE, "")
        triggerShutterKeyEvent()
        broadcastStatePush(pluginPackage, MediaBridgeContract.EVT_ON_STOP_CAPTURE, "")
        broadcastStatePush(pluginPackage, MediaBridgeContract.EVT_ON_PICTURE_TAKEN, "")
        pollAndBroadcastThumbnail(pluginPackage, captureBaselineMs)
    }

    private fun launchCameraWithFallback(mode: String, frontLens: Boolean) {
        if (launchCameraIntent(mode, frontLens)) {
            return
        }
        val cmd = buildRootCameraLaunchCommand(mode, frontLens)
        val result = shell.exec(cmd, timeoutSec = 10L)
        if (!result.ok) {
            shell.exec(CMD_LAUNCH_XIAOMI_CAMERA_COMPONENT, timeoutSec = 10L)
        }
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
                broadcastThumbnail(pluginPackage, thumb)
                return
            }
        }
    }

    private fun pushCameraModeState(pluginPackage: String, modeName: String) {
        val payload = CameraProtocolCodec.buildCameraStateJson(
            modeName = modeName,
            isSupported = true,
            timestampMs = nowMs(),
        )
        broadcastStatePush(pluginPackage, MediaBridgeContract.EVT_ON_SET_CAMERA_STATE, payload)
    }

    private fun pushCurrentStates(pluginPackage: String) {
        val snap = state
        val payload = CameraProtocolCodec.buildCurrentStatesJson(
            modeName = snap.modeName,
            lensState = snap.lensState,
            timerSeconds = snap.timerSeconds,
            flashState = snap.flashState,
            zoomLevel = snap.zoomLevel,
            isRecording = snap.isRecording,
        )
        broadcastStatePush(pluginPackage, MediaBridgeContract.EVT_ON_SET_CURRENT_STATES, payload)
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
        internal const val CMD_LAUNCH_XIAOMI_CAMERA_COMPONENT =
            "am start -n ${MediaBridgeContract.XIAOMI_CAMERA_ACTIVITY}"

        private const val PRESENTATION_SETTLE_MS = 250L
        private const val MODE_SWITCH_SETTLE_MS = 600L
        private const val TIMER_POLL_SLICE_MS = 200L
        private const val THUMBNAIL_POLL_ATTEMPTS = 8
        private const val THUMBNAIL_POLL_INTERVAL_MS = 450L

        private val defaultExecutor: Executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "WearBridge-CameraBridge").apply { isDaemon = true }
        }

        internal fun resolveTargetPluginPackage(pluginPackage: String?): String {
            val clean = pluginPackage?.trim().orEmpty()
            return if (PackageNames.isWatchPlugin(clean)) clean else PackageNames.PLUGIN
        }

        /**
         * Builds a constant, injection-free Root `am start` command for Xiaomi Camera.
         */
        internal fun buildRootCameraLaunchCommand(mode: String, frontLens: Boolean): String {
            val action = if (mode.equals("Video", ignoreCase = true)) {
                MediaStore.INTENT_ACTION_VIDEO_CAMERA
            } else {
                MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
            }
            val facing = if (frontLens) 1 else 0
            val useFront = if (frontLens) "true" else "false"
            return "am start -a $action -p ${MediaBridgeContract.XIAOMI_CAMERA_PACKAGE} " +
                "--ei android.intent.extras.CAMERA_FACING $facing " +
                "--ez android.intent.extra.USE_FRONT_CAMERA $useFront"
        }

        private fun launchXiaomiCameraViaIntent(
            context: Context,
            mode: String,
            frontLens: Boolean,
        ): Boolean = try {
            val action = if (mode.equals("Video", ignoreCase = true)) {
                MediaStore.INTENT_ACTION_VIDEO_CAMERA
            } else {
                MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
            }
            val intent = Intent(action).apply {
                setPackage(MediaBridgeContract.XIAOMI_CAMERA_PACKAGE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("android.intent.extras.CAMERA_FACING", if (frontLens) 1 else 0)
                putExtra("android.intent.extra.USE_FRONT_CAMERA", frontLens)
            }
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }

        private fun loadLatestCameraThumbnail(
            context: Context,
            sinceEpochMs: Long,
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
            val selectionArgs = arrayOf(minDateAddedSec.toString(), "DCIM/Camera%")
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
                context.sendBroadcast(
                    Intent(MediaBridgeContract.ACTION_CAMERA_THUMBNAIL).apply {
                        setPackage(pluginPackage)
                        putExtra(MediaBridgeContract.EXTRA_THUMBNAIL_BYTES, thumbnail.jpegBytes)
                        putExtra(MediaBridgeContract.EXTRA_MIME_TYPE, thumbnail.mimeType)
                        putExtra(MediaBridgeContract.EXTRA_TIMESTAMP, thumbnail.timestampMs)
                    },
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
                context.sendBroadcast(
                    Intent(MediaBridgeContract.ACTION_CAMERA_STATE_PUSH).apply {
                        setPackage(pluginPackage)
                        putExtra(MediaBridgeContract.EXTRA_COMMAND, command)
                        putExtra(MediaBridgeContract.EXTRA_VALUE, value)
                        putExtra(MediaBridgeContract.EXTRA_PLUGIN_PACKAGE, pluginPackage)
                    },
                )
            } catch (t: Throwable) {
                Log.w(PackageNames.LOG_TAG, "CameraBridgeController: state push broadcast failed", t)
            }
        }
    }
}
