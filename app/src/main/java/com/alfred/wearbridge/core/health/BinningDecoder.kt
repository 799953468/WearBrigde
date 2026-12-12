package com.alfred.wearbridge.core.health

import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import kotlin.math.roundToInt

/** One decoded binning sample from Samsung Health's gzip(JSON) binning blob. */
data class BinningSample(
    val startMs: Long,
    val value: Long,
    val rawValue: Double,
)

/**
 * Pure JVM-testable decoder for Samsung Health binning blobs (`gzip(JSON array)` or base64-encoded
 * gzip). Uses JDK `java.util.Base64` + a minimal JSON scanner so local unit tests run without
 * `android.util.Base64` or `org.json` runtime stubs.
 */
object BinningDecoder {

    fun decodeBase64Gzip(
        base64: String?,
        valueKey: String,
        fallbackStartMs: Long,
    ): List<BinningSample> {
        if (base64.isNullOrBlank()) return emptyList()
        val gz = try {
            Base64.getMimeDecoder().decode(base64)
        } catch (_: Throwable) {
            return emptyList()
        }
        return decodeGzip(gz, valueKey, fallbackStartMs)
    }

    fun decodeGzip(
        gz: ByteArray?,
        valueKey: String,
        fallbackStartMs: Long,
    ): List<BinningSample> {
        if (gz == null || gz.isEmpty()) return emptyList()
        val json = try {
            GZIPInputStream(ByteArrayInputStream(gz))
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
        } catch (_: Throwable) {
            return emptyList()
        }
        return decodeJsonArray(json, valueKey, fallbackStartMs)
    }

    /**
     * Parses a JSON array of objects such as `[{"heart_rate":117.0,"start_time":1795938180000}]`.
     * Malformed inputs safely return an empty list.
     */
    fun decodeJsonArray(
        json: String,
        valueKey: String,
        fallbackStartMs: Long,
    ): List<BinningSample> {
        if (json.isBlank()) return emptyList()
        return try {
            Scanner(json).parseSampleArray(valueKey, fallbackStartMs)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private class Scanner(private val text: String) {
        private var pos = 0

        fun parseSampleArray(valueKey: String, fallbackStartMs: Long): List<BinningSample> {
            skipWhitespace()
            expect('[')
            val out = ArrayList<BinningSample>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return out
            }
            while (true) {
                skipWhitespace()
                val sample = parseObject(valueKey, fallbackStartMs)
                if (sample != null) out.add(sample)
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return out
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseObject(valueKey: String, fallbackStartMs: Long): BinningSample? {
            expect('{')
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return null
            }
            var startMs = fallbackStartMs
            var value = Double.NaN
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(':')
                skipWhitespace()
                when (key) {
                    "start_time" -> {
                        val num = readNumberOrSkip()
                        if (num != null && !num.isNaN()) startMs = num.toLong()
                    }
                    valueKey -> {
                        val num = readNumberOrSkip()
                        if (num != null) value = num
                    }
                    else -> skipValue()
                }
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return if (value.isNaN() || value.isInfinite()) {
                            null
                        } else {
                            BinningSample(
                                startMs = startMs,
                                value = value.roundToInt().toLong(),
                                rawValue = value,
                            )
                        }
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun readNumberOrSkip(): Double? {
            val ch = peek() ?: throw IllegalArgumentException("Unexpected EOF")
            if (ch == '-' || ch in '0'..'9') {
                return readNumberToken().toDoubleOrNull()
            }
            if (ch == '"') {
                return readString().toDoubleOrNull()
            }
            skipValue()
            return null
        }

        private fun readNumberToken(): String {
            val start = pos
            if (peek() == '-') pos++
            while (pos < text.length && text[pos] in "0123456789.eE+-") {
                pos++
            }
            return text.substring(start, pos)
        }

        private fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < text.length) {
                val c = text[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= text.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = text[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) {
                                    throw IllegalArgumentException("Short unicode escape")
                                }
                                val code = text.substring(pos, pos + 4).toInt(16)
                                pos += 4
                                sb.append(code.toChar())
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun skipValue() {
            skipWhitespace()
            when (val c = peek() ?: throw IllegalArgumentException("Unexpected EOF")) {
                '"' -> readString()
                '{' -> skipComposite('{', '}')
                '[' -> skipComposite('[', ']')
                '-', in '0'..'9' -> readNumberToken()
                't' -> expectLiteral("true")
                'f' -> expectLiteral("false")
                'n' -> expectLiteral("null")
                else -> throw IllegalArgumentException("Unexpected char '$c' at $pos")
            }
        }

        private fun skipComposite(open: Char, close: Char) {
            expect(open)
            var depth = 1
            while (pos < text.length && depth > 0) {
                when (text[pos]) {
                    '"' -> readString()
                    open -> {
                        depth++
                        pos++
                    }
                    close -> {
                        depth--
                        pos++
                    }
                    else -> pos++
                }
            }
            if (depth != 0) throw IllegalArgumentException("Unterminated '$open'")
        }

        private fun expectLiteral(literal: String) {
            if (!text.startsWith(literal, pos)) {
                throw IllegalArgumentException("Expected $literal at $pos")
            }
            pos += literal.length
        }

        private fun expect(expected: Char) {
            if (pos >= text.length || text[pos] != expected) {
                throw IllegalArgumentException("Expected '$expected' at $pos")
            }
            pos++
        }

        private fun peek(): Char? = if (pos < text.length) text[pos] else null

        private fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }
    }
}
