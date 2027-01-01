package com.alfred.wearbridge.data.recorder

import com.alfred.wearbridge.core.camera.AdtsHeaderCodec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class M4aToAacAdtsRemuxerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun remuxReturnsFalseForMissingEmptyOrDirectoryInputsWithoutLeavingTempFiles() {
        val outDir = tempFolder.newFolder("out")
        val dest = File(outDir, "voice.aac")

        // Missing source
        assertFalse(M4aToAacAdtsRemuxer.remux(File(outDir, "missing.m4a"), dest))
        assertFalse(dest.exists())

        // Empty 0-byte source
        val emptySrc = tempFolder.newFile("empty.m4a")
        assertFalse(M4aToAacAdtsRemuxer.remux(emptySrc, dest))
        assertFalse(dest.exists())

        // Directory passed as source
        val dirSrc = tempFolder.newFolder("dir.m4a")
        assertFalse(M4aToAacAdtsRemuxer.remux(dirSrc, dest))
        assertFalse(dest.exists())

        // Zero stray temp files left behind
        assertTrue(outDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun adtsHeaderRejectsOversizedFramesAndInvalidAudioSpecificConfigs() {
        val validConfig = AdtsHeaderCodec.fromTrackParameters(
            sampleRateHz = 44100,
            channelCount = 1,
            aacProfile = AdtsHeaderCodec.AAC_OBJECT_TYPE_LC,
        )!!
        val header = ByteArray(AdtsHeaderCodec.ADTS_HEADER_SIZE)

        assertFalse(AdtsHeaderCodec.writeAdtsHeader(header, 0, validConfig))
        assertFalse(AdtsHeaderCodec.writeAdtsHeader(header, -10, validConfig))
        // 13-bit ADTS frame length limit is 8191 bytes total (including 7-byte header).
        assertFalse(AdtsHeaderCodec.writeAdtsHeader(header, 8185, validConfig))
        assertTrue(AdtsHeaderCodec.writeAdtsHeader(header, 8184, validConfig))

        assertTrue(AdtsHeaderCodec.parseAudioSpecificConfig(byteArrayOf()) == null)
        assertTrue(AdtsHeaderCodec.parseAudioSpecificConfig(byteArrayOf(0x11)) == null)
    }
}
