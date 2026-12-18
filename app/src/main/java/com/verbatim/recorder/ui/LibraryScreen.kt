@file:OptIn(ExperimentalFoundationApi::class)

package com.verbatim.recorder.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.animation.animateContentSize
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ViewHeadline
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verbatim.recorder.Graph
import com.verbatim.recorder.data.LABEL_COLORS
import com.verbatim.recorder.data.Recording
import com.verbatim.recorder.playback.Playback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ALL = "all"
private const val STARRED = "starred"
private const val TRASH = "trash"
private const val PRIVATE = "private"

/** Built-in "smart folders": saved searches that fill themselves. */
private val SMART_FOLDERS = listOf(
    "s:week" to "This week",
    "s:meetings" to "Meetings",
    "s:actions" to "Action items",
    "s:untranscribed" to "Not transcribed",
    "s:long" to "Over 30 min",
)

private fun dayKey(ts: Long) = java.time.Instant.ofEpochMilli(ts).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()

private fun smartMatch(key: String, r: Recording): Boolean = when (key) {
    "s:week" -> r.createdAt > System.currentTimeMillis() - 7L * 24 * 3600 * 1000
    "s:meetings" -> r.preset.equals("Meeting", true) || r.attendees.isNotEmpty() || r.segments.any { it.speaker >= 1 }
    "s:actions" -> r.actionItems.isNotEmpty()
    "s:untranscribed" -> r.segments.isEmpty() && r.transcript.isNullOrBlank()
    "s:long" -> r.durationMs > 30 * 60_000L
    else -> false
}

