package com.verbatim.recorder.audio

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.SystemClock
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Captures raw PCM straight to disk. Writing uncompressed audio while recording (and
 * encoding afterwards) means a crash, a dead battery or the OS killing the app never
 * loses more than the last second: the .pcm file is always valid and gets recovered
 * on the next launch.
 */
class Recorder(
    private val config: RecordingConfig,
    private val pcmFile: File,
    private val inputDevice: AudioDeviceInfo?,
) {
    val sampleRate = config.effectiveSampleRate
    val channels = config.channels

    @Volatile var paused = false
    @Volatile var level = 0f
        private set
    @Volatile var error: String? = null
        private set

    /** Live recording-quality hint (too quiet, clipping, muffled), or null when all good. */
    @Volatile var quality: String? = null
        private set
    private val qa = QualityMeter(sampleRate, channels)

    /** Receives the exact samples being saved (live transcription). Called on the capture thread. */
    @Volatile var tap: ((ShortArray, Int) -> Unit)? = null

    @Volatile private var running = false
    @Volatile private var pendingRotate: File? = null
    private val rotated = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
    private var thread: Thread? = null
    private val writtenBytes = AtomicLong(0)
    private val peaks = ByteArrayOutputStream()
    private val live = ArrayDeque<Float>()

    fun elapsedMs(): Long = PcmMath.durationMs(writtenBytes.get(), sampleRate, channels)

    fun liveLevels(): List<Float> = synchronized(live) { live.toList() }

    fun peaks(): ByteArray = synchronized(peaks) { peaks.toByteArray() }

    @SuppressLint("MissingPermission")
    private fun build(source: Int): AudioRecord {
        val mask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) throw IllegalStateException(com.verbatim.recorder.S(com.verbatim.recorder.R.string.mic_unsupported_format, sampleRate / 1000))
        val rec = AudioRecord.Builder()
            .setAudioSource(source)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(mask)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(max(minBuf * 4, sampleRate * channels))
            .build()
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            throw IllegalStateException(S(R.string.the_microphone_is_busy_or_unavailable))
        }
        return rec
    }

    fun start() {
        val rec = try {
            build(config.source.androidSource)
        } catch (e: IllegalStateException) {
            // Some phones don't offer every source (e.g. UNPROCESSED): fall back to the plain mic
            if (config.source.androidSource == MediaRecorder.AudioSource.MIC) throw e
            build(MediaRecorder.AudioSource.MIC)
        }
        inputDevice?.let { rec.setPreferredDevice(it) }

        val effects = mutableListOf<AudioEffect>()
        val session = rec.audioSessionId
        if (config.noiseSuppression && NoiseSuppressor.isAvailable()) NoiseSuppressor.create(session)?.let { it.enabled = true; effects += it }
        if (config.autoGain && AutomaticGainControl.isAvailable()) AutomaticGainControl.create(session)?.let { it.enabled = true; effects += it }
        if (config.echoCancel && AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(session)?.let { it.enabled = true; effects += it }

        rec.startRecording()
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            effects.forEach { runCatching { it.release() } }
            rec.release()
            throw IllegalStateException(S(R.string.another_app_is_using_the_microphone))
        }
        running = true
        thread = Thread({ loop(rec, effects) }, "verbatim-capture").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    /**
     * Seamlessly continues into [next] without stopping the mic (auto-split). Returns the
     * finished part's waveform peaks. Blocks briefly until the capture thread switches.
     */
    fun rotate(next: File): ByteArray {
        pendingRotate = next
        return rotated.poll(3, java.util.concurrent.TimeUnit.SECONDS) ?: ByteArray(0)
    }

    fun stop() {
        running = false
        thread?.join(4000)
        thread = null
    }

    private fun pushLive(v: Float) = synchronized(live) {
        live.addLast(v)
        while (live.size > LIVE_BARS) live.removeFirst()
    }

    private fun loop(rec: AudioRecord, effects: List<AudioEffect>) {
        val chunk = (sampleRate * channels / 50).coerceAtLeast(256) // 20 ms
        val buf = ShortArray(chunk)
        val bytes = ByteArray(chunk * 2)
        val gain = 10.0.pow(config.gainDb / 20.0).toFloat()
        val samplesPerPeak = (sampleRate * channels / PcmMath.PEAKS_PER_SECOND).coerceAtLeast(1)
        var peakAcc = 0
        var peakSamples = 0
        var livePeak = 0f
        var liveSamples = 0
        var silentMs = 0L
        var lastFlush = SystemClock.elapsedRealtime()
        var out = BufferedOutputStream(FileOutputStream(pcmFile, true), 64 * 1024)
        try {
            while (running) {
                pendingRotate?.let { next ->
                    out.flush(); out.close()
                    out = BufferedOutputStream(FileOutputStream(next, true), 64 * 1024)
                    val old = synchronized(peaks) { peaks.toByteArray().also { peaks.reset() } }
                    pendingRotate = null
                    rotated.put(old)
                }
                val n = rec.read(buf, 0, buf.size)
                if (n < 0) { error = com.verbatim.recorder.S(com.verbatim.recorder.R.string.mic_stopped_responding); break }
                if (n == 0) continue

                var peak = 0
                var sumSq = 0.0
                for (i in 0 until n) {
                    var s = buf[i].toInt()
                    if (gain != 1f) {
                        s = (s * gain).toInt().coerceIn(-32768, 32767)
                        buf[i] = s.toShort()
                    }
                    val a = abs(s)
                    if (a > peak) peak = a
                    sumSq += s.toDouble() * s
                }
                val norm = peak / 32768f
                level = norm
                livePeak = max(livePeak, norm)
                liveSamples += n
                if (liveSamples >= samplesPerPeak) { pushLive(if (paused) 0f else livePeak); livePeak = 0f; liveSamples = 0 }

                if (paused) continue
                qa.add(buf, n)?.let { quality = it.ifEmpty { null } }

                if (config.skipSilence) {
                    val rms = sqrt(sumSq / n)
                    silentMs = if (rms < SILENCE_RMS) silentMs + n * 1000L / (sampleRate * channels) else 0
                    if (silentMs > SILENCE_HOLD_MS) continue
                }

                for (i in 0 until n) {
                    val v = buf[i].toInt()
                    bytes[2 * i] = (v and 0xff).toByte()
                    bytes[2 * i + 1] = ((v shr 8) and 0xff).toByte()
                }
                out.write(bytes, 0, n * 2)
                writtenBytes.addAndGet(n * 2L)
                tap?.let { t -> runCatching { t(buf, n) } }

                peakAcc = max(peakAcc, peak)
                peakSamples += n
                if (peakSamples >= samplesPerPeak) {
                    synchronized(peaks) { peaks.write((peakAcc * 255 / 32768).coerceIn(0, 255)) }
                    peakAcc = 0
                    peakSamples -= samplesPerPeak
                }

                val now = SystemClock.elapsedRealtime()
                if (now - lastFlush > 1000) { out.flush(); lastFlush = now }
            }
        } catch (t: Throwable) {
            error = t.message ?: com.verbatim.recorder.S(com.verbatim.recorder.R.string.recording_failed)
        } finally {
            runCatching { out.flush(); out.close() }
            runCatching { rec.stop() }
            effects.forEach { runCatching { it.release() } }
            rec.release()
        }
    }

    companion object {
        const val LIVE_BARS = 90
        private const val SILENCE_RMS = 260.0      // about -42 dBFS
        private const val SILENCE_HOLD_MS = 1500L  // keep natural pauses, drop long gaps
    }
}

