package com.alfred.wearbridge.core.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraPreviewForegroundGuardTest {

    @Test
    fun holdsNonCameraFramesDuringStartupAndAllowsStreamingOnceCameraAppears() {
        val guard = CameraPreviewForegroundGuard(
            startupWaitMs = 8_000L,
            backgroundGraceMs = 1_500L,
        )
        guard.resetForNewSession(
            nowMs = 1_000L,
            cameraPackages = setOf("com.android.camera"),
        )
        assertFalse(guard.isStreamingAllowed())

        // Phone is still on launcher while am start launches Camera -> hold frames, do not stop.
        val whileLaunching = guard.evaluate(
            observation = CameraForegroundObservation.VisibleApp("com.miui.home"),
            nowMs = 1_500L,
        )
        assertEquals(CameraForegroundDecision.HOLD_STREAMING, whileLaunching.decision)
        assertFalse(whileLaunching.streamingAllowed)
        assertFalse(whileLaunching.becameAllowed)
        assertFalse(whileLaunching.becameBlocked)
        assertNull(whileLaunching.stopReason)

        // Camera enters foreground -> allow streaming immediately.
        val cameraVisible = guard.evaluate(
            observation = CameraForegroundObservation.VisibleApp("com.android.camera"),
            nowMs = 2_000L,
        )
        assertEquals(CameraForegroundDecision.ALLOW_STREAMING, cameraVisible.decision)
        assertTrue(cameraVisible.streamingAllowed)
        assertTrue(cameraVisible.becameAllowed)
        assertFalse(cameraVisible.becameBlocked)
        assertTrue(guard.hasSeenCameraForeground())
    }

    @Test
    fun stopsSessionWhenCameraNeverEntersForegroundWithinStartupWindow() {
        val guard = CameraPreviewForegroundGuard(
            startupWaitMs = 5_000L,
            backgroundGraceMs = 1_500L,
        )
        guard.resetForNewSession(
            nowMs = 10_000L,
            cameraPackages = setOf("com.android.camera"),
        )

        val stillWaiting = guard.evaluate(
            observation = CameraForegroundObservation.VisibleApp("com.miui.home"),
            nowMs = 14_999L,
        )
        assertEquals(CameraForegroundDecision.HOLD_STREAMING, stillWaiting.decision)
        assertFalse(stillWaiting.streamingAllowed)

        val timedOut = guard.evaluate(
            observation = CameraForegroundObservation.VisibleApp("com.miui.home"),
            nowMs = 15_000L,
        )
        assertEquals(CameraForegroundDecision.STOP_SESSION, timedOut.decision)
        assertFalse(timedOut.streamingAllowed)
        assertEquals(MediaBridgeContract.REASON_CAMERA_LAUNCH_TIMEOUT, timedOut.stopReason)
    }

    @Test
    fun pausesImmediatelyWhenCameraMovesToBackgroundAndStopsAfterGraceWindow() {
        val guard = CameraPreviewForegroundGuard(
            startupWaitMs = 8_000L,
            backgroundGraceMs = 1_500L,
        )
        guard.resetForNewSession(
            nowMs = 1_000L,
            cameraPackages = setOf("com.android.camera", "com.google.android.GoogleCamera"),
        )

        val active = guard.evaluate(
            observation = CameraForegroundObservation.VisibleApp("com.android.camera"),
            nowMs = 1_200L,
        )
        assertEquals(CameraForegroundDecision.ALLOW_STREAMING, active.decision)
        assertTrue(active.streamingAllowed)

        // User switches to launcher -> frame pushing stops immediately (0ms frame leak).
        val switchedToHome = guard.evaluate(
            observation = CameraForegroundObservation.VisibleApp("com.miui.home"),
            nowMs = 10_000L,
        )
        assertEquals(CameraForegroundDecision.HOLD_STREAMING, switchedToHome.decision)
        assertFalse(switchedToHome.streamingAllowed)
        assertTrue(switchedToHome.becameBlocked)

        // Still on launcher inside grace window -> keeps blocking frames.
        val stillOnHome = guard.evaluate(
            observation = CameraForegroundObservation.VisibleApp("com.miui.home"),
            nowMs = 11_400L,
        )
        assertEquals(CameraForegroundDecision.HOLD_STREAMING, stillOnHome.decision)
        assertFalse(stillOnHome.streamingAllowed)
        assertFalse(stillOnHome.becameBlocked)

        // Grace window expires -> STOP_SESSION with camera_backgrounded reason.
        val stopped = guard.evaluate(
            observation = CameraForegroundObservation.VisibleApp("com.miui.home"),
            nowMs = 11_500L,
        )
        assertEquals(CameraForegroundDecision.STOP_SESSION, stopped.decision)
        assertFalse(stopped.streamingAllowed)
        assertEquals(MediaBridgeContract.REASON_CAMERA_BACKGROUNDED, stopped.stopReason)
    }

    @Test
    fun resumesCleanlyWhenCameraReturnsWithinGraceWindow() {
        val guard = CameraPreviewForegroundGuard(
            startupWaitMs = 8_000L,
            backgroundGraceMs = 1_500L,
        )
        guard.resetForNewSession(
            nowMs = 1_000L,
            cameraPackages = setOf("com.android.camera"),
        )
        guard.evaluate(CameraForegroundObservation.VisibleApp("com.android.camera"), nowMs = 1_100L)

        // Brief transient interruption (e.g. activity recreation or overlay) pauses frames.
        val paused = guard.evaluate(
            observation = CameraForegroundObservation.NoVisibleApp,
            nowMs = 5_000L,
        )
        assertEquals(CameraForegroundDecision.HOLD_STREAMING, paused.decision)
        assertFalse(paused.streamingAllowed)
        assertTrue(paused.becameBlocked)

        // Camera returns 400ms later -> resumes without terminating.
        val resumed = guard.evaluate(
            observation = CameraForegroundObservation.VisibleApp("com.android.camera"),
            nowMs = 5_400L,
        )
        assertEquals(CameraForegroundDecision.ALLOW_STREAMING, resumed.decision)
        assertTrue(resumed.streamingAllowed)
        assertTrue(resumed.becameAllowed)

        // A later backgrounding starts a fresh 1500ms grace timer.
        val pausedAgain = guard.evaluate(
            observation = CameraForegroundObservation.VisibleApp("com.tencent.mm"),
            nowMs = 8_000L,
        )
        assertEquals(CameraForegroundDecision.HOLD_STREAMING, pausedAgain.decision)
        val stoppedLater = guard.evaluate(
            observation = CameraForegroundObservation.VisibleApp("com.tencent.mm"),
            nowMs = 9_500L,
        )
        assertEquals(CameraForegroundDecision.STOP_SESSION, stoppedLater.decision)
        assertEquals(MediaBridgeContract.REASON_CAMERA_BACKGROUNDED, stoppedLater.stopReason)
    }

    @Test
    fun screenOffAlwaysStopsStreamingEvenWhenProbeAllowlistIsEmpty() {
        val guard = CameraPreviewForegroundGuard(
            startupWaitMs = 8_000L,
            backgroundGraceMs = 1_500L,
        )
        guard.resetForNewSession(nowMs = 1_000L, cameraPackages = emptySet())
        assertTrue(guard.isStreamingAllowed())

        val unknownAllows = guard.evaluate(CameraForegroundObservation.Unknown, nowMs = 1_500L)
        assertEquals(CameraForegroundDecision.ALLOW_STREAMING, unknownAllows.decision)
        assertTrue(unknownAllows.streamingAllowed)

        // Even with allowlist set, Unknown fails open so preview never breaks on exotic ROMs.
        guard.resetForNewSession(nowMs = 2_000L, cameraPackages = setOf("com.android.camera"))
        guard.evaluate(CameraForegroundObservation.VisibleApp("com.android.camera"), nowMs = 2_100L)
        val screenOffStart = guard.evaluate(CameraForegroundObservation.ScreenOff, nowMs = 4_000L)
        assertEquals(CameraForegroundDecision.HOLD_STREAMING, screenOffStart.decision)
        assertFalse(screenOffStart.streamingAllowed)
        assertTrue(screenOffStart.becameBlocked)

        val screenOffStop = guard.evaluate(CameraForegroundObservation.ScreenOff, nowMs = 5_500L)
        assertEquals(CameraForegroundDecision.STOP_SESSION, screenOffStop.decision)
        assertEquals(MediaBridgeContract.REASON_SCREEN_OFF, screenOffStop.stopReason)
    }

    @Test
    fun parsesDumpsysWindowDisplaysAcrossCameraLauncherLockscreenAndFoldables() {
        val cameraDump = """
            WINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)
              Display: mDisplayId=0 (organized)
                mCurrentFocus=Window{a1b2c3d u0 com.android.camera/com.android.camera.Camera}
                mFocusedApp=ActivityRecord{e4f5g6h u0 com.android.camera/.Camera t42}
        """.trimIndent()
        assertEquals(
            CameraForegroundObservation.VisibleApp("com.android.camera"),
            CameraPreviewForegroundGuard.parseDumpsysWindowFocus(cameraDump, preferredDisplayId = 0),
        )

        val launcherDump = """
              Display: mDisplayId=0
                mCurrentFocus=Window{1122334 u0 com.miui.home/com.miui.home.launcher.Launcher}
                mFocusedApp=ActivityRecord{4455667 u0 com.miui.home/.launcher.Launcher t1}
        """.trimIndent()
        assertEquals(
            CameraForegroundObservation.VisibleApp("com.miui.home"),
            CameraPreviewForegroundGuard.parseDumpsysWindowFocus(launcherDump, preferredDisplayId = 0),
        )

        val lockscreenDump = """
              Display: mDisplayId=0
                mCurrentFocus=Window{5566778 u0 NotificationShade}
                mFocusedApp=ActivityRecord{e4f5g6h u0 com.android.camera/.Camera t42}
        """.trimIndent()
        assertEquals(
            CameraForegroundObservation.NoVisibleApp,
            CameraPreviewForegroundGuard.parseDumpsysWindowFocus(lockscreenDump, preferredDisplayId = 0),
        )

        val transitionDump = """
              Display: mDisplayId=0
                mCurrentFocus=null
                mFocusedApp=ActivityRecord{e4f5g6h u0 com.oplus.camera/.Camera t18}
        """.trimIndent()
        assertEquals(
            CameraForegroundObservation.VisibleApp("com.oplus.camera"),
            CameraPreviewForegroundGuard.parseDumpsysWindowFocus(transitionDump, preferredDisplayId = 0),
        )

        val foldableDump = """
              Display: mDisplayId=0
                mCurrentFocus=Window{1111111 u0 com.miui.home/com.miui.home.launcher.Launcher}
              Display: mDisplayId=1
                mCurrentFocus=Window{2222222 u0 com.android.camera/com.android.camera.Camera}
        """.trimIndent()
        assertEquals(
            CameraForegroundObservation.VisibleApp("com.android.camera"),
            CameraPreviewForegroundGuard.parseDumpsysWindowFocus(foldableDump, preferredDisplayId = 1),
        )
    }

    @Test
    fun formatsAndParsesReconnectCommandsWithLegacyAndStructuredArguments() {
        val structured = CameraPreviewForegroundGuard.formatReconnectCommand(
            mac = "AA:BB:CC:DD:EE:FF",
            sessionGeneration = 7L,
            pluginPackage = "com.samsung.wearable.watchuniteplugin",
            cameraPackages = listOf("com.android.camera", "android", "bad;pkg", "com.oplus.camera"),
        )
        assertEquals(
            "RECONNECT mac=AA:BB:CC:DD:EE:FF gen=7 plugin=com.samsung.wearable.watchuniteplugin " +
                "pkgs=com.android.camera,com.oplus.camera",
            structured,
        )

        val parsed = CameraPreviewForegroundGuard.parseReconnectCommand(structured)
        assertEquals("AA:BB:CC:DD:EE:FF", parsed.mac)
        assertEquals(7L, parsed.sessionGeneration)
        assertEquals("com.samsung.wearable.watchuniteplugin", parsed.pluginPackage)
        assertEquals(setOf("com.android.camera", "com.oplus.camera"), parsed.cameraPackages)

        val legacy = CameraPreviewForegroundGuard.parseReconnectCommand("RECONNECT 11:22:33:44:55:66")
        assertEquals("11:22:33:44:55:66", legacy.mac)
        assertEquals(0L, legacy.sessionGeneration)
        assertNull(legacy.pluginPackage)
        assertTrue(legacy.cameraPackages.isEmpty())
    }
}
