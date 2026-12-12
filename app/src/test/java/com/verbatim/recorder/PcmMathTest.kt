package com.verbatim.recorder

import com.verbatim.recorder.audio.PcmMath
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PcmMathTest {
    @Test
    fun wavHeaderFields() {
        val h = ByteBuffer.wrap(PcmMath.wavHeader(96000, 48000, 1)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(h.array(), 0, 4))
        assertEquals(36 + 96000, h.getInt(4))
        assertEquals(1, h.getShort(22).toInt())
        assertEquals(48000, h.getInt(24))
        assertEquals(96000, h.getInt(28))
        assertEquals(96000, h.getInt(40))
    }

    @Test
    fun durationMath() {
        assertEquals(1000, PcmMath.durationMs(96000, 48000, 1))
        assertEquals(500, PcmMath.durationMs(96000, 48000, 2))
        assertEquals(96000, PcmMath.msToByte(1000, 48000, 1))
    }

    @Test
    fun downmixesStereo48kTo16kMono() {
        val frames = 48000 // 1 s
        val bb = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames) { bb.putShort(1000); bb.putShort(3000) }
        val out = ByteArrayOutputStream()
        PcmMath.toMono16k(ByteArrayInputStream(bb.array()), out, 48000, 2)
        val res = ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(16000 * 2, out.size())
        assertEquals(2000, res.getShort(0).toInt())
    }

    @Test
    fun peaksOnePerTwentiethSecond() {
        val f = File.createTempFile("peaks", ".pcm")
        val bb = ByteBuffer.allocate(16000 * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(16000) { i -> bb.putShort(if (i < 800) 16384 else 0) }
        f.writeBytes(bb.array())
        val p = PcmMath.computePeaks(f, 16000, 1)
        f.delete()
        assertEquals(20, p.size)
        assertEquals(127, p[0].toInt() and 0xff)
        assertEquals(0, p[1].toInt())
    }
}
