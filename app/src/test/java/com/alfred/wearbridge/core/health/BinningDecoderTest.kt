package com.alfred.wearbridge.core.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream

class BinningDecoderTest {

    private fun gzip(text: String): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return baos.toByteArray()
    }

    @Test
    fun decodesGzippedHeartRateAndSpo2Binning() {
        val json = """
            [
              {"heart_rate": 72.4, "start_time": 1700000000000, "meta": {"nested": [1, 2, "a\"b"]}},
              {"heart_rate": 117.6, "start_time": 1700000060000},
              {"other_key": 99, "start_time": 1700000120000}
            ]
        """.trimIndent()

        val samples = BinningDecoder.decodeGzip(gzip(json), "heart_rate", fallbackStartMs = 999L)
        assertEquals(2, samples.size)
        assertEquals(BinningSample(1700000000000L, 72L, 72.4), samples[0])
        assertEquals(BinningSample(1700000060000L, 118L, 117.6), samples[1])
    }

    @Test
    fun decodesBase64GzipAndAppliesFallbackStartTime() {
        val json = """[{"spo2": 96}, {"spo2": null, "start_time": 12345}, {"spo2": 98.2, "start_time": 1700000300000}]"""
        val b64 = Base64.getEncoder().encodeToString(gzip(json))

        val samples = BinningDecoder.decodeBase64Gzip(b64, "spo2", fallbackStartMs = 1700000000000L)
        assertEquals(2, samples.size)
        assertEquals(1700000000000L, samples[0].startMs)
        assertEquals(96L, samples[0].value)
        assertEquals(1700000300000L, samples[1].startMs)
        assertEquals(98L, samples[1].value)
    }

    @Test
    fun malformedOrEmptyInputsReturnEmptySafely() {
        assertTrue(BinningDecoder.decodeGzip(null, "heart_rate", 0L).isEmpty())
        assertTrue(BinningDecoder.decodeGzip(byteArrayOf(1, 2, 3), "heart_rate", 0L).isEmpty())
        assertTrue(BinningDecoder.decodeBase64Gzip("not-valid-base64!!!", "spo2", 0L).isEmpty())
        assertTrue(BinningDecoder.decodeJsonArray("not json", "sdnn", 0L).isEmpty())
        assertTrue(BinningDecoder.decodeJsonArray("[]", "sdnn", 0L).isEmpty())
    }
}
