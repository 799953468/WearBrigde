package com.alfred.wearbridge.core.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchCameraProtocolProfileTest {

    @Test
    fun parsesWatchCameraVersionsFromRawStringsAndJsonPayloads() {
        val v533 = WatchCameraVersion.parse("""{"appVersion":"5.0.00.33"}""")
        assertNotNull(v533)
        assertEquals(5, v533!!.major)
        assertEquals(0, v533.minor)
        assertEquals(0, v533.patch)
        assertEquals(33, v533.build)
        assertEquals("5.0.00.33", v533.raw)

        val v531 = WatchCameraVersion.parse("5.0.00.31")
        assertNotNull(v531)
        assertTrue(v533 > v531!!)

        val v2 = WatchCameraVersion.parse("2.1.00.10")
        assertNotNull(v2)
        assertEquals(2, v2!!.major)
        assertEquals(1, v2.minor)
        assertEquals(0, v2.patch)
        assertEquals(10, v2.build)

        val v3Short = WatchCameraVersion.parse("3.2")
        assertNotNull(v3Short)
        assertEquals(3, v3Short!!.major)
        assertEquals(2, v3Short.minor)

        assertNull(WatchCameraVersion.parse(null))
        assertNull(WatchCameraVersion.parse(""))
        assertNull(WatchCameraVersion.parse("invalid"))
        assertNull(WatchCameraVersion.parse("""{"appVersion":""}"""))
    }

    @Test
    fun resolvesMultiVersionProfilesAcrossV1ThroughV50033AndFuture() {
        // Legacy v1.x: legacy thumbnail protocol, no BT mirroring, core CurrentStates only.
        val v1 = WatchCameraProtocolProfile.resolve("1.5.00.01", null)
        assertEquals(WatchThumbnailProtocol.LEGACY_V1, v1.thumbnailProtocol)
        assertFalse(v1.supportsBtMirroring)
        assertFalse(v1.shouldHealOobeOneUiVersion)
        assertFalse(v1.includeExtendedV5CurrentStateFields)
        assertNull(v1.specialStatesMirroringType)

        // Legacy v2.x: direct v2 thumbnail, no memory check, WFD-only.
        val v2 = WatchCameraProtocolProfile.resolve("2.1.00.10", """{"mirroringType":"wifi"}""")
        assertEquals(WatchThumbnailProtocol.DIRECT_V2, v2.thumbnailProtocol)
        assertEquals(WatchMirroringMode.WIFI, v2.mirroringMode)
        assertFalse(v2.supportsBtMirroring)
        assertFalse(v2.shouldHealOobeOneUiVersion)
        assertFalse(v2.includeExtendedV5CurrentStateFields)

        // v3.x: memory check thumbnail, BT enabled only when watch explicitly declares "bt".
        val v3Bt = WatchCameraProtocolProfile.resolve("3.0.01.02", """{"mirroringType":"bt"}""")
        assertEquals(WatchThumbnailProtocol.MEMORY_CHECK_V3_PLUS, v3Bt.thumbnailProtocol)
        assertTrue(v3Bt.supportsBtMirroring)
        assertEquals("bt", v3Bt.specialStatesMirroringType)
        assertFalse(v3Bt.includeExtendedV5CurrentStateFields)

        // v4.x reporting "wifi": BT-capable watch whose local phoneOneUiVersion needs OOBE self-heal.
        val v4Wifi = WatchCameraProtocolProfile.resolve("""{"appVersion":"4.2.00.12"}""", "wifi")
        assertEquals(WatchThumbnailProtocol.MEMORY_CHECK_V3_PLUS, v4Wifi.thumbnailProtocol)
        assertFalse(v4Wifi.supportsBtMirroring)
        assertTrue(v4Wifi.shouldHealOobeOneUiVersion)
        assertFalse(v4Wifi.includeExtendedV5CurrentStateFields)

        // v5.0.00.33 reporting "bt": full v5 extended schema, classic OneUI 70000, BT mirroring active.
        val v533 = WatchCameraProtocolProfile.resolve(
            """{"appVersion":"5.0.00.33"}""",
            """{"mirroringType":"bt"}""",
        )
        assertEquals(WatchThumbnailProtocol.MEMORY_CHECK_V3_PLUS, v533.thumbnailProtocol)
        assertEquals(MediaBridgeContract.OOBE_ENABLE_ONE_UI_VERSION, v533.effectiveOneUiVersion)
        assertTrue(v533.supportsBtMirroring)
        assertFalse(v533.shouldHealOobeOneUiVersion)
        assertTrue(v533.includeExtendedV5CurrentStateFields)
        assertEquals("bt", v533.specialStatesMirroringType)

        // Future v6.x without mirroring payload yet: defaults to BT + v5+ extended fields.
        val v6 = WatchCameraProtocolProfile.resolve("6.0.00.01", null)
        assertEquals(WatchThumbnailProtocol.MEMORY_CHECK_V3_PLUS, v6.thumbnailProtocol)
        assertTrue(v6.supportsBtMirroring)
        assertTrue(v6.includeExtendedV5CurrentStateFields)
    }
}
