package com.alfred.wearbridge.data.camera

import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.platform.DefaultSystemCameraAdapter
import com.alfred.wearbridge.data.platform.XiaomiCameraAdapter
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.shell.ShellResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CameraBridgeControllerTest {

    private val directExecutor = Executor { it.run() }

    @Test
    fun startShutterTimerAndThumbnailReplyFollowExpectedTierAFlow() {
        val shellCommands = mutableListOf<String>()
        val pushedStates = mutableListOf<Pair<String, String>>()
        val pushedThumbnails = mutableListOf<Pair<String, CapturedThumbnail>>()
        val sleptDurations = mutableListOf<Long>()
        var launchedMode: String? = null

        val fakeThumb = CapturedThumbnail(
            jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()),
            mimeType = MediaBridgeContract.MIME_IMAGE_JPEG,
            timestampMs = 1_700_000_005_000L,
        )

        val controller = CameraBridgeController(
            context = null,
            shell = FakeShell { cmds ->
                shellCommands.addAll(cmds)
                ShellResult(0, "")
            },
            executor = directExecutor,
            launchCameraIntent = { mode, _ ->
                launchedMode = mode
                false // Force Root `am start` fallback path to verify command.
            },
            fetchLatestThumbnail = { fakeThumb },
            broadcastThumbnail = { pkg, thumb -> pushedThumbnails.add(pkg to thumb) },
            broadcastStatePush = { _, cmd, value -> pushedStates.add(cmd to value) },
            sleepMs = { ms -> sleptDurations.add(ms) },
            nowMs = { 1_700_000_000_000L },
            logger = {},
            cameraAdapterProvider = { XiaomiCameraAdapter },
        )

        // 1. Start camera -> launches Xiaomi Camera and pushes started + state snapshot.
        controller.executeCommandSync(
            MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED,
            "",
            PackageNames.PLUGIN,
        )
        assertEquals("Photo", launchedMode)
        assertTrue(shellCommands.any { it.contains("com.android.camera") && it.contains("STILL_IMAGE_CAMERA") })
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_CAMERA_STARTED })
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_PRESENTATION_INITIALIZED })
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_SET_CURRENT_STATES })
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_SET_SPECIAL_STATES })

        // 2. Configure 2-second timer (watch classic cycle: 0 -> 2 -> 5 -> 10).
        controller.executeCommandSync(MediaBridgeContract.CMD_SET_TIMER_STATE, "2", PackageNames.PLUGIN)
        assertEquals(2, controller.currentState().timerSeconds)
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_SET_TIMER_STATE && it.second == "2" })

        // 3. Take picture -> waits 2000ms, triggers KEYCODE_CAMERA (27), pushes thumbnail back.
        shellCommands.clear()
        sleptDurations.clear()
        controller.executeCommandSync(MediaBridgeContract.CMD_REQUEST_TAKE_PICTURE, "", PackageNames.PLUGIN)
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_TIMER_START && it.second == "" })
        assertTrue(sleptDurations.sum() >= 2_000L)
        assertTrue(shellCommands.contains(CameraBridgeController.CMD_KEYEVENT_CAMERA))
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_PICTURE_TAKEN })
        assertEquals(1, pushedThumbnails.size)
        assertEquals(PackageNames.PLUGIN, pushedThumbnails[0].first)
        assertEquals(4, pushedThumbnails[0].second.jpegBytes.size)
    }

    @Test
    fun fallsBackToVolumeDownWhenCameraKeyeventFailsAndSupportsRecordingZoomLens() {
        val shellCommands = mutableListOf<String>()
        val pushedStates = mutableListOf<Pair<String, String>>()
        val launched = mutableListOf<Pair<String, Boolean>>()

        val controller = CameraBridgeController(
            context = null,
            shell = FakeShell { cmds ->
                shellCommands.addAll(cmds)
                if (cmds.firstOrNull() == CameraBridgeController.CMD_KEYEVENT_CAMERA) {
                    ShellResult(1, "keyevent 27 failed")
                } else {
                    ShellResult(0, "")
                }
            },
            executor = directExecutor,
            launchCameraIntent = { mode, front ->
                launched.add(mode to front)
                true
            },
            fetchLatestThumbnail = { null },
            broadcastThumbnail = { _, _ -> },
            broadcastStatePush = { _, cmd, value -> pushedStates.add(cmd to value) },
            sleepMs = {},
            nowMs = { 10_000L },
            logger = {},
        )

        // Start recording switches to Video mode and falls back from keyevent 27 -> 25.
        controller.executeCommandSync(MediaBridgeContract.CMD_REQUEST_START_RECORDING, "", "unknown.pkg")
        assertTrue(controller.currentState().isRecording)
        assertEquals("Video", controller.currentState().modeName)
        assertEquals(listOf("Video" to false), launched)
        assertTrue(shellCommands.contains(CameraBridgeController.CMD_KEYEVENT_CAMERA))
        assertTrue(shellCommands.contains(CameraBridgeController.CMD_KEYEVENT_VOLUME_DOWN))
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_START_RECORDING })

        // Stop recording clears recording state.
        controller.executeCommandSync(MediaBridgeContract.CMD_REQUEST_STOP_RECORDING, "", PackageNames.PLUGIN)
        assertFalse(controller.currentState().isRecording)
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_STOP_RECORDING })

        // Zoom increase & set-zoom-level clamp & dispatch zoom keyevents.
        shellCommands.clear()
        controller.executeCommandSync(MediaBridgeContract.CMD_INCREASE_ZOOM_VALUE, "", PackageNames.PLUGIN)
        assertEquals(1.5, controller.currentState().zoomLevel, 0.001)
        assertTrue(shellCommands.contains(CameraBridgeController.CMD_KEYEVENT_ZOOM_IN))
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_SET_ZOOM_LEVEL && it.second == "150" })

        controller.executeCommandSync(MediaBridgeContract.CMD_SET_ZOOM_LEVEL, "1.0", PackageNames.PLUGIN)
        assertEquals(1.0, controller.currentState().zoomLevel, 0.001)
        assertTrue(shellCommands.contains(CameraBridgeController.CMD_KEYEVENT_ZOOM_OUT))
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_SET_ZOOM_LEVEL && it.second == "100" })

        // Lens toggle launches front camera and notifies watch.
        controller.executeCommandSync(MediaBridgeContract.CMD_SET_LENS_STATE, "", PackageNames.PLUGIN)
        assertEquals("front", controller.currentState().lensState)
        assertEquals("Video" to true, launched.last())
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_SET_LENS_STATE && it.second == "front" })
    }

    @Test
    fun resolvesUnknownPluginPackagesSafelyToDefaultPlugin() {
        assertEquals(
            PackageNames.PLUGIN,
            CameraBridgeController.resolveTargetPluginPackage("com.evil.attacker"),
        )
        assertEquals(
            PackageNames.PLUGIN_WATCH7,
            CameraBridgeController.resolveTargetPluginPackage(PackageNames.PLUGIN_WATCH7),
        )
        assertEquals(
            PackageNames.PLUGIN_WATCH6,
            CameraBridgeController.resolveTargetPluginPackage(PackageNames.PLUGIN_WATCH6),
        )
        assertEquals(
            PackageNames.HEART_PLUGIN,
            CameraBridgeController.resolveTargetPluginPackage(PackageNames.HEART_PLUGIN),
        )
        assertEquals(
            PackageNames.WATER_PLUGIN,
            CameraBridgeController.resolveTargetPluginPackage(PackageNames.WATER_PLUGIN),
        )
    }

    @Test
    fun managesLivePreviewStreamerWakesSleepingScreenAndMapsTouchFocusTaps() {
        val shellCommands = mutableListOf<String>()
        val streamerCalls = mutableListOf<String>()
        var interactive = false
        var keyguardLocked = true

        val fakeStreamer = object : CameraPreviewStreamer {
            override fun startOrReconnect(watchBtMac: String?) {
                streamerCalls.add("start:${watchBtMac.orEmpty()}")
            }

            override fun stop() {
                streamerCalls.add("stop")
            }
        }

        val controller = CameraBridgeController(
            context = null,
            shell = FakeShell { cmds ->
                shellCommands.addAll(cmds)
                ShellResult(0, "")
            },
            executor = directExecutor,
            launchCameraIntent = { _, _ -> false },
            fetchLatestThumbnail = { null },
            broadcastThumbnail = { _, _ -> },
            broadcastStatePush = { _, _, _ -> },
            sleepMs = {},
            nowMs = { 20_000L },
            logger = {},
            previewStreamer = fakeStreamer,
            isScreenInteractive = { interactive },
            isKeyguardLocked = { keyguardLocked },
            resolveDisplaySize = { 1208 to 2624 },
            cameraAdapterProvider = { XiaomiCameraAdapter },
        )

        // 1. Launch while screen is off & locked -> wakes screen, launches STILL_IMAGE_CAMERA_SECURE, starts streamer.
        controller.executeCommandSync(
            command = MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED,
            value = "",
            pluginPackage = PackageNames.PLUGIN,
            watchBtMac = "AA:BB:CC:DD:EE:FF",
        )
        assertTrue(shellCommands.contains(CameraBridgeController.CMD_KEYEVENT_WAKEUP))
        assertTrue(shellCommands.any { it.contains("STILL_IMAGE_CAMERA_SECURE") })
        assertEquals(listOf("start:AA:BB:CC:DD:EE:FF"), streamerCalls)

        // 2. Resume with screen already awake -> reconnects preview streamer without redundant wakeup.
        interactive = true
        keyguardLocked = false
        shellCommands.clear()
        controller.executeCommandSync(
            command = MediaBridgeContract.CMD_NOTIFY_APP_RESUMED,
            value = "",
            pluginPackage = PackageNames.PLUGIN,
            watchBtMac = "AA:BB:CC:DD:EE:FF",
        )
        assertFalse(shellCommands.contains(CameraBridgeController.CMD_KEYEVENT_WAKEUP))
        assertEquals(listOf("start:AA:BB:CC:DD:EE:FF", "start:AA:BB:CC:DD:EE:FF"), streamerCalls)

        // 3. Tap-to-focus at center (320, 320) -> dispatches `input tap 604 1246`.
        shellCommands.clear()
        controller.executeCommandSync(
            command = MediaBridgeContract.CMD_SET_TOUCH_FOCUS,
            value = """{"touchX":320.0,"touchY":320.0}""",
            pluginPackage = PackageNames.PLUGIN,
        )
        assertEquals(listOf("input tap 604 1246"), shellCommands)

        // 4. Terminate -> stops preview streamer.
        controller.executeCommandSync(
            command = MediaBridgeContract.CMD_NOTIFY_APP_TERMINATED,
            value = "",
            pluginPackage = PackageNames.PLUGIN,
        )
        assertEquals("stop", streamerCalls.last())
    }

    @Test
    fun usesImplicitDefaultCameraAndGenericCropOnNonXiaomiDevices() {
        val shellCommands = mutableListOf<String>()
        val controller = CameraBridgeController(
            context = null,
            shell = FakeShell { cmds ->
                shellCommands.addAll(cmds)
                ShellResult(0, "")
            },
            executor = directExecutor,
            launchCameraIntent = { _, _ -> false },
            fetchLatestThumbnail = { null },
            broadcastThumbnail = { _, _ -> },
            broadcastStatePush = { _, _, _ -> },
            sleepMs = {},
            nowMs = { 30_000L },
            logger = {},
            resolveDisplaySize = { 1208 to 2624 },
            cameraAdapterProvider = { DefaultSystemCameraAdapter(resolvedPackage = null) },
        )

        controller.executeCommandSync(
            command = MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED,
            value = "",
            pluginPackage = PackageNames.PLUGIN,
        )
        assertTrue(shellCommands.any { it.contains("STILL_IMAGE_CAMERA") && !it.contains("com.android.camera") })

        shellCommands.clear()
        controller.executeCommandSync(
            command = MediaBridgeContract.CMD_SET_TOUCH_FOCUS,
            value = """{"touchX":320.0,"touchY":320.0}""",
            pluginPackage = PackageNames.PLUGIN,
        )
        // Generic 0.50f portrait crop center on 1208x2624 -> (604, 1312).
        assertEquals(listOf("input tap 604 1312"), shellCommands)
    }

    @Test
    fun prefersRootLaunchOverBackgroundStartActivityAndRetriesOnAmStartErrorOutput() {
        val shellCommands = mutableListOf<String>()
        var intentCalled = false

        val controller = CameraBridgeController(
            context = null,
            shell = FakeShell { cmds ->
                val cmd = cmds.firstOrNull().orEmpty()
                shellCommands.add(cmd)
                if (cmd.contains("STILL_IMAGE_CAMERA")) {
                    // Simulate `am start` returning exit code 0 while printing an Error line.
                    ShellResult(0, "Starting: Intent\nError: Activity not started, unable to resolve Intent")
                } else {
                    ShellResult(0, "Starting: Intent { cmp=com.android.camera/.Camera }")
                }
            },
            executor = directExecutor,
            launchCameraIntent = { _, _ ->
                intentCalled = true
                true
            },
            fetchLatestThumbnail = { null },
            broadcastThumbnail = { _, _ -> },
            broadcastStatePush = { _, _, _ -> },
            sleepMs = {},
            nowMs = { 40_000L },
            logger = {},
            isAppInForeground = { false },
            cameraAdapterProvider = { XiaomiCameraAdapter },
        )

        controller.executeCommandSync(
            MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED,
            "",
            PackageNames.PLUGIN,
        )

        assertFalse("Background launch should not stop at silently BAL-blocked startActivity", intentCalled)
        assertEquals(2, shellCommands.size)
        assertTrue(shellCommands[0].contains("STILL_IMAGE_CAMERA"))
        assertEquals(CameraBridgeController.CMD_LAUNCH_XIAOMI_CAMERA_COMPONENT, shellCommands[1])
    }

    @Test
    fun fallsBackToIntentLaunchWhenBackgroundRootCommandsFail() {
        val shellCommands = mutableListOf<String>()
        val launched = mutableListOf<Pair<String, Boolean>>()

        val controller = CameraBridgeController(
            context = null,
            shell = FakeShell { cmds ->
                shellCommands.addAll(cmds)
                ShellResult(1, "Permission denied")
            },
            executor = directExecutor,
            launchCameraIntent = { mode, front ->
                launched.add(mode to front)
                true
            },
            fetchLatestThumbnail = { null },
            broadcastThumbnail = { _, _ -> },
            broadcastStatePush = { _, _, _ -> },
            sleepMs = {},
            nowMs = { 50_000L },
            logger = {},
            isAppInForeground = { false },
            cameraAdapterProvider = { XiaomiCameraAdapter },
        )

        controller.executeCommandSync(
            MediaBridgeContract.CMD_REQUEST_CAMERA_START,
            "",
            PackageNames.PLUGIN,
        )

        assertTrue(shellCommands.isNotEmpty())
        assertEquals(listOf("Photo" to false), launched)
    }

    @Test
    fun appResumedRecoversCameraAndHandshakeWhenNotImmediatelyFollowingLaunch() {
        val shellCommands = mutableListOf<String>()
        val pushedStates = mutableListOf<Pair<String, String>>()
        val streamerCalls = mutableListOf<String>()
        var clockMs = 100_000L

        val fakeStreamer = object : CameraPreviewStreamer {
            override fun startOrReconnect(watchBtMac: String?) {
                streamerCalls.add("start:${watchBtMac.orEmpty()}")
            }

            override fun stop() {
                streamerCalls.add("stop")
            }
        }

        val controller = CameraBridgeController(
            context = null,
            shell = FakeShell { cmds ->
                shellCommands.addAll(cmds)
                ShellResult(0, "Starting: Intent { cmp=com.android.camera/.Camera }")
            },
            executor = directExecutor,
            launchCameraIntent = { _, _ -> false },
            fetchLatestThumbnail = { null },
            broadcastThumbnail = { _, _ -> },
            broadcastStatePush = { _, cmd, value -> pushedStates.add(cmd to value) },
            sleepMs = {},
            nowMs = { clockMs },
            logger = {},
            previewStreamer = fakeStreamer,
            isAppInForeground = { false },
            cameraAdapterProvider = { XiaomiCameraAdapter },
        )

        // 1. Resume arrives without prior launch (watch PreviewActivity reopened from recents).
        controller.executeCommandSync(
            command = MediaBridgeContract.CMD_NOTIFY_APP_RESUMED,
            value = "",
            pluginPackage = PackageNames.PLUGIN,
            watchBtMac = "B0:64:E0:0D:8F:E3",
        )
        assertEquals(1, shellCommands.size)
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_CAMERA_STARTED })
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_PRESENTATION_INITIALIZED })
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_SET_CURRENT_STATES })
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_SET_SPECIAL_STATES })
        assertEquals(listOf("start:B0:64:E0:0D:8F:E3"), streamerCalls)

        // 2. Immediate follow-up resume within debounce window does NOT re-launch camera or re-push states.
        shellCommands.clear()
        pushedStates.clear()
        clockMs += 500L
        controller.executeCommandSync(
            command = MediaBridgeContract.CMD_NOTIFY_APP_RESUMED,
            value = "",
            pluginPackage = PackageNames.PLUGIN,
            watchBtMac = "B0:64:E0:0D:8F:E3",
        )
        assertTrue(shellCommands.isEmpty())
        assertTrue(pushedStates.isEmpty())
        assertEquals(2, streamerCalls.size)

        // 3. Pause + resume recovers phone camera & state handshake even within 500ms.
        controller.executeCommandSync(
            command = MediaBridgeContract.CMD_NOTIFY_APP_PAUSED,
            value = "",
            pluginPackage = PackageNames.PLUGIN,
        )
        clockMs += 500L
        controller.executeCommandSync(
            command = MediaBridgeContract.CMD_NOTIFY_APP_RESUMED,
            value = "",
            pluginPackage = PackageNames.PLUGIN,
            watchBtMac = "B0:64:E0:0D:8F:E3",
        )
        assertEquals(1, shellCommands.size)
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_PRESENTATION_INITIALIZED })
        assertTrue(pushedStates.any { it.first == MediaBridgeContract.EVT_ON_SET_CURRENT_STATES })
    }

    @Test
    fun providerDispatchReturnsImmediateStateRepliesWithoutUsingBroadcastQueue() {
        val broadcastStates = mutableListOf<Pair<String, String>>()
        val shellCommands = mutableListOf<String>()
        val sleptDurations = mutableListOf<Long>()

        val controller = CameraBridgeController(
            context = null,
            shell = FakeShell { cmds ->
                shellCommands.addAll(cmds)
                ShellResult(0, "Starting: Intent { cmp=com.android.camera/.Camera }")
            },
            executor = directExecutor,
            launchCameraIntent = { _, _ -> false },
            fetchLatestThumbnail = { null },
            broadcastThumbnail = { _, _ -> },
            broadcastStatePush = { _, cmd, value -> broadcastStates.add(cmd to value) },
            sleepMs = { ms -> sleptDurations.add(ms) },
            nowMs = { 200_000L },
            logger = {},
            isAppInForeground = { false },
            cameraAdapterProvider = { XiaomiCameraAdapter },
        )

        val result = controller.handleCameraCommandForProvider(
            command = MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED,
            value = "",
            pluginPackage = PackageNames.PLUGIN,
            watchBtMac = "B0:64:E0:0D:8F:E3",
        )

        assertTrue(result.handled)
        assertTrue("Provider call should return replies inline without broadcast", broadcastStates.isEmpty())
        assertEquals(
            listOf(
                MediaBridgeContract.EVT_ON_CAMERA_STARTED,
                MediaBridgeContract.EVT_ON_PRESENTATION_INITIALIZED,
                MediaBridgeContract.EVT_ON_SET_CURRENT_STATES,
                MediaBridgeContract.EVT_ON_SET_SPECIAL_STATES,
            ),
            result.replies.map { it.first },
        )
        assertTrue("Presentation settle sleep should be deferred to provider caller", sleptDurations.isEmpty())
        assertEquals(1, shellCommands.size)
    }

    @Test
    fun providerDispatchFallsBackToBroadcastWhenExecutionExceedsTimeout() {
        val startedLatch = CountDownLatch(1)
        val releaseLatch = CountDownLatch(1)
        val broadcastDoneLatch = CountDownLatch(4)
        val broadcastStates = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val bgExecutor = Executors.newSingleThreadExecutor()

        try {
            val controller = CameraBridgeController(
                context = null,
                shell = FakeShell {
                    startedLatch.countDown()
                    releaseLatch.await(2L, TimeUnit.SECONDS)
                    ShellResult(0, "Starting: Intent { cmp=com.android.camera/.Camera }")
                },
                executor = bgExecutor,
                launchCameraIntent = { _, _ -> false },
                fetchLatestThumbnail = { null },
                broadcastThumbnail = { _, _ -> },
                broadcastStatePush = { _, cmd, value ->
                    broadcastStates.add(cmd to value)
                    broadcastDoneLatch.countDown()
                },
                sleepMs = {},
                nowMs = { 210_000L },
                logger = {},
                isAppInForeground = { false },
                cameraAdapterProvider = { XiaomiCameraAdapter },
            )

            val result = controller.handleCameraCommandForProvider(
                command = MediaBridgeContract.CMD_REQUEST_CAMERA_START,
                value = "",
                pluginPackage = PackageNames.PLUGIN,
                maxWaitMs = 50L,
            )

            assertTrue(result.handled)
            assertTrue(result.replies.isEmpty())
            assertTrue(startedLatch.await(2L, TimeUnit.SECONDS))
            releaseLatch.countDown()
            assertTrue(
                "Late replies after provider timeout must be delivered via broadcast fallback",
                broadcastDoneLatch.await(2L, TimeUnit.SECONDS),
            )
            assertTrue(broadcastStates.any { it.first == MediaBridgeContract.EVT_ON_PRESENTATION_INITIALIZED })
            assertTrue(broadcastStates.any { it.first == MediaBridgeContract.EVT_ON_SET_CURRENT_STATES })
        } finally {
            releaseLatch.countDown()
            bgExecutor.shutdownNow()
        }
    }

    @Test
    fun stopsWatchSessionOnCameraBackgroundCallbackAndIgnoresStaleGenerations() {
        val shellCommands = mutableListOf<String>()
        val pushedStates = mutableListOf<Triple<String, String, String>>()
        val statusEvents = mutableListOf<String>()
        var lastPackages: Set<String> = emptySet()
        var lastPlugin: String? = null
        var lastGen = 0L
        var clockMs = 300_000L

        val recordingStreamer = object : CameraPreviewStreamer {
            override fun startOrReconnect(watchBtMac: String?) = Unit

            override fun startOrReconnect(
                watchBtMac: String?,
                portraitCropCenterY: Float?,
                cameraPackages: Set<String>,
                pluginPackage: String?,
                sessionGeneration: Long,
            ) {
                lastPackages = cameraPackages
                lastPlugin = pluginPackage
                lastGen = sessionGeneration
            }

            override fun stop() = Unit
        }

        val controller = CameraBridgeController(
            context = null,
            shell = FakeShell { cmds ->
                shellCommands.addAll(cmds)
                ShellResult(0, "Starting: Intent { cmp=com.android.camera/.Camera }")
            },
            executor = directExecutor,
            launchCameraIntent = { _, _ -> false },
            fetchLatestThumbnail = { null },
            broadcastThumbnail = { _, _ -> },
            broadcastStatePush = { pkg, cmd, value -> pushedStates.add(Triple(pkg, cmd, value)) },
            sleepMs = {},
            nowMs = { clockMs },
            logger = {},
            previewStreamer = recordingStreamer,
            isAppInForeground = { false },
            cameraAdapterProvider = { XiaomiCameraAdapter },
            onStatusEvent = { statusEvents.add(it) },
        )

        // 1. Start session -> streamer receives Xiaomi camera package, plugin package, and gen=1.
        controller.executeCommandSync(
            command = MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED,
            value = "",
            pluginPackage = PackageNames.PLUGIN_WATCH7,
            watchBtMac = "AA:BB:CC:DD:EE:FF",
        )
        assertEquals(setOf(PackageNames.CAMERA), lastPackages)
        assertEquals(PackageNames.PLUGIN_WATCH7, lastPlugin)
        assertEquals(1L, lastGen)

        // 2. Daemon reports phone camera switched to background for active generation -> terminates watch session.
        pushedStates.clear()
        val handled = controller.handlePreviewStoppedByBackground(
            sessionGeneration = 1L,
            pluginPackage = PackageNames.PLUGIN_WATCH7,
            reason = MediaBridgeContract.REASON_CAMERA_BACKGROUNDED,
        )
        assertTrue(handled)
        assertTrue(
            pushedStates.any {
                it.first == PackageNames.PLUGIN_WATCH7 &&
                    it.second == MediaBridgeContract.EVT_ON_CAMERA_TERMINATED
            },
        )
        assertTrue(statusEvents.any { it.contains("相机已切至后台") })

        // Duplicate callback for same generation is ignored.
        pushedStates.clear()
        assertFalse(
            controller.handlePreviewStoppedByBackground(
                sessionGeneration = 1L,
                pluginPackage = PackageNames.PLUGIN_WATCH7,
                reason = MediaBridgeContract.REASON_CAMERA_BACKGROUNDED,
            ),
        )
        assertTrue(pushedStates.isEmpty())

        // 3. Subsequent resume even 200ms later recovers full session (launches camera again) and advances gen.
        shellCommands.clear()
        clockMs += 200L
        controller.executeCommandSync(
            command = MediaBridgeContract.CMD_NOTIFY_APP_RESUMED,
            value = "",
            pluginPackage = PackageNames.PLUGIN_WATCH7,
            watchBtMac = "AA:BB:CC:DD:EE:FF",
        )
        assertEquals(1, shellCommands.size)
        assertTrue(lastGen > 1L)

        // 4. Stale generation callback from an older daemon does NOT terminate the new active session.
        pushedStates.clear()
        assertFalse(
            controller.handlePreviewStoppedByBackground(
                sessionGeneration = 1L,
                pluginPackage = PackageNames.PLUGIN_WATCH7,
                reason = MediaBridgeContract.REASON_CAMERA_BACKGROUNDED,
            ),
        )
        assertTrue(pushedStates.isEmpty())
    }

    @Test
    fun adaptsSessionPayloadsAcrossWatchVersionsAndPrefersBinderCallbackOverBroadcast() {
        val binderStates = mutableListOf<Triple<String, String, String>>()
        val binderThumbnails = mutableListOf<Pair<String, CapturedThumbnail>>()
        val broadcastStates = mutableListOf<Pair<String, String>>()
        val broadcastThumbnails = mutableListOf<Pair<String, CapturedThumbnail>>()
        val streamerCalls = mutableListOf<String>()
        var binderAlive = true

        val fakeThumb = CapturedThumbnail(
            jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()),
            mimeType = MediaBridgeContract.MIME_IMAGE_JPEG,
            timestampMs = 400_005_000L,
        )
        val fakeStreamer = object : CameraPreviewStreamer {
            override fun startOrReconnect(watchBtMac: String?) {
                streamerCalls.add("start:${watchBtMac.orEmpty()}")
            }

            override fun stop() {
                streamerCalls.add("stop")
            }
        }

        val controller = CameraBridgeController(
            context = null,
            shell = FakeShell { ShellResult(0, "Starting: Intent { cmp=com.android.camera/.Camera }") },
            executor = directExecutor,
            launchCameraIntent = { _, _ -> false },
            fetchLatestThumbnail = { fakeThumb },
            broadcastThumbnail = { pkg, thumb -> broadcastThumbnails.add(pkg to thumb) },
            broadcastStatePush = { _, cmd, value -> broadcastStates.add(cmd to value) },
            sleepMs = {},
            nowMs = { 400_000_000L },
            logger = {},
            previewStreamer = fakeStreamer,
            isAppInForeground = { false },
            cameraAdapterProvider = { XiaomiCameraAdapter },
            sendStatePushViaBinder = { pkg, cmd, value ->
                if (binderAlive) {
                    binderStates.add(Triple(pkg, cmd, value))
                    true
                } else {
                    false
                }
            },
            sendThumbnailViaBinder = { pkg, thumb ->
                if (binderAlive) {
                    binderThumbnails.add(pkg to thumb)
                    true
                } else {
                    false
                }
            },
        )

        // 1. Watch 5.0.00.33 (BT): includes "oneui":70000, "mirroring_type":"bt", extended CurrentStates, starts BT streamer.
        val v533Result = controller.handleCameraCommandForProvider(
            command = MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED,
            value = "",
            pluginPackage = PackageNames.PLUGIN,
            watchBtMac = "B0:64:E0:0D:8F:E3",
            watchAppVersion = """{"appVersion":"5.0.00.33"}""",
            watchMirroringType = """{"mirroringType":"bt"}""",
        )
        assertTrue(v533Result.handled)
        assertEquals("5.0.00.33", controller.currentState().watchAppVersion)
        assertEquals("bt", controller.currentState().watchMirroringType)
        assertEquals(1, streamerCalls.size)
        val specialReply = v533Result.replies.first { it.first == MediaBridgeContract.EVT_ON_SET_SPECIAL_STATES }.second
        assertTrue(specialReply.contains("\"oneui\":70000"))
        assertTrue(specialReply.contains("\"mirroring_type\":\"bt\""))
        val currentReply = v533Result.replies.first { it.first == MediaBridgeContract.EVT_ON_SET_CURRENT_STATES }.second
        assertTrue(currentReply.contains("\"motionPhotoState\":\"off\""))

        // 2. OneUI 9 / 5.0.00.33 motion photo toggle returns on-set-special-states with motionPhotoState.
        val motionResult = controller.handleCameraCommandForProvider(
            command = MediaBridgeContract.CMD_REQUEST_MOTION_PHOTO,
            value = "on",
            pluginPackage = PackageNames.PLUGIN,
        )
        assertEquals("on", controller.currentState().motionPhotoState)
        assertTrue(
            motionResult.replies.any {
                it.first == MediaBridgeContract.EVT_ON_SET_SPECIAL_STATES &&
                    it.second.contains("\"motionPhotoState\":\"on\"")
            },
        )

        // 3. Async capture & thumbnail prefer Binder callback channel when alive (bypassing BroadcastQueue).
        controller.handleCameraCommandForProvider(
            command = MediaBridgeContract.CMD_REQUEST_TAKE_PICTURE,
            value = "",
            pluginPackage = PackageNames.PLUGIN,
        )
        assertTrue(broadcastStates.isEmpty())
        assertTrue(broadcastThumbnails.isEmpty())
        assertTrue(binderStates.any { it.second == MediaBridgeContract.EVT_ON_PICTURE_TAKEN })
        assertEquals(1, binderThumbnails.size)

        // 4. When Binder callback is unavailable/dead, async background-stop & push fall back cleanly to broadcast.
        binderAlive = false
        controller.pushStateToPlugin(
            pluginPackage = PackageNames.PLUGIN,
            command = MediaBridgeContract.EVT_ENABLE_WATCH_APP,
            value = "123",
        )
        assertTrue(broadcastStates.any { it.first == MediaBridgeContract.EVT_ENABLE_WATCH_APP })

        // 5. Legacy v2.x Wi-Fi watch skips BT RFCOMM streamer and omits extended v5 CurrentStates fields.
        streamerCalls.clear()
        val v2Result = controller.handleCameraCommandForProvider(
            command = MediaBridgeContract.CMD_REQUEST_CAMERA_START,
            value = "",
            pluginPackage = PackageNames.WATER_PLUGIN,
            watchBtMac = "B0:64:E0:0D:8F:E3",
            watchAppVersion = "2.1.00.10",
            watchMirroringType = "wifi",
        )
        assertTrue(v2Result.handled)
        assertTrue("Legacy v2 wifi watch must not start BT RFCOMM streamer", streamerCalls.isEmpty())
        val v2Current = v2Result.replies.first { it.first == MediaBridgeContract.EVT_ON_SET_CURRENT_STATES }.second
        assertFalse(v2Current.contains("\"resizableMode\""))
        val v2Special = v2Result.replies.first { it.first == MediaBridgeContract.EVT_ON_SET_SPECIAL_STATES }.second
        assertFalse(v2Special.contains("\"mirroring_type\""))
    }

    private class FakeShell(
        private val handler: (Array<out String>) -> ShellResult,
    ) : ShellExecutor {
        override fun exec(vararg commands: String, timeoutSec: Long): ShellResult = handler(commands)
    }
}
