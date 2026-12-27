package com.alfred.wearbridge.core.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

class LiteMirroringProtocolTest {

    @Test
    fun encodesMediaPacketsMatchingWatchReceiverBigEndianHeaderAndPtsZeroInvariant() {
        val payload = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x11, 0x22, 0x33)
        val expectedCrc = CRC32().apply { update(payload) }.value.toInt()

        val pts0 = LiteMirroringProtocol.computeRelativePtsUs(
            framePtsUs = 98_765_432L,
            firstFramePtsUs = 98_765_432L,
            seq = 0,
        )
        assertEquals(0L, pts0)

        val packet0 = LiteMirroringProtocol.encodeMediaPacket(
            payload = payload,
            flags = LiteMirroringProtocol.FLAG_KEY_FRAME,
            ptsUs = pts0,
            seq = 0,
        )
        assertEquals(LiteMirroringProtocol.MEDIA_HEADER_BYTES + payload.size, packet0.size)

        val header0 = LiteMirroringProtocol.decodeMediaHeader(packet0)
        assertNotNull(header0)
        assertEquals("VIDD", header0!!.magic)
        assertEquals(payload.size, header0.payloadSize)
        assertEquals(1, header0.flags)
        assertEquals(0L, header0.ptsUs)
        assertEquals(0, header0.seq)
        assertEquals(expectedCrc, header0.crc32)
        assertArrayEquals(
            payload,
            packet0.copyOfRange(LiteMirroringProtocol.MEDIA_HEADER_BYTES, packet0.size),
        )

