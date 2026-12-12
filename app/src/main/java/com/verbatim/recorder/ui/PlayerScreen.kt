@file:OptIn(ExperimentalMaterial3Api::class)

package com.verbatim.recorder.ui

import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verbatim.recorder.Graph
import com.verbatim.recorder.data.Bookmark
import com.verbatim.recorder.transcribe.Transcriber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Thin MediaPlayer wrapper with variable speed. */
private class PlayerController(file: File) {
    private val mp: MediaPlayer? = runCatching {
        MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            setDataSource(file.absolutePath)
            prepare()
        }
    }.getOrNull()

    val ok get() = mp != null
    val durationMs: Long = mp?.duration?.toLong()?.coerceAtLeast(0) ?: 0L

    fun play(speed: Float) {
        val p = mp ?: return
        p.start()
        runCatching { p.playbackParams = p.playbackParams.setSpeed(speed) }
    }

    fun pause() { mp?.takeIf { it.isPlaying }?.pause() }
    fun setSpeed(speed: Float) { mp?.takeIf { it.isPlaying }?.let { p -> runCatching { p.playbackParams = p.playbackParams.setSpeed(speed) } } }
    fun seekTo(ms: Long) { mp?.seekTo(ms, MediaPlayer.SEEK_CLOSEST) }
    fun position(): Long = mp?.currentPosition?.toLong() ?: 0L
    fun isPlaying() = mp?.isPlaying == true
    fun release() { mp?.release() }
}

private val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 0.5f)

