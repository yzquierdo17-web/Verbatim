package com.verbatim.recorder

import com.verbatim.recorder.data.TranscriptSegment
import com.verbatim.recorder.insights.Ask
import org.junit.Assert.assertTrue
import org.junit.Test

class AskTest {
    private val segs = listOf(
        TranscriptSegment(0, 4000, "Welcome everyone, let's get started with the weekly sync.", 0),
        TranscriptSegment(4000, 9000, "First up is the marketing launch planned for March.", 0),
        TranscriptSegment(9000, 15000, "On the budget, we decided to cut travel spending by ten percent.", 1),
        TranscriptSegment(15000, 20000, "Mike will send the revised budget to finance on Friday.", 1),
        TranscriptSegment(20000, 26000, "Any other business? The office move is still on hold.", 0),
        TranscriptSegment(26000, 30000, "Okay, thanks all, see you next week.", 0),
    )

    @Test
    fun findsTheRightMoment() {
        val p = Ask.retrieve(segs, "What did they decide about the budget?", { "Speaker ${it + 1}" })
        assertTrue(p.isNotEmpty())
        assertTrue(p.first().text.contains("budget"))
        assertTrue(p.first().startMs in 4000..15000)
    }

    @Test
    fun stemsSimpleWordForms() {
        val p = Ask.retrieve(segs, "when is the office moving", { "S" })
        assertTrue(p.any { it.text.contains("office move") })
    }

    @Test
    fun noMatchGivesNothing() {
        assertTrue(Ask.retrieve(segs, "giraffes", { "S" }).isEmpty())
    }
}
