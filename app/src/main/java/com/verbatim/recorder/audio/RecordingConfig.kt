package com.verbatim.recorder.audio

import android.media.MediaRecorder
import com.verbatim.recorder.R
import com.verbatim.recorder.S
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
enum class MicSource(private val labelRes: Int, private val descRes: Int, val androidSource: Int) {
    STANDARD(R.string.mic_standard, R.string.mic_standard_desc, MediaRecorder.AudioSource.MIC),
    VOICE(R.string.mic_voice, R.string.mic_voice_desc, MediaRecorder.AudioSource.VOICE_RECOGNITION),
    ROOM(R.string.mic_room, R.string.mic_room_desc, MediaRecorder.AudioSource.CAMCORDER),
    RAW(R.string.mic_raw, R.string.mic_raw_desc, MediaRecorder.AudioSource.UNPROCESSED);

    val label: String get() = S(labelRes)
    val description: String get() = S(descRes)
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
        else "%.1f kHz".format(java.util.Locale.ROOT, effectiveSampleRate / 1000f)
        val quality = if (format == AudioFormatType.WAV || format == AudioFormatType.FLAC) "16-bit" else "$bitrateKbps kbps"
        val ch = if (channels == 2) S(R.string.stereo) else S(R.string.mono)
        return "${format.label} · $rate · $quality · $ch"
    }

    companion object {
        val OPUS_RATES = setOf(8000, 12000, 16000, 24000, 48000)
    }
}

enum class Preset(private val labelRes: Int, private val descRes: Int, val config: RecordingConfig) {
    MEMO(
        R.string.preset_memo, R.string.preset_memo_desc,
        RecordingConfig(AudioFormatType.M4A, 44100, 1, 64, MicSource.VOICE, noiseSuppression = true),
    ),
    MEETING(
        R.string.preset_meeting, R.string.preset_meeting_desc,
        RecordingConfig(AudioFormatType.M4A, 48000, 1, 96, MicSource.ROOM, noiseSuppression = true, autoGain = true),
    ),
    LECTURE(
        R.string.preset_lecture, R.string.preset_lecture_desc,
        RecordingConfig(AudioFormatType.OPUS, 48000, 1, 32, MicSource.VOICE, noiseSuppression = true, autoGain = true, gainDb = 6),
    ),
    INTERVIEW(
        R.string.preset_interview, R.string.preset_interview_desc,
        RecordingConfig(AudioFormatType.M4A, 48000, 2, 160, MicSource.ROOM, noiseSuppression = true),
    ),
    MUSIC(
        R.string.preset_music, R.string.preset_music_desc,
        RecordingConfig(AudioFormatType.WAV, 48000, 2, 0, MicSource.RAW, noiseSuppression = false),
    );

    val label: String get() = S(labelRes)
    val description: String get() = S(descRes)
}
