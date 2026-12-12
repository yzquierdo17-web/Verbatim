package com.verbatim.recorder.audio

import android.media.MediaRecorder
import kotlinx.serialization.Serializable

@Serializable
enum class AudioFormatType(val label: String, val ext: String, val mime: String, val encodable: Boolean = true) {
    M4A("M4A · AAC", "m4a", "audio/mp4"),
    OPUS("Opus", "ogg", "audio/ogg"),
    FLAC("FLAC · Lossless", "flac", "audio/flac"),
    WAV("WAV", "wav", "audio/x-wav"),
    // Imported files only (no MP3 encoder ships with Android)
    MP3("MP3", "mp3", "audio/mpeg", encodable = false),
    OTHER("Audio", "audio", "audio/*", encodable = false);

    companion object {
        fun fromExtension(ext: String): AudioFormatType = when (ext.lowercase()) {
            "m4a", "mp4", "aac", "3gp" -> M4A
            "ogg", "opus", "oga" -> OPUS
            "flac" -> FLAC
            "wav" -> WAV
            "mp3" -> MP3
            else -> OTHER
        }
    }
}

@Serializable
enum class MicSource(val label: String, val description: String, val androidSource: Int) {
    STANDARD("Standard", "Phone's default tuning", MediaRecorder.AudioSource.MIC),
    VOICE("Voice", "Tuned for speech, steady levels", MediaRecorder.AudioSource.VOICE_RECOGNITION),
    ROOM("Room", "Wide pickup for groups and interviews", MediaRecorder.AudioSource.CAMCORDER),
    RAW("Raw", "Unprocessed, for music and pro work", MediaRecorder.AudioSource.UNPROCESSED),
}

@Serializable
data class RecordingConfig(
    val format: AudioFormatType = AudioFormatType.M4A,
    val sampleRate: Int = 48000,
    val channels: Int = 1,
    val bitrateKbps: Int = 96,
    val source: MicSource = MicSource.VOICE,
    val noiseSuppression: Boolean = true,
    val autoGain: Boolean = false,
    val echoCancel: Boolean = false,
    val gainDb: Int = 0,
    val skipSilence: Boolean = false,
) {
    /** Opus only encodes at a few fixed rates. */
    val effectiveSampleRate: Int
        get() = if (format == AudioFormatType.OPUS && sampleRate !in OPUS_RATES) 48000 else sampleRate

    fun bytesPerHour(): Long = when (format) {
        AudioFormatType.WAV -> effectiveSampleRate.toLong() * channels * 2 * 3600
        AudioFormatType.FLAC -> effectiveSampleRate.toLong() * channels * 2 * 3600 * 6 / 10
        else -> bitrateKbps * 1000L / 8 * 3600
    }

    fun summary(): String {
        val rate = if (effectiveSampleRate % 1000 == 0) "${effectiveSampleRate / 1000} kHz"
        else "%.1f kHz".format(effectiveSampleRate / 1000f)
        val quality = if (format == AudioFormatType.WAV || format == AudioFormatType.FLAC) "16-bit" else "$bitrateKbps kbps"
        val ch = if (channels == 2) "Stereo" else "Mono"
        return "${format.label} · $rate · $quality · $ch"
    }

    companion object {
        val OPUS_RATES = setOf(8000, 12000, 16000, 24000, 48000)
    }
}

enum class Preset(val label: String, val description: String, val config: RecordingConfig) {
    MEMO(
        "Memo", "Quick notes, small files",
        RecordingConfig(AudioFormatType.M4A, 44100, 1, 64, MicSource.VOICE, noiseSuppression = true),
    ),
    MEETING(
        "Meeting", "Clear speech from around the table",
        RecordingConfig(AudioFormatType.M4A, 48000, 1, 96, MicSource.ROOM, noiseSuppression = true, autoGain = true),
    ),
    LECTURE(
        "Lecture", "Distant speaker, hours of audio",
        RecordingConfig(AudioFormatType.OPUS, 48000, 1, 32, MicSource.VOICE, noiseSuppression = true, autoGain = true, gainDb = 6),
    ),
    INTERVIEW(
        "Interview", "Two or more voices in stereo",
        RecordingConfig(AudioFormatType.M4A, 48000, 2, 160, MicSource.ROOM, noiseSuppression = true),
    ),
    MUSIC(
        "Music", "Lossless, no processing",
        RecordingConfig(AudioFormatType.WAV, 48000, 2, 0, MicSource.RAW, noiseSuppression = false),
    ),
}
