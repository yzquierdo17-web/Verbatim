package com.verbatim.recorder.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import com.verbatim.recorder.Graph
import com.verbatim.recorder.P
import com.verbatim.recorder.R
import com.verbatim.recorder.S
import com.verbatim.recorder.data.Recording
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Imports files picked in the library or shared from other apps. Runs outside any screen so an
 * import keeps going if the user navigates away; files are handled one at a time.
 */
object Importer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _pending = MutableStateFlow(0)
    /** Files still waiting to be imported. */
    val pending: StateFlow<Int> = _pending

    fun import(ctx: Context, uris: List<Uri>, onDone: (List<Recording>) -> Unit = {}) {
        if (uris.isEmpty()) return
        val app = ctx.applicationContext
        _pending.value += uris.size
        scope.launch {
            val ok = mutableListOf<Recording>()
            val converted = mutableListOf<String>()
            var failed = 0
            for (u in uris) {
                runCatching { Graph.library.importUriDetailed(u) }
                    .onSuccess { (rec, from) -> ok += rec; from?.let(converted::add) }
                    .onFailure { failed++ }
                _pending.value -= 1
            }
            val msg = when {
                ok.isEmpty() && failed == 1 -> S(R.string.can_t_open_this_file)
                else -> buildList {
                    if (ok.isNotEmpty()) add(S(R.string.imported, ok.size))
                    if (converted.size == 1) add(S(R.string.converted_from_s, converted[0]))
                    else if (converted.size > 1) add(P(R.plurals.n_converted, converted.size, converted.size))
                    if (failed > 0) add(P(R.plurals.n_couldnt_open, failed, failed))
                }.joinToString(" · ")
            }
            withContext(Dispatchers.Main) {
                Toast.makeText(app, msg, Toast.LENGTH_LONG).show()
                onDone(ok)
            }
        }
    }

    /** What the system file picker should offer: audio, videos (for their sound) and unlabelled files. */
    val PICKER_TYPES = arrayOf("audio/*", "video/*", "application/ogg", "application/octet-stream")
}
