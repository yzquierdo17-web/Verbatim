@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)

package com.verbatim.recorder.ui

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.VerticalDivider
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.verbatim.recorder.insights.Ask
import com.verbatim.recorder.transcribe.TranscriptTranslator
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.AutoFixHigh
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.ui.graphics.graphicsLayer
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

private sealed interface PItem {
    data object Header : PItem
    data object Wave : PItem
    data object Controls : PItem
    data object BookmarksTitle : PItem
    data class Mark(val index: Int, val b: Bookmark) : PItem
    data object Summary : PItem
    data object AskCard : PItem
    data object TranscriptTitle : PItem
    data class Line(val index: Int, val s: TranscriptSegment) : PItem
    data object TranscriptBody : PItem
    data object Notes : PItem
}

private val MARK_LABELS get() = listOf(S(R.string.mark_important), S(R.string.mark_question), S(R.string.mark_follow_up), S(R.string.mark_idea), S(R.string.mark_decision))

@Composable
fun PlayerScreen(id: String, onClose: () -> Unit, embedded: Boolean = false, twoPane: Boolean = false) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val lib = Graph.library
    val all by lib.items.collectAsStateWithLifecycle()
    val rec = all.firstOrNull { it.id == id }
    // Predictive back: the player shrinks and slides with your swipe, then closes
    var backProgress by remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler { events ->
        try {
            events.collect { backProgress = it.progress }
            onClose()
        } catch (e: CancellationException) {
            backProgress = 0f
            throw e
        }
    }
    if (rec == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }

    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    val txListState = rememberLazyListState()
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
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }

    var menuOpen by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var notes by remember(rec.id) { mutableStateOf(rec.notes) }
    var renameSpeaker by remember { mutableIntStateOf(-1) }
    var editLine by remember { mutableIntStateOf(-1) }
    var editMark by remember { mutableIntStateOf(-1) }

    var transcribing by remember { mutableStateOf(false) }
    var txProgress by remember { mutableFloatStateOf(0f) }
    var txLive by remember { mutableStateOf<List<TranscriptSegment>>(emptyList()) }
    var txError by remember { mutableStateOf<String?>(null) }
    val labelSpeakersDefault by Graph.settings.labelSpeakers.collectAsStateWithLifecycle()
    var labelSpeakers by remember { mutableStateOf(labelSpeakersDefault) }
    var summarizing by remember { mutableStateOf<String?>(null) }

    var follow by rememberSaveable { mutableStateOf(true) }
    var findQuery by rememberSaveable { mutableStateOf("") }
    var findIndex by remember { mutableIntStateOf(0) }
    var question by rememberSaveable { mutableStateOf("") }
    var asking by remember { mutableStateOf(false) }
    var answer by remember(rec.id) { mutableStateOf<Ask.Answer?>(null) }
    var showLang by remember(rec.id) { mutableStateOf<String?>(null) }
    var translating by remember { mutableStateOf<String?>(null) }
    var pickLanguage by remember { mutableStateOf(false) }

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
        Haptics.perform(view, Haptics.Kind.TICK)
        if (!isCurrent) ensureLoaded()
        Playback.toggle()
    }
    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

    // --- Build the list (lets us scroll straight to any transcript line) -----------------
    val matches = remember(rec.segments, findQuery) {
        if (findQuery.isBlank()) emptyList() else rec.segments.indices.filter { rec.segments[it].text.contains(findQuery, ignoreCase = true) }
    }
    val txItems = remember(rec, transcribing) {
        buildList {
            add(PItem.TranscriptTitle)
            if (rec.segments.isNotEmpty() && !transcribing) rec.segments.forEachIndexed { i, sg -> add(PItem.Line(i, sg)) }
            else add(PItem.TranscriptBody)
        }
    }
    val mainItems = remember(rec, transcribing) {
        buildList {
            add(PItem.Header); add(PItem.Wave); add(PItem.Controls)
            if (rec.bookmarks.isNotEmpty()) {
                add(PItem.BookmarksTitle)
                rec.bookmarks.forEachIndexed { i, b -> add(PItem.Mark(i, b)) }
            }
            val hasText = rec.segments.isNotEmpty() || !rec.transcript.isNullOrBlank()
            if (hasText) { add(PItem.Summary); add(PItem.AskCard) }
        }
    }
    // Phones: one scrolling list. Big screens: player on the left, transcript on the right.
    val items = if (twoPane) mainItems + PItem.Notes else mainItems + txItems + PItem.Notes
    val txList = if (twoPane) txItems else items
    val txScroll = if (twoPane) txListState else listState
    val firstLine = txList.indexOfFirst { it is PItem.Line }
    val currentLine by remember(rec.segments) { derivedStateOf { rec.segments.indexOfLast { pos >= it.startMs } } }

    // Follow along: keep the current line in view while playing (pauses while you scroll)
    LaunchedEffect(currentLine, follow, playing) {
        if (follow && playing && currentLine >= 0 && firstLine >= 0 && !txScroll.isScrollInProgress) {
            val target = firstLine + currentLine
            val visible = txScroll.layoutInfo.visibleItemsInfo
            val inView = visible.any { it.index == target } && visible.lastOrNull()?.index != target
            if (!inView) txScroll.animateScrollToItem(target, scrollOffset = -240)
        }
    }
    fun jumpToMatch(i: Int) {
        if (matches.isEmpty() || firstLine < 0) return
        findIndex = (i + matches.size) % matches.size
        scope.launch { txScroll.animateScrollToItem(firstLine + matches[findIndex], scrollOffset = -200) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        modifier = if (embedded) Modifier else Modifier.graphicsLayer {
            val p = backProgress
            scaleX = 1f - 0.08f * p
            scaleY = 1f - 0.08f * p
            translationX = p * 40.dp.toPx()
            shape = RoundedCornerShape((24 * p).dp)
            clip = p > 0f
        },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                navigationIcon = {
                    if (!embedded) IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, S(R.string.back)) }
                },
                title = {
                    // Title appears in the bar once the header scrolls away
                    val showTitle by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
                    AnimatedVisibility(showTitle, enter = fadeIn(), exit = fadeOut()) {
                        Text(rec.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    }
                },
                actions = {
                    if (isCurrent || playing) {
                        IconButton(onClick = { toggle() }) { Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) S(R.string.pause) else S(R.string.play_2)) }
                    }
                    IconButton(onClick = { lib.update(rec.id) { it.copy(starred = !it.starred) }; Haptics.perform(view, Haptics.Kind.TICK) }) {
                        Icon(
                            if (rec.starred) Icons.Filled.Star else Icons.Filled.StarBorder, S(R.string.star),
                            tint = if (rec.starred) VColors.Warn else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(onClick = {
                        scope.launch {
                            val i = withContext(Dispatchers.IO) { runCatching { lib.shareIntent(rec) }.getOrNull() }
                            if (i != null) ctx.startActivity(i) else toast(S(R.string.couldn_t_share_this_file))
                        }
                    }) { Icon(Icons.Filled.Share, S(R.string.share)) }
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, S(R.string.more)) }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text(S(R.string.rename)) }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menuOpen = false; dialog = "rename" })
                            DropdownMenuItem(text = { Text(S(R.string.move_to_folder_2)) }, leadingIcon = { Icon(Icons.Filled.Folder, null) }, onClick = { menuOpen = false; dialog = "folder" })
                            DropdownMenuItem(text = { Text(S(R.string.trim_or_cut)) }, leadingIcon = { Icon(Icons.Filled.ContentCut, null) }, onClick = { menuOpen = false; Playback.pause(); dialog = "edit" })
                            DropdownMenuItem(text = { Text(S(R.string.share_a_clip)) }, leadingIcon = { Icon(Icons.Filled.Movie, null) }, onClick = { menuOpen = false; Playback.pause(); dialog = "clip" })
                            DropdownMenuItem(text = { Text(S(R.string.clean_up_audio)) }, leadingIcon = { Icon(Icons.Filled.AutoFixHigh, null) }, onClick = { menuOpen = false; Playback.pause(); dialog = "clean" })
                            DropdownMenuItem(text = { Text(S(R.string.export_notes_transcript)) }, leadingIcon = { Icon(Icons.Filled.Description, null) }, onClick = { menuOpen = false; dialog = "export" })
                            DropdownMenuItem(
                                text = { Text(if (rec.isPrivate) S(R.string.remove_from_private) else S(R.string.move_to_private)) },
                                leadingIcon = { Icon(Icons.Filled.Lock, null) },
                                onClick = {
                                    menuOpen = false
                                    val p = !rec.isPrivate
                                    lib.update(rec.id) { it.copy(isPrivate = p) }
                                    UndoBus.show(if (p) S(R.string.moved_to_private_2) else S(R.string.removed_from_private_2)) { lib.update(rec.id) { it.copy(isPrivate = !p) } }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(S(R.string.save_copy_to_phone)) },
                                leadingIcon = { Icon(Icons.Filled.SaveAlt, null) },
                                onClick = {
                                    menuOpen = false
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) { runCatching { lib.exportToSharedStorage(rec) }.getOrNull() != null }
                                        toast(if (ok) S(R.string.saved_to_recordings_verbatim) else S(R.string.couldn_t_save_a_copy))
                                    }
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(S(R.string.move_to_trash), color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    menuOpen = false
                                    Playback.unloadIf(rec.id)
                                    lib.trash(rec.id)
                                    val rid = rec.id
                                    UndoBus.show(S(R.string.moved_to_trash_2)) { lib.restore(rid) }
                                    onClose()
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { pad ->
        val itemKey: (PItem) -> Any = { k -> when (k) { is PItem.Line -> "line${k.index}"; is PItem.Mark -> "mark${k.index}"; else -> k.toString() } }
        val renderItem: @Composable (PItem) -> Unit = { item ->
                when (item) {
                    PItem.Header -> Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (rec.color > 0) {
                                Box(Modifier.size(12.dp).clip(CircleShape).background(Color(LABEL_COLORS[rec.color])))
                                Spacer(Modifier.width(10.dp))
                            }
                            Text(
                                rec.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable(onClickLabel = S(R.string.rename)) { dialog = "rename" },
                            )
                            if (rec.isPrivate) { Spacer(Modifier.width(8.dp)); Icon(Icons.Filled.Lock, S(R.string.private_label), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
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
                    }

                    PItem.Wave -> Column(Modifier.padding(top = 18.dp)) {
                        val markers = buildList {
                            if (duration > 0) {
                                rec.bookmarks.forEach { add(it.ms.toFloat() / duration) }
                                if (isCurrent) { loopA?.let { add(it.toFloat() / duration) }; loopB?.let { add(it.toFloat() / duration) } }
                            }
                        }
                        Ltr { Column {
                        ZoomWaveform(
                            peaks = peaks,
                            progress = if (duration > 0) pos.toFloat() / duration else 0f,
                            markers = markers,
                            zoom = zoom,
                            onZoom = { z -> zoom = (zoom * z).coerceIn(1f, 32f) },
                            onSeek = { f -> seek((f * duration).toLong()) },
                            durationMs = duration,
                            modifier = Modifier.fillMaxWidth().height(100.dp),
                        )
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(formatDuration(pos), style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono))
                            Spacer(Modifier.weight(1f))
                            if (zoom > 1.05f) {
                                Text(S(R.string.zoom_level, "%.0f".format(numLocale(), zoom)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.clickable(onClickLabel = S(R.string.reset_zoom)) { zoom = 1f }.padding(horizontal = 8.dp))
                            }
                            IconButton(onClick = { zoom = (zoom / 2).coerceAtLeast(1f) }, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.ZoomOut, S(R.string.zoom_out), Modifier.size(18.dp)) }
                            IconButton(onClick = { zoom = (zoom * 2).coerceAtMost(32f) }, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.ZoomIn, S(R.string.zoom_in), Modifier.size(18.dp)) }
                            Spacer(Modifier.width(6.dp))
                            Text("-" + formatDuration((duration - pos).coerceAtLeast(0)), style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        } }
                    }

                    PItem.Controls -> Column(Modifier.padding(top = 10.dp)) {
                        // Media transport never mirrors in right-to-left languages: time runs left to right
                        Ltr { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                            AssistChip(
                                onClick = { Playback.setSpeed(SPEEDS[(SPEEDS.indexOf(speed).coerceAtLeast(0) + 1) % SPEEDS.size]) },
                                label = { Text("${speed}×".replace(".0×", "×"), style = MaterialTheme.typography.labelLarge.copy(fontFamily = Mono)) },
                                modifier = Modifier.semantics { contentDescription = S(R.string.playback_speed_x, speed) },
                            )
                            IconButton(onClick = { seek(pos - 10_000) }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Replay10, S(R.string.back_10_seconds), Modifier.size(30.dp)) }
                            val playScale by animateFloatAsState(if (playing) 1f else 0.94f, spring(dampingRatio = 0.5f), label = "play")
                            FilledIconButton(
                                onClick = { toggle() },
                                modifier = Modifier.size(72.dp).scale(playScale),
                                shape = CircleShape,
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
                            ) {
                                Crossfade(playing, label = "playIcon") { p ->
                                    Icon(if (p) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (p) S(R.string.pause) else S(R.string.play_2), Modifier.size(38.dp))
                                }
                            }
                            IconButton(onClick = { seek(pos + 30_000) }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Forward30, S(R.string.forward_30_seconds), Modifier.size(30.dp)) }
                            AssistChip(
                                onClick = {
                                    Haptics.perform(view, Haptics.Kind.MARK)
                                    lib.update(rec.id) { it.copy(bookmarks = (it.bookmarks + Bookmark(pos)).sortedBy { b -> b.ms }) }
                                },
                                label = { Text(S(R.string.mark)) },
                                leadingIcon = { Icon(Icons.Filled.Flag, null, Modifier.size(16.dp)) },
                            )
                        } }
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            val chipColors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer)
                            FilterChip(selected = boost, onClick = { ensureLoaded(); Playback.setVoiceBoost(!boost) }, label = { Text(S(R.string.voice_boost)) }, colors = chipColors)
                            FilterChip(selected = skip, onClick = { Playback.setSkipSilence(!skip) }, label = { Text(S(R.string.skip_silence)) }, colors = chipColors)
                            FilterChip(
                                selected = isCurrent && loopA != null,
                                onClick = { ensureLoaded(); if (loopA != null) Playback.clearLoop() else Playback.setLoopA(pos) },
                                label = { Text(if (isCurrent && loopA != null) S(R.string.a, formatDuration(loopA!!)) else S(R.string.loop_a)) },
                                colors = chipColors,
                            )
                            FilterChip(
                                selected = isCurrent && loopB != null,
                                enabled = isCurrent && loopA != null,
                                onClick = { if (loopB != null) Playback.clearLoop() else Playback.setLoopB(pos) },
                                label = { Text(if (isCurrent && loopB != null) S(R.string.b, formatDuration(loopB!!)) else S(R.string.loop_b)) },
                                colors = chipColors,
                            )
                        }
                    }

                    PItem.BookmarksTitle -> SectionLabel(S(R.string.bookmarks))

                    is PItem.Mark -> {
                        val b = item.b
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp))
                                .combinedClickable(onClick = { ensureLoaded(); seek(b.ms) }, onLongClick = { editMark = item.index }, onLongClickLabel = S(R.string.rename_bookmark)),
                        ) {
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Flag, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(formatDuration(b.ms), style = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono))
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    b.label.ifBlank { S(R.string.bookmark_2, item.index + 1) },
                                    color = if (b.label.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { editMark = item.index }) { Icon(Icons.Filled.Edit, S(R.string.rename_bookmark), Modifier.size(16.dp)) }
                                IconButton(onClick = {
                                    lib.update(rec.id) { it.copy(bookmarks = it.bookmarks - b) }
                                    UndoBus.show(S(R.string.bookmark_removed)) { lib.update(rec.id) { it.copy(bookmarks = (it.bookmarks + b).sortedBy { x -> x.ms }) } }
                                }) { Icon(Icons.Filled.Close, S(R.string.remove_bookmark), Modifier.size(18.dp)) }
                            }
                        }
                    }

                    PItem.Summary -> Column {
                        SectionLabel(S(R.string.summary))
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp).animateContentSize()) {
                                if (rec.summary.isEmpty()) Text(S(R.string.no_summary_yet), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                rec.summary.forEach { line ->
                                    Row(Modifier.padding(vertical = 3.dp)) {
                                        Text("•", color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(16.dp))
                                        Text(line, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                if (rec.actionItems.isNotEmpty()) {
                                    Text(S(R.string.action_items), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                                    rec.actionItems.forEach { a ->
                                        Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                                            Icon(Icons.Filled.CheckBoxOutlineBlank, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp).padding(top = 2.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text(a, style = MaterialTheme.typography.bodyMedium)
                                        }
                                    }
                                }
                                if (rec.keywords.isNotEmpty()) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                                        rec.keywords.take(6).forEach { k ->
                                            Text("#$k", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.clickable { findQuery = k; jumpToMatch(0) }.padding(vertical = 2.dp))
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
                                                toast(S(R.string.summary_by, engine))
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                toast(e.message ?: S(R.string.couldn_t_summarise))
                                            } finally {
                                                summarizing = null
                                            }
                                        }
                                    }, modifier = Modifier.padding(top = 4.dp)) {
                                        Icon(Icons.Filled.AutoAwesome, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                                        Text(if (rec.summary.isEmpty()) S(R.string.summarise) else S(R.string.summarise_again))
                                    }
                                }
                            }
                        }
                    }

                    PItem.AskCard -> Column {
                        SectionLabel(S(R.string.ask_this_recording))
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp).animateContentSize()) {
                                OutlinedTextField(
                                    value = question,
                                    onValueChange = { question = it },
                                    placeholder = { Text(S(R.string.e_g_what_did_they_decide)) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    trailingIcon = {
                                        IconButton(enabled = question.isNotBlank() && !asking, onClick = {
                                            asking = true
                                            scope.launch {
                                                answer = runCatching { Ask.ask(rec, question) }.getOrNull()
                                                asking = false
                                            }
                                        }) { Icon(Icons.AutoMirrored.Filled.Send, S(R.string.ask)) }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (asking) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
                                answer?.let { a ->
                                    Spacer(Modifier.height(10.dp))
                                    when {
                                        a.passages.isEmpty() -> Text(S(R.string.nothing_in_the_transcript_matches_that), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        a.text != null -> {
                                            Text(a.text, style = MaterialTheme.typography.bodyLarge)
                                            Text(S(R.string.gemini_nano_from_these_moments), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                                        }
                                        else -> Text(S(R.string.here_s_where_that_comes_up), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(bottom = 4.dp))
                                    }
                                    a.passages.forEach { p ->
                                        Row(
                                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                                .clickable(enabled = rec.segments.isNotEmpty()) { ensureLoaded(); seek(p.startMs) }
                                                .padding(vertical = 6.dp, horizontal = 4.dp),
                                        ) {
                                            if (rec.segments.isNotEmpty()) {
                                                Text(formatDuration(p.startMs), style = MaterialTheme.typography.labelSmall.copy(fontFamily = Mono), color = MaterialTheme.colorScheme.secondary, modifier = Modifier.width(48.dp).padding(top = 2.dp))
                                            }
                                            Text((p.speaker?.let { "$it: " } ?: "") + p.text, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    PItem.TranscriptTitle -> Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SectionLabel(S(R.string.transcript), Modifier.weight(1f))
                            if (rec.segments.isNotEmpty()) {
                                FilterChip(
                                    selected = follow, onClick = { follow = !follow },
                                    label = { Text(S(R.string.follow)) },
                                    leadingIcon = { Icon(Icons.Filled.MyLocation, null, Modifier.size(14.dp)) },
                                    modifier = Modifier.padding(top = 12.dp),
                                )
                            }
                        }
                        if (rec.segments.isNotEmpty()) {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (rec.translations.isNotEmpty()) {
                                    FilterChip(selected = showLang == null, onClick = { showLang = null }, label = { Text(S(R.string.original)) })
                                    rec.translations.keys.forEach { tag ->
                                        FilterChip(
                                            selected = showLang == tag, onClick = { showLang = tag },
                                            label = { Text(java.util.Locale.forLanguageTag(tag).getDisplayLanguage(java.util.Locale.getDefault()).replaceFirstChar { it.uppercase() }) },
                                        )
                                    }
                                }
                                AssistChip(
                                    onClick = { pickLanguage = true },
                                    enabled = translating == null,
                                    label = { Text(S(R.string.translate)) },
                                    leadingIcon = { Icon(Icons.Filled.Translate, null, Modifier.size(16.dp)) },
                                )
                            }
                            translating?.let {
                                Text(it, style = MaterialTheme.typography.labelMedium)
                                LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
                            }
                            OutlinedTextField(
                                value = findQuery,
                                onValueChange = { findQuery = it; findIndex = 0 },
                                placeholder = { Text(S(R.string.find_in_transcript)) },
                                leadingIcon = { Icon(Icons.Filled.Search, null) },
                                trailingIcon = {
                                    if (findQuery.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (matches.isEmpty()) "0" else "${findIndex + 1}/${matches.size}", style = MaterialTheme.typography.labelSmall)
                                        IconButton(onClick = { jumpToMatch(findIndex - 1) }, enabled = matches.isNotEmpty()) { Icon(Icons.Filled.KeyboardArrowUp, S(R.string.previous_match)) }
                                        IconButton(onClick = { jumpToMatch(findIndex + 1) }, enabled = matches.isNotEmpty()) { Icon(Icons.Filled.KeyboardArrowDown, S(R.string.next_match)) }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            )
                        }
                    }

                    is PItem.Line -> {
                        val i = item.index
                        val s = item.s
                        val active = isCurrent && i == currentLine && pos <= s.endMs + 1500
                        val isMatch = findQuery.isNotBlank() && matches.getOrNull(findIndex) == i
                        val showSpeaker = s.speaker >= 0 && (i == 0 || rec.segments[i - 1].speaker != s.speaker)
                        val bg by animateColorAsState(
                            when {
                                isMatch -> MaterialTheme.colorScheme.secondaryContainer
                                active -> MaterialTheme.colorScheme.primaryContainer
                                else -> Color.Transparent
                            },
                            label = "lineBg",
                        )
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(bg)
                                .combinedClickable(
                                    onClick = { ensureLoaded(); seek(s.startMs) },
                                    onLongClick = { editLine = i },
                                    onClickLabel = S(R.string.play_from_here),
                                    onLongClickLabel = S(R.string.edit_line),
                                )
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            if (showSpeaker) {
                                Text(
                                    rec.speakerName(s.speaker),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = speakerColor(s.speaker),
                                    modifier = Modifier.clickable(onClickLabel = S(R.string.rename_speaker)) { renameSpeaker = s.speaker }.padding(bottom = 2.dp),
                                )
                            }
                            Row {
                                Text(
                                    formatDuration(s.startMs),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = Mono),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(48.dp).padding(top = 2.dp),
                                )
                                val shown = showLang?.let { rec.translations[it]?.getOrNull(i) } ?: s.text
                                Text(highlight(shown, findQuery, MaterialTheme.colorScheme.secondary), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (i == rec.segments.lastIndex) {
                            TranscriptActions(rec, onCopy = {
                                clipboard.setText(AnnotatedString(Processing.textOf(rec))); toast(S(R.string.transcript_copied))
                            }, onRedo = { lib.update(rec.id) { it.copy(segments = emptyList(), transcript = null, summary = emptyList(), actionItems = emptyList()) } })
                            Text(
                                S(R.string.tap_a_line_to_play_from) + if (rec.segments.any { it.speaker >= 0 }) S(R.string.tap_a_name_to_rename_speakers) else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    PItem.TranscriptBody -> Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp).animateContentSize()) {
                            when {
                                transcribing -> {
                                    Text(S(R.string.transcribing_on_this_phone, (txProgress * 100).toInt()), style = MaterialTheme.typography.labelMedium)
                                    LinearProgressIndicator(progress = { txProgress }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                                    txLive.takeLast(4).forEach { sg -> Text(sg.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                }
                                !rec.transcript.isNullOrBlank() -> {
                                    SelectionContainer { Text(rec.transcript, style = MaterialTheme.typography.bodyMedium) }
                                    TranscriptActions(rec, onCopy = {
                                        clipboard.setText(AnnotatedString(rec.transcript)); toast(S(R.string.transcript_copied))
                                    }, onRedo = { lib.update(rec.id) { it.copy(transcript = null, summary = emptyList(), actionItems = emptyList()) } })
                                }
                                else -> {
                                    Text(S(R.string.turn_this_recording_into_searchable_timestamped), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(S(R.string.label_speakers), modifier = Modifier.weight(1f))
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
                                                Haptics.perform(view, Haptics.Kind.START)
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                txError = e.message ?: S(R.string.transcription_failed)
                                            } finally {
                                                transcribing = false
                                            }
                                        }
                                    }) { Icon(Icons.Filled.Subtitles, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(S(R.string.transcribe)) }
                                }
                            }
                            txError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
                        }
                    }

                    PItem.Notes -> Column {
                        SectionLabel(S(R.string.notes))
                        OutlinedTextField(
                            value = notes,
                            onValueChange = { notes = it },
                            placeholder = { Text(S(R.string.add_notes_action_items_names)) },
                            minLines = 3,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
        }
        val listMod = Modifier.padding(pad).fillMaxSize().imePadding()
        val content = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp)
        if (twoPane) {
            Row(listMod) {
                LazyColumn(state = listState, modifier = Modifier.weight(0.5f).fillMaxHeight(), contentPadding = content) {
                    items(items, key = itemKey) { renderItem(it) }
                }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LazyColumn(state = txListState, modifier = Modifier.weight(0.5f).fillMaxHeight(), contentPadding = content) {
                    items(txItems, key = itemKey) { renderItem(it) }
                }
            }
        } else {
            LazyColumn(state = listState, modifier = listMod, contentPadding = content) {
                items(items, key = itemKey) { renderItem(it) }
            }
        }
    }

    // --- Dialogs ---------------------------------------------------------------------------
    when (dialog) {
        "rename" -> TextFieldDialog(S(R.string.rename), rec.title, onDismiss = { dialog = null }) { t ->
            if (t.isNotBlank()) {
                val old = rec.title
                lib.update(rec.id) { it.copy(title = t, titleEdited = true) }
                if (isCurrent) Playback.load(ctx, rec.copy(title = t), file, peaks)
                UndoBus.show(S(R.string.renamed)) { lib.update(rec.id) { it.copy(title = old) } }
            }
            dialog = null
        }
        "folder" -> TextFieldDialog(
            S(R.string.move_to_folder_2), rec.folder, confirmLabel = S(R.string.move),
            suggestions = lib.folders().filter { it != rec.folder },
            onDismiss = { dialog = null },
        ) { f -> lib.update(rec.id) { it.copy(folder = f) }; dialog = null }
        "edit" -> EditDialog(peaks = peaks, durationMs = duration, onDismiss = { dialog = null }) { ranges, label ->
            dialog = null
            busy = if (label == "Cutting") S(R.string.cutting) else S(R.string.trimming)
            Playback.unloadIf(rec.id)
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { lib.edit(rec, ranges) } }
                busy = null
                if (r.isSuccess) {
                    Haptics.perform(view, Haptics.Kind.START)
                    val rid = rec.id
                    UndoBus.show(if (label == "Cutting") S(R.string.section_removed) else S(R.string.trimmed)) {
                        scope.launch(Dispatchers.IO) { lib.undoEdit(rid) }
                    }
                } else toast(S(R.string.edit_failed, r.exceptionOrNull()?.message))
            }
        }
        "export" -> ExportDialog(rec, onDismiss = { dialog = null })
        "clean" -> CleanDialog(onDismiss = { dialog = null }) { opts ->
            dialog = null
            busy = S(R.string.cleaning_up_audio)
            Playback.unloadIf(rec.id)
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    runCatching { lib.cleanUp(rec, opts) { p -> scope.launch(Dispatchers.Main) { busy = S(R.string.cleaning_up_audio_pct, (p * 100).toInt()) } } }
                }
                busy = null
                if (r.isSuccess) {
                    Haptics.perform(view, Haptics.Kind.START)
                    val rid = rec.id
                    UndoBus.show(S(R.string.audio_cleaned_up)) { scope.launch(Dispatchers.IO) { lib.undoEdit(rid) } }
                } else toast(S(R.string.clean_up_failed, r.exceptionOrNull()?.message))
            }
        }
        "clip" -> ClipDialog(peaks = peaks, durationMs = duration, hasTranscript = rec.segments.isNotEmpty(), onDismiss = { dialog = null }) { range, video ->
            dialog = null
            busy = if (video) S(R.string.making_video) else S(R.string.making_clip)
            val accent = android.graphics.Color.argb(255, 255, 90, 95)
            scope.launch {
                val f = withContext(Dispatchers.IO) {
                    runCatching {
                        val tmp = java.io.File(ctx.cacheDir, "clip").apply { mkdirs() }
                        val dir = lib.shareDir().apply { listFiles()?.forEach { it.delete() } }
                        if (video) com.verbatim.recorder.export.ClipMaker.videoClip(lib, rec, range, accent, dir, tmp) { p ->
                            scope.launch(Dispatchers.Main) { busy = S(R.string.making_video_pct, (p * 100).toInt()) }
                        } else com.verbatim.recorder.export.ClipMaker.audioClip(lib, rec, range, dir, tmp)
                    }
                }
                busy = null
                f.onSuccess { file ->
                    val mime = if (video) "video/mp4" else "audio/mp4"
                    ctx.startActivity(Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, lib.uriFor(file)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        S(R.string.share_clip),
                    ))
                }.onFailure { toast(S(R.string.couldn_t_make_the_clip, it.message)) }
            }
        }
    }
    if (renameSpeaker >= 0) {
        val sp = renameSpeaker
        TextFieldDialog(S(R.string.name_this_speaker), rec.speakerNames[sp] ?: "", suggestions = rec.attendees.filter { it !in rec.speakerNames.values }, onDismiss = { renameSpeaker = -1 }) { name ->
            lib.update(rec.id) { r ->
                val names = if (name.isBlank()) r.speakerNames - sp else r.speakerNames + (sp to name)
                val updated = r.copy(speakerNames = names)
                updated.copy(transcript = Transcriber.plainText(updated.segments) { updated.speakerName(it) })
            }
            renameSpeaker = -1
        }
    }
    if (editLine >= 0 && editLine < rec.segments.size) {
        val li = editLine
        val before = rec.segments[li]
        LineEditDialog(
            initial = before.text,
            onDismiss = { editLine = -1 },
            onDelete = {
                lib.update(rec.id) { r ->
                    val segs = r.segments.filterIndexed { k, _ -> k != li }
                    r.copy(segments = segs, translations = emptyMap(), transcript = Transcriber.plainText(segs) { r.speakerName(it) })
                }
                UndoBus.show(S(R.string.line_deleted)) {
                    lib.update(rec.id) { r ->
                        val segs = (r.segments + before).sortedBy { it.startMs }
                        r.copy(segments = segs, translations = emptyMap(), transcript = Transcriber.plainText(segs) { r.speakerName(it) })
                    }
                }
                editLine = -1
            },
        ) { text ->
            lib.update(rec.id) { r ->
                val segs = r.segments.mapIndexed { k, sg -> if (k == li) sg.copy(text = text) else sg }
                r.copy(segments = segs, translations = emptyMap(), transcript = Transcriber.plainText(segs) { r.speakerName(it) })
            }
            editLine = -1
        }
    }
    if (pickLanguage) {
        val langs = remember { TranscriptTranslator.languages() }
        AlertDialog(
            onDismissRequest = { pickLanguage = false },
            title = { Text(S(R.string.translate_to)) },
            text = {
                LazyColumn(Modifier.height(360.dp)) {
                    items(langs, key = { it.tag }) { l ->
                        Text(
                            l.name,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                                pickLanguage = false
                                translating = S(R.string.preparing)
                                scope.launch {
                                    try {
                                        val out = TranscriptTranslator.translate(rec.segments.map { it.text }, l.tag) { p, msg ->
                                            translating = if (p > 0f) "$msg ${(p * 100).toInt()}%" else msg
                                        }
                                        lib.update(rec.id) { it.copy(translations = it.translations + (l.tag to out)) }
                                        showLang = l.tag
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        toast(e.message ?: S(R.string.translation_failed))
                                    } finally {
                                        translating = null
                                    }
                                }
                            }.padding(vertical = 10.dp, horizontal = 4.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickLanguage = false }) { Text(S(R.string.cancel)) } },
        )
    }
    if (editMark >= 0 && editMark < rec.bookmarks.size) {
        val mi = editMark
        TextFieldDialog(S(R.string.name_bookmark), rec.bookmarks[mi].label, suggestions = MARK_LABELS, onDismiss = { editMark = -1 }) { label ->
            lib.update(rec.id) { r -> r.copy(bookmarks = r.bookmarks.mapIndexed { k, b -> if (k == mi) b.copy(label = label) else b }) }
            editMark = -1
        }
    }
}

/** Highlights every case-insensitive occurrence of [q] in [text]. */
private fun highlight(text: String, q: String, color: Color): AnnotatedString {
    if (q.isBlank()) return AnnotatedString(text)
    return buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            val j = text.indexOf(q, i, ignoreCase = true)
            if (j < 0) { append(text.substring(i)); break }
            append(text.substring(i, j))
            withStyle(SpanStyle(background = color.copy(alpha = 0.35f), fontWeight = FontWeight.SemiBold)) { append(text.substring(j, j + q.length)) }
            i = j + q.length
        }
    }
}

@Composable
private fun LineEditDialog(initial: String, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(S(R.string.edit_line)) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, minLines = 2, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onSave(text.trim()) }) { Text(S(R.string.save)) } },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) { Text(S(R.string.delete_line), color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text(S(R.string.cancel)) }
            }
        },
    )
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
                trailingIcon = { Icon(Icons.Filled.Close, S(R.string.remove_tag), Modifier.size(14.dp)) },
            )
        }
        AssistChip(onClick = { addTagRequest(rec.id) }, label = { Text(S(R.string.tag)) }, leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)) })
        AssistChip(
            onClick = { pickColor = !pickColor },
            label = { Text(S(R.string.color)) },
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
                ) { if (i == 0) Icon(Icons.Filled.Close, S(R.string.no_color), Modifier.size(14.dp)) }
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
            S(R.string.add_tag), "", confirmLabel = S(R.string.add),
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
        TextButton(onClick = onCopy) { Icon(Icons.Filled.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(S(R.string.copy)) }
        TextButton(onClick = {
            ctx.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, rec.title).putExtra(Intent.EXTRA_TEXT, Exporter.text(rec, markdown = false)),
                    S(R.string.share_transcript),
                )
            )
        }) { Icon(Icons.Filled.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(S(R.string.share)) }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onRedo) { Text(S(R.string.redo)) }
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
                if (f == null) Toast.makeText(ctx, S(R.string.saved_to_downloads_verbatim), Toast.LENGTH_SHORT).show()
                else ctx.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType(kind.mime).putExtra(Intent.EXTRA_STREAM, lib.uriFor(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        S(R.string.share_2, kind.label),
                    )
                )
                onDismiss()
            }.onFailure { Toast.makeText(ctx, it.message ?: S(R.string.export_failed), Toast.LENGTH_LONG).show() }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(S(R.string.export)) },
        text = {
            Column {
                Text(
                    S(R.string.title_summary_action_items_notes_bookmarks),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                ExportKind.entries.forEach { k ->
                    val enabled = k != ExportKind.SRT || rec.segments.isNotEmpty()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(k.label, modifier = Modifier.weight(1f), color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { run(k, save = false) }, enabled = enabled) { Text(S(R.string.share)) }
                        TextButton(onClick = { run(k, save = true) }, enabled = enabled) { Text(S(R.string.save)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(S(R.string.close)) } },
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
        title = { Text(S(R.string.trim_or_cut)) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !removeMode, onClick = { removeMode = false }, label = { Text(S(R.string.keep_selection)) })
                    FilterChip(selected = removeMode, onClick = { removeMode = true }, label = { Text(S(R.string.remove_selection)) })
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
                    if (removeMode) S(R.string.removes_from_the_middle_keeps, formatDuration(end - start), formatDuration(kept))
                    else S(R.string.keeps_removes_the_rest, formatDuration(kept)),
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
            ) { Text(if (removeMode) S(R.string.cut) else S(R.string.trim)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S(R.string.cancel)) } },
    )
}

