package com.verbatim.recorder.audio

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Pure PCM helpers (no Android dependencies, unit-tested). All PCM is 16-bit little-endian. */
object PcmMath {
    const val PEAKS_PER_SECOND = 20

    fun wavHeader(dataLen: Long, rate: Int, channels: Int): ByteArray {
        val len = dataLen.coerceAtMost(0xFFFFFFFFL - 36)
        val bb = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt((36 + len).toInt())
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16)
        bb.putShort(1)
        bb.putShort(channels.toShort())
        bb.putInt(rate)
        bb.putInt(rate * channels * 2)
        bb.putShort((channels * 2).toShort())
        bb.putShort(16)
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(len.toInt())
        return bb.array()
    }

    fun durationMs(bytes: Long, rate: Int, channels: Int): Long =
        if (rate <= 0 || channels <= 0) 0 else bytes * 1000 / (rate.toLong() * channels * 2)

    fun msToByte(ms: Long, rate: Int, channels: Int): Long {
        val frame = channels * 2L
        return ms * rate / 1000 * frame
    }

    /** One byte (0..255) per 1/20 s: the loudest sample in that window. */
    fun computePeaks(pcm: File, rate: Int, channels: Int): ByteArray {
        val windowSamples = (rate * channels / PEAKS_PER_SECOND).coerceAtLeast(1)
        val out = java.io.ByteArrayOutputStream()
        BufferedInputStream(FileInputStream(pcm), 256 * 1024).use { ins ->
            val buf = ByteArray(windowSamples * 2)
            while (true) {
                val n = readFully(ins, buf, buf.size)
                if (n < 2) break
                var peak = 0
                var i = 0
                while (i + 1 < n) {
                    val s = (buf[i].toInt() and 0xff) or (buf[i + 1].toInt() shl 8)
                    val a = abs(s.toShort().toInt())
                    if (a > peak) peak = a
                    i += 2
                }
                out.write((peak * 255 / 32768).coerceIn(0, 255))
                if (n < buf.size) break
            }
        }
        return out.toByteArray()
    }

    fun readFully(ins: InputStream, buf: ByteArray, want: Int): Int {
        var total = 0
        while (total < want) {
            val n = ins.read(buf, total, want - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    /**
     * Streams interleaved PCM at any rate/channel count into 16 kHz mono (what speech
     * recognisers want). Box-filter downsampling: averages every source frame that falls
     * into each output sample, which doubles as a cheap anti-alias filter.
     */
    fun toMono16k(ins: InputStream, out: OutputStream, rate: Int, channels: Int, target: Int = 16000) {
        val inBuf = ByteArray(8192 * channels)
        val outBuf = ByteArray(8192)
        var outPos = 0
        var acc = 0L
        var cnt = 0
        var srcIdx = 0L
        var outIdx = 0L
        val frameBytes = 2 * channels
        var carry = ByteArray(0)
        while (true) {
            val n = ins.read(inBuf)
            if (n < 0) break
            val data = if (carry.isEmpty()) inBuf.copyOf(n) else carry + inBuf.copyOf(n)
            val usable = data.size / frameBytes * frameBytes
            carry = data.copyOfRange(usable, data.size)
            var i = 0
            while (i < usable) {
                var sum = 0
                for (c in 0 until channels) {
                    val o = i + c * 2
                    sum += ((data[o].toInt() and 0xff) or (data[o + 1].toInt() shl 8)).toShort().toInt()
                }
                acc += sum / channels
                cnt++
                srcIdx++
                if (srcIdx * target >= (outIdx + 1) * rate) {
                    val v = (acc / cnt).toInt().coerceIn(-32768, 32767)
                    outBuf[outPos++] = (v and 0xff).toByte()
                    outBuf[outPos++] = ((v shr 8) and 0xff).toByte()
                    if (outPos == outBuf.size) { out.write(outBuf, 0, outPos); outPos = 0 }
                    acc = 0; cnt = 0; outIdx++
                }
                i += frameBytes
            }
        }
        if (outPos > 0) out.write(outBuf, 0, outPos)
        out.flush()
    }
}
