package com.alfred.wearbridge.core.health

/**
 * Lightweight, zero-dependency pure-JVM JSON parser and writer.
 * Enables full round-trip unit testing of [HealthQueueCodec] and [WorkoutMapper] on JVM without
 * Android `org.json` runtime stubs, while avoiding DOM overhead on-device.
 */
internal object PureJson {

    private const val MAX_DEPTH = 64

    fun parse(json: String): Any? = Parser(json).parseRoot()

    fun appendString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (c in value) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) {
                    sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append('"')
    }

    fun appendKey(sb: StringBuilder, key: String, first: Boolean = false) {
        if (!first) sb.append(',')
        appendString(sb, key)
        sb.append(':')
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun parseRoot(): Any? {
            skipWs()
            val v = parseValue(depth = 0)
            skipWs()
            if (pos != text.length) {
                throw IllegalArgumentException("Unexpected trailing character '${text[pos]}' at $pos")
            }
            return v
        }

        private fun parseValue(depth: Int = 0): Any? {
            if (depth > MAX_DEPTH) {
                throw IllegalArgumentException("JSON nesting too deep")
            }
            skipWs()
            return when (val ch = peek() ?: throw IllegalArgumentException("Unexpected EOF")) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> parseString()
                '-', in '0'..'9' -> parseNumber()
                't' -> {
                    expectLiteral("true")
                    true
                }
                'f' -> {
                    expectLiteral("false")
                    false
                }
                'n' -> {
                    expectLiteral("null")
                    null
                }
                else -> throw IllegalArgumentException("Unexpected char '$ch' at $pos")
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                expect(':')
                val value = parseValue(depth)
                map[key] = value
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWs()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue(depth))
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseString(): String {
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
                                sb.append(text.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek() == '-') pos++
            var isFloat = false
            while (pos < text.length) {
                val c = text[pos]
                if (c in '0'..'9') {
                    pos++
                } else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                    isFloat = true
                    pos++
                } else {
                    break
                }
            }
            val token = text.substring(start, pos)
            return if (isFloat) {
                token.toDouble()
            } else {
                token.toLongOrNull() ?: token.toDouble()
            }
        }

        private fun expectLiteral(lit: String) {
            if (!text.startsWith(lit, pos)) {
                throw IllegalArgumentException("Expected $lit at $pos")
            }
            pos += lit.length
        }

        private fun expect(expected: Char) {
            if (pos >= text.length || text[pos] != expected) {
                throw IllegalArgumentException("Expected '$expected' at $pos")
            }
            pos++
        }

        private fun peek(): Char? = if (pos < text.length) text[pos] else null

        private fun skipWs() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }
    }
}
