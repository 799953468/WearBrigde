package com.alfred.wearbridge.core.camera

/**
 * Pure-JVM ISO/IEC 14496-3 AudioSpecificConfig parser and 7-byte ADTS header encoder.
 *
 * Used to losslessly unwrap Samsung Galaxy Watch `.m4a` (`audio/mp4`, AAC-LC inside MP4/3GP)
 * recordings into raw ADTS `.aac` (`audio/aac` / `audio/aac-adts`) streams with zero re-encoding
 * so OEM recorders that exclude `audio/mp4` from speech-to-text / AI summary whitelists (such as
 * ColorOS Sound Recorder) can transcribe them natively.
 */
object AdtsHeaderCodec {

    const val ADTS_HEADER_SIZE = 7
    const val MAX_ADTS_FRAME_LENGTH = 0x1FFF
    const val MAX_RAW_FRAME_LENGTH = MAX_ADTS_FRAME_LENGTH - ADTS_HEADER_SIZE

    /** Standard MPEG-4 AAC object types representable in the 2-bit ADTS `profile` field (1..4). */
    const val AAC_OBJECT_TYPE_LC = 2

    private val SAMPLING_FREQUENCIES: IntArray = intArrayOf(
        96_000,
        88_200,
        64_000,
        48_000,
        44_100,
        32_000,
        24_000,
        22_050,
        16_000,
        12_000,
        11_025,
        8_000,
        7_350,
    )

    data class AacConfig(
        val audioObjectType: Int,
        val sampleRateIndex: Int,
        val channelConfig: Int,
    )

    /** Returns the 4-bit MPEG-4 sampling frequency index (0..12), or `-1` if unsupported. */
    fun samplingFrequencyIndex(sampleRateHz: Int): Int =
        SAMPLING_FREQUENCIES.indexOf(sampleRateHz)

    /**
     * Parses the 2-byte `csd-0` MPEG-4 AudioSpecificConfig (`5b objectType | 4b freqIdx | 4b ch`).
     *
     * Returns `null` for unsupported profiles (e.g. SBR/PS/USAC with objectType outside 1..4),
     * explicit sample rates (`freqIdx == 15`), or unsupported channel configurations (outside 1..7).
     */
    fun parseAudioSpecificConfig(csd0: ByteArray): AacConfig? {
        if (csd0.size < 2) return null
        val b0 = csd0[0].toInt() and 0xFF
        val b1 = csd0[1].toInt() and 0xFF
        val objectType = (b0 ushr 3) and 0x1F
        val sampleRateIndex = ((b0 and 0x07) shl 1) or ((b1 ushr 7) and 0x01)
        val channelConfig = (b1 ushr 3) and 0x0F
        if (objectType !in 1..4) return null
        if (sampleRateIndex !in SAMPLING_FREQUENCIES.indices) return null
        if (channelConfig !in 1..7) return null
        return AacConfig(
            audioObjectType = objectType,
            sampleRateIndex = sampleRateIndex,
            channelConfig = channelConfig,
        )
    }

    /** Fallback builder from Android `MediaFormat` integers when `csd-0` is missing. */
    fun fromTrackParameters(
        sampleRateHz: Int,
        channelCount: Int,
        aacProfile: Int = AAC_OBJECT_TYPE_LC,
    ): AacConfig? {
        val freqIdx = samplingFrequencyIndex(sampleRateHz)
        if (freqIdx < 0) return null
        if (aacProfile !in 1..4) return null
        // ISO/IEC 14496-3 Table 1.19: 1..6 map 1:1, 8 channels (7.1) maps to channelConfig 7.
        val channelConfig = when (channelCount) {
            in 1..6 -> channelCount
            8 -> 7
            else -> return null
        }
        return AacConfig(
            audioObjectType = aacProfile,
            sampleRateIndex = freqIdx,
            channelConfig = channelConfig,
        )
    }

    /**
     * Encodes a standard 7-byte MPEG-4 ADTS header (`protection_absent = 1`, no CRC) into [out]
     * starting at index 0. Returns `false` if [rawFrameLength] or [config] is out of range.
     */
    fun writeAdtsHeader(
        out: ByteArray,
        rawFrameLength: Int,
        config: AacConfig,
    ): Boolean {
        if (out.size < ADTS_HEADER_SIZE) return false
        if (rawFrameLength <= 0 || rawFrameLength > MAX_RAW_FRAME_LENGTH) return false
        if (config.audioObjectType !in 1..4) return false
        if (config.sampleRateIndex !in SAMPLING_FREQUENCIES.indices) return false
        if (config.channelConfig !in 1..7) return false

        val fullLength = rawFrameLength + ADTS_HEADER_SIZE
        val profileMinusOne = (config.audioObjectType - 1) and 0x03

        out[0] = 0xFF.toByte()
        out[1] = 0xF1.toByte()
        out[2] = ((profileMinusOne shl 6) or
            ((config.sampleRateIndex and 0x0F) shl 2) or
            ((config.channelConfig ushr 2) and 0x01)).toByte()
        out[3] = (((config.channelConfig and 0x03) shl 6) or
            ((fullLength ushr 11) and 0x03)).toByte()
        out[4] = ((fullLength ushr 3) and 0xFF).toByte()
        out[5] = (((fullLength and 0x07) shl 5) or 0x1F).toByte()
        out[6] = 0xFC.toByte()
        return true
    }

    /** Convenience allocation wrapper around [writeAdtsHeader] for tests and one-off callers. */
    fun buildAdtsHeader(rawFrameLength: Int, config: AacConfig): ByteArray? {
        val header = ByteArray(ADTS_HEADER_SIZE)
        return if (writeAdtsHeader(header, rawFrameLength, config)) header else null
    }
}
