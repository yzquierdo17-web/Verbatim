package com.verbatim.recorder.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.verbatim.recorder.data.TranscriptSegment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class RecStatus { IDLE, RECORDING, PAUSED, SAVING }

data class RecState(
    val status: RecStatus = RecStatus.IDLE,
    val elapsedMs: Long = 0,
    val level: Float = 0f,
    val live: List<Float> = emptyList(),
    val bookmarks: List<Long> = emptyList(),
    val bookmarkLabels: List<String> = emptyList(),
    val saveProgress: Float = 0f,
    val lastSavedId: String? = null,
    val error: String? = null,
    val liveSegments: List<TranscriptSegment> = emptyList(),
    val livePartial: String = "",
    val warning: String? = null,
) {
    val active get() = status == RecStatus.RECORDING || status == RecStatus.PAUSED
}

/** Bridge between the UI / tile / notification and the recording service. */
object RecorderHub {
    internal val mutableState = MutableStateFlow(RecState())
    val state: StateFlow<RecState> = mutableState

    /** Id of the recording in progress, so crash recovery never touches it. */
    @Volatile var activeId: String? = null

    const val ACTION_START = "com.verbatim.recorder.START"
    const val ACTION_PAUSE = "com.verbatim.recorder.PAUSE"
    const val ACTION_RESUME = "com.verbatim.recorder.RESUME"
    const val ACTION_TOGGLE_PAUSE = "com.verbatim.recorder.TOGGLE_PAUSE"
    const val ACTION_BOOKMARK = "com.verbatim.recorder.BOOKMARK"
    const val ACTION_STOP = "com.verbatim.recorder.STOP"
    const val ACTION_DISCARD = "com.verbatim.recorder.DISCARD"

    const val EXTRA_MAX_MIN = "max_min"
    const val EXTRA_TITLE = "title"

    /** [maxDurationMin] > 0 stops automatically (scheduled recordings); [title] overrides the auto name. */
    fun start(context: Context, maxDurationMin: Int = 0, title: String? = null) {
        mutableState.value = mutableState.value.copy(error = null)
        ContextCompat.startForegroundService(
            context,
            Intent(context, RecordingService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_MAX_MIN, maxDurationMin)
                .putExtra(EXTRA_TITLE, title),
        )
    }

    const val EXTRA_LABEL = "label"

    fun send(context: Context, action: String, label: String? = null) {
        if (!state.value.active) return
        context.startService(Intent(context, RecordingService::class.java).setAction(action).putExtra(EXTRA_LABEL, label))
    }

    fun clearLastSaved() {
        mutableState.value = mutableState.value.copy(lastSavedId = null)
    }
}