@Composable
private fun CleanDialog(onDismiss: () -> Unit, onApply: (com.verbatim.recorder.audio.AudioCleaner.Options) -> Unit) {
    var denoise by remember { mutableStateOf(true) }
    var level by remember { mutableStateOf(true) }
    var dereverb by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(S(R.string.clean_up_audio)) },
        text = {
            Column {
                Text(S(R.string.processed_on_your_phone_you_can), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                SettingSwitch(S(R.string.reduce_noise), S(R.string.hiss_hum_fans_and_traffic), denoise) { denoise = it }
                SettingSwitch(S(R.string.level_volume), S(R.string.quiet_and_loud_voices_evened_out), level) { level = it }
                SettingSwitch(S(R.string.reduce_echo), S(R.string.for_big_or_empty_rooms), dereverb) { dereverb = it }
            }
        },
        confirmButton = {
            TextButton(enabled = denoise || level || dereverb, onClick = { onApply(com.verbatim.recorder.audio.AudioCleaner.Options(denoise, dereverb, level)) }) { Text(S(R.string.clean_up)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S(R.string.cancel)) } },
    )
}

@Composable
private fun ClipDialog(peaks: ByteArray, durationMs: Long, hasTranscript: Boolean, onDismiss: () -> Unit, onMake: (LongRange, Boolean) -> Unit) {
    val maxFrac = if (durationMs > 0) (60_000f / durationMs).coerceAtMost(1f) else 1f
    var range by remember { mutableStateOf(0f..maxFrac) }
    var video by remember { mutableStateOf(hasTranscript) }
    val start = (range.start * durationMs).toLong()
    val end = (range.endInclusive * durationMs).toLong()
    val tooLong = video && end - start > com.verbatim.recorder.export.ClipMaker.MAX_VIDEO_MS
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(S(R.string.share_a_clip)) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !video, onClick = { video = false }, label = { Text(S(R.string.audio)) })
                    FilterChip(selected = video, onClick = { video = true }, label = { Text(S(R.string.video_with_captions)) })
                }
                Spacer(Modifier.height(8.dp))
                SeekWaveform(peaks, progress = 1f, markers = emptyList(), onSeek = {}, dimOutside = range, modifier = Modifier.fillMaxWidth().height(56.dp))
                RangeSlider(value = range, onValueChange = { range = it })
                Text("${formatDuration(start)} – ${formatDuration(end)} · ${formatDuration(end - start)}", style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono))
                if (video && !hasTranscript) Text(S(R.string.transcribe_first_to_get_captions_otherwise), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (tooLong) Text(S(R.string.videos_can_be_up_to_3), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = end - start > 1000 && !tooLong, onClick = { onMake(start..end, video) }) { Text(S(R.string.make_clip)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S(R.string.cancel)) } },
    )
}
