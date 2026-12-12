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

    /** Streams interleaved PCM at any rate/channel count into 16 kHz mono (what speech recognisers want). */
    fun toMono16k(ins: InputStream, out: OutputStream, rate: Int, channels: Int, target: Int = 16000) {
        val rs = MonoResampler(rate, channels, target)
        val inBuf = ByteArray(16384 * channels)
        val shorts = ShortArray(8192 * channels)
        var carry = ByteArray(0)
        while (true) {
            val n = ins.read(inBuf)
            if (n < 0) break
            val data = if (carry.isEmpty()) inBuf.copyOf(n) else carry + inBuf.copyOf(n)
            val usable = data.size / 2 * 2
            carry = data.copyOfRange(usable, data.size)
            var off = 0
            while (off < usable) {
                val cnt = minOf(shorts.size, (usable - off) / 2)
                for (i in 0 until cnt) {
                    val o = off + i * 2
                    shorts[i] = ((data[o].toInt() and 0xff) or (data[o + 1].toInt() shl 8)).toShort()
                }
                val bytes = rs.process(shorts, cnt)
                if (bytes.isNotEmpty()) out.write(bytes)
                off += cnt * 2
            }
        }
        out.flush()
    }

}

/** Finds long quiet stretches from waveform peaks (20 per second), for skip-silence playback. */
object Silence {
    fun ranges(peaks: ByteArray, minSilenceMs: Long = 1200, marginMs: Long = 250): List<LongRange> {
        if (peaks.size < 10) return emptyList()
        val values = IntArray(peaks.size) { peaks[it].toInt() and 0xff }
        val sorted = values.sorted()
        val floor = sorted[(sorted.size * 0.15).toInt()]
        val threshold = maxOf(floor * 2, 6)
        val msPer = 1000L / PcmMath.PEAKS_PER_SECOND
        val out = mutableListOf<LongRange>()
        var start = -1
        for (i in 0..values.size) {
            val quiet = i < values.size && values[i] <= threshold
            if (quiet && start < 0) start = i
            if (!quiet && start >= 0) {
                val s = start * msPer + marginMs
                val e = i * msPer - marginMs
                if (e - s >= minSilenceMs - 2 * marginMs && e > s) out += s..e
                start = -1
            }
        }
        return out
    }
}

/**
 * Streaming downmix + box-filter resampler to mono 16-bit at [target] Hz. Stateful, so it
 * can be fed arbitrary chunks (the live capture loop or a file). Sample boundaries that
 * straddle calls (a stereo frame split in two) are carried over.
 */
class MonoResampler(private val rate: Int, private val channels: Int, private val target: Int = 16000) {
    private var acc = 0L
    private var cnt = 0
    private var srcIdx = 0L
    private var outIdx = 0L
    private var chanSum = 0
    private var chanPos = 0

    fun process(samples: ShortArray, n: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(n / channels * target / rate * 2 + 8)
        for (i in 0 until n) {
            chanSum += samples[i].toInt()
            chanPos++
            if (chanPos < channels) continue
            acc += chanSum / channels
            chanSum = 0; chanPos = 0
            cnt++
            srcIdx++
            if (srcIdx * target >= (outIdx + 1) * rate) {
                val v = (acc / cnt).toInt().coerceIn(-32768, 32767)
                out.write(v and 0xff)
                out.write((v shr 8) and 0xff)
                acc = 0; cnt = 0; outIdx++
            }
        }
        return out.toByteArray()
    }
}

/** Energy-based voice activity detection over 16 kHz mono PCM, used to cut speech into timestamped chunks. */
object Vad {
    const val FRAME_MS = 30
    private const val FRAME = 16000 * FRAME_MS / 1000 // 480 samples

    fun frameEnergies(ins: InputStream): FloatArray {
        val out = ArrayList<Float>()
        val buf = ByteArray(FRAME * 2)
        while (true) {
            val n = PcmMath.readFully(ins, buf, buf.size)
            if (n < 2) break
            var sum = 0.0
            val samples = n / 2
            for (i in 0 until samples) {
                val s = ((buf[2 * i].toInt() and 0xff) or (buf[2 * i + 1].toInt() shl 8)).toShort().toInt()
                sum += s.toDouble() * s
            }
            out += kotlin.math.sqrt(sum / samples).toFloat()
            if (n < buf.size) break
        }
        return out.toFloatArray()
    }

    fun threshold(energies: FloatArray): Float {
        if (energies.isEmpty()) return 150f
        val sorted = energies.sorted()
        val floor = sorted[(sorted.size * 0.2).toInt().coerceAtMost(sorted.size - 1)]
        val median = sorted[sorted.size / 2]
        // min() keeps continuous speech (no quiet frames to learn the floor from) detectable
        return maxOf(minOf(floor * 2.5f, median * 0.6f), 120f)
    }

    /** Speech regions in ms, split at pauses and never longer than [maxChunkMs]. */
    fun chunks(
        energies: FloatArray,
        maxChunkMs: Long = 20_000,
        minSilenceMs: Long = 500,
        padMs: Long = 200,
        minChunkMs: Long = 400,
    ): List<LongRange> {
        if (energies.isEmpty()) return emptyList()
        val thr = threshold(energies)
        val minSilence = (minSilenceMs / FRAME_MS).toInt()
        val maxFrames = (maxChunkMs / FRAME_MS).toInt()
        val raw = mutableListOf<IntRange>()
        var start = -1
        var silent = 0
        var i = 0
        while (i < energies.size) {
            val speech = energies[i] > thr
            if (start < 0) {
                if (speech) { start = i; silent = 0 }
            } else {
                silent = if (speech) 0 else silent + 1
                val len = i - start
                if (silent >= minSilence) {
                    raw += start..(i - silent)
                    start = -1
                } else if (len >= maxFrames) {
                    // Split at the quietest frame in the last 3 s
                    val from = maxOf(start + 1, i - 100)
                    var cut = from
                    for (k in from..i) if (energies[k] < energies[cut]) cut = k
                    raw += start..cut
                    start = cut + 1
                    silent = 0
                }
            }
            i++
        }
        if (start >= 0) raw += start..(energies.size - 1)
        val pad = padMs / FRAME_MS
        val total = energies.size.toLong() * FRAME_MS
        val merged = mutableListOf<LongRange>()
        for (r in raw) {
            val s = ((r.first - pad) * FRAME_MS).coerceAtLeast(0)
            val e = ((r.last + 1 + pad) * FRAME_MS).coerceAtMost(total)
            if (e - s < minChunkMs) continue
            val last = merged.lastOrNull()
            if (last != null && s <= last.last && (e - last.first) <= maxChunkMs + 2 * padMs) merged[merged.size - 1] = last.first..e
            else merged += if (last != null && s < last.last) last.last..e else s..e
        }
        return merged
    }
}
