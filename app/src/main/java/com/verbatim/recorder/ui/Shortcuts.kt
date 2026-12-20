package com.verbatim.recorder.ui

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import android.view.KeyEvent
import com.verbatim.recorder.Graph
import com.verbatim.recorder.data.Bookmark
import com.verbatim.recorder.playback.Playback
import com.verbatim.recorder.service.RecStatus
import com.verbatim.recorder.service.RecorderHub
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow

/** UI-level shortcut actions the root screen reacts to. */
sealed interface UiShortcut {
    data object ClosePlayer : UiShortcut
    data class Tab(val index: Int) : UiShortcut
    data object StartRecording : UiShortcut
}

/**
 * Hardware keyboard shortcuts (Chromebooks, tablets with keyboards, desktop mode).
 * Only handled when nothing else (like a text field) used the key first.
 */
object Shortcuts {
    val ui = MutableSharedFlow<UiShortcut>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val help get() = listOf(
        "Space" to S(R.string.play_pause),
        "R" to S(R.string.start_stop_recording),
        "P" to S(R.string.pause_resume_recording),
        "B" to S(R.string.add_bookmark),
        "← →" to S(R.string.back_forward_5_seconds),
        "Esc" to S(R.string.close_player),
        "Ctrl + 1 / 2 / 3" to S(R.string.record_library_settings),
    )

    fun handle(activity: MainActivity, e: KeyEvent): Boolean {
        val rec = RecorderHub.state.value
        val ctrl = e.isCtrlPressed
        when {
            ctrl && e.keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_3 -> ui.tryEmit(UiShortcut.Tab(e.keyCode - KeyEvent.KEYCODE_1))
            e.keyCode == KeyEvent.KEYCODE_SPACE || e.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (Playback.currentId.value == null) return false
                Playback.toggle()
            }
            e.keyCode == KeyEvent.KEYCODE_R -> {
                if (rec.active) RecorderHub.send(activity, RecorderHub.ACTION_STOP)
                else if (rec.status == RecStatus.IDLE) ui.tryEmit(UiShortcut.StartRecording)
            }
            e.keyCode == KeyEvent.KEYCODE_P -> {
                if (!rec.active) return false
                RecorderHub.send(activity, RecorderHub.ACTION_TOGGLE_PAUSE)
            }
            e.keyCode == KeyEvent.KEYCODE_B -> {
                if (rec.active) RecorderHub.send(activity, RecorderHub.ACTION_BOOKMARK)
                else {
                    val id = Playback.currentId.value ?: return false
                    val at = Playback.position()
                    Graph.library.update(id) { it.copy(bookmarks = (it.bookmarks + Bookmark(at)).sortedBy { b -> b.ms }) }
                    UndoBus.show(S(R.string.bookmark_added_at, formatDuration(at)), null)
                }
            }
            e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (Playback.currentId.value == null) return false
                val delta = if (e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -5_000 else 5_000
                Playback.seekTo((Playback.position() + delta).coerceAtLeast(0))
            }
            e.keyCode == KeyEvent.KEYCODE_ESCAPE -> ui.tryEmit(UiShortcut.ClosePlayer)
            else -> return false
        }
        return true
    }
}
