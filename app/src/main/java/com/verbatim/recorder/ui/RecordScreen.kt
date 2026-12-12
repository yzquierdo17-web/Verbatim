package com.verbatim.recorder.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verbatim.recorder.Graph
import com.verbatim.recorder.audio.AudioInputs
import com.verbatim.recorder.audio.InputKind
import com.verbatim.recorder.audio.Preset
import com.verbatim.recorder.data.Recording
import com.verbatim.recorder.data.Settings
import com.verbatim.recorder.service.RecState
import com.verbatim.recorder.service.RecStatus
import com.verbatim.recorder.service.RecorderHub

@Composable
fun RecordScreen(state: RecState, onStart: () -> Unit, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val config by Graph.settings.config.collectAsStateWithLifecycle()
    val preset by Graph.settings.preset.collectAsStateWithLifecycle()
    val library by Graph.library.items.collectAsStateWithLifecycle()
    val busy = state.status != RecStatus.IDLE
    var confirmDiscard by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Verbatim", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            InputPicker(enabled = !busy)
        }
        Spacer(Modifier.height(14.dp))
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Preset.entries) { p ->
                FilterChip(
                    selected = preset == p.name,
                    onClick = { Graph.settings.applyPreset(p) },
                    enabled = !busy,
                    label = { Text(p.label) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer),
                )
            }
            if (preset == Settings.CUSTOM) item {
                FilterChip(selected = true, onClick = {}, enabled = !busy, label = { Text("Custom") })
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            Preset.entries.firstOrNull { it.name == preset }?.description?.let { "$it · ${config.summary()}" } ?: config.summary(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.weight(1f))

        Text(
            when (state.status) {
                RecStatus.IDLE -> "Ready"
                RecStatus.RECORDING -> "● Recording"
                RecStatus.PAUSED -> "Paused"
                RecStatus.SAVING -> "Saving… ${(state.saveProgress * 100).toInt()}%"
            },
            style = MaterialTheme.typography.labelLarge,
            color = when (state.status) {
                RecStatus.RECORDING -> MaterialTheme.colorScheme.primary
                RecStatus.PAUSED -> VColors.Warn
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Text(formatDuration(state.elapsedMs, tenths = true), style = TimerStyle)
        Spacer(Modifier.height(16.dp))
        LiveWaveform(state.live, active = state.status == RecStatus.RECORDING, modifier = Modifier.fillMaxWidth().height(110.dp))
        Spacer(Modifier.height(14.dp))
        LevelMeter(state.level, active = state.active)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.height(24.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state.bookmarks.isNotEmpty()) {
                Icon(Icons.Filled.Flag, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "${state.bookmarks.size} bookmark${if (state.bookmarks.size == 1) "" else "s"} · last at ${formatDuration(state.bookmarks.last())}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        }
        if (state.active && (state.liveSegments.isNotEmpty() || state.livePartial.isNotBlank())) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(76.dp),
            ) {
                Text(
                    (state.liveSegments.takeLast(3).joinToString(" ") { it.text } + " " + state.livePartial).trim().takeLast(220),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
        if (state.status == RecStatus.SAVING) {
            LinearProgressIndicator(progress = { state.saveProgress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        state.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
        }

        Spacer(Modifier.weight(1f))

        when (state.status) {
            RecStatus.IDLE -> RecordButton(onClick = onStart)
            RecStatus.SAVING -> Box(Modifier.size(88.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> Row(horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(Icons.Filled.Close, "Discard") { confirmDiscard = true }
                val paused = state.status == RecStatus.PAUSED
                RoundIcon(if (paused) Icons.Filled.Mic else Icons.Filled.Pause, if (paused) "Resume" else "Pause") {
                    RecorderHub.send(ctx, if (paused) RecorderHub.ACTION_RESUME else RecorderHub.ACTION_PAUSE)
                }
                StopButton(pulsing = !paused) { RecorderHub.send(ctx, RecorderHub.ACTION_STOP) }
                RoundIcon(Icons.Filled.Flag, "Bookmark", enabled = !paused) { RecorderHub.send(ctx, RecorderHub.ACTION_BOOKMARK) }
            }
        }
        Spacer(Modifier.height(18.dp))
        val last = state.lastSavedId?.let { id -> library.firstOrNull { it.id == id } }
        Box(Modifier.height(64.dp)) {
            if (last != null && !busy) LastSavedCard(last) { onOpen(last.id); RecorderHub.clearLastSaved() }
        }
        Spacer(Modifier.height(12.dp))
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard this recording?") },
            text = { Text("The audio captured so far will be deleted.") },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; RecorderHub.send(ctx, RecorderHub.ACTION_DISCARD) }) {
                    Text("Discard", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep recording") } },
        )
    }
}

@Composable
private fun RecordButton(onClick: () -> Unit) {
    Box(
        Modifier
            .size(88.dp)
            .border(3.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f), CircleShape)
            .padding(9.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
            .clickable(onClick = onClick),
    )
}

@Composable
private fun StopButton(pulsing: Boolean, onClick: () -> Unit) {
    val t = rememberInfiniteTransition(label = "pulse")
    val s by t.animateFloat(1f, 1.08f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "s")
    Box(
        Modifier
            .size(88.dp)
            .scale(if (pulsing) s else 1f)
            .border(3.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), CircleShape)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)).background(MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.size(56.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LastSavedCard(r: Recording, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Saved", style = MaterialTheme.typography.labelSmall, color = VColors.Good)
                Text(r.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(formatDuration(r.durationMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun iconFor(kind: InputKind): ImageVector = when (kind) {
    InputKind.PHONE -> Icons.Filled.Mic
    InputKind.WIRED -> Icons.Filled.Headset
    InputKind.USB -> Icons.Filled.Usb
    InputKind.BLUETOOTH -> Icons.Filled.Bluetooth
}

@Composable
private fun InputPicker(enabled: Boolean) {
    val ctx = LocalContext.current
    val selectedKey by Graph.settings.inputDevice.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(AudioInputs.list(ctx)) }
    val current = options.firstOrNull { it.key == (selectedKey ?: AudioInputs.AUTO) } ?: options.first()
    Box {
        AssistChip(
            onClick = { options = AudioInputs.list(ctx); open = true },
            enabled = enabled,
            label = { Text(current.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(110.dp)) },
            leadingIcon = { Icon(iconFor(current.kind), null, Modifier.size(18.dp)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o ->
                DropdownMenuItem(
                    text = { Text(o.label) },
                    leadingIcon = { Icon(iconFor(o.kind), null) },
                    trailingIcon = { if (o.key == current.key) Icon(Icons.Filled.Check, null, Modifier.size(16.dp)) },
                    onClick = { Graph.settings.setInputDevice(o.key); open = false },
                )
            }
        }
    }
}
