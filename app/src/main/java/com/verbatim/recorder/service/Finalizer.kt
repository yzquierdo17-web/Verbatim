package com.verbatim.recorder.service

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import android.content.Context
import com.verbatim.recorder.Graph
import com.verbatim.recorder.audio.AudioFormatType
import com.verbatim.recorder.audio.Codec
import com.verbatim.recorder.audio.PcmMath
import com.verbatim.recorder.audio.RecordingConfig
import com.verbatim.recorder.data.Bookmark
import com.verbatim.recorder.data.Recording
import com.verbatim.recorder.data.TranscriptSegment
import com.verbatim.recorder.insights.Processing
import com.verbatim.recorder.transcribe.Transcriber
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Written next to the .pcm while recording, so a crashed session can be rebuilt. */
@Serializable
data class PartialMeta(
    val id: String,
    val title: String,
    val preset: String,
    val createdAt: Long,
    val config: RecordingConfig,
    val bookmarks: List<Long> = emptyList(),
    /** Label for each entry in [bookmarks] ("" = unnamed). */
    val bookmarkLabels: List<String> = emptyList(),
    val segments: List<TranscriptSegment> = emptyList(),
    val attendees: List<String> = emptyList(),
    /** Title came from the calendar or the user: smart titles leave it alone. */
    val fixedTitle: Boolean = false,
)

object Finalizer {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun metaFile(id: String) = File(Graph.library.partialDir, "$id.json")
    fun pcmFile(id: String) = File(Graph.library.partialDir, "$id.pcm")

    fun writeMeta(meta: PartialMeta) {
        val tmp = File(Graph.library.partialDir, "${meta.id}.json.tmp")
        tmp.writeText(json.encodeToString(PartialMeta.serializer(), meta))
        tmp.renameTo(metaFile(meta.id))
    }

    /** Encodes the raw capture into the chosen format and adds it to the library. */
    fun finalize(context: Context, meta: PartialMeta, peaks: ByteArray?, onProgress: (Float) -> Unit = {}): Recording? {
        val lib = Graph.library
        val cfg = meta.config
        val rate = cfg.effectiveSampleRate
        val ch = cfg.channels
        val pcm = pcmFile(meta.id)
        if (!pcm.exists() || pcm.length() < rate * ch * 2L / 5) { // under 0.2 s: nothing worth keeping
            pcm.delete(); metaFile(meta.id).delete(); return null
        }
        // Opus encoding needs Android 10+; older phones get M4A instead
        var format = if (cfg.format == AudioFormatType.OPUS && android.os.Build.VERSION.SDK_INT < 29) AudioFormatType.M4A else cfg.format
        var out = File(lib.dir, "${meta.id}.${format.ext}")
        try {
            Codec.encode(pcm, out, rate, ch, format, cfg.bitrateKbps, onProgress)
            if (!Codec.isPlayable(out)) throw IllegalStateException(S(R.string.encoded_file_failed_validation))
        } catch (e: Exception) {
            // Encoder unavailable on this phone: keep the audio as lossless WAV instead of losing it
            out.delete()
            format = AudioFormatType.WAV
            out = File(lib.dir, "${meta.id}.wav")
            Codec.writeWav(pcm, out, rate, ch)
        }
        val pk = peaks?.takeIf { it.isNotEmpty() } ?: PcmMath.computePeaks(pcm, rate, ch)
        lib.savePeaks(meta.id, pk)
        val rec = Recording(
            id = meta.id,
            title = meta.title,
            fileName = out.name,
            format = format,
            durationMs = PcmMath.durationMs(pcm.length(), rate, ch),
            createdAt = meta.createdAt,
            sizeBytes = out.length(),
            sampleRate = rate,
            channels = ch,
            bitrateKbps = if (format == AudioFormatType.WAV) 0 else cfg.bitrateKbps,
            preset = meta.preset,
            bookmarks = meta.bookmarks.mapIndexed { i, ms -> Bookmark(ms, meta.bookmarkLabels.getOrNull(i).orEmpty()) },
            segments = meta.segments,
            attendees = meta.attendees,
            titleEdited = meta.fixedTitle,
            transcript = if (meta.segments.isEmpty()) null else Transcriber.plainText(meta.segments) { "Speaker ${it + 1}" },
        )
        lib.add(rec)
        if (meta.segments.isNotEmpty()) runCatching { Processing.applyOfflineInsights(rec.id) }
        pcm.delete()
        metaFile(meta.id).delete()
        if (Graph.settings.autoBackup.value) runCatching { lib.exportToSharedStorage(rec) }
        return rec
    }

    /** Rebuilds recordings interrupted by a crash, reboot or the OS killing the app. */
    fun recoverOrphans(context: Context) {
        val metas = Graph.library.partialDir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        for (f in metas) {
            val meta = runCatching { json.decodeFromString(PartialMeta.serializer(), f.readText()) }.getOrNull()
            if (meta == null) { f.delete(); continue }
            if (meta.id == RecorderHub.activeId) continue
            runCatching { finalize(context, meta.copy(title = meta.title + " (recovered)"), null) }
        }
    }
}
