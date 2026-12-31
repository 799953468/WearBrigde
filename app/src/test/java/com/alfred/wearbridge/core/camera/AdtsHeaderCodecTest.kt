package com.alfred.wearbridge.core.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AdtsHeaderCodecTest {

    @Test
    fun parsesStandardAacLcAudioSpecificConfigAndRejectsUnsupportedConfigs() {
        // AAC-LC (2), 44100 Hz (index 4), mono (1): 00010 010 | 0 0001 000 = 0x12 0x08
        val watchMono = AdtsHeaderCodec.parseAudioSpecificConfig(byteArrayOf(0x12, 0x08))
        assertEquals(AdtsHeaderCodec.AacConfig(2, 4, 1), watchMono)

        // AAC-LC (2), 48000 Hz (index 3), stereo (2): 00010 001 | 1 0010 000 = 0x11 0x90
        val stereo48k = AdtsHeaderCodec.parseAudioSpecificConfig(byteArrayOf(0x11, 0x90.toByte()))
        assertEquals(AdtsHeaderCodec.AacConfig(2, 3, 2), stereo48k)

        // Too short, unsupported objectType (5 = SBR), or explicit sample rate (15) must return null.
        assertNull(AdtsHeaderCodec.parseAudioSpecificConfig(byteArrayOf(0x12)))
        assertNull(AdtsHeaderCodec.parseAudioSpecificConfig(byteArrayOf(0x2A, 0x08)))
        assertNull(AdtsHeaderCodec.parseAudioSpecificConfig(byteArrayOf(0x17, 0x88.toByte())))
        assertNull(AdtsHeaderCodec.parseAudioSpecificConfig(byteArrayOf(0x12, 0x00)))
    }

    @Test
    fun encodesStandardSevenByteAdtsHeaderForWatchAacLcFrame() {
        val config = AdtsHeaderCodec.fromTrackParameters(
            sampleRateHz = 44_100,
            channelCount = 1,
            aacProfile = AdtsHeaderCodec.AAC_OBJECT_TYPE_LC,
        )
        assertNotNull(config)
        assertEquals(AdtsHeaderCodec.AacConfig(2, 4, 1), config)

        // Raw AAC frame = 300 bytes -> full ADTS frame length = 307 = 0x133 = 0b00001_0011_0011
        val header = AdtsHeaderCodec.buildAdtsHeader(rawFrameLength = 300, config = config!!)
        assertNotNull(header)
        assertArrayEquals(
            byteArrayOf(
                0xFF.toByte(), // syncword[11:4]
                0xF1.toByte(), // syncword[3:0]=F, MPEG-4(0), layer(00), no-CRC(1)
                0x50.toByte(), // profile(01=LC), freqIdx(0100=44.1k), priv(0), ch[2](0)
                0x40.toByte(), // ch[1:0](01=mono), flags(0000), len[12:11](00)
                0x26.toByte(), // len[10:3] = (307 >> 3) = 38 = 0x26
                0x7F.toByte(), // len[2:0] = 3 (011 << 5 = 0x60) | 0x1F = 0x7F
                0xFC.toByte(), // buffer fullness lower 6 bits (111111) | 0 raw blocks
            ),
            header,
        )

        // Verify ISO/IEC 14496-3 Table 1.19 channel count mapping (8ch -> config 7; 7ch invalid).
        assertEquals(
            AdtsHeaderCodec.AacConfig(2, 3, 7),
            AdtsHeaderCodec.fromTrackParameters(sampleRateHz = 48_000, channelCount = 8),
        )
        assertNull(AdtsHeaderCodec.fromTrackParameters(sampleRateHz = 48_000, channelCount = 7))

        // Verify maximum frame length boundary and invalid frame sizes.
        assertNotNull(AdtsHeaderCodec.buildAdtsHeader(AdtsHeaderCodec.MAX_RAW_FRAME_LENGTH, config))
        assertNull(AdtsHeaderCodec.buildAdtsHeader(0, config))
        assertNull(AdtsHeaderCodec.buildAdtsHeader(-1, config))
        assertNull(AdtsHeaderCodec.buildAdtsHeader(AdtsHeaderCodec.MAX_RAW_FRAME_LENGTH + 1, config))
    }
}
