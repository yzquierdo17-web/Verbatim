package com.verbatim.recorder.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import com.verbatim.recorder.audio.decode.AudioDecoders
import com.verbatim.recorder.audio.decode.FfmpegDecoder
import com.verbatim.recorder.audio.decode.UnsupportedAudioException
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class PcmInfo(val rate: Int, val channels: Int)

/** Which decoder handled a file. */
enum class DecodeEngine { OWN, ANDROID, FFMPEG }

/** A decode's output format plus what the source was. */
data class Decoded(val rate: Int, val channels: Int, val codec: String, val lossless: Boolean, val engine: DecodeEngine)

data class EditResult(
    val durationMs: Long,
    val peaks: ByteArray,
    val rate: Int,
    val channels: Int,
    val format: AudioFormatType,
)

/** Hardware encode/decode through MediaCodec: no native libraries, no extra APK size. */
object Codec {
    private const val TIMEOUT_US = 10_000L

    fun writeWav(pcm: File, out: File, rate: Int, channels: Int) {
        FileOutputStream(out).use { fos ->
            fos.write(PcmMath.wavHeader(pcm.length(), rate, channels))
            FileInputStream(pcm).use { it.copyTo(fos, 256 * 1024) }
        }
    }

    fun encode(
        pcm: File, out: File, rate: Int, channels: Int,
        format: AudioFormatType, bitrateKbps: Int,
        onProgress: (Float) -> Unit = {},
    ) {
        when (format) {
            AudioFormatType.WAV -> { writeWav(pcm, out, rate, channels); onProgress(1f) }
            AudioFormatType.FLAC -> encodeFlac(pcm, out, rate, channels, onProgress)
            AudioFormatType.M4A, AudioFormatType.OPUS -> encodeMuxed(pcm, out, rate, channels, format, bitrateKbps, onProgress)
            else -> throw IllegalArgumentException("${format.label} can't be encoded on Android")
        }
    }

