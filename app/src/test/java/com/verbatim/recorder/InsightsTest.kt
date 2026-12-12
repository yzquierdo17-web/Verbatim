package com.verbatim.recorder

import com.verbatim.recorder.audio.Silence
import com.verbatim.recorder.audio.Vad
import com.verbatim.recorder.insights.Insights
import com.verbatim.recorder.transcribe.Diarizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightsTest {
    private val meeting = """
        Thanks everyone for joining the budget review today. Mike walked us through the quarterly budget numbers and the marketing spend.
        The budget review showed we are ten percent over on travel. Mike said the travel policy needs an update before next quarter.
        We need to send the revised budget to finance by Friday. Sarah will schedule a follow up with the vendors next week.
        Overall the team agreed the budget review was useful and the numbers look healthy otherwise.
    """.trimIndent()

    @Test
    fun summaryActionsAndTitle() {
        val r = Insights.analyze(meeting)
        assertTrue(r.summary.isNotEmpty())
        assertTrue(r.actionItems.any { it.contains("Friday") })
        assertTrue(r.actionItems.any { it.contains("schedule", ignoreCase = true) })
        assertTrue("title was ${r.title}", r.title!!.contains("Budget", ignoreCase = true))
        assertTrue(r.keywords.contains("budget"))
    }

    @Test
    fun emptyTextIsSafe() {
        val r = Insights.analyze("")
        assertTrue(r.summary.isEmpty())
        assertEquals(null, r.title)
    }

    @Test
    fun modelChunksStayUnderLimit() {
        val long = (1..2000).joinToString(" ") { "Sentence number $it is here." }
        val parts = Insights.chunksForModel(long, 5000)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.length <= 5100 })
    }

    @Test
    fun silenceRangesFound() {
        // 2 s loud, 3 s quiet, 2 s loud at 20 peaks/s
        val peaks = ByteArray(140) { i -> if (i in 40 until 100) 2 else 120.toByte() }
        val ranges = Silence.ranges(peaks)
        assertEquals(1, ranges.size)
        assertTrue(ranges[0].first in 2000..2400 && ranges[0].last in 4600..5000)
    }

    @Test
    fun vadSplitsAtPauses() {
        // 30 ms frames: 2 s speech, 2 s silence, 2 s speech
        val e = FloatArray(200) { i -> if (i in 67 until 134) 20f else 3000f }
        val chunks = Vad.chunks(e)
        assertEquals(2, chunks.size)
    }

    @Test
    fun vadCapsLongSpeech() {
        val e = FloatArray(2000) { 3000f } // 60 s of continuous speech
        val chunks = Vad.chunks(e, maxChunkMs = 20_000)
        assertTrue(chunks.size >= 3)
        assertTrue(chunks.all { it.last - it.first <= 21_000 })
    }

    @Test
    fun twoClearlyDifferentVoicesGetTwoSpeakers() {
        val low = Diarizer.Voice(110f, 0.05f, 0.10f, true)
        val high = Diarizer.Voice(230f, 0.09f, 0.22f, true)
        val voices = listOf(low, high, low, high, low, high)
        val labels = Diarizer.cluster(voices, List(6) { 5000L })
        assertEquals(listOf(0, 1, 0, 1, 0, 1), labels)
    }

    @Test
    fun oneVoiceIsUnlabelled() {
        val v = List(6) { Diarizer.Voice(150f + it, 0.06f, 0.12f, true) }
        assertTrue(Diarizer.cluster(v, List(6) { 5000L }).all { it == -1 })
    }
}
