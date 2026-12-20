package com.verbatim.recorder.insights

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import android.content.Context
import com.verbatim.recorder.Graph
import com.verbatim.recorder.data.Recording
import com.verbatim.recorder.data.TranscriptSegment
import com.verbatim.recorder.transcribe.Transcriber

/** Transcript → summary → action items → smart title, shared by the player and the recorder. */
object Processing {

    fun textOf(r: Recording): String =
        if (r.segments.isNotEmpty()) Transcriber.plainText(r.segments) { r.speakerName(it) } else r.transcript.orEmpty()

    /** Fast offline insights; applied straight after any transcript arrives. */
    fun applyOfflineInsights(id: String) {
        val lib = Graph.library
        val r = lib.get(id) ?: return
        val text = textOf(r)
        if (text.isBlank()) return
        val res = Insights.analyze(text)
        val retitle = Graph.settings.autoTitle.value && !r.titleEdited && res.title != null
        lib.update(id) {
            it.copy(
                summary = it.summary.ifEmpty { res.summary },
                actionItems = res.actionItems,
                keywords = res.keywords,
                title = if (retitle) res.title!! else it.title,
            )
        }
    }

    fun saveTranscript(id: String, segments: List<TranscriptSegment>) {
        val lib = Graph.library
        lib.update(id) { r ->
            r.copy(
                segments = segments,
                transcript = Transcriber.plainText(segments) { r.speakerName(it) },
                summary = emptyList(),
            )
        }
        applyOfflineInsights(id)
    }

    suspend fun transcribe(context: Context, id: String, labelSpeakers: Boolean, onProgress: (Float, List<TranscriptSegment>) -> Unit) {
        val lib = Graph.library
        val r = lib.get(id) ?: return
        val result = Transcriber.transcribe(context, lib.file(r), labelSpeakers, onProgress)
        saveTranscript(id, result.segments)
    }

    /** Gemini Nano when the phone has it, otherwise the offline summary. Returns which engine ran. */
    suspend fun summarize(context: Context, id: String, onStatus: (String) -> Unit): String {
        val lib = Graph.library
        val r = lib.get(id) ?: return ""
        val text = textOf(r)
        if (text.isBlank()) throw IllegalStateException(S(R.string.transcribe_the_recording_first))
        val conversation = r.segments.any { it.speaker >= 0 }
        val bullets = GeminiNano.summarize(context, text, conversation, onStatus)
        val res = Insights.analyze(text)
        lib.update(id) { it.copy(summary = bullets ?: res.summary, actionItems = res.actionItems, keywords = res.keywords) }
        return if (bullets != null) "Gemini Nano" else "offline summary"
    }
}
