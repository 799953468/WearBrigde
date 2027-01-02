package com.alfred.wearbridge.core.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraProtocolCodecTest {

    @Test
    fun parsesAndEncodesCameraControllerJsonMessages() {
        val parsed = CameraProtocolCodec.parseMessage(
            """{"msgId":"request-take-picture","value":""}""",
        )
        assertNotNull(parsed)
        assertEquals(MediaBridgeContract.CMD_REQUEST_TAKE_PICTURE, parsed!!.msgId)
        assertEquals("", parsed.value)

        val nested = CameraProtocolCodec.parseMessage(
            """{"msgId":"request-camera-start","value":{"MAC":"AA:BB:CC:DD:EE:FF","closeReopenPopup":0}}""",
        )
        assertNotNull(nested)
        assertEquals(MediaBridgeContract.CMD_REQUEST_CAMERA_START, nested!!.msgId)
        assertTrue(nested.value.contains("AA:BB:CC:DD:EE:FF"))

        val numeric = CameraProtocolCodec.parseMessage("""{"msgId":"set-zoom-level","value":2.5}""")
        assertNotNull(numeric)
        assertEquals("2.5", numeric!!.value)

        val encoded = CameraProtocolCodec.encodeMessage(MediaBridgeContract.EVT_ON_SET_LENS_STATE, "front")
        val roundTrip = CameraProtocolCodec.parseMessage(encoded)
        assertEquals(MediaBridgeContract.EVT_ON_SET_LENS_STATE, roundTrip?.msgId)
        assertEquals("front", roundTrip?.value)

        val noValue = CameraProtocolCodec.encodeMessage(MediaBridgeContract.EVT_ON_CAMERA_STARTED, null)
        assertEquals("""{"msgId":"on-camera-started"}""", noValue)
        assertEquals(
            """{"msgId":"on-update-thumbnail2","value":0}""",
            CameraProtocolCodec.encodeIntMessage(MediaBridgeContract.EVT_ON_UPDATE_THUMBNAIL2, 0),
        )
        assertEquals(
            """{"msgId":"on-set-supported","value":true}""",
            CameraProtocolCodec.encodeBooleanMessage(MediaBridgeContract.EVT_ON_SET_SUPPORTED, true),
        )
    }

    @Test
    fun rejectsMalformedOrEmptyMessages() {
        assertNull(CameraProtocolCodec.parseMessage(null))
        assertNull(CameraProtocolCodec.parseMessage(""))
        assertNull(CameraProtocolCodec.parseMessage("not json"))
        assertNull(CameraProtocolCodec.parseMessage("{}"))
        assertNull(CameraProtocolCodec.parseMessage("""{"msgId":""}"""))
    }

    @Test
    fun classifiesBridgedAndUnsafeWfdCommandsAccurately() {
        val bridged = listOf(
            MediaBridgeContract.CMD_REQUEST_CAMERA_START,
            MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED,
            MediaBridgeContract.CMD_NOTIFY_APP_PAUSED,
            MediaBridgeContract.CMD_NOTIFY_APP_RESUMED,
            MediaBridgeContract.CMD_REQUEST_TAKE_PICTURE,
            MediaBridgeContract.CMD_REQUEST_START_RECORDING,
            MediaBridgeContract.CMD_REQUEST_STOP_RECORDING,
            MediaBridgeContract.CMD_SET_TIMER_STATE,
            MediaBridgeContract.CMD_SET_ZOOM_LEVEL,
            MediaBridgeContract.CMD_SET_LENS_STATE,
            MediaBridgeContract.CMD_SET_FLASH_STATE,
            MediaBridgeContract.CMD_REQUEST_MOTION_PHOTO,
            MediaBridgeContract.CMD_CANCEL_PHONE_RECORDING,
            MediaBridgeContract.CMD_REQUEST_START_BURST,
            MediaBridgeContract.CMD_REQUEST_STOP_BURST,
            MediaBridgeContract.CMD_REQUEST_STOP_SINGLE_TAKE,
            MediaBridgeContract.CMD_SET_TOUCH_FOCUS,
        )
        for (cmd in bridged) {
            assertTrue("Expected bridged: $cmd", CameraProtocolCodec.isBridgedCommand(cmd))
        }
        assertFalse(CameraProtocolCodec.isBridgedCommand("notify-app-version"))
        assertFalse(CameraProtocolCodec.isBridgedCommand(null))

        assertTrue(CameraProtocolCodec.isUnsafeWfdCommand(MediaBridgeContract.CMD_REQUEST_WFD_ON))
        assertTrue(CameraProtocolCodec.isUnsafeWfdCommand(MediaBridgeContract.CMD_REQUEST_WFD_DISCONNECT))
        assertFalse(CameraProtocolCodec.isUnsafeWfdCommand(MediaBridgeContract.CMD_REQUEST_TAKE_PICTURE))

        assertEquals(
            MediaBridgeContract.CMD_REQUEST_CAMERA_START,
            CameraProtocolCodec.normalizeIncomingCommand(MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED),
        )
        assertEquals(
            MediaBridgeContract.CMD_REQUEST_CAMERA_TERMINATE,
            CameraProtocolCodec.normalizeIncomingCommand(MediaBridgeContract.CMD_NOTIFY_APP_TERMINATED),
        )
        assertEquals(
            MediaBridgeContract.CMD_REQUEST_STOP_RECORDING,
            CameraProtocolCodec.normalizeIncomingCommand(MediaBridgeContract.CMD_CANCEL_PHONE_RECORDING),
        )
    }

    @Test
    fun parsesAndNormalizesTimerCountdownsToSupportedBuckets() {
        assertEquals(0, CameraProtocolCodec.parseTimerSeconds(null))
        assertEquals(0, CameraProtocolCodec.parseTimerSeconds("off"))
        assertEquals(0, CameraProtocolCodec.parseTimerSeconds("disabled"))
        assertEquals(0, CameraProtocolCodec.parseTimerSeconds("false"))
        assertEquals(0, CameraProtocolCodec.parseTimerSeconds("0s"))
        assertEquals(3, CameraProtocolCodec.parseTimerSeconds("on"))
        assertEquals(3, CameraProtocolCodec.parseTimerSeconds("true"))
        assertEquals(2, CameraProtocolCodec.parseTimerSeconds("2"))
        assertEquals(3, CameraProtocolCodec.parseTimerSeconds("3s"))
        assertEquals(5, CameraProtocolCodec.parseTimerSeconds("TIMER_5S"))
        assertEquals(10, CameraProtocolCodec.parseTimerSeconds("10"))
        assertEquals(10, CameraProtocolCodec.parseTimerSeconds("15s"))

        assertEquals("0", CameraProtocolCodec.timerSecondsToProtocolValue(0))
        assertEquals("2", CameraProtocolCodec.timerSecondsToProtocolValue(2))
        assertEquals("3", CameraProtocolCodec.timerSecondsToProtocolValue(3))
        assertEquals("5", CameraProtocolCodec.timerSecondsToProtocolValue(5))
        assertEquals("10", CameraProtocolCodec.timerSecondsToProtocolValue(10))
    }

    @Test
    fun clampsAndStepsZoomLevelsAndResolvesLensAndFlash() {
        assertEquals(1.0, CameraProtocolCodec.parseZoomLevel("0.2"), 0.001)
        assertEquals(2.5, CameraProtocolCodec.parseZoomLevel("2.5x"), 0.001)
        assertEquals(1.5, CameraProtocolCodec.parseZoomLevel("150"), 0.001)
        assertEquals(10.0, CameraProtocolCodec.parseZoomLevel("1000"), 0.001)
        assertEquals(10.0, CameraProtocolCodec.parseZoomLevel("99.0"), 0.001)
        assertEquals(1.0, CameraProtocolCodec.clampZoomLevel(Double.NaN), 0.001)
        assertEquals(1.5, CameraProtocolCodec.stepZoom(1.0, increase = true), 0.001)
        assertEquals(1.0, CameraProtocolCodec.stepZoom(1.0, increase = false), 0.001)
        assertEquals("3.5", CameraProtocolCodec.formatZoom(3.52))
        assertEquals(100, CameraProtocolCodec.zoomMultiplierToProtocolValue(1.0))
        assertEquals(150, CameraProtocolCodec.zoomMultiplierToProtocolValue(1.5))
        assertEquals(1000, CameraProtocolCodec.zoomMultiplierToProtocolValue(10.0))

        assertEquals("front", CameraProtocolCodec.resolveNextLensState("back", null))
        assertEquals("back", CameraProtocolCodec.resolveNextLensState("front", ""))
        assertEquals("front", CameraProtocolCodec.resolveNextLensState("front", "front"))
        assertEquals("back", CameraProtocolCodec.resolveNextLensState("front", "rear"))

        assertEquals("on", CameraProtocolCodec.normalizeFlashState("on", "off"))
        assertEquals("off", CameraProtocolCodec.normalizeFlashState("0", "auto"))
        assertEquals("auto_off", CameraProtocolCodec.normalizeFlashState("auto", "off"))
        assertEquals("on", CameraProtocolCodec.normalizeFlashState(null, "off"))
    }

    @Test
    fun computesBoundedThumbnailSizesPreservingAspectRatio() {
        val landscape = CameraProtocolCodec.computeThumbnailSize(4000, 3000, maxEdgePx = 320)
        assertEquals(320, landscape.width)
        assertEquals(240, landscape.height)
        assertEquals(8, landscape.inSampleSize)

        val portrait = CameraProtocolCodec.computeThumbnailSize(1080, 1920, maxEdgePx = 320)
        assertEquals(180, portrait.width)
        assertEquals(320, portrait.height)
        assertEquals(4, portrait.inSampleSize)

        val small = CameraProtocolCodec.computeThumbnailSize(200, 150, maxEdgePx = 320)
        assertEquals(200, small.width)
        assertEquals(150, small.height)
        assertEquals(1, small.inSampleSize)
    }

    @Test
    fun parsesWatchMajorVersionAndBuildsCurrentStatesSnapshot() {
        assertEquals(5, CameraProtocolCodec.parseWatchMajorVersion("5.0.00.31"))
        assertEquals(5, CameraProtocolCodec.parseWatchMajorVersion("""{"appVersion":"5.0.00.33"}"""))
        assertEquals(2, CameraProtocolCodec.parseWatchMajorVersion("2.1.00.10"))
        assertEquals(0, CameraProtocolCodec.parseWatchMajorVersion(""))
        assertEquals(0, CameraProtocolCodec.parseWatchMajorVersion(null))

        val v2Profile = WatchCameraProtocolProfile.resolve("2.1.00.10", "wifi")
        val legacyStatesJson = CameraProtocolCodec.buildCurrentStatesJson(profile = v2Profile)
        assertTrue(legacyStatesJson.contains("\"modeName\":\"Photo\""))
        assertFalse(legacyStatesJson.contains("\"supportFlashType\""))
        assertFalse(legacyStatesJson.contains("\"resizableMode\""))

        val statesJson = CameraProtocolCodec.buildCurrentStatesJson(
            modeName = "Photo",
            lensState = "back",
            timerSeconds = 2,
            flashState = "auto",
            zoomLevel = 2.0,
            isRecording = false,
        )
        assertTrue(statesJson.contains("\"modeName\":\"Photo\""))
        assertTrue(statesJson.contains("\"isRecordingMode\":false"))
        assertTrue(statesJson.contains("\"isSupported\":1"))
        assertTrue(statesJson.contains("\"lensState\":\"back\""))
        assertTrue(statesJson.contains("\"flashState\":\"auto_off\""))
        assertTrue(statesJson.contains("\"timerState\":\"2\""))
        assertTrue(statesJson.contains("\"zoomLevel\":200"))
        assertTrue(statesJson.contains("\"zoomMin\":100"))
        assertTrue(statesJson.contains("\"zoomMax\":1000"))
        assertTrue(statesJson.contains("\"zoomStep\":50"))
        assertTrue(statesJson.contains("\"previewWidth\":640"))
        assertTrue(statesJson.contains("\"previewHeight\":640"))
        assertTrue(statesJson.contains("\"callStatus\":\"call_state_off\""))
        assertTrue(statesJson.contains("\"motionPhotoState\":\"off\""))
        val specialStatesJson = CameraProtocolCodec.buildSpecialStatesZoomJson()
        assertTrue(specialStatesJson.contains("\"supportTouchFocus\":true"))
        assertTrue(specialStatesJson.contains("\"oneui\":70000"))
        assertTrue(specialStatesJson.contains("\"oneUiVersion\":70000"))
        assertTrue(specialStatesJson.contains("\"mirroring_type\":\"bt\""))

        val motionPhotoJson = CameraProtocolCodec.buildSpecialStatesMotionPhotoJson("on")
        assertEquals("""{"motionPhotoState":"on"}""", motionPhotoJson)
        assertEquals("on", CameraProtocolCodec.normalizeMotionPhotoState("on", "off"))
        assertEquals("off", CameraProtocolCodec.normalizeMotionPhotoState("0", "on"))
        assertEquals("auto", CameraProtocolCodec.normalizeMotionPhotoState("auto", "off"))

        val touchCoords = CameraProtocolCodec.parseTouchFocusCoordinates("""{"touchX":320.5,"touchY":180.25}""")
        assertNotNull(touchCoords)
        assertEquals(320.5, touchCoords!!.first, 0.001)
        assertEquals(180.25, touchCoords.second, 0.001)
        assertNull(CameraProtocolCodec.parseTouchFocusCoordinates("""{"touchX":-1,"touchY":20}"""))
        assertNull(CameraProtocolCodec.parseTouchFocusCoordinates("invalid"))

        assertTrue(CameraProtocolCodec.isValidBluetoothMac("AA:BB:CC:11:22:33"))
        assertFalse(CameraProtocolCodec.isValidBluetoothMac("wearbridge"))
        assertFalse(CameraProtocolCodec.isValidBluetoothMac("02:00:00:00:00:00"))
        assertFalse(CameraProtocolCodec.isValidBluetoothMac(null))

        val cameraStateJson = CameraProtocolCodec.buildCameraStateJson("Photo", isSupported = true, timestampMs = 123L)
        assertTrue(cameraStateJson.contains("\"isSupported\":1"))
    }
}
