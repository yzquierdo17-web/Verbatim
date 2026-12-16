package com.verbatim.recorder.insights

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.verbatim.recorder.data.Recording
import com.verbatim.recorder.data.TranscriptSegment
import com.verbatim.recorder.ui.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ln

/**
 * "Ask your recording": finds the parts of the transcript that answer a question
 * (BM25 search, works on every phone), then — where Gemini Nano is available — has it
 * write a short answer from just those parts. Everything stays on the phone.
 */
object Ask {
    data class Passage(val startMs: Long, val text: String, val speaker: String?)
    data class Answer(val text: String?, val passages: List<Passage>, val engine: String)

    private val STOP = setOf(
        "the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "is", "are", "was", "were", "what", "who", "when",
        "where", "why", "how", "did", "do", "does", "about", "say", "said", "tell", "me", "it", "that", "this", "with", "they",
        "he", "she", "we", "you", "i", "be", "at", "by", "from", "as", "any", "there",
    )

    /** Light stemming so "moving"/"move", "decided"/"decide" match. */
    fun stem(w: String): String {
        var x = w.removeSuffix("'s")
        for (suf in listOf("ings", "ing", "edly", "ed", "es", "s", "ly")) {
            if (x.length > suf.length + 2 && x.endsWith(suf)) { x = x.dropLast(suf.length); break }
        }
        if (x.length > 3 && x.endsWith("e")) x = x.dropLast(1)
        return x
    }

    private fun terms(s: String) = Regex("[\\p{L}\\p{N}']+").findAll(s.lowercase()).map { it.value }.filter { it !in STOP && it.length > 1 }.map { stem(it) }.toList()

    /** Pure retrieval (unit-tested). */
    fun retrieve(segments: List<TranscriptSegment>, question: String, name: (Int) -> String, k: Int = 5): List<Passage> {
        if (segments.isEmpty()) return emptyList()
        val q = terms(question).toSet()
        if (q.isEmpty()) return emptyList()
        // Score windows of 3 neighbouring lines so answers spanning a pause aren't missed
        val docs = segments.indices.map { i -> segments.subList(i, minOf(i + 3, segments.size)) }
        val docTerms = docs.map { d -> terms(d.joinToString(" ") { it.text }) }
        val avgLen = docTerms.map { it.size }.average().coerceAtLeast(1.0)
        val df = HashMap<String, Int>()
        docTerms.forEach { t -> t.toSet().forEach { df[it] = (df[it] ?: 0) + 1 } }
        val n = docs.size.toDouble()
        fun prefixMatch(t: String, w: String) = t == w || (w.length >= 4 && t.length >= 4 && (t.startsWith(w) || w.startsWith(t)))
        val scores = docTerms.mapIndexed { i, t ->
            var score = 0.0
            for (w in q) {
                val tf = t.count { prefixMatch(it, w) }
                if (tf == 0) continue
                val idf = ln(1 + (n - (df[w] ?: tf) + 0.5) / ((df[w] ?: tf) + 0.5))
                score += idf * tf * 2.2 / (tf + 1.2 * (0.25 + 0.75 * t.size / avgLen))
            }
            i to score
        }.filter { it.second > 0 }.sortedByDescending { it.second }

        val chosen = mutableListOf<Int>()
        for ((i, _) in scores) {
            if (chosen.none { kotlin.math.abs(it - i) < 3 }) chosen += i
            if (chosen.size == k) break
        }
        return chosen.sorted().map { i ->
            val d = docs[i]
            Passage(d.first().startMs, d.joinToString(" ") { it.text }, d.first().speaker.takeIf { it >= 0 }?.let(name))
        }
    }

    suspend fun ask(r: Recording, question: String): Answer {
        val segments = r.segments.ifEmpty {
            // Older plain-text transcripts: treat sentences as untimed lines
            Insights.sentences(r.transcript.orEmpty()).map { TranscriptSegment(0, 0, it) }
        }
        val passages = retrieve(segments, question, { r.speakerName(it) })
        if (passages.isEmpty()) return Answer(null, emptyList(), "search")
        val answer = withContext(Dispatchers.IO) { runCatching { gemini(question, passages) }.getOrNull() }
        return Answer(answer, passages, if (answer != null) "Gemini Nano" else "search")
    }

    private suspend fun gemini(question: String, passages: List<Passage>): String? {
        val model = Generation.getClient()
        if (model.checkStatus() != FeatureStatus.AVAILABLE) return null
        val context = passages.joinToString("\n") { p ->
            "[${formatDuration(p.startMs)}]" + (p.speaker?.let { " $it:" } ?: "") + " " + p.text
        }.take(9000)
        val prompt = """
            You answer questions about a voice recording using only the transcript excerpts below.
            If the excerpts don't contain the answer, say you couldn't find it. Answer in 1-3 short sentences.

            Transcript excerpts:
            $context

            Question: $question
            Answer:
        """.trimIndent()
        val response = model.generateContent(prompt)
        return response.candidates.firstOrNull()?.text?.trim()?.takeIf { it.isNotBlank() }
    }
}
