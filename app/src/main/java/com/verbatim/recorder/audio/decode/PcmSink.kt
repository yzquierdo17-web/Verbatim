package com.verbatim.recorder.audio.decode

import java.io.OutputStream
import kotlin.math.roundToInt

/** Thrown when a file isn't one of the formats Verbatim's own decoders handle. */
class UnsupportedAudioException(message: String) : Exception(message)

/** What came out of a decode: the PCM written is always 16-bit little-endian, interleaved. */
data class DecodeResult(
    val rate: Int,
    val channels: Int,
    /** Channels in the source before downmixing to stereo. */
    val sourceChannels: Int,
    /** Short codec name for logs and UI, e.g. "ALAC", "IMA ADPCM". */
    val codec: String,
    /** True when the source held full-quality audio (PCM ≥16-bit, float, lossless codecs). */
    val lossless: Boolean,
)

/**
 * Collects decoded samples of any depth and writes them as 16-bit PCM.
 * Sources with more than two channels are folded down to stereo (WAV channel order assumed).
 */
class PcmSink(private val out: OutputStream, val sourceChannels: Int) {
    val channels = if (sourceChannels >= 2) 2 else 1
    private var bytes = ByteArray(64 * 1024)
    private var fill = 0
    var frames = 0L
        private set

    private fun put(v: Int) {
        if (fill + 2 > bytes.size) flushBuffer()
        bytes[fill++] = v.toByte()
        bytes[fill++] = (v shr 8).toByte()
    }

    private fun flushBuffer() {
        out.write(bytes, 0, fill)
        fill = 0
    }

    fun flush() {
        flushBuffer()
        out.flush()
    }

    /** Interleaved integer samples, each a signed [bits]-bit value (1..32). */
    fun ints(buf: IntArray, frameCount: Int, bits: Int) {
        val ch = sourceChannels
        if (ch <= 2) {
            for (i in 0 until frameCount * ch) put(to16(buf[i], bits))
        } else {
            val tmp = FloatArray(ch)
            val scale = 1.0 / (1L shl (bits - 1)).toDouble()
            for (f in 0 until frameCount) {
                for (c in 0 until ch) tmp[c] = (buf[f * ch + c] * scale).toFloat()
                downmix(tmp)
            }
        }
        frames += frameCount
    }

    /** Interleaved float samples in -1..1. */
    fun floats(buf: FloatArray, frameCount: Int) {
        val ch = sourceChannels
        if (ch <= 2) {
            for (i in 0 until frameCount * ch) put(f16(buf[i]))
        } else {
            val tmp = FloatArray(ch)
            for (f in 0 until frameCount) {
                for (c in 0 until ch) tmp[c] = buf[f * ch + c]
                downmix(tmp)
            }
        }
        frames += frameCount
    }

    /** One frame of 3+ channels (FL, FR, FC, LFE, BL, BR, SL, SR order) to stereo. */
    private fun downmix(s: FloatArray) {
        val n = s.size
        val c = if (n >= 3) s[2] else 0f
        var l = s[0] + 0.707f * c
        var r = s[1] + 0.707f * c
        if (n >= 5) { l += 0.707f * s[4]; if (n >= 6) r += 0.707f * s[5] }
        if (n >= 8) { l += 0.707f * s[6]; r += 0.707f * s[7] }
        val norm = 1f / (1f + 0.707f + (if (n >= 5) 0.707f else 0f) + (if (n >= 8) 0.707f else 0f))
        put(f16(l * norm)); put(f16(r * norm))
    }

    companion object {
        fun to16(v: Int, bits: Int): Int = when {
            bits == 16 -> v
            bits > 16 -> {
                val sh = bits - 16
                ((v.toLong() + (1L shl (sh - 1))) shr sh).toInt().coerceIn(-32768, 32767)
            }
            else -> v shl (16 - bits)
        }

        fun f16(f: Float): Int = if (f.isNaN()) 0 else (f * 32768f).roundToInt().coerceIn(-32768, 32767)
    }
}