        // Subsequent frames must always carry strictly positive elapsed microseconds (>= 1L).
        assertEquals(
            1L,
            LiteMirroringProtocol.computeRelativePtsUs(1000L, 1000L, seq = 1),
        )
        assertEquals(
            50_000L,
            LiteMirroringProtocol.computeRelativePtsUs(1_050_000L, 1_000_000L, seq = 1),
        )
    }

    @Test
    fun parsesFragmentedAndCoalescedControlPackets() {
        val kpa = LiteMirroringProtocol.encodeControlPacket(LiteMirroringProtocol.CMD_KEEP_ALIVE)
        val rrpPayload = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(42)
            putLong(2_100_000L)
            putInt(32_768)
        }.array()
        val rrp = LiteMirroringProtocol.encodeControlPacket(
            LiteMirroringProtocol.CMD_RECEIVER_REPORT,
            rrpPayload,
        )
        val eos = LiteMirroringProtocol.encodeControlPacket(LiteMirroringProtocol.CMD_EOS)

        val combined = kpa + rrp + eos
        val parser = LiteMirroringProtocol.ControlStreamParser()
        val collected = mutableListOf<LiteMirroringProtocol.ControlPacket>()

        // Feed 1 byte at a time to verify arbitrary RFCOMM chunk boundaries.
        for (i in combined.indices) {
            collected.addAll(parser.feed(combined, i, 1))
        }

        assertEquals(3, collected.size)
        assertEquals(LiteMirroringProtocol.CMD_KEEP_ALIVE, collected[0].cmd)
        assertEquals(0, collected[0].data.size)
        assertEquals(LiteMirroringProtocol.CMD_RECEIVER_REPORT, collected[1].cmd)
        assertArrayEquals(rrpPayload, collected[1].data)
        assertEquals(LiteMirroringProtocol.CMD_EOS, collected[2].cmd)
        assertEquals(0, collected[2].data.size)

        // Feed all three coalesced in a single read.
        val coalesced = parser.feed(combined)
        assertEquals(3, coalesced.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMalformedOversizedControlPayloadLength() {
        val bad = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
            put("KPA_".toByteArray(Charsets.UTF_8))
            putInt(1_000_000)
        }.array()
        LiteMirroringProtocol.ControlStreamParser().feed(bad)
    }

    @Test
    fun prependsCachedSpsPpsOntoIdrFramesWithoutDuplicatingInBandSps() {
        val spsPps = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1F,
            0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte(),
        )
        val bareIdr = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte())
        val pFrame = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x41, 0x9A.toByte())

        val assembler = LiteMirroringProtocol.H264AnnexBAssembler()
        assertFalse(assembler.hasCodecConfig())

        // Standalone BUFFER_FLAG_CODEC_CONFIG is cached and withheld from the wire.
        assertNull(assembler.onEncodedBuffer(spsPps, LiteMirroringProtocol.FLAG_CODEC_CONFIG))
        assertTrue(assembler.hasCodecConfig())

        // Bare IDR gets SPS+PPS prepended and wireFlags == 1.
        val idrUnit = assembler.onEncodedBuffer(bareIdr, LiteMirroringProtocol.FLAG_KEY_FRAME)
        assertNotNull(idrUnit)
        assertTrue(idrUnit!!.isKeyFrame)
        assertEquals(1, idrUnit.wireFlags)
        assertArrayEquals(spsPps + bareIdr, idrUnit.bytes)

        // IDR that already starts with in-band SPS is NOT duplicated.
        val alreadyInBand = spsPps + bareIdr
        val dedupUnit = assembler.onEncodedBuffer(alreadyInBand, LiteMirroringProtocol.FLAG_KEY_FRAME)
        assertNotNull(dedupUnit)
        assertArrayEquals(alreadyInBand, dedupUnit!!.bytes)

        // P-frame passes through untouched with wireFlags == 0.
        val pUnit = assembler.onEncodedBuffer(pFrame, 0)
        assertNotNull(pUnit)
        assertFalse(pUnit!!.isKeyFrame)
        assertEquals(0, pUnit.wireFlags)
        assertArrayEquals(pFrame, pUnit.bytes)

        // Also supports populating SPS/PPS from MediaFormat csd-0 / csd-1.
        val fromCsd = LiteMirroringProtocol.H264AnnexBAssembler()
        fromCsd.setCodecConfigFromCsd(
            csd0 = byteArrayOf(0x67, 0x42, 0x00, 0x1F),
            csd1 = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte()),
        )
        val csdIdr = fromCsd.onEncodedBuffer(bareIdr, LiteMirroringProtocol.FLAG_KEY_FRAME)
        assertNotNull(csdIdr)
        assertArrayEquals(spsPps + bareIdr, csdIdr!!.bytes)

        // Separate SPS then PPS BUFFER_FLAG_CODEC_CONFIG callbacks must merge, not overwrite SPS.
        val splitAssembler = LiteMirroringProtocol.H264AnnexBAssembler()
        val bareSps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1F)
        val barePps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
        assertNull(splitAssembler.onEncodedBuffer(bareSps, LiteMirroringProtocol.FLAG_CODEC_CONFIG))
        assertNull(splitAssembler.onEncodedBuffer(barePps, LiteMirroringProtocol.FLAG_CODEC_CONFIG))
        assertTrue(splitAssembler.hasCodecConfig())
        val mergedIdr = splitAssembler.onEncodedBuffer(bareIdr, LiteMirroringProtocol.FLAG_KEY_FRAME)
        assertNotNull(mergedIdr)
        assertArrayEquals(spsPps + bareIdr, mergedIdr!!.bytes)
    }

    @Test
    fun computesViewfinderSquareCropAndMapsWatchTouchFocusAccurately() {
        // Xiaomi MIX Flip main display: 1208 x 2624 (portrait).
        val vdPortrait = LiteMirroringProtocol.ViewfinderCropPolicy.computeVirtualDisplaySize(1208, 2624)
        assertEquals(640, vdPortrait.width)
        assertEquals(1390, vdPortrait.height)

        val uvPortrait = LiteMirroringProtocol.ViewfinderCropPolicy.computeSquareCropUv(1208, 2624)
        assertEquals(0f, uvPortrait.uMin, 0.0001f)
        assertEquals(1f, uvPortrait.uMax, 0.0001f)
        assertTrue(uvPortrait.vMax > uvPortrait.vMin)
        assertEquals(1208f / 2624f, uvPortrait.vMax - uvPortrait.vMin, 0.001f)

        // Center tap (320, 320) on 640x640 maps to horizontal center (604) and 47.5% height (1246).
        val centerTap = LiteMirroringProtocol.ViewfinderCropPolicy.mapWatchTouchToDisplayPx(
            touchX = 320.0,
            touchY = 320.0,
            previewWidth = 640,
            previewHeight = 640,
            displayWidth = 1208,
            displayHeight = 2624,
        )
        assertEquals(604, centerTap.xPx)
        assertEquals(1246, centerTap.yPx)

        // Xiaomi MIX Flip cover display: 976 x 596 (landscape-wide).
        val vdCover = LiteMirroringProtocol.ViewfinderCropPolicy.computeVirtualDisplaySize(976, 596)
        assertEquals(1048, vdCover.width)
        assertEquals(640, vdCover.height)

        val coverCenterTap = LiteMirroringProtocol.ViewfinderCropPolicy.mapWatchTouchToDisplayPx(
            touchX = 320.0,
            touchY = 320.0,
            previewWidth = 640,
            previewHeight = 640,
            displayWidth = 976,
            displayHeight = 596,
        )
        assertEquals(488, coverCenterTap.xPx)
        assertEquals(298, coverCenterTap.yPx)
    }
}