@Composable
fun LibraryScreen(onOpen: (String) -> Unit, selectedId: String? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val lib = Graph.library
    val all by lib.items.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(ALL) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(setOf<String>()) }
    var bulkDialog by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    val selecting = selection.isNotEmpty()
    val sortBy by Graph.settings.sortBy.collectAsStateWithLifecycle()
    val sortAsc by Graph.settings.sortAsc.collectAsStateWithLifecycle()
    val compact by Graph.settings.compact.collectAsStateWithLifecycle()
    val privateVisible by AppLock.privateVisible.collectAsStateWithLifecycle()
    var sortMenu by remember { mutableStateOf(false) }
    var calendar by rememberSaveable { mutableStateOf(false) }
    val activity = ctx as? androidx.fragment.app.FragmentActivity

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            var ok = 0
            var failed = 0
            for (u in uris) {
                val r = withContext(Dispatchers.IO) { runCatching { lib.importUri(u) } }
                if (r.isSuccess) ok++ else failed++
            }
            importing = false
            Toast.makeText(ctx, "Imported $ok" + (if (failed > 0) " · $failed couldn't be read" else ""), Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler(enabled = selecting) { selection = emptySet() }

    val live = remember(all, privateVisible) { all.filter { it.trashedAt == null && (!it.isPrivate || privateVisible) } }
    val privateCount = all.count { it.isPrivate && it.trashedAt == null }
    val folders = remember(all) { lib.folders() }
    val tags = remember(all) { lib.tags() }
    val trashCount = all.size - live.size
    val shown = remember(all, query, filter, sortBy, sortAsc, privateVisible) {
        val cmp: Comparator<Recording> = when (sortBy) {
            "duration" -> compareBy { it.durationMs }
            "name" -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }
            "size" -> compareBy { it.sizeBytes }
            else -> compareBy { it.createdAt }
        }
        all.asSequence()
            .filter { r ->
                when {
                    r.isPrivate && !privateVisible -> false
                    filter == TRASH -> r.trashedAt != null
                    r.trashedAt != null -> false
                    filter == PRIVATE -> r.isPrivate
                    filter.startsWith("s:") -> smartMatch(filter, r)
                    filter.startsWith("d:") -> dayKey(r.createdAt) == filter.removePrefix("d:")
                    filter == STARRED -> r.starred
                    filter.startsWith("f:") -> r.folder == filter.removePrefix("f:")
                    filter.startsWith("t:") -> filter.removePrefix("t:") in r.tags
                    filter.startsWith("c:") -> r.color == filter.removePrefix("c:").toIntOrNull()
                    else -> true
                }
            }
            .filter { query.isBlank() || it.matches(query) }
            .sortedWith(if (sortAsc) cmp else cmp.reversed())
            .toList()
    }

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            SelectionBar(
                count = selection.size,
                onClose = { selection = emptySet() },
                onSelectAll = { selection = shown.map { it.id }.toSet() },
                onStar = {
                    val allStarred = shown.filter { it.id in selection }.all { it.starred }
                    lib.updateMany(selection) { it.copy(starred = !allStarred) }
                },
                onFolder = { bulkDialog = "folder" },
                onTag = { bulkDialog = "tag" },
                onShare = {
                    val recs = all.filter { it.id in selection }
                    scope.launch {
                        val i = withContext(Dispatchers.IO) { runCatching { lib.shareIntent(recs) }.getOrNull() }
                        if (i != null) ctx.startActivity(i)
                    }
                },
                onDelete = {
                    val ids = selection
                    ids.forEach { Playback.unloadIf(it) }
                    if (filter == TRASH) ids.forEach { lib.deleteForever(it) }
                    else {
                        lib.trashMany(ids)
                        UndoBus.show("Moved ${ids.size} to trash") { lib.updateMany(ids) { it.copy(trashedAt = null) } }
                    }
                    selection = emptySet()
                },
                onPrivate = {
                    val ids = selection
                    val makePrivate = !all.filter { it.id in ids }.all { it.isPrivate }
                    lib.updateMany(ids) { it.copy(isPrivate = makePrivate) }
                    UndoBus.show(if (makePrivate) "Moved ${ids.size} to Private" else "Removed ${ids.size} from Private") {
                        lib.updateMany(ids) { it.copy(isPrivate = !makePrivate) }
                    }
                    selection = emptySet()
                },
            )
        } else {
            Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Library", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${live.size} recording${if (live.size == 1) "" else "s"} · ${formatDuration(live.sumOf { it.durationMs })} total",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { importer.launch(arrayOf("audio/*")) }, enabled = !importing) {
                    Icon(Icons.Filled.UploadFile, "Import audio")
                }
                IconButton(onClick = { calendar = !calendar }) {
                    Icon(if (calendar) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.CalendarMonth, if (calendar) "List view" else "Calendar view")
                }
                Box {
                    IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort and view") }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        listOf("date" to "Date", "duration" to "Length", "name" to "Name", "size" to "Size").forEach { (k, l) ->
                            DropdownMenuItem(
                                text = { Text(l) },
                                trailingIcon = { if (sortBy == k) Icon(if (sortAsc) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward, null) },
                                onClick = { if (sortBy == k) Graph.settings.setSortAsc(!sortAsc) else { Graph.settings.setSortBy(k); Graph.settings.setSortAsc(k == "name") } },
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(if (compact) "Comfortable view" else "Compact view") },
                            leadingIcon = { Icon(if (compact) Icons.Filled.ViewAgenda else Icons.Filled.ViewHeadline, null) },
                            onClick = { Graph.settings.setCompact(!compact); sortMenu = false },
                        )
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search titles, notes, transcripts, tags") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") } },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            if (importing) Text("Importing…", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(10.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val chips = buildList {
                add(ALL to "All")
                add(STARRED to "Starred")
                SMART_FOLDERS.forEach { (k, l) -> if (live.any { smartMatch(k, it) }) add(k to l) }
                if (filter.startsWith("d:")) add(filter to java.time.LocalDate.parse(filter.removePrefix("d:")).format(java.time.format.DateTimeFormatter.ofPattern("MMM d")))
                folders.forEach { add("f:$it" to it) }
                tags.forEach { add("t:$it" to "#$it") }
                live.map { it.color }.filter { it > 0 }.distinct().sorted().forEach { add("c:$it" to "") }
                if (privateCount > 0) add(PRIVATE to "Private")
                if (trashCount > 0 || filter == TRASH) add(TRASH to "Trash ($trashCount)")
            }
            items(chips, key = { it.first }) { (key, label) ->
                FilterChip(
                    selected = filter == key,
                    onClick = {
                        if (key == PRIVATE && !privateVisible) {
                            activity?.let { AppLock.showPrivate(it) }
                            filter = PRIVATE
                        } else filter = if (filter == key && key != ALL) ALL else key
                        selection = emptySet()
                    },
                    label = {
                        if (key.startsWith("c:")) {
                            val c = key.removePrefix("c:").toIntOrNull() ?: 0
                            Box(Modifier.size(14.dp).clip(CircleShape).background(Color(LABEL_COLORS[c])))
                        } else Text(label)
                    },
                    leadingIcon = when {
                        key.startsWith("f:") -> { { Icon(Icons.Filled.Folder, null, Modifier.size(16.dp)) } }
                        key == PRIVATE -> { { Icon(Icons.Filled.Lock, null, Modifier.size(16.dp)) } }
                        else -> null
                    },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer),
                )
            }
        }

        if (filter == TRASH && shown.isNotEmpty() && !selecting) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Removed for good after 30 days",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { confirmEmpty = true }) { Text("Empty trash", color = MaterialTheme.colorScheme.error) }
            }
        }

        if (calendar && !selecting) {
            MonthCalendar(live) { day -> filter = "d:$day"; calendar = false }
        } else if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.GraphicEq, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(40.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(
                        when {
                            query.isNotBlank() -> "Nothing matches \"$query\""
                            filter == TRASH -> "Trash is empty"
                            filter == STARRED -> "Star recordings to find them fast"
                            else -> "Your recordings will appear here"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (filter == ALL && query.isBlank()) {
                        TextButton(onClick = { importer.launch(arrayOf("audio/*")) }) { Text("Import audio files") }
                    }
                }
            }
        } else {
            val groups = remember(shown, sortBy) { if (sortBy == "date") shown.groupBy { dayLabel(it.createdAt) } else mapOf("" to shown) }
            LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp)) {
                groups.forEach { (label, recs) ->
                    if (label.isNotEmpty()) item(key = "h_$label") {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 6.dp),
                        )
                    }
                    items(recs, key = { it.id }) { r ->
                        Box(Modifier.animateItem()) {
                        RecordingRow(
                            r,
                            query = query,
                            trash = filter == TRASH,
                            selecting = selecting,
                            selected = r.id in selection,
                            highlighted = r.id == selectedId,
                            compact = compact,
                            onClick = {
                                when {
                                    selecting -> selection = if (r.id in selection) selection - r.id else selection + r.id
                                    filter != TRASH -> onOpen(r.id)
                                }
                            },
                            onLongClick = { selection = selection + r.id },
                        )
                        }
                    }
                }
            }
        }
    }

    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("Empty trash?") },
            text = { Text("$trashCount recording${if (trashCount == 1) "" else "s"} will be permanently deleted.") },
            confirmButton = { TextButton(onClick = { confirmEmpty = false; lib.emptyTrash() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("Cancel") } },
        )
    }
    when (bulkDialog) {
        "folder" -> TextFieldDialog("Move ${selection.size} to folder", "", confirmLabel = "Move", suggestions = folders, onDismiss = { bulkDialog = null }) { f ->
            lib.updateMany(selection) { it.copy(folder = f) }
            bulkDialog = null; selection = emptySet()
        }
        "tag" -> TextFieldDialog("Tag ${selection.size} recordings", "", confirmLabel = "Add tag", suggestions = tags, onDismiss = { bulkDialog = null }) { t ->
            val tag = t.trim().removePrefix("#").lowercase()
            if (tag.isNotBlank()) lib.updateMany(selection) { it.copy(tags = (it.tags + tag).distinct()) }
            bulkDialog = null; selection = emptySet()
        }
    }
}