/** G.711 μ-law and A-law to 16-bit linear. */
object G711 {
    val ULAW = IntArray(256) { i ->
        val u = i.inv() and 0xff
        var t = ((u and 0x0F) shl 3) + 0x84
        t = t shl ((u and 0x70) shr 4)
        if (u and 0x80 != 0) 0x84 - t else t - 0x84
    }
    val ALAW = IntArray(256) { i ->
        val a = i xor 0x55
        var t = (a and 0x0F) shl 4
        val seg = (a and 0x70) shr 4
        when (seg) {
            0 -> t += 8
            1 -> t += 0x108
            else -> { t += 0x108; t = t shl (seg - 1) }
        }
        if (a and 0x80 != 0) t else -t
    }
}

/** IMA ADPCM (DVI, WAV and Apple IMA4 flavours) and Microsoft ADPCM nibble decoders. */
object Adpcm {
    val IMA_STEP = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107,
        118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963,
        1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894,
        6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
    )
    private val IMA_INDEX = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8)

    class Ima(var predictor: Int = 0, var index: Int = 0) {
        fun nibble(n: Int): Int {
            val step = IMA_STEP[index]
            index = (index + IMA_INDEX[n]).coerceIn(0, 88)
            var diff = step shr 3
            if (n and 4 != 0) diff += step
            if (n and 2 != 0) diff += step shr 1
            if (n and 1 != 0) diff += step shr 2
            predictor = (if (n and 8 != 0) predictor - diff else predictor + diff).coerceIn(-32768, 32767)
            return predictor
        }

        /** The exact-arithmetic step used by Microsoft/DVI IMA in WAV files. */
        fun nibbleWav(n: Int): Int {
            val step = IMA_STEP[index]
            index = (index + IMA_INDEX[n]).coerceIn(0, 88)
            val diff = ((2 * (n and 7) + 1) * step) shr 3
            predictor = (if (n and 8 != 0) predictor - diff else predictor + diff).coerceIn(-32768, 32767)
            return predictor
        }
    }

    private val MS_ADAPT = intArrayOf(230, 230, 230, 230, 307, 409, 512, 614, 768, 614, 512, 409, 307, 230, 230, 230)
    val MS_COEF1 = intArrayOf(256, 512, 0, 192, 240, 460, 392)
    val MS_COEF2 = intArrayOf(0, -256, 0, 64, 0, -208, -232)

    class Ms(var coef1: Int = 256, var coef2: Int = 0, var delta: Int = 16, var s1: Int = 0, var s2: Int = 0) {
        fun nibble(n: Int): Int {
            var p = (s1 * coef1 + s2 * coef2) / 256
            p += (if (n and 8 != 0) n - 16 else n) * delta
            s2 = s1
            s1 = p.coerceIn(-32768, 32767)
            delta = ((MS_ADAPT[n] * delta) shr 8).coerceIn(16, Int.MAX_VALUE / 768)
            return s1
        }
    }

    /**
     * One Apple IMA4 packet (34 bytes → 64 samples). Mirrors QuickTime's rule of keeping the
     * running predictor unless the packet header disagrees by more than its stored precision.
     */
    fun ima4Packet(src: ByteArray, off: Int, st: Ima, out: IntArray, outOff: Int, stride: Int) {
        val header = ((src[off].toInt() and 0xff) shl 8 or (src[off + 1].toInt() and 0xff)).toShort().toInt()
        val idx = header and 0x7F
        val pred = header and 0x7F.inv()
        if (st.index != idx || kotlin.math.abs(pred - st.predictor) > 0x7f) { st.index = idx.coerceAtMost(88); st.predictor = pred }
        var o = outOff
        for (i in 0 until 32) {
            val b = src[off + 2 + i].toInt() and 0xff
            out[o] = st.nibble(b and 0x0F); o += stride
            out[o] = st.nibble(b shr 4); o += stride
        }
    }
}
