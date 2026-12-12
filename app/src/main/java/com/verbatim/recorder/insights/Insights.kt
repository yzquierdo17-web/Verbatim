package com.verbatim.recorder.insights

import kotlin.math.ln

/**
 * Offline text analysis that works on every phone: extractive summary (most informative
 * sentences), action items (commitment/request phrasing), keywords and a suggested title.
 * Pure Kotlin, unit-tested.
 */
object Insights {
    data class Result(
        val summary: List<String>,
        val actionItems: List<String>,
        val keywords: List<String>,
        val title: String?,
    )

    private val STOP = """
        a about above after again against all am an and any are aren't as at be because been before being below between both but by
        can can't cannot could couldn't did didn't do does doesn't doing don't down during each few for from further had hadn't has hasn't
        have haven't having he he'd he'll he's her here here's hers herself him himself his how how's i i'd i'll i'm i've if in into is isn't
        it it's its itself let's me more most mustn't my myself no nor not of off on once only or other ought our ours ourselves out over own
        same shan't she she'd she'll she's should shouldn't so some such than that that's the their theirs them themselves then there there's
        these they they'd they'll they're they've this those through to too under until up very was wasn't we we'd we'll we're we've were weren't
        what what's when when's where where's which while who who's whom why why's with won't would wouldn't you you'd you'll you're you've your
        yours yourself yourselves yeah yes okay ok um uh like just really right so well know think going gonna got get gets thing things also
        actually basically kind sort lot lots mean maybe something anything everything one two three now go say said see want wanna yep oh hey
        thanks thank good great sure little bit much many way back time still even make made need us
    """.trim().split(Regex("\\s+")).toSet()

    private val ACTION = Regex(
        "\\b(need(s)? to|have to|has to|must|should|will|i'll|we'll|you'll|going to|gonna|let's|let us|follow[- ]?up|action item|to-?do|" +
            "remind|make sure|don't forget|deadline|due|by (monday|tuesday|wednesday|thursday|friday|saturday|sunday|tomorrow|tonight|next week|end of)|" +
            "can you|could you|please|send|schedule|book|call|email|review|finish|submit|prepare)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun sentences(text: String): List<String> =
        text.replace(Regex("\\s+"), " ")
            .split(Regex("(?<=[.!?])\\s+|(?<=\\n)"))
            .flatMap { s -> if (s.length > 260) s.chunked(220) else listOf(s) }
            .map { it.trim().removePrefix("- ") }
            .filter { it.split(' ').size >= 4 }

    private fun words(s: String) = Regex("[\\p{L}][\\p{L}'-]+").findAll(s.lowercase()).map { it.value.trim('\'', '-') }.toList()

    fun analyze(text: String, maxSummary: Int = 5): Result {
        val sents = sentences(text)
        if (sents.isEmpty()) return Result(emptyList(), emptyList(), emptyList(), null)
        val tf = HashMap<String, Int>()
        val df = HashMap<String, Int>()
        val sentWords = sents.map { s -> words(s).filter { it !in STOP && it.length > 2 } }
        for (ws in sentWords) {
            ws.forEach { tf[it] = (tf[it] ?: 0) + 1 }
            ws.toSet().forEach { df[it] = (df[it] ?: 0) + 1 }
        }
        val n = sents.size.toDouble()
        fun weight(w: String) = (tf[w] ?: 0) * ln(1 + n / (df[w] ?: 1))

        // Summary: highest-scoring sentences, kept in original order
        val scored = sents.indices.map { i ->
            val ws = sentWords[i]
            val score = if (ws.isEmpty()) 0.0 else ws.sumOf { weight(it) } / (4 + ws.size) * (if (i < 3) 1.15 else 1.0)
            i to score
        }
        val take = maxSummary.coerceAtMost(maxOf(1, sents.size / 3))
        val summary = scored.sortedByDescending { it.second }.take(take).map { it.first }.sorted().map { tidy(sents[it]) }

        val actions = sents.filter { ACTION.containsMatchIn(it) && !it.trim().endsWith("?") || it.contains(Regex("\\b(can|could) you\\b", RegexOption.IGNORE_CASE)) }
            .filter { ACTION.containsMatchIn(it) }
            .map { tidy(it) }
            .distinct()
            .take(8)

        val keywords = tf.keys.filter { (tf[it] ?: 0) >= 2 }.sortedByDescending { weight(it) }.take(8)

        return Result(summary, actions, keywords, suggestTitle(text, sentWords, ::weight))
    }

    private fun tidy(s: String): String = s.trim().replaceFirstChar { it.uppercase() }.let { if (it.last() in ".!?") it else "$it." }

    private fun suggestTitle(text: String, sentWords: List<List<String>>, weight: (String) -> Double): String? {
        // Best repeated two-word phrase ("budget review"), plus the most mentioned name
        val bigrams = HashMap<String, Int>()
        for (ws in sentWords) for (i in 0 until ws.size - 1) {
            val b = ws[i] + " " + ws[i + 1]
            bigrams[b] = (bigrams[b] ?: 0) + 1
        }
        val phrase = bigrams.filter { it.value >= 2 }.maxByOrNull { it.value * (weight(it.key.substringBefore(' ')) + weight(it.key.substringAfter(' '))) }?.key
        val names = Regex("(?<![.!?]\\s)(?<!^)\\b([A-Z][a-z]{2,})\\b").findAll(text).map { it.value }
            .filter { it.lowercase() !in STOP }
            .groupingBy { it }.eachCount()
            .filter { it.value >= 2 }
            .maxByOrNull { it.value }?.key
        val top = sentWords.flatten().filter { it.length > 3 }.distinct().sortedByDescending { weight(it) }.take(2)
        val core = phrase?.titleCase() ?: top.joinToString(" & ") { it.titleCase() }.ifBlank { return null }
        return if (names != null && !core.contains(names, ignoreCase = true)) "$core · $names" else core
    }

    private fun String.titleCase() = split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    /** Splits long text into pieces that fit an on-device model (~4k tokens ≈ 12k chars). */
    fun chunksForModel(text: String, maxChars: Int = 9000): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        for (s in text.split(Regex("(?<=[.!?\\n])\\s+"))) {
            if (sb.length + s.length > maxChars && sb.isNotEmpty()) { out += sb.toString(); sb.clear() }
            sb.append(s).append(' ')
        }
        if (sb.isNotBlank()) out += sb.toString()
        return out
    }
}
