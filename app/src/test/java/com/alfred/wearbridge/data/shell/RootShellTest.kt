package com.alfred.wearbridge.data.shell

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException

class RootShellTest {

    @Test
    fun drainStreamSafely_swallowsStreamClosedAndInterruptedIo() {
        val closedStream = object : InputStream() {
            override fun read(): Int {
                throw IOException("Stream closed")
            }
        }
        val out1 = StringBuffer()
        RootShell.drainStreamSafely(closedStream, out1)
        assertEquals("", out1.toString())

        val interruptedStream = object : InputStream() {
            private val firstLine = "hello\n".toByteArray(Charsets.UTF_8)
            private var index = 0

            override fun read(): Int {
                if (index < firstLine.size) {
                    return firstLine[index++].toInt()
                }
                throw InterruptedIOException("read interrupted by close() on another thread")
            }
        }
        val out2 = StringBuffer()
        RootShell.drainStreamSafely(interruptedStream, out2)
        assertEquals("hello\n", out2.toString())
    }
}
