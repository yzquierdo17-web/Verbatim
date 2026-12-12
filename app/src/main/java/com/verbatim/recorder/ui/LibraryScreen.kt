@file:OptIn(ExperimentalFoundationApi::class)

package com.verbatim.recorder.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.filled.CheckCircle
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

    val live = remember(all) { all.filter { it.trashedAt == null } }
    val folders = remember(all) { lib.folders() }
    val tags = remember(all) { lib.tags() }
    val trashCount = all.size - live.size
    val shown = remember(all, query, filter) {
        all.asSequence()
            .filter { r ->
                when {
                    filter == TRASH -> r.trashedAt != null
                    r.trashedAt != null -> false
                    filter == STARRED -> r.starred
                    filter.startsWith("f:") -> r.folder == filter.removePrefix("f:")
                    filter.startsWith("t:") -> filter.removePrefix("t:") in r.tags
                    filter.startsWith("c:") -> r.color == filter.removePrefix("c:").toIntOrNull()
                    else -> true
                }
            }
            .filter { query.isBlank() || it.matches(query) }
            .sortedByDescending { it.createdAt }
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
                    selection.forEach { Playback.unloadIf(it) }
                    if (filter == TRASH) selection.forEach { lib.deleteForever(it) } else lib.trashMany(selection)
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
                folders.forEach { add("f:$it" to it) }
                tags.forEach { add("t:$it" to "#$it") }
                live.map { it.color }.filter { it > 0 }.distinct().sorted().forEach { add("c:$it" to "") }
                if (trashCount > 0 || filter == TRASH) add(TRASH to "Trash ($trashCount)")
            }
            items(chips, key = { it.first }) { (key, label) ->
                FilterChip(
                    selected = filter == key,
                    onClick = { filter = if (filter == key && key != ALL) ALL else key; selection = emptySet() },
                    label = {
                        if (key.startsWith("c:")) {
                            val c = key.removePrefix("c:").toIntOrNull() ?: 0
                            Box(Modifier.size(14.dp).clip(CircleShape).background(Color(LABEL_COLORS[c])))
                        } else Text(label)
                    },
                    leadingIcon = if (key.startsWith("f:")) {
                        { Icon(Icons.Filled.Folder, null, Modifier.size(16.dp)) }
                    } else null,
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

        if (shown.isEmpty()) {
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
            val groups = remember(shown) { shown.groupBy { dayLabel(it.createdAt) } }
            LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp)) {
                groups.forEach { (label, recs) ->
                    item(key = "h_$label") {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 6.dp),
                        )
                    }
                    items(recs, key = { it.id }) { r ->
                        RecordingRow(
                            r,
                            query = query,
                            trash = filter == TRASH,
                            selecting = selecting,
                            selected = r.id in selection,
                            highlighted = r.id == selectedId,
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
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Cancel selection") }
            Text("$count selected", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = onSelectAll) { Icon(Icons.Filled.SelectAll, "Select all") }
            IconButton(onClick = onStar) { Icon(Icons.Filled.Star, "Star") }
            IconButton(onClick = onFolder) { Icon(Icons.Filled.Folder, "Move to folder") }
            IconButton(onClick = onTag) { Icon(Icons.Filled.Label, "Tag") }
            IconButton(onClick = onShare) { Icon(Icons.Filled.Share, "Share") }
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Delete", tint = MaterialTheme.colorScheme.error) }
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
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val lib = Graph.library
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = when {
            selected -> MaterialTheme.colorScheme.secondaryContainer
            highlighted -> MaterialTheme.colorScheme.surfaceContainerHigh
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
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