@Composable
fun PlayerScreen(id: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val lib = Graph.library
    val all by lib.items.collectAsStateWithLifecycle()
    val rec = all.firstOrNull { it.id == id }
    BackHandler(onBack = onClose)
    if (rec == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }

    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val file = remember(rec.fileName) { lib.file(rec) }
    val peaks = remember(rec.fileName) { lib.peaks(rec.id) ?: ByteArray(0) }
    val player = remember(rec.fileName) { PlayerController(file) }
    DisposableEffect(player) { onDispose { player.release() } }

    var pos by remember(rec.fileName) { mutableLongStateOf(0L) }
    var playing by remember(rec.fileName) { mutableStateOf(false) }
    var speed by rememberSaveable { mutableFloatStateOf(1f) }
    val duration = player.durationMs.takeIf { it > 0 } ?: rec.durationMs

    var menuOpen by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var notes by remember(rec.id) { mutableStateOf(rec.notes) }
    var transcribing by remember { mutableStateOf(false) }
    var liveTranscript by remember { mutableStateOf("") }
    var transcriptError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(player, playing) {
        while (playing) {
            pos = player.position()
            if (!player.isPlaying()) { playing = false; pos = duration }
            delay(40)
        }
    }
    LaunchedEffect(notes) {
        delay(600)
        if (lib.get(rec.id)?.notes != notes) lib.update(rec.id) { it.copy(notes = notes) }
    }

    fun seek(ms: Long) {
        val c = ms.coerceIn(0, duration)
        player.seekTo(c); pos = c
    }
    fun toggle() {
        if (playing) { player.pause(); playing = false }
        else {
            if (pos >= duration - 100) seek(0)
            player.play(speed); playing = true
        }
    }
    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = {},
                actions = {
                    IconButton(onClick = { lib.update(rec.id) { it.copy(starred = !it.starred) } }) {
                        Icon(
                            if (rec.starred) Icons.Filled.Star else Icons.Filled.StarBorder, "Star",
                            tint = if (rec.starred) VColors.Warn else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(onClick = {
                        scope.launch {
                            val i = withContext(Dispatchers.IO) { runCatching { lib.shareIntent(rec) }.getOrNull() }
                            if (i != null) ctx.startActivity(i) else toast("Couldn't share this file")
                        }
                    }) { Icon(Icons.Filled.Share, "Share") }
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menuOpen = false; dialog = "rename" })
                            DropdownMenuItem(text = { Text("Move to folder") }, leadingIcon = { Icon(Icons.Filled.Folder, null) }, onClick = { menuOpen = false; dialog = "folder" })
                            DropdownMenuItem(text = { Text("Trim") }, leadingIcon = { Icon(Icons.Filled.ContentCut, null) }, onClick = { menuOpen = false; player.pause(); playing = false; dialog = "trim" })
                            DropdownMenuItem(
                                text = { Text("Save copy to phone") },
                                leadingIcon = { Icon(Icons.Filled.SaveAlt, null) },
                                onClick = {
                                    menuOpen = false
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) { runCatching { lib.exportToSharedStorage(rec) }.getOrNull() != null }
                                        toast(if (ok) "Saved to Recordings › Verbatim" else "Couldn't save a copy")
                                    }
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Move to trash", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menuOpen = false; dialog = "delete" },
                            )
                        }
                    }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            Text(rec.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(
                listOf(
                    formatDateTime(rec.createdAt),
                    rec.format.ext.uppercase(),
                    "${rec.sampleRate / 1000.0} kHz".replace(".0 kHz", " kHz"),
                    if (rec.channels == 2) "Stereo" else "Mono",
                    formatSize(rec.sizeBytes),
                ).joinToString(" · ") + if (rec.folder.isNotBlank()) " · ${rec.folder}" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!player.ok) {
                Text("This file can't be played on this phone.", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            }
            busy?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
            }

            Spacer(Modifier.height(24.dp))
            SeekWaveform(
                peaks = peaks,
                progress = if (duration > 0) pos.toFloat() / duration else 0f,
                markers = if (duration > 0) rec.bookmarks.map { it.ms.toFloat() / duration } else emptyList(),
                onSeek = { f -> seek((f * duration).toLong()) },
                modifier = Modifier.fillMaxWidth().height(96.dp),
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text(formatDuration(pos), style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono))
                Spacer(Modifier.weight(1f))
                Text("-" + formatDuration(duration - pos), style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                AssistChip(
                    onClick = {
                        speed = SPEEDS[(SPEEDS.indexOf(speed) + 1) % SPEEDS.size]
                        player.setSpeed(speed)
                    },
                    label = { Text("${speed}×".replace(".0×", "×"), style = MaterialTheme.typography.labelLarge.copy(fontFamily = Mono)) },
                )
                IconButton(onClick = { seek(pos - 10_000) }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Replay10, "Back 10 seconds", Modifier.size(30.dp)) }
                FilledIconButton(
                    onClick = { toggle() },
                    enabled = player.ok,
                    modifier = Modifier.size(72.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
                ) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play", Modifier.size(38.dp))
                }
                IconButton(onClick = { seek(pos + 30_000) }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Forward30, "Forward 30 seconds", Modifier.size(30.dp)) }
                AssistChip(
                    onClick = {
                        lib.update(rec.id) { it.copy(bookmarks = (it.bookmarks + Bookmark(pos)).sortedBy { b -> b.ms }) }
                    },
                    label = { Text("Mark") },
                    leadingIcon = { Icon(Icons.Filled.Flag, null, Modifier.size(16.dp)) },
                )
            }

            if (rec.bookmarks.isNotEmpty()) {
                SectionLabel("Bookmarks")
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column {
                        rec.bookmarks.forEachIndexed { i, b ->
                            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Surface(onClick = { seek(b.ms) }, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Flag, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Text(formatDuration(b.ms), style = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono))
                                    Spacer(Modifier.width(10.dp))
                                    Text(b.label.ifBlank { "Bookmark ${i + 1}" }, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                                    IconButton(onClick = { lib.update(rec.id) { it.copy(bookmarks = it.bookmarks - b) } }) {
                                        Icon(Icons.Filled.Close, "Remove bookmark", Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            SectionLabel("Notes")
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                placeholder = { Text("Add notes, action items, names…") },
                minLines = 3,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            SectionLabel("Transcript")
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    val text = rec.transcript
                    when {
                        transcribing -> {
                            Text("Transcribing on this phone… nothing is uploaded.", style = MaterialTheme.typography.labelMedium)
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                            if (liveTranscript.isNotBlank()) Text(liveTranscript, style = MaterialTheme.typography.bodyMedium)
                        }
                        text != null -> {
                            SelectionContainer { Text(text.ifBlank { "(no speech found)" }, style = MaterialTheme.typography.bodyMedium) }
                            Row(Modifier.padding(top = 8.dp)) {
                                TextButton(onClick = { clipboard.setText(AnnotatedString(text)); toast("Transcript copied") }) {
                                    Icon(Icons.Filled.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copy")
                                }
                                TextButton(onClick = {
                                    ctx.startActivity(
                                        Intent.createChooser(
                                            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, rec.title).putExtra(Intent.EXTRA_TEXT, text),
                                            "Share transcript",
                                        )
                                    )
                                }) { Icon(Icons.Filled.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Share") }
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { lib.update(rec.id) { it.copy(transcript = null) } }) { Text("Redo") }
                            }
                        }
                        else -> {
                            Text(
                                "Turn this recording into searchable text, privately on your phone.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = {
                                transcribing = true; transcriptError = null; liveTranscript = ""
                                scope.launch {
                                    try {
                                        val t = Transcriber.transcribe(ctx, file) { liveTranscript = it }
                                        lib.update(rec.id) { it.copy(transcript = t) }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        transcriptError = e.message ?: "Transcription failed"
                                    } finally {
                                        transcribing = false
                                    }
                                }
                            }) {
                                Icon(Icons.Filled.Subtitles, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Transcribe")
                            }
                        }
                    }
                    transcriptError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    when (dialog) {
        "rename" -> TextFieldDialog("Rename", rec.title, onDismiss = { dialog = null }) { t ->
            if (t.isNotBlank()) lib.update(rec.id) { it.copy(title = t) }
            dialog = null
        }
        "folder" -> TextFieldDialog(
            "Move to folder", rec.folder, confirmLabel = "Move",
            suggestions = lib.folders().filter { it != rec.folder },
            onDismiss = { dialog = null },
        ) { f -> lib.update(rec.id) { it.copy(folder = f) }; dialog = null }
        "delete" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Move to trash?") },
            text = { Text("You can restore it from Library › Trash for 30 days.") },
            confirmButton = { TextButton(onClick = { dialog = null; lib.trash(rec.id); onClose() }) { Text("Move to trash", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
        "trim" -> TrimDialog(peaks = peaks, durationMs = duration, onDismiss = { dialog = null }) { start, end ->
            dialog = null
            busy = "Trimming…"
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { lib.trim(rec, start, end) } }
                busy = null
                toast(if (r.isSuccess) "Trimmed to ${formatDuration(end - start)}" else "Trim failed: ${r.exceptionOrNull()?.message}")
            }
        }
    }
}

@Composable
private fun TrimDialog(peaks: ByteArray, durationMs: Long, onDismiss: () -> Unit, onApply: (Long, Long) -> Unit) {
    var range by remember { mutableStateOf(0f..1f) }
    val start = (range.start * durationMs).toLong()
    val end = (range.endInclusive * durationMs).toLong()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Trim") },
        text = {
            Column {
                SeekWaveform(peaks, progress = 1f, markers = emptyList(), onSeek = {}, dimOutside = range, modifier = Modifier.fillMaxWidth().height(64.dp))
                RangeSlider(value = range, onValueChange = { range = it })
                Row(Modifier.fillMaxWidth()) {
                    Text(formatDuration(start, true), style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono))
                    Spacer(Modifier.weight(1f))
                    Text(formatDuration(end, true), style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Keeps ${formatDuration(end - start)}. The trimmed-off audio is removed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onApply(start, end) }, enabled = end - start > 500) { Text("Trim") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
