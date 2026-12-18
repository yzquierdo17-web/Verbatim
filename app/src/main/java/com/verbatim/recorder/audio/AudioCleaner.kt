package com.verbatim.recorder.audio

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Offline clean-up for speech recordings, in pure Kotlin (unit-tested):
 *  - Noise reduction: spectral gating against a noise profile learned from the quietest parts
 *  - Echo reduction: suppresses late reverberation (energy that lingers after speech)
 *  - Levelling: evens out quiet and loud voices, then a peak limiter
 * Works on 16-bit PCM files, any rate, mono or stereo (channels processed separately).
 */
object AudioCleaner {
    data class Options(val denoise: Boolean = true, val dereverb: Boolean = false, val level: Boolean = true)

    private const val N = 1024 // FFT size (~21 ms at 48 kHz)
    private const val HOP = N / 2

    // --- FFT (in-place, iterative radix-2) -------------------------------------------------

    fun fft(re: FloatArray, im: FloatArray, inverse: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = 2 * PI / len * (if (inverse) 1 else -1)
            val wr = cos(ang).toFloat()
            val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f
                var ci = 0f
                for (k in 0 until len / 2) {
                    val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k + len / 2] = re[i + k] - ar
                    im[i + k + len / 2] = im[i + k] - ai
                    re[i + k] += ar
                    im[i + k] += ai
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }

    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() } // Hann: 50% overlap sums to 1

    /** Learns the noise spectrum from the quietest ~10% of frames. */
    fun noiseProfile(x: FloatArray): FloatArray {
        val frames = (x.size - N) / HOP
        if (frames <= 0) return FloatArray(N / 2 + 1)
        val energy = FloatArray(frames) { f -> var e = 0f; for (i in 0 until N) { val v = x[f * HOP + i]; e += v * v }; e }
        val order = energy.indices.sortedBy { energy[it] }
        val pick = order.take(max(4, min(400, frames / 10)))
        val prof = FloatArray(N / 2 + 1)
        val re = FloatArray(N)
        val im = FloatArray(N)
        for (f in pick) {
            for (i in 0 until N) { re[i] = x[f * HOP + i] * window[i]; im[i] = 0f }
            fft(re, im, false)
            for (k in 0..N / 2) prof[k] += sqrt(re[k] * re[k] + im[k] * im[k])
        }
        for (k in prof.indices) prof[k] /= pick.size
        return prof
    }

    /**
     * Streaming STFT processor for one channel: feed any amount of audio, get the same
     * amount back (delayed by N samples; [finish] flushes the tail).
     */
    class SpectralStream(private val noise: FloatArray, private val opts: Options) {
        private val bins = N / 2 + 1
        private val inBuf = FloatArray(N)
        private var inFill = 0
        private val ola = FloatArray(N)
        private val re = FloatArray(N)
        private val im = FloatArray(N)
        private val gainPrev = FloatArray(bins) { 1f }
        private val history = Array(6) { FloatArray(bins) }
        private var h = 0
        private val floor = 0.12f // never fully mute a bin: avoids "musical noise"

        fun process(x: FloatArray, n: Int = x.size): FloatArray {
            // Buffered input from earlier calls can release up to one extra hop now
            val out = FloatArray(n + N)
            var outPos = 0
            var i = 0
            while (i < n) {
                val take = min(HOP, n - i).coerceAtMost(N - inFill)
                System.arraycopy(x, i, inBuf, inFill, take)
                inFill += take
                i += take
                if (inFill == N) {
                    frame()
                    // Emit the first HOP finished samples, shift everything by HOP
                    System.arraycopy(ola, 0, out, outPos, HOP)
                    outPos += HOP
                    System.arraycopy(ola, HOP, ola, 0, N - HOP)
                    java.util.Arrays.fill(ola, N - HOP, N, 0f)
                    System.arraycopy(inBuf, HOP, inBuf, 0, N - HOP)
                    inFill = N - HOP
                }
            }
            return out.copyOf(outPos)
        }

        private fun frame() {
            for (k in 0 until N) { re[k] = inBuf[k] * window[k]; im[k] = 0f }
            fft(re, im, false)
            val late = history[(h + 1) % history.size]
            val mags = FloatArray(bins)
            for (k in 0 until bins) {
                val mag = sqrt(re[k] * re[k] + im[k] * im[k]) + 1e-9f
                mags[k] = mag
                var g = 1f
                if (opts.denoise) g = min(g, max(floor, 1f - 1.6f * noise[k] / mag))
                if (opts.dereverb) g = min(g, max(0.3f, 1f - 0.55f * late[k] / mag))
                // Fast attack, slower release, so speech onsets stay crisp
                g = if (g > gainPrev[k]) 0.6f * g + 0.4f * gainPrev[k] else 0.25f * g + 0.75f * gainPrev[k]
                gainPrev[k] = g
                re[k] *= g; im[k] *= g
                if (k in 1 until N / 2) { re[N - k] = re[k]; im[N - k] = -im[k] }
            }
            history[h] = mags
            h = (h + 1) % history.size
            fft(re, im, true)
            for (k in 0 until N) ola[k] += re[k] // Hann at 50% overlap needs no synthesis window
        }
    }

    /** Whole-array convenience (tests, short clips). Output is aligned with the input. */
    fun spectral(x: FloatArray, opts: Options): FloatArray {
        if (!opts.denoise && !opts.dereverb) return x
        val st = SpectralStream(if (opts.denoise) noiseProfile(x) else FloatArray(N / 2 + 1), opts)
        val padded = x + FloatArray(N)
        val y = st.process(padded)
        // First N - HOP samples are the processor's start-up delay
        val delay = N - HOP
        return FloatArray(x.size) { i -> if (i + delay < y.size) y[i + delay] else 0f }
    }

    /** Streaming volume levelling towards about -20 dBFS (max +18 dB) plus a -1 dBFS soft limiter. */
    class LevelStream(private val rate: Int, private val noiseRms: Float) {
        private val win = max(1, rate / 10) // 100 ms blocks
        private val block = FloatArray(win)
        private var fill = 0
        private var gain = 1f
        private val attack = exp(-1.0 / 0.5).toFloat()
        private val release = exp(-1.0 / 6.0).toFloat()
        private val ceiling = 10f.pow(-1f / 20f)

        private var res = FloatArray(0)
        private var resPos = 0

        fun process(x: FloatArray, n: Int = x.size, flush: Boolean = false): FloatArray {
            res = FloatArray(n + win)
            resPos = 0
            var i = 0
            while (i < n) {
                val take = min(win - fill, n - i)
                System.arraycopy(x, i, block, fill, take)
                fill += take; i += take
                if (fill == win) { emit(win); fill = 0 }
            }
            if (flush && fill > 0) { emit(fill); fill = 0 }
            return res.copyOf(resPos)
        }

        private fun emit(len: Int) {
            var e = 0.0
            for (k in 0 until len) e += block[k] * block[k]
            val r = sqrt(e / len).toFloat()
            val want = if (r < noiseRms * 2.5f || r < 1e-4f) gain.coerceAtMost(1.5f) else (0.1f / r).coerceIn(0.25f, 8f)
            val coef = if (want < gain) attack else release
            val next = coef * gain + (1 - coef) * want
            for (k in 0 until len) {
                val g = gain + (next - gain) * k / len // ramp: no clicks between blocks
                var v = block[k] * g
                val a = kotlin.math.abs(v)
                if (a > ceiling * 0.8f) v = kotlin.math.sign(v) * (ceiling * 0.8f + ceiling * 0.2f * kotlin.math.tanh(((a - ceiling * 0.8f) / (ceiling * 0.2f)).toDouble()).toFloat())
                res[resPos++] = v
            }
            gain = next
        }
    }

    fun level(x: FloatArray, rate: Int): FloatArray {
        val win = max(1, rate / 10)
        val rms = (0 until (x.size + win - 1) / win).map { b ->
            var e = 0.0; val s = b * win; val end = min(x.size, s + win)
            for (i in s until end) e += x[i] * x[i]
            sqrt(e / max(1, end - s)).toFloat()
        }.sorted()
        val noise = if (rms.isEmpty()) 0f else rms[(rms.size * 0.15).toInt().coerceAtMost(rms.size - 1)]
        return LevelStream(rate, noise).process(x, x.size, flush = true)
    }

    fun rmsDb(x: FloatArray): Float {
        var e = 0.0
        for (v in x) e += v * v
        return (10 * log10(e / max(1, x.size) + 1e-12)).toFloat()
    }

    /**
     * Cleans a 16-bit PCM file into another, streaming (fine for multi-hour recordings).
     * Pass 1 learns the noise profile (first few minutes) and the loudness floor; pass 2 processes.
     */
    fun processPcm(input: File, output: File, rate: Int, channels: Int, opts: Options, onProgress: (Float) -> Unit) {
        val frameBytes = 2 * channels
        val totalFrames = input.length() / frameBytes
        // Pass 1
        val sampleFrames = min(totalFrames, rate * 180L).toInt()
        val sample = Array(channels) { FloatArray(sampleFrames) }
        val win = max(1, rate / 10)
        val blockRms = Array(channels) { ArrayList<Float>() }
        BufferedInputStream(FileInputStream(input), 256 * 1024).use { ins ->
            val buf = ByteArray(frameBytes * win)
            var f = 0L
            while (true) {
                val n = PcmMath.readFully(ins, buf, buf.size) / frameBytes
                if (n <= 0) break
                for (c in 0 until channels) {
                    var e = 0.0
                    for (k in 0 until n) {
                        val o = (k * channels + c) * 2
                        val v = ((buf[o].toInt() and 0xff) or (buf[o + 1].toInt() shl 8)).toShort() / 32768f
                        e += v * v
                        val idx = f + k
                        if (idx < sampleFrames) sample[c][idx.toInt()] = v
                    }
                    blockRms[c] += sqrt(e / n).toFloat()
                }
                f += n
                if (n < win) break
            }
        }
        val noise = Array(channels) { c -> if (opts.denoise) noiseProfile(sample[c]) else FloatArray(N / 2 + 1) }
        val floors = Array(channels) { c ->
            val sorted = blockRms[c].sorted()
            if (sorted.isEmpty()) 0f else sorted[(sorted.size * 0.15).toInt().coerceAtMost(sorted.size - 1)]
        }
        // Pass 2
        val spec = Array(channels) { SpectralStream(noise[it], opts) }
        val lev = Array(channels) { LevelStream(rate, floors[it]) }
        val delay = if (opts.denoise || opts.dereverb) N - HOP else 0
        val skipped = IntArray(channels)
        val pending = Array(channels) { ArrayList<Float>() }
        BufferedInputStream(FileInputStream(input), 256 * 1024).use { ins ->
            BufferedOutputStream(FileOutputStream(output), 256 * 1024).use { out ->
                val chunk = 8192
                val buf = ByteArray(frameBytes * chunk)
                var done = 0L
                var finished = false
                while (!finished) {
                    var n = PcmMath.readFully(ins, buf, buf.size) / frameBytes
                    val last = n < chunk
                    for (c in 0 until channels) {
                        var x = FloatArray(n) { k ->
                            val o = (k * channels + c) * 2
                            ((buf[o].toInt() and 0xff) or (buf[o + 1].toInt() shl 8)).toShort() / 32768f
                        }
                        if (last && delay > 0) x += FloatArray(delay) // flush the spectral tail
                        var y = if (delay > 0) spec[c].process(x) else x
                        // Drop the start-up delay so output stays aligned with the original
                        if (skipped[c] < delay) {
                            val drop = min(delay - skipped[c], y.size)
                            skipped[c] += drop
                            y = y.copyOfRange(drop, y.size)
                        }
                        if (opts.level) y = lev[c].process(y, y.size, flush = last)
                        for (v in y) pending[c] += v
                    }
                    val ready = pending.minOf { it.size }
                    val bytes = ByteArray(ready * frameBytes)
                    for (k in 0 until ready) for (c in 0 until channels) {
                        val v = (pending[c][k] * 32767f).toInt().coerceIn(-32768, 32767)
                        val o = (k * channels + c) * 2
                        bytes[o] = (v and 0xff).toByte()
                        bytes[o + 1] = ((v shr 8) and 0xff).toByte()
                    }
                    out.write(bytes)
                    for (c in 0 until channels) pending[c].subList(0, ready).clear()
                    done += n
                    onProgress((done.toFloat() / totalFrames.coerceAtLeast(1)).coerceAtMost(1f))
                    if (last) finished = true
                    n = 0
                }
            }
        }
    }
}
