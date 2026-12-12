@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.verbatim.recorder.ui

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verbatim.recorder.Graph
import com.verbatim.recorder.data.Bookmark
import com.verbatim.recorder.data.LABEL_COLORS
import com.verbatim.recorder.data.Recording
import com.verbatim.recorder.data.TranscriptSegment
import com.verbatim.recorder.export.ExportKind
import com.verbatim.recorder.export.Exporter
import com.verbatim.recorder.insights.Processing
import com.verbatim.recorder.playback.Playback
import com.verbatim.recorder.transcribe.Transcriber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 0.5f)

@Composable
fun PlayerScreen(id: String, onClose: () -> Unit, embedded: Boolean = false) {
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

    val nowPlaying by Playback.currentId.collectAsStateWithLifecycle()
    val playingFlow by Playback.playing.collectAsStateWithLifecycle()
    val speed by Playback.speed.collectAsStateWithLifecycle()
    val boost by Playback.voiceBoost.collectAsStateWithLifecycle()
    val skip by Playback.skipSilence.collectAsStateWithLifecycle()
    val loopA by Playback.loopA.collectAsStateWithLifecycle()
    val loopB by Playback.loopB.collectAsStateWithLifecycle()
    val isCurrent = nowPlaying == rec.id
    val playing = isCurrent && playingFlow

    var pos by remember(rec.id) { mutableLongStateOf(if (isCurrent) Playback.position() else 0L) }
    val duration = (if (isCurrent) Playback.duration() else 0L).takeIf { it > 0 } ?: rec.durationMs

    var menuOpen by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var notes by remember(rec.id) { mutableStateOf(rec.notes) }
    var renameSpeaker by remember { mutableIntStateOf(-1) }

    var transcribing by remember { mutableStateOf(false) }
    var txProgress by remember { mutableFloatStateOf(0f) }
    var txLive by remember { mutableStateOf<List<TranscriptSegment>>(emptyList()) }
    var txError by remember { mutableStateOf<String?>(null) }
    val labelSpeakersDefault by Graph.settings.labelSpeakers.collectAsStateWithLifecycle()
    var labelSpeakers by remember { mutableStateOf(labelSpeakersDefault) }
    var summarizing by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(isCurrent) {
        while (isCurrent) {
            pos = Playback.position()
            delay(50)
        }
    }
    LaunchedEffect(notes) {
        delay(600)
        if (lib.get(rec.id)?.notes != notes) lib.update(rec.id) { it.copy(notes = notes) }
    }

    fun seek(ms: Long) {
        val c = ms.coerceIn(0, duration)
        pos = c
        if (isCurrent) Playback.seekTo(c)
    }
    fun ensureLoaded() {
        if (!isCurrent) {
            Playback.load(ctx, rec, file, peaks)
            Playback.seekTo(pos)
        }
    }
    fun toggle() {
        if (isCurrent) Playback.toggle()
        else { ensureLoaded(); Playback.toggle() }
    }
    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                navigationIcon = {
                    if (!embedded) IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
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
                            DropdownMenuItem(text = { Text("Trim or cut") }, leadingIcon = { Icon(Icons.Filled.ContentCut, null) }, onClick = { menuOpen = false; Playback.pause(); dialog = "edit" })
                            DropdownMenuItem(text = { Text("Export notes & transcript") }, leadingIcon = { Icon(Icons.Filled.Description, null) }, onClick = { menuOpen = false; dialog = "export" })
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (rec.color > 0) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(Color(LABEL_COLORS[rec.color])))
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    rec.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { dialog = "rename" },
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                listOf(
                    formatDateTime(rec.createdAt),
                    rec.extension.uppercase(),
                    if (rec.sampleRate > 0) "${rec.sampleRate / 1000.0} kHz".replace(".0 kHz", " kHz") else null,
                    if (rec.channels == 2) "Stereo" else "Mono",
                    formatSize(rec.sizeBytes),
                    rec.folder.takeIf { it.isNotBlank() },
                ).filterNotNull().joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TagRow(rec)
            busy?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
            }

            Spacer(Modifier.height(20.dp))
            val markers = buildList {
                if (duration > 0) {
                    rec.bookmarks.forEach { add(it.ms.toFloat() / duration) }
                    loopA?.let { if (isCurrent) add(it.toFloat() / duration) }
                    loopB?.let { if (isCurrent) add(it.toFloat() / duration) }
                }
            }
            SeekWaveform(
                peaks = peaks,
                progress = if (duration > 0) pos.toFloat() / duration else 0f,
                markers = markers,
                onSeek = { f -> seek((f * duration).toLong()) },
                modifier = Modifier.fillMaxWidth().height(96.dp),
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text(formatDuration(pos), style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono))
                Spacer(Modifier.weight(1f))
                Text("-" + formatDuration((duration - pos).coerceAtLeast(0)), style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                AssistChip(
                    onClick = { Playback.setSpeed(SPEEDS[(SPEEDS.indexOf(speed).coerceAtLeast(0) + 1) % SPEEDS.size]) },
                    label = { Text("${speed}×".replace(".0×", "×"), style = MaterialTheme.typography.labelLarge.copy(fontFamily = Mono)) },
                )
                IconButton(onClick = { seek(pos - 10_000) }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Replay10, "Back 10 seconds", Modifier.size(30.dp)) }
                FilledIconButton(
                    onClick = { toggle() },
                    modifier = Modifier.size(72.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
                ) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play", Modifier.size(38.dp))
                }
                IconButton(onClick = { seek(pos + 30_000) }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Forward30, "Forward 30 seconds", Modifier.size(30.dp)) }
                AssistChip(
                    onClick = { lib.update(rec.id) { it.copy(bookmarks = (it.bookmarks + Bookmark(pos)).sortedBy { b -> b.ms }) } },
                    label = { Text("Mark") },
                    leadingIcon = { Icon(Icons.Filled.Flag, null, Modifier.size(16.dp)) },
                )
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                val chipColors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer)
                FilterChip(selected = boost, onClick = { ensureLoaded(); Playback.setVoiceBoost(!boost) }, label = { Text("Voice boost") }, colors = chipColors)
                FilterChip(selected = skip, onClick = { Playback.setSkipSilence(!skip) }, label = { Text("Skip silence") }, colors = chipColors)
                FilterChip(
                    selected = isCurrent && loopA != null,
                    onClick = { ensureLoaded(); if (loopA != null) Playback.clearLoop() else Playback.setLoopA(pos) },
                    label = { Text(if (isCurrent && loopA != null) "A ${formatDuration(loopA!!)}" else "Loop A") },
                    colors = chipColors,
                )
                FilterChip(
                    selected = isCurrent && loopB != null,
                    enabled = isCurrent && loopA != null,
                    onClick = { if (loopB != null) Playback.clearLoop() else Playback.setLoopB(pos) },
                    label = { Text(if (isCurrent && loopB != null) "B ${formatDuration(loopB!!)}" else "Loop B") },
                    colors = chipColors,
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

            // --- Summary & action items --------------------------------------------------
            val hasText = rec.segments.isNotEmpty() || !rec.transcript.isNullOrBlank()
            if (hasText) {
                SectionLabel("Summary")
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        if (rec.summary.isEmpty()) {
                            Text("No summary yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            rec.summary.forEach { line ->
                                Row(Modifier.padding(vertical = 3.dp)) {
                                    Text("•", color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(16.dp))
                                    Text(line, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        if (rec.actionItems.isNotEmpty()) {
                            Text("Action items", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                            rec.actionItems.forEach { a ->
                                Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                                    Icon(Icons.Filled.CheckBoxOutlineBlank, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp).padding(top = 2.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(a, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        if (rec.keywords.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 10.dp)) {
                                rec.keywords.take(6).forEach { k ->
                                    Text(
                                        "#$k", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.padding(vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        summarizing?.let {
                            Text(it, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 10.dp))
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                        if (summarizing == null) {
                            TextButton(onClick = {
                                summarizing = "Summarising…"
                                scope.launch {
                                    try {
                                        val engine = Processing.summarize(ctx, rec.id) { s -> summarizing = s }
                                        toast("Summary by $engine")
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        toast(e.message ?: "Couldn't summarise")
                                    } finally {
                                        summarizing = null
                                    }
                                }
                            }, modifier = Modifier.padding(top = 4.dp)) {
                                Icon(Icons.Filled.AutoAwesome, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                                Text(if (rec.summary.isEmpty()) "Summarise" else "Summarise again")
                            }
                        }
                    }
                }
            }

            // --- Transcript ----------------------------------------------------------------
            SectionLabel("Transcript")
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    when {
                        transcribing -> {
                            Text("Transcribing on this phone… ${(txProgress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                            LinearProgressIndicator(progress = { txProgress }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                            txLive.takeLast(4).forEach { s -> Text(s.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        rec.segments.isNotEmpty() -> {
                            val current = rec.segments.indexOfLast { pos >= it.startMs }
                            rec.segments.forEachIndexed { i, s ->
                                val active = isCurrent && i == current && pos <= s.endMs + 1500
                                val showSpeaker = s.speaker >= 0 && (i == 0 || rec.segments[i - 1].speaker != s.speaker)
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                        .clickable { ensureLoaded(); seek(s.startMs) }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                ) {
                                    if (showSpeaker) {
                                        Text(
                                            rec.speakerName(s.speaker),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = speakerColor(s.speaker),
                                            modifier = Modifier.clickable { renameSpeaker = s.speaker }.padding(bottom = 2.dp),
                                        )
                                    }
                                    Row {
                                        Text(
                                            formatDuration(s.startMs),
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = Mono),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.width(48.dp).padding(top = 2.dp),
                                        )
                                        Text(s.text, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                            TranscriptActions(rec, onCopy = {
                                clipboard.setText(AnnotatedString(Processing.textOf(rec))); toast("Transcript copied")
                            }, onRedo = { lib.update(rec.id) { it.copy(segments = emptyList(), transcript = null, summary = emptyList(), actionItems = emptyList()) } })
                            if (rec.segments.any { it.speaker >= 0 }) {
                                Text(
                                    "Speaker labels are estimated from voice pitch and tone. Tap a name to rename.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        !rec.transcript.isNullOrBlank() -> {
                            SelectionContainer { Text(rec.transcript, style = MaterialTheme.typography.bodyMedium) }
                            TranscriptActions(rec, onCopy = {
                                clipboard.setText(AnnotatedString(rec.transcript)); toast("Transcript copied")
                            }, onRedo = { lib.update(rec.id) { it.copy(transcript = null, summary = emptyList(), actionItems = emptyList()) } })
                        }
                        else -> {
                            Text(
                                "Turn this recording into searchable, timestamped text, privately on your phone.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Label speakers", modifier = Modifier.weight(1f))
                                Switch(checked = labelSpeakers, onCheckedChange = { labelSpeakers = it })
                            }
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = {
                                transcribing = true; txError = null; txProgress = 0f; txLive = emptyList()
                                scope.launch {
                                    try {
                                        Processing.transcribe(ctx, rec.id, labelSpeakers) { p, segs ->
                                            scope.launch(Dispatchers.Main) { txProgress = p; txLive = segs }
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        txError = e.message ?: "Transcription failed"
                                    } finally {
                                        transcribing = false
                                    }
                                }
                            }) {
                                Icon(Icons.Filled.Subtitles, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Transcribe")
                            }
                        }
                    }
                    txError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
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
            Spacer(Modifier.height(32.dp))
        }
    }

    // --- Dialogs ---------------------------------------------------------------------------
    when (dialog) {
        "rename" -> TextFieldDialog("Rename", rec.title, onDismiss = { dialog = null }) { t ->
            if (t.isNotBlank()) {
                lib.update(rec.id) { it.copy(title = t, titleEdited = true) }
                if (isCurrent) Playback.load(ctx, rec.copy(title = t), file, peaks)
            }
            dialog = null
        }
        "folder" -> TextFieldDialog(
            "Move to folder", rec.folder, confirmLabel = "Move",
            suggestions = lib.folders().filter { it != rec.folder },
            onDismiss = { dialog = null },
        ) { f -> lib.update(rec.id) { it.copy(folder = f) }; dialog = null }
        "tag" -> TextFieldDialog(
            "Add tag", "", confirmLabel = "Add",
            suggestions = lib.tags().filter { it !in rec.tags },
            onDismiss = { dialog = null },
        ) { t ->
            val tag = t.trim().removePrefix("#").lowercase()
            if (tag.isNotBlank()) lib.update(rec.id) { it.copy(tags = (it.tags + tag).distinct()) }
            dialog = null
        }
        "delete" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Move to trash?") },
            text = { Text("You can restore it from Library › Trash for 30 days.") },
            confirmButton = {
                TextButton(onClick = { dialog = null; Playback.unloadIf(rec.id); lib.trash(rec.id); onClose() }) {
                    Text("Move to trash", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
        "edit" -> EditDialog(peaks = peaks, durationMs = duration, onDismiss = { dialog = null }) { ranges, label ->
            dialog = null
            busy = "$label…"
            Playback.unloadIf(rec.id)
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { lib.edit(rec, ranges) } }
                busy = null
                toast(if (r.isSuccess) "Done" else "Edit failed: ${r.exceptionOrNull()?.message}")
            }
        }
        "export" -> ExportDialog(rec, onDismiss = { dialog = null })
    }
    if (renameSpeaker >= 0) {
        val s = renameSpeaker
        TextFieldDialog("Name this speaker", rec.speakerNames[s] ?: "", onDismiss = { renameSpeaker = -1 }) { name ->
            lib.update(rec.id) { r ->
                val names = if (name.isBlank()) r.speakerNames - s else r.speakerNames + (s to name)
                val updated = r.copy(speakerNames = names)
                updated.copy(transcript = Transcriber.plainText(updated.segments) { updated.speakerName(it) })
            }
            renameSpeaker = -1
        }
    }
}

private val SPEAKER_COLORS = listOf(Color(0xFF8AB4FF), Color(0xFFFFB547), Color(0xFF5BD69B), Color(0xFFC792EA), Color(0xFFFF8A80), Color(0xFF80DEEA))
private fun speakerColor(s: Int) = SPEAKER_COLORS[s.mod(SPEAKER_COLORS.size)]

@Composable
private fun TagRow(rec: Recording) {
    val lib = Graph.library
    var pickColor by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
        rec.tags.forEach { t ->
            InputChip(
                selected = false,
                onClick = { lib.update(rec.id) { it.copy(tags = it.tags - t) } },
                label = { Text("#$t") },
                trailingIcon = { Icon(Icons.Filled.Close, "Remove tag", Modifier.size(14.dp)) },
            )
        }
        AssistChip(onClick = { addTagRequest(rec.id) }, label = { Text("Tag") }, leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)) })
        AssistChip(
            onClick = { pickColor = !pickColor },
            label = { Text("Color") },
            leadingIcon = {
                Box(
                    Modifier.size(14.dp).clip(CircleShape)
                        .background(if (rec.color > 0) Color(LABEL_COLORS[rec.color]) else Color.Transparent)
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                )
            },
        )
    }
    if (pickColor) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
            LABEL_COLORS.forEachIndexed { i, c ->
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(if (i == 0) MaterialTheme.colorScheme.surfaceVariant else Color(c))
                        .border(if (rec.color == i) 2.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                        .clickable { lib.update(rec.id) { it.copy(color = i) }; pickColor = false },
                    contentAlignment = Alignment.Center,
                ) { if (i == 0) Icon(Icons.Filled.Close, "No color", Modifier.size(14.dp)) }
            }
        }
    }
    TagDialogHost(rec)
}

private val tagRequest = mutableStateOf<String?>(null)
private fun addTagRequest(id: String) { tagRequest.value = id }

@Composable
private fun TagDialogHost(rec: Recording) {
    val lib = Graph.library
    if (tagRequest.value == rec.id) {
        TextFieldDialog(
            "Add tag", "", confirmLabel = "Add",
            suggestions = lib.tags().filter { it !in rec.tags },
            onDismiss = { tagRequest.value = null },
        ) { t ->
            val tag = t.trim().removePrefix("#").lowercase()
            if (tag.isNotBlank()) lib.update(rec.id) { it.copy(tags = (it.tags + tag).distinct()) }
            tagRequest.value = null
        }
    }
}

@Composable
private fun TranscriptActions(rec: Recording, onCopy: () -> Unit, onRedo: () -> Unit) {
    val ctx = LocalContext.current
    Row(Modifier.padding(top = 8.dp)) {
        TextButton(onClick = onCopy) { Icon(Icons.Filled.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copy") }
        TextButton(onClick = {
            ctx.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, rec.title).putExtra(Intent.EXTRA_TEXT, Exporter.text(rec, markdown = false)),
                    "Share transcript",
                )
            )
        }) { Icon(Icons.Filled.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Share") }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onRedo) { Text("Redo") }
    }
}

@Composable
private fun ExportDialog(rec: Recording, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val lib = Graph.library
    fun run(kind: ExportKind, save: Boolean) {
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val f = Exporter.export(rec, kind, lib.shareDir())
                    if (save) { lib.saveToDownloads(f, kind.mime); null } else f
                }
            }
            res.onSuccess { f ->
                if (f == null) Toast.makeText(ctx, "Saved to Downloads › Verbatim", Toast.LENGTH_SHORT).show()
                else ctx.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType(kind.mime).putExtra(Intent.EXTRA_STREAM, lib.uriFor(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        "Share ${kind.label}",
                    )
                )
                onDismiss()
            }.onFailure { Toast.makeText(ctx, it.message ?: "Export failed", Toast.LENGTH_LONG).show() }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export") },
        text = {
            Column {
                Text(
                    "Title, summary, action items, notes, bookmarks and the timestamped transcript.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                ExportKind.entries.forEach { k ->
                    val enabled = k != ExportKind.SRT || rec.segments.isNotEmpty()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(k.label, modifier = Modifier.weight(1f), color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { run(k, save = false) }, enabled = enabled) { Text("Share") }
                        TextButton(onClick = { run(k, save = true) }, enabled = enabled) { Text("Save") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun EditDialog(peaks: ByteArray, durationMs: Long, onDismiss: () -> Unit, onApply: (List<LongRange>, String) -> Unit) {
    var range by remember { mutableStateOf(0.1f..0.9f) }
    var removeMode by remember { mutableStateOf(false) }
    val start = (range.start * durationMs).toLong()
    val end = (range.endInclusive * durationMs).toLong()
    val kept = if (removeMode) durationMs - (end - start) else end - start
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Trim or cut") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !removeMode, onClick = { removeMode = false }, label = { Text("Keep selection") })
                    FilterChip(selected = removeMode, onClick = { removeMode = true }, label = { Text("Remove selection") })
                }
                Spacer(Modifier.height(8.dp))
                val shown = if (removeMode) null else range
                SeekWaveform(peaks, progress = 1f, markers = if (removeMode) listOf(range.start, range.endInclusive) else emptyList(), onSeek = {}, dimOutside = shown ?: (0f..1f), modifier = Modifier.fillMaxWidth().height(64.dp))
                RangeSlider(value = range, onValueChange = { range = it })
                Row(Modifier.fillMaxWidth()) {
                    Text(formatDuration(start, true), style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono))
                    Spacer(Modifier.weight(1f))
                    Text(formatDuration(end, true), style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (removeMode) "Removes ${formatDuration(end - start)} from the middle; keeps ${formatDuration(kept)}."
                    else "Keeps ${formatDuration(kept)}; removes the rest.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = kept > 500 && end - start > 200,
                onClick = {
                    if (removeMode) onApply(listOfNotNull((0L..start).takeIf { start > 0 }, (end..durationMs).takeIf { end < durationMs }), "Cutting")
                    else onApply(listOf(start..end), "Trimming")
                },
            ) { Text(if (removeMode) "Cut" else "Trim") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
