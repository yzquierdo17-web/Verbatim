package com.verbatim.recorder.export

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.verbatim.recorder.audio.AudioFormatType
import com.verbatim.recorder.audio.Codec
import com.verbatim.recorder.audio.PcmMath
import com.verbatim.recorder.data.Library
import com.verbatim.recorder.data.Recording
import com.verbatim.recorder.ui.formatDuration
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Makes shareable clips: an audio snippet, or a vertical captioned video (waveform,
 * title and live captions from the transcript) ready for social apps and messaging.
 */
object ClipMaker {
    const val MAX_VIDEO_MS = 180_000L
    private const val W = 720
    private const val H = 1280
    private const val FPS = 24
    private const val TIMEOUT = 10_000L

    fun audioClip(lib: Library, r: Recording, range: LongRange, dir: File, tmp: File): File {
        val out = File(dir, Library.safeName(r.title) + " clip " + formatDuration(range.first).replace(":", ".") + ".m4a")
        Codec.keepRanges(lib.file(r), out, AudioFormatType.M4A, 128, listOf(range), tmp)
        return out
    }

    fun videoClip(lib: Library, r: Recording, range: LongRange, accent: Int, dir: File, tmp: File, onProgress: (Float) -> Unit): File {
        val clipRange = range.first..min(range.last, range.first + MAX_VIDEO_MS)
        val pcm = File(tmp, "clip.pcm")
        val out = File(dir, Library.safeName(r.title) + " clip " + formatDuration(clipRange.first).replace(":", ".") + ".mp4")
        try {
            val info = Codec.extractPcm(lib.file(r), listOf(clipRange), pcm, tmp)
            onProgress(0.05f)
            val (audioFormat, audioSamples) = encodeAudio(pcm, info.rate, info.channels)
            val peaks = PcmMath.computePeaks(pcm, info.rate, info.channels)
            val durationMs = PcmMath.durationMs(pcm.length(), info.rate, info.channels)
            onProgress(0.15f)
            encodeVideo(r, clipRange.first, durationMs, peaks, accent, audioFormat, audioSamples, out) { onProgress(0.15f + it * 0.85f) }
            return out
        } catch (e: Exception) {
            out.delete(); throw e
        } finally {
            pcm.delete()
        }
    }

    private class Sample(val data: ByteArray, val ptsUs: Long, val flags: Int)

