package com.verbatim.recorder.audio.decode

import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * Verbatim's own decoders, for formats Android doesn't play itself or plays only partly:
 * WAV/RF64 variants (24/32-bit, float, A-law, μ-law, IMA and MS ADPCM), AIFF/AIFF-C,
 * Core Audio (CAF) and Apple Lossless in M4A or CAF.
 */
object AudioDecoders {
    enum class Kind { WAV, AIFF, CAF, MP4_ALAC }

    /** Which of our decoders would take this file, or null. Cheap: reads the header only. */
    fun sniff(file: File): Kind? = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < 12) return null
            val h = ByteArray(12).also { raf.readFully(it) }
            val a = String(h, 0, 4, Charsets.ISO_8859_1)
            val b = String(h, 8, 4, Charsets.ISO_8859_1)
            when {
                (a == "RIFF" || a == "RF64" || a == "BW64") && b == "WAVE" -> Kind.WAV
                a == "FORM" && (b == "AIFF" || b == "AIFC") -> Kind.AIFF
                a == "caff" -> Kind.CAF
                String(h, 4, 4, Charsets.ISO_8859_1) == "ftyp" && Mp4AlacDecoder.findAlac(Reader(raf)) -> Kind.MP4_ALAC
                else -> null
            }
        }
    }.getOrNull()

    /**
     * Decodes [file] to 16-bit interleaved PCM (mono or stereo) on [out].
     * Throws [UnsupportedAudioException] if the file isn't something these decoders handle.
     */
    fun decode(file: File, out: OutputStream, onProgress: (Float) -> Unit = {}): DecodeResult {
        val kind = sniff(file) ?: throw UnsupportedAudioException("Unrecognised audio container")
        RandomAccessFile(file, "r").use { raf ->
            val r = Reader(raf)
            return when (kind) {
                Kind.WAV -> WavDecoder.decode(r, out, onProgress)
                Kind.AIFF -> AiffDecoder.decode(r, out, onProgress)
                Kind.CAF -> CafDecoder.decode(r, out, onProgress)
                Kind.MP4_ALAC -> Mp4AlacDecoder.decode(r, out, onProgress)
            }.also { onProgress(1f) }
        }
    }
}
