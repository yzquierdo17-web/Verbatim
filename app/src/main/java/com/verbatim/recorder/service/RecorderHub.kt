package com.verbatim.recorder.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class RecStatus { IDLE, RECORDING, PAUSED, SAVING }

data class RecState(
    val status: RecStatus = RecStatus.IDLE,
    val elapsedMs: Long = 0,
    val level: Float = 0f,
    val live: List<Float> = emptyList(),
    val bookmarks: List<Long> = emptyList(),
    val saveProgress: Float = 0f,
    val lastSavedId: String? = null,
    val error: String? = null,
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
    const val ACTION_BOOKMARK = "com.verbatim.recorder.BOOKMARK"
    const val ACTION_STOP = "com.verbatim.recorder.STOP"
    const val ACTION_DISCARD = "com.verbatim.recorder.DISCARD"

    fun start(context: Context) {
        mutableState.value = mutableState.value.copy(error = null)
        ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java).setAction(ACTION_START))
    }

    fun send(context: Context, action: String) {
        if (!state.value.active) return
        context.startService(Intent(context, RecordingService::class.java).setAction(action))
    }

    fun clearLastSaved() {
        mutableState.value = mutableState.value.copy(lastSavedId = null)
    }
}