    /** AAC-encodes the clip's audio into memory (clips are short). */
    private fun encodeAudio(pcm: File, rate: Int, channels: Int): Pair<MediaFormat, List<Sample>> {
        val mf = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(mf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val samples = ArrayList<Sample>()
        var outFormat: MediaFormat? = null
        val info = MediaCodec.BufferInfo()
        val frameBytes = 2 * channels
        val chunk = ByteArray(16 * 1024)
        var read = 0L
        var inputDone = false
        try {
            BufferedInputStream(FileInputStream(pcm)).use { ins ->
                while (true) {
                    if (!inputDone) {
                        val idx = codec.dequeueInputBuffer(TIMEOUT)
                        if (idx >= 0) {
                            val b = codec.getInputBuffer(idx)!!
                            b.clear()
                            val n = PcmMath.readFully(ins, chunk, min(b.capacity(), chunk.size) / frameBytes * frameBytes) / frameBytes * frameBytes
                            val pts = read / frameBytes * 1_000_000L / rate
                            if (n <= 0) { codec.queueInputBuffer(idx, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                            else { b.put(chunk, 0, n); codec.queueInputBuffer(idx, 0, n, pts, 0); read += n }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, TIMEOUT)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) outFormat = codec.outputFormat
                    else if (o >= 0) {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            val ob = codec.getOutputBuffer(o)!!
                            ob.position(info.offset); ob.limit(info.offset + info.size)
                            val bytes = ByteArray(info.size); ob.get(bytes)
                            samples += Sample(bytes, info.presentationTimeUs, info.flags)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
        return (outFormat ?: throw IllegalStateException(S(R.string.audio_encoder_produced_no_output))) to samples
    }

    private fun encodeVideo(
        r: Recording, clipStartMs: Long, durationMs: Long, peaks: ByteArray, accent: Int,
        audioFormat: MediaFormat, audio: List<Sample>, out: File, onProgress: (Float) -> Unit,
    ) {
        val mf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 2_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(mf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        codec.start()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var videoTrack = -1
        var muxing = false
        var written = 0
        val info = MediaCodec.BufferInfo()
        val totalFrames = max(1, (durationMs * FPS / 1000).toInt())
        val painter = FramePainter(r, clipStartMs, durationMs, peaks, accent)

        fun drain(endOfStream: Boolean) {
            if (endOfStream) codec.signalEndOfInputStream()
            while (true) {
                val o = codec.dequeueOutputBuffer(info, if (endOfStream) TIMEOUT else 0)
                if (o == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!endOfStream) return else continue }
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    videoTrack = muxer.addTrack(codec.outputFormat)
                    val audioTrack = muxer.addTrack(audioFormat)
                    muxer.start(); muxing = true
                    // Audio is already encoded: write it all now (the muxer interleaves by timestamp)
                    val bi = MediaCodec.BufferInfo()
                    for (s in audio) {
                        bi.set(0, s.data.size, s.ptsUs, s.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
                        muxer.writeSampleData(audioTrack, ByteBuffer.wrap(s.data), bi)
                    }
                    continue
                }
                if (o < 0) continue
                val ob = codec.getOutputBuffer(o)!!
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                if (info.size > 0 && muxing) {
                    // Surface input has no frame timestamps of its own: assign them from the frame count
                    info.presentationTimeUs = written * 1_000_000L / FPS
                    ob.position(info.offset); ob.limit(info.offset + info.size)
                    muxer.writeSampleData(videoTrack, ob, info)
                    written++
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }

        try {
            for (f in 0 until totalFrames) {
                val canvas = surface.lockHardwareCanvas()
                try {
                    painter.draw(canvas, f * 1000L / FPS)
                } finally {
                    surface.unlockCanvasAndPost(canvas)
                }
                drain(false)
                if (f % 12 == 0) onProgress(f.toFloat() / totalFrames)
            }
            drain(true)
        } finally {
            runCatching { codec.stop() }
            codec.release()
            surface.release()
            if (muxing) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
        onProgress(1f)
    }

    /** Draws one video frame: title, waveform with progress, caption, time. */
    private class FramePainter(
        private val r: Recording, private val clipStartMs: Long, private val durationMs: Long,
        private val peaks: ByteArray, private val accent: Int,
    ) {
        private val bg = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, H.toFloat(), 0xFF101218.toInt(), 0xFF1B1E27.toInt(), Shader.TileMode.CLAMP)
        }
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
        private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9097A3.toInt(); textSize = 30f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL) }
        private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFECEDEF.toInt(); textSize = 46f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }
        private val caption = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 54f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }
        private val titleLayout = StaticLayout.Builder.obtain(r.title, 0, r.title.length, titlePaint, W - 120).setMaxLines(2).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
        private var lastCaption: String? = null
        private var captionLayout: StaticLayout? = null

        fun draw(c: Canvas, t: Long) {
            c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), bg)
            c.drawText("VERBATIM", 60f, 120f, small)
            c.save(); c.translate(60f, 150f); titleLayout.draw(c); c.restore()

            // Waveform
            val progress = (t.toFloat() / max(1L, durationMs)).coerceIn(0f, 1f)
            val bars = 64
            val bw = (W - 120f) / bars
            val mid = 640f
            for (b in 0 until bars) {
                var m = 4
                if (peaks.isNotEmpty()) {
                    val from = b * peaks.size / bars
                    val to = max(from + 1, (b + 1) * peaks.size / bars).coerceAtMost(peaks.size)
                    for (k in from until to) m = max(m, peaks[k].toInt() and 0xff)
                }
                val h = max(8f, sqrt(m / 255f) * 260f)
                bar.color = if (b.toFloat() / bars <= progress) accent else 0x55FFFFFF
                val x = 60f + b * bw
                c.drawRoundRect(RectF(x + bw * 0.2f, mid - h / 2, x + bw * 0.8f, mid + h / 2), bw * 0.3f, bw * 0.3f, bar)
            }

            // Caption: the transcript line playing at this moment
            val abs = clipStartMs + t
            val seg = r.segments.lastOrNull { abs >= it.startMs && abs <= it.endMs + 800 }
            val text = seg?.let { (if (it.speaker >= 0) r.speakerName(it.speaker) + ": " else "") + it.text }.orEmpty()
            if (text != lastCaption) {
                lastCaption = text
                captionLayout = if (text.isBlank()) null else StaticLayout.Builder.obtain(text, 0, text.length, caption, W - 120)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(5).setEllipsize(android.text.TextUtils.TruncateAt.END)
                    .setLineSpacing(6f, 1f).build()
            }
            captionLayout?.let { l -> c.save(); c.translate(60f, 880f); l.draw(c); c.restore() }

            c.drawText(formatDuration(clipStartMs + t), 60f, H - 90f, small)
            val end = S(R.string.recorded_with_verbatim)
            c.drawText(end, W - 60f - small.measureText(end), H - 90f, small)
        }
    }
}