    /** True if the file has a video track (e.g. a phone video imported for its audio). */
    fun hasVideo(file: File): Boolean = runCatching {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.absolutePath)
            (0 until ex.trackCount).any { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
        } finally {
            ex.release()
        }
    }.getOrDefault(false)

    /** True if Android can open the file and finds an audio track in it. */
    fun isPlayable(file: File): Boolean = runCatching {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.absolutePath)
            (0 until ex.trackCount).any { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        } finally {
            ex.release()
        }
    }.getOrDefault(false)

    /**
     * Feeds a PCM file through an encoder. [onOutput] receives every encoded buffer
     * (codec-config buffers flagged) plus the output format once it's known.
     */
    private fun runEncoder(
        pcm: File, rate: Int, channels: Int, mf: MediaFormat,
        onFormat: (MediaFormat) -> Unit,
        onOutput: (ByteBuffer, MediaCodec.BufferInfo, Boolean) -> Unit,
        onProgress: (Float) -> Unit,
    ) {
        val codec = MediaCodec.createEncoderByType(mf.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(mf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val total = pcm.length().coerceAtLeast(1)
        val frameBytes = 2 * channels
        val chunk = ByteArray(64 * 1024)
        val info = MediaCodec.BufferInfo()
        var readBytes = 0L
        var inputDone = false
        var lastReport = 0f
        try {
            BufferedInputStream(FileInputStream(pcm), 256 * 1024).use { ins ->
                while (true) {
                    if (!inputDone) {
                        val idx = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (idx >= 0) {
                            val buf = codec.getInputBuffer(idx)!!
                            buf.clear()
                            val want = (minOf(buf.capacity(), chunk.size) / frameBytes) * frameBytes
                            val n = PcmMath.readFully(ins, chunk, want) / frameBytes * frameBytes
                            val pts = readBytes / frameBytes * 1_000_000L / rate
                            if (n <= 0) {
                                codec.queueInputBuffer(idx, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                buf.put(chunk, 0, n)
                                codec.queueInputBuffer(idx, 0, n, pts, 0)
                                readBytes += n
                            }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        onFormat(codec.outputFormat)
                    } else if (o >= 0) {
                        val ob = codec.getOutputBuffer(o)!!
                        if (info.size > 0) {
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            onOutput(ob, info, info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                    val p = readBytes.toFloat() / total
                    if (p - lastReport > 0.01f) { lastReport = p; onProgress(p) }
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
        onProgress(1f)
    }

    private fun encodeMuxed(
        pcm: File, out: File, rate: Int, channels: Int,
        format: AudioFormatType, bitrateKbps: Int, onProgress: (Float) -> Unit,
    ) {
        val mime = if (format == AudioFormatType.M4A) MediaFormat.MIMETYPE_AUDIO_AAC else MediaFormat.MIMETYPE_AUDIO_OPUS
        val muxFormat = if (format == AudioFormatType.M4A) MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4 else MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG
        val mf = MediaFormat.createAudioFormat(mime, rate, channels).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps.coerceAtLeast(16) * 1000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            if (format == AudioFormatType.M4A) setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        }
        val muxer = MediaMuxer(out.absolutePath, muxFormat)
        var track = -1
        var muxing = false
        try {
            runEncoder(
                pcm, rate, channels, mf,
                onFormat = { f -> track = muxer.addTrack(f); muxer.start(); muxing = true },
                onOutput = { buf, info, config -> if (!config && muxing) muxer.writeSampleData(track, buf, info) },
                onProgress = onProgress,
            )
        } finally {
            if (muxing) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    /**
     * MediaMuxer can't write FLAC, but the FLAC encoder already emits a complete
     * stream: "fLaC" + STREAMINFO as codec config, then raw frames. Write them in order.
     */
    private fun encodeFlac(pcm: File, out: File, rate: Int, channels: Int, onProgress: (Float) -> Unit) {
        val mf = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_FLAC, rate, channels).apply {
            setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        }
        var wroteHeader = false
        BufferedOutputStream(FileOutputStream(out), 256 * 1024).use { os ->
            val tmp = ByteArray(256 * 1024)
            runEncoder(
                pcm, rate, channels, mf,
                onFormat = {},
                onOutput = { buf, info, config ->
                    val n = info.size
                    val bytes = if (n <= tmp.size) tmp else ByteArray(n)
                    buf.get(bytes, 0, n)
                    if (!wroteHeader) {
                        val hasMarker = n >= 4 && bytes[0] == 'f'.code.toByte() && bytes[1] == 'L'.code.toByte() &&
                            bytes[2] == 'a'.code.toByte() && bytes[3] == 'C'.code.toByte()
                        if (!hasMarker) os.write("fLaC".toByteArray(Charsets.US_ASCII))
                        wroteHeader = true
                    }
                    if (config || n > 0) os.write(bytes, 0, n)
                },
                onProgress = onProgress,
            )
        }
    }

    /** Decodes any audio file to raw 16-bit PCM. */
    fun decode(input: File, outPcm: File, onProgress: (Float) -> Unit = {}): PcmInfo =
        decodeDetailed(input, outPcm, onProgress).let { PcmInfo(it.rate, it.channels) }

    /**
     * Tries Verbatim's own decoders for formats they know (WAV variants, AIFF, CAF, ALAC),
     * then Android's, then FFmpeg's. Each writes [outPcm] from scratch, so a failed attempt
     * leaves nothing behind.
     */
    fun decodeDetailed(input: File, outPcm: File, onProgress: (Float) -> Unit = {}): Decoded {
        if (AudioDecoders.sniff(input) != null) {
            try {
                val r = BufferedOutputStream(FileOutputStream(outPcm), 256 * 1024).use { AudioDecoders.decode(input, it, onProgress) }
                return Decoded(r.rate, r.channels, r.codec, r.lossless, DecodeEngine.OWN)
            } catch (_: UnsupportedAudioException) {
                // e.g. MP3-in-WAV: let Android or FFmpeg try
            }
        }
        val androidError = try {
            return decodeAndroid(input, outPcm, onProgress)
        } catch (e: Exception) {
            e
        }
        if (FfmpegDecoder.available) {
            try {
                val r = FfmpegDecoder.decode(input, outPcm, onProgress = onProgress)
                return Decoded(r.rate, r.channels, r.codec, r.lossless, DecodeEngine.FFMPEG)
            } catch (e: java.io.IOException) {
                outPcm.delete()
                throw IllegalArgumentException(e.message, e)
            }
        }
        throw androidError
    }

    /** Android's own decoders (MediaExtractor + MediaCodec). */
    private fun decodeAndroid(input: File, outPcm: File, onProgress: (Float) -> Unit): Decoded {

        val ex = MediaExtractor()
        ex.setDataSource(input.absolutePath)
        val trackIdx = (0 until ex.trackCount).firstOrNull {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: run { ex.release(); throw IllegalArgumentException("No audio in file") }
        ex.selectTrack(trackIdx)
        val inFmt = ex.getTrackFormat(trackIdx)
        val mime = inFmt.getString(MediaFormat.KEY_MIME)!!
        val durUs = if (inFmt.containsKey(MediaFormat.KEY_DURATION)) inFmt.getLong(MediaFormat.KEY_DURATION) else 0L
        var rate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var floatPcm = false

        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(inFmt, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var scratch = ByteArray(0)
        try {
            BufferedOutputStream(FileOutputStream(outPcm), 256 * 1024).use { out ->
                while (true) {
                    if (!inputDone) {
                        val idx = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (idx >= 0) {
                            val buf = codec.getInputBuffer(idx)!!
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(idx, 0, n, ex.sampleTime, 0)
                                if (durUs > 0) onProgress((ex.sampleTime.toFloat() / durUs).coerceIn(0f, 1f))
                                ex.advance()
                            }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = codec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (o >= 0) {
                        if (info.size > 0) {
                            val ob = codec.getOutputBuffer(o)!!
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            if (floatPcm) {
                                val fb = ob.order(ByteOrder.nativeOrder()).asFloatBuffer()
                                val bytes = ByteArray(fb.remaining() * 2)
                                var i = 0
                                while (fb.hasRemaining()) {
                                    val v = (fb.get() * 32767f).toInt().coerceIn(-32768, 32767)
                                    bytes[i++] = (v and 0xff).toByte()
                                    bytes[i++] = ((v shr 8) and 0xff).toByte()
                                }
                                out.write(bytes)
                            } else {
                                if (scratch.size < info.size) scratch = ByteArray(info.size)
                                ob.get(scratch, 0, info.size)
                                out.write(scratch, 0, info.size)
                            }
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
            ex.release()
        }
        onProgress(1f)
        if (outPcm.length() == 0L) throw IllegalArgumentException("Android decoded no audio")
        return Decoded(rate, channels, mime.removePrefix("audio/"), mime == "audio/flac" || mime == "audio/raw", DecodeEngine.ANDROID)
    }

    /** Decodes [input] and writes only [ranges] (ms) as raw PCM to [outPcm]. */
    fun extractPcm(input: File, ranges: List<LongRange>, outPcm: File, tmpDir: File): PcmInfo {
        val full = File(tmpDir, "extract_full.pcm")
        try {
            val info = decode(input, full)
            val frame = 2L * info.channels
            RandomAccessFile(full, "r").use { raf ->
                FileOutputStream(outPcm).use { out ->
                    val buf = ByteArray(256 * 1024)
                    for (r in ranges) {
                        val start = (PcmMath.msToByte(r.first, info.rate, info.channels) / frame * frame).coerceIn(0, full.length())
                        val end = (PcmMath.msToByte(r.last, info.rate, info.channels) / frame * frame).coerceIn(start, full.length())
                        raf.seek(start)
                        var left = end - start
                        while (left > 0) {
                            val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n < 0) break
                            out.write(buf, 0, n)
                            left -= n
                        }
                    }
                }
            }
            return info
        } finally {
            full.delete()
        }
    }

    /**
     * Rebuilds the file from only the given time ranges (ms), in order. Trim = one range;
     * "cut out the middle" = the two ranges either side. Formats Android can't encode
     * (imported MP3s etc.) come back as M4A.
     */
    fun keepRanges(
        input: File, output: File, format: AudioFormatType, bitrateKbps: Int,
        ranges: List<LongRange>, tmpDir: File,
    ): EditResult {
        val full = File(tmpDir, "edit_full.pcm")
        val cut = File(tmpDir, "edit_cut.pcm")
        try {
            val info = decode(input, full)
            val frame = 2L * info.channels
            RandomAccessFile(full, "r").use { raf ->
                FileOutputStream(cut).use { out ->
                    val buf = ByteArray(256 * 1024)
                    for (r in ranges) {
                        val start = (PcmMath.msToByte(r.first, info.rate, info.channels) / frame * frame).coerceIn(0, full.length())
                        val end = (PcmMath.msToByte(r.last, info.rate, info.channels) / frame * frame).coerceIn(start, full.length())
                        raf.seek(start)
                        var left = end - start
                        while (left > 0) {
                            val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n < 0) break
                            out.write(buf, 0, n)
                            left -= n
                        }
                    }
                }
            }
            var outFormat = if (format.encodable) format else AudioFormatType.M4A
            var rate = info.rate
            if (outFormat == AudioFormatType.OPUS && rate !in RecordingConfig.OPUS_RATES) outFormat = AudioFormatType.M4A
            encode(cut, output, rate, info.channels, outFormat, if (bitrateKbps > 0) bitrateKbps else 128)
            return EditResult(
                PcmMath.durationMs(cut.length(), rate, info.channels),
                PcmMath.computePeaks(cut, rate, info.channels),
                rate, info.channels, outFormat,
            )
        } finally {
            full.delete(); cut.delete()
        }
    }
}