@Composable
private fun SelectionBar(
    count: Int,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onStar: () -> Unit,
    onFolder: () -> Unit,
    onTag: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onPrivate: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Cancel selection") }
            Text("$count", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(8.dp))
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.End) {
            IconButton(onClick = onSelectAll) { Icon(Icons.Filled.SelectAll, "Select all") }
            IconButton(onClick = onStar) { Icon(Icons.Filled.Star, "Star") }
            IconButton(onClick = onFolder) { Icon(Icons.Filled.Folder, "Move to folder") }
            IconButton(onClick = onTag) { Icon(Icons.Filled.Label, "Tag") }
            IconButton(onClick = onShare) { Icon(Icons.Filled.Share, "Share") }
            IconButton(onClick = onPrivate) { Icon(Icons.Filled.Lock, "Private") }
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Delete", tint = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

private fun snippet(text: String, q: String): String? {
    val i = text.indexOf(q, ignoreCase = true)
    if (i < 0) return null
    val start = (i - 30).coerceAtLeast(0)
    val end = (i + q.length + 50).coerceAtMost(text.length)
    return (if (start > 0) "…" else "") + text.substring(start, end) + (if (end < text.length) "…" else "")
}

@Composable
private fun RecordingRow(
    r: Recording,
    query: String,
    trash: Boolean,
    selecting: Boolean,
    selected: Boolean,
    highlighted: Boolean,
    compact: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val lib = Graph.library
    var contextMenu by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = when {
            selected -> MaterialTheme.colorScheme.secondaryContainer
            highlighted -> MaterialTheme.colorScheme.surfaceContainerHigh
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = if (compact) 2.dp else 4.dp)
            .clip(RoundedCornerShape(if (compact) 10.dp else 16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .pointerInput(Unit) {
                // Right-click (mouse/trackpad) opens a context menu
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) {
                            contextMenu = true
                            e.changes.forEach { it.consume() }
                        }
                    }
                }
            }
            .animateContentSize(),
    ) {
        RowContextMenu(r, expanded = contextMenu, onDismiss = { contextMenu = false }, onOpen = onClick)
        if (compact) { CompactRow(r, selecting, selected); return@Surface }
        Row(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) {
                Icon(
                    if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                    if (selected) "Selected" else "Not selected",
                    tint = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp).padding(8.dp),
                )
            } else {
                Surface(
                    shape = CircleShape,
                    color = if (r.color > 0) Color(LABEL_COLORS[r.color]).copy(alpha = 0.22f) else MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            r.extension.uppercase().take(4),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (r.color > 0) Color(LABEL_COLORS[r.color]) else MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(r.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${formatTime(r.createdAt)} · ${formatDuration(r.durationMs)} · ${formatSize(r.sizeBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (r.bookmarks.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Filled.Flag, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(13.dp))
                        Text("${r.bookmarks.size}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                    }
                    if (r.segments.isNotEmpty() || r.transcript != null) {
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Filled.Subtitles, "Transcribed", tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(14.dp))
                    }
                    if (r.folder.isNotBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Filled.Folder, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(13.dp))
                        Text(" ${r.folder}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                if (r.tags.isNotEmpty()) {
                    Text(
                        r.tags.joinToString("  ") { "#$it" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (query.isNotBlank() && !r.title.contains(query, true)) {
                    (snippet(r.transcript.orEmpty(), query) ?: snippet(r.notes, query) ?: snippet(r.summary.joinToString(" "), query))?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
            if (selecting) Unit
            else if (trash) {
                IconButton(onClick = { lib.restore(r.id) }) { Icon(Icons.Filled.Restore, "Restore") }
                IconButton(onClick = { lib.deleteForever(r.id) }) { Icon(Icons.Filled.DeleteForever, "Delete forever", tint = MaterialTheme.colorScheme.error) }
            } else {
                IconButton(onClick = { lib.update(r.id) { it.copy(starred = !it.starred) } }) {
                    Icon(
                        if (r.starred) Icons.Filled.Star else Icons.Filled.StarBorder,
                        if (r.starred) "Unstar" else "Star",
                        tint = if (r.starred) VColors.Warn else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactRow(r: Recording, selecting: Boolean, selected: Boolean) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        if (selecting) {
            Icon(if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, null, Modifier.size(18.dp),
                tint = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
        } else if (r.color > 0) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(Color(LABEL_COLORS[r.color])))
            Spacer(Modifier.width(10.dp))
        }
        if (r.starred) { Icon(Icons.Filled.Star, null, Modifier.size(14.dp), tint = VColors.Warn); Spacer(Modifier.width(6.dp)) }
        Text(r.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(
            "${formatDuration(r.durationMs)} · ${formatTime(r.createdAt)}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = Mono),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RowContextMenu(r: Recording, expanded: Boolean, onDismiss: () -> Unit, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val lib = Graph.library
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(text = { Text("Open") }, onClick = { onDismiss(); onOpen() })
        DropdownMenuItem(
            text = { Text(if (r.starred) "Unstar" else "Star") },
            onClick = { onDismiss(); lib.update(r.id) { it.copy(starred = !it.starred) } },
        )
        DropdownMenuItem(text = { Text("Share") }, onClick = {
            onDismiss()
            scope.launch {
                val i = withContext(Dispatchers.IO) { runCatching { lib.shareIntent(r) }.getOrNull() }
                if (i != null) ctx.startActivity(i)
            }
        })
        DropdownMenuItem(
            text = { Text(if (r.isPrivate) "Remove from Private" else "Move to Private") },
            onClick = { onDismiss(); lib.update(r.id) { it.copy(isPrivate = !it.isPrivate) } },
        )
        if (r.trashedAt == null) {
            DropdownMenuItem(text = { Text("Move to trash", color = MaterialTheme.colorScheme.error) }, onClick = {
                onDismiss()
                Playback.unloadIf(r.id)
                lib.trash(r.id)
                UndoBus.show("Moved to trash") { lib.restore(r.id) }
            })
        }
    }
}

/** Month grid with a dot per day that has recordings; tap a day to list them. */
@Composable
private fun MonthCalendar(recs: List<Recording>, onDay: (String) -> Unit) {
    var month by remember { mutableStateOf(java.time.YearMonth.now()) }
    val counts = remember(recs) { recs.groupingBy { dayKey(it.createdAt) }.eachCount() }
    val first = month.atDay(1)
    val lead = (first.dayOfWeek.value + 6) % 7 // Monday first
    val days = month.lengthOfMonth()
    val today = java.time.LocalDate.now()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { month = month.minusMonths(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month") }
            Text(
                month.format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy")),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            IconButton(onClick = { month = month.plusMonths(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month") }
        }
        Row {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach {
                Text(it, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val cells = lead + days
        for (week in 0 until (cells + 6) / 7) {
            Row(Modifier.fillMaxWidth()) {
                for (d in 0 until 7) {
                    val dayNum = week * 7 + d - lead + 1
                    Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp), contentAlignment = Alignment.Center) {
                        if (dayNum in 1..days) {
                            val date = month.atDay(dayNum)
                            val n = counts[date.toString()] ?: 0
                            Surface(
                                shape = CircleShape,
                                color = when {
                                    n > 0 -> MaterialTheme.colorScheme.primaryContainer
                                    date == today -> MaterialTheme.colorScheme.surfaceContainerHigh
                                    else -> Color.Transparent
                                },
                                modifier = Modifier.fillMaxSize().clip(CircleShape).combinedClickable(enabled = n > 0, onClick = { onDay(date.toString()) }),
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Text("$dayNum", style = MaterialTheme.typography.bodyMedium)
                                    if (n > 0) Text("$n", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        }
        Text("Tap a highlighted day to see its recordings.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
}
