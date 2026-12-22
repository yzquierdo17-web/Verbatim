package com.verbatim.recorder.audio.decode

import java.io.File
import java.io.IOException

/** Progress callback invoked from native code (kept by name in proguard-rules.pro). */
fun interface DecodeProgress {
    fun onProgress(fraction: Float)
}

/**
 * FFmpeg's audio decoders (LGPL build, audio only): WMA, AC-3/E-AC-3, DTS, TrueHD, APE,
 * WavPack, TTA, Musepack, DSD, RealAudio, AMR, GSM and dozens more, from almost any container
 * (including the audio track of video files). Optional: absent on ABIs it wasn't built for.
 */
object FfmpegDecoder {
    val available: Boolean by lazy {
        runCatching { System.loadLibrary("verbatim_ffmpeg"); nativeAvailable() }.getOrDefault(false)
    }

    val version: String? get() = if (available) nativeVersion() else null

    /**
     * Decodes the main audio track of [input] to 16-bit PCM in [outPcm]. Lossy sources above
     * [maxLossyRate] and lossless ones above [maxLosslessRate] are resampled down.
     */
    @Throws(IOException::class)
    fun decode(input: File, outPcm: File, maxLossyRate: Int = 48_000, maxLosslessRate: Int = 96_000, onProgress: (Float) -> Unit = {}): DecodeResult {
        if (!available) throw IOException("Extra decoders aren't included for this device")
        val s = nativeDecode(input.absolutePath, outPcm.absolutePath, maxLossyRate, maxLosslessRate, DecodeProgress(onProgress))
            ?: throw IOException("Decoding failed")
        val p = s.split('|', limit = 7)
        return DecodeResult(rate = p[0].toInt(), channels = p[1].toInt(), sourceChannels = p[2].toInt(),
            codec = p[6], lossless = p[4] == "1")
    }

    @JvmStatic private external fun nativeAvailable(): Boolean
    @JvmStatic private external fun nativeVersion(): String?
    @JvmStatic private external fun nativeDecode(input: String, output: String, maxLossy: Int, maxLossless: Int, listener: DecodeProgress?): String?
}