/**
 * Watches the incoming audio in 3-second windows and flags common problems early,
 * while there's still time to fix them. Pure Kotlin; unit-tested.
 */
class QualityMeter(private val sampleRate: Int, private val channels: Int = 1) {
    private val window = sampleRate * channels * 3
    private var count = 0
    private var clipped = 0
    private var speechFrames = 0
    private var speechRmsSum = 0.0
    private var dullFrames = 0
    private var dullStreak = 0

    companion object {
        const val CLIPPING = "clipping"
        const val QUIET = "quiet"
        const val MUFFLED = "muffled"
    }

    /** Returns a hint code ("" = clear) at the end of each window, else null. */
    fun add(buf: ShortArray, n: Int): String? {
        var e = 0.0
        var d = 0.0
        var prev = buf[0].toInt()
        for (i in 0 until n) {
            val v = buf[i].toInt()
            if (v >= 32700 || v <= -32700) clipped++
            e += v.toDouble() * v
            val dv = (v - prev).toDouble()
            d += dv * dv
            prev = v
        }
        val rms = kotlin.math.sqrt(e / n)
        if (rms > 150) {
            speechFrames++
            speechRmsSum += rms
            // "Brightness" as an equivalent frequency: muffled audio (mic in a pocket) has very little top end
            if (channels == 1) {
                val ratio = d / (e + 1e-9)
                val feq = sampleRate / (2 * Math.PI) * kotlin.math.sqrt(ratio)
                if (feq < 260) dullFrames++
            }
        }
        count += n
        if (count < window) return null
        val dull = speechFrames > 10 && dullFrames > speechFrames * 0.8
        dullStreak = if (dull) dullStreak + 1 else 0
        val result = when {
            clipped > count / 1000 -> CLIPPING
            speechFrames > 10 && speechRmsSum / speechFrames < 550 -> QUIET
            dullStreak >= 2 -> MUFFLED
            else -> ""
        }
        count = 0; clipped = 0; speechFrames = 0; speechRmsSum = 0.0; dullFrames = 0
        return result
    }
}
