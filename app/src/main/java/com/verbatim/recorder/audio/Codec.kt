package com.verbatim.recorder.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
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
data class TrimResult(val durationMs: Long, val peaks: ByteArray, val rate: Int, val channels: Int)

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
        if (format == AudioFormatType.WAV) {
            writeWav(pcm, out, rate, channels); onProgress(1f); return
        }
        val mime = if (format == AudioFormatType.M4A) MediaFormat.MIMETYPE_AUDIO_AAC else MediaFormat.MIMETYPE_AUDIO_OPUS
        val muxFormat = if (format == AudioFormatType.M4A) MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4 else MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG
        val mf = MediaFormat.createAudioFormat(mime, rate, channels).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps.coerceAtLeast(16) * 1000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            if (format == AudioFormatType.M4A) setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        }
        val codec = MediaCodec.createEncoderByType(mime)
        codec.configure(mf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(out.absolutePath, muxFormat)
        var track = -1
        var muxing = false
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
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxing = true
                    } else if (o >= 0) {
                        val ob = codec.getOutputBuffer(o)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && muxing) {
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            muxer.writeSampleData(track, ob, info)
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
            if (muxing) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
        onProgress(1f)
    }

    /** Decodes any audio file to raw 16-bit PCM. */
    fun decode(input: File, outPcm: File, onProgress: (Float) -> Unit = {}): PcmInfo {
        if (input.extension.equals("wav", true)) return copyWavData(input, outPcm)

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
        return PcmInfo(rate, channels)
    }

    private fun copyWavData(wav: File, outPcm: File): PcmInfo {
        RandomAccessFile(wav, "r").use { raf ->
            val header = ByteArray(44)
            raf.readFully(header)
            val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val channels = bb.getShort(22).toInt()
            val rate = bb.getInt(24)
            FileOutputStream(outPcm).use { out ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = raf.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
            return PcmInfo(rate, channels)
        }
    }

    /** Keeps [startMs, endMs] of the file, re-encoded in the same format. */
    fun trim(
        input: File, output: File, format: AudioFormatType, bitrateKbps: Int,
        startMs: Long, endMs: Long, tmpDir: File,
    ): TrimResult {
        val full = File(tmpDir, "trim_full.pcm")
        val cut = File(tmpDir, "trim_cut.pcm")
        try {
            val info = decode(input, full)
            val frame = 2L * info.channels
            val start = (PcmMath.msToByte(startMs, info.rate, info.channels) / frame * frame).coerceIn(0, full.length())
            val end = (PcmMath.msToByte(endMs, info.rate, info.channels) / frame * frame).coerceIn(start, full.length())
            RandomAccessFile(full, "r").use { raf ->
                raf.seek(start)
                FileOutputStream(cut).use { out ->
                    val buf = ByteArray(256 * 1024)
                    var left = end - start
                    while (left > 0) {
                        val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) break
                        out.write(buf, 0, n)
                        left -= n
                    }
                }
            }
            encode(cut, output, info.rate, info.channels, format, if (bitrateKbps > 0) bitrateKbps else 96)
            return TrimResult(
                PcmMath.durationMs(cut.length(), info.rate, info.channels),
                PcmMath.computePeaks(cut, info.rate, info.channels),
                info.rate, info.channels,
            )
        } finally {
            full.delete(); cut.delete()
        }
    }
}
