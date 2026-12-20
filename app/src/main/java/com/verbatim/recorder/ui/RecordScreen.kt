@file:OptIn(ExperimentalFoundationApi::class)

package com.verbatim.recorder.ui

import com.verbatim.recorder.P

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.sp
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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

    val headerSection: @Composable ColumnScope.() -> Unit = {
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(S(R.string.verbatim), style = MaterialTheme.typography.titleLarge)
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
                    FilterChip(selected = true, onClick = {}, enabled = !busy, label = { Text(S(R.string.custom)) })
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                Preset.entries.firstOrNull { it.name == preset }?.description?.let { "$it · ${config.summary()}" } ?: config.summary(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )


    }
    val metersSection: @Composable ColumnScope.() -> Unit = {
            Text(
                when (state.status) {
                    RecStatus.IDLE -> S(R.string.ready)
                    RecStatus.RECORDING -> S(R.string.recording_2)
                    RecStatus.PAUSED -> S(R.string.paused_2)
                    RecStatus.SAVING -> S(R.string.saving, (state.saveProgress * 100).toInt())
                },
                style = MaterialTheme.typography.labelLarge,
                color = when (state.status) {
                    RecStatus.RECORDING -> MaterialTheme.colorScheme.primary
                    RecStatus.PAUSED -> VColors.Warn
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                formatDuration(state.elapsedMs, tenths = true),
                // Keep the timer on one line even with very large system font sizes
                style = TimerStyle.copy(fontSize = (60f / LocalDensity.current.fontScale.coerceAtLeast(1f)).sp),
                maxLines = 1,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = S(R.string.elapsed) + formatDuration(state.elapsedMs) },
            )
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
                        P(R.plurals.n_bookmarks, state.bookmarks.size) + " · " + S(R.string.last_at, formatDuration(state.bookmarks.last())) +
                            (state.bookmarkLabels.lastOrNull()?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""),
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
            when (state.warning) {
            com.verbatim.recorder.audio.QualityMeter.CLIPPING -> S(R.string.quality_clipping)
            com.verbatim.recorder.audio.QualityMeter.QUIET -> S(R.string.quality_quiet)
            com.verbatim.recorder.audio.QualityMeter.MUFFLED -> S(R.string.quality_muffled)
            else -> null
        }?.let { w ->
                Surface(shape = RoundedCornerShape(12.dp), color = VColors.Warn.copy(alpha = 0.16f), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Warning, null, tint = VColors.Warn, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(w, style = MaterialTheme.typography.bodySmall, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
            }
            if (state.status == RecStatus.SAVING) {
                LinearProgressIndicator(progress = { state.saveProgress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            state.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }


    }
    val controlsSection: @Composable ColumnScope.() -> Unit = {
            RecordControls(state = state, onStart = onStart, onDiscard = { confirmDiscard = true })
            Spacer(Modifier.height(18.dp))
            val last = state.lastSavedId?.let { id -> library.firstOrNull { it.id == id } }
            Box(Modifier.height(64.dp)) {
                if (last != null && !busy) LastSavedCard(last) { onOpen(last.id); RecorderHub.clearLastSaved() }
            }
            Spacer(Modifier.height(12.dp))

    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Landscape phones and big screens: meters on the left, controls on the right
        val sideBySide = (maxWidth > maxHeight && maxHeight < 560.dp) || maxWidth >= 840.dp
        if (sideBySide) {
            Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1.3f).fillMaxHeight().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    headerSection()
                    Spacer(Modifier.height(20.dp))
                    metersSection()
                }
                Spacer(Modifier.width(32.dp))
                Column(Modifier.weight(0.7f).widthIn(max = 420.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    controlsSection()
                }
            }
        } else {
            Column(
                Modifier.align(Alignment.TopCenter).widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                headerSection()
                Spacer(Modifier.weight(1f))
                metersSection()
                Spacer(Modifier.weight(1f))
                controlsSection()
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(S(R.string.discard_this_recording)) },
            text = { Text(S(R.string.the_audio_captured_so_far_will)) },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; RecorderHub.send(ctx, RecorderHub.ACTION_DISCARD) }) {
                    Text(S(R.string.discard), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(S(R.string.keep_recording)) } },
        )
    }
}

private val QUICK_LABELS get() = listOf(S(R.string.mark_important), S(R.string.mark_question), S(R.string.mark_follow_up), S(R.string.mark_idea), S(R.string.mark_decision))

/**
 * One button that morphs: a red circle (record) becomes a rounded square (stop), while
 * Discard / Pause and Bookmark slide in beside it. Long-press Bookmark for quick labels.
 */
@Composable
private fun RecordControls(state: RecState, onStart: () -> Unit, onDiscard: () -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val active = state.active
    val paused = state.status == RecStatus.PAUSED
    val saving = state.status == RecStatus.SAVING
    val inner by animateDpAsState(if (active || saving) 30.dp else 66.dp, spring(dampingRatio = 0.6f, stiffness = 400f), label = "inner")
    val corner by animateDpAsState(if (active || saving) 8.dp else 33.dp, spring(dampingRatio = 0.7f, stiffness = 400f), label = "corner")
    val t = rememberInfiniteTransition(label = "pulse")
    val pulse by t.animateFloat(1f, 1.07f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "p")
    var labelsOpen by remember { mutableStateOf(false) }

    Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(96.dp)) {
        AnimatedVisibility(visible = active, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
            Row {
                RoundIcon(Icons.Filled.Close, S(R.string.discard_recording)) { Haptics.perform(view, Haptics.Kind.REJECT); onDiscard() }
                Spacer(Modifier.width(18.dp))
                RoundIcon(if (paused) Icons.Filled.Mic else Icons.Filled.Pause, if (paused) S(R.string.resume) else S(R.string.pause)) {
                    Haptics.perform(view, Haptics.Kind.TICK)
                    RecorderHub.send(ctx, if (paused) RecorderHub.ACTION_RESUME else RecorderHub.ACTION_PAUSE)
                }
                Spacer(Modifier.width(18.dp))
            }
        }
        Box(
            Modifier
                .size(88.dp)
                .scale(if (active && !paused) pulse else 1f)
                .border(3.dp, if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f), CircleShape)
                .clip(CircleShape)
                .clickable(enabled = !saving, role = Role.Button, onClickLabel = if (active) S(R.string.stop_and_save) else S(R.string.start_recording)) {
                    if (active) {
                        Haptics.perform(view, Haptics.Kind.STOP)
                        RecorderHub.send(ctx, RecorderHub.ACTION_STOP)
                    } else {
                        Haptics.perform(view, Haptics.Kind.START)
                        onStart()
                    }
                }
                .semantics { contentDescription = if (active) S(R.string.stop_and_save) else if (saving) S(R.string.saving) else S(R.string.nav_record) },
            contentAlignment = Alignment.Center,
        ) {
            if (saving) CircularProgressIndicator(Modifier.size(40.dp))
            else Box(Modifier.size(inner).clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.primary))
        }
        AnimatedVisibility(visible = active, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
            Row {
                Spacer(Modifier.width(18.dp))
                Box {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .combinedClickable(
                                enabled = !paused,
                                onClickLabel = S(R.string.add_bookmark),
                                onLongClickLabel = S(R.string.add_labelled_bookmark),
                                onClick = { Haptics.perform(view, Haptics.Kind.MARK); RecorderHub.send(ctx, RecorderHub.ACTION_BOOKMARK) },
                                onLongClick = { Haptics.perform(view, Haptics.Kind.TICK); labelsOpen = true },
                            ),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Flag, S(R.string.bookmark), tint = if (paused) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.secondary)
                        }
                    }
                    DropdownMenu(expanded = labelsOpen, onDismissRequest = { labelsOpen = false }) {
                        QUICK_LABELS.forEach { l ->
                            DropdownMenuItem(text = { Text(l) }, leadingIcon = { Icon(Icons.Filled.Flag, null) }, onClick = {
                                labelsOpen = false
                                Haptics.perform(view, Haptics.Kind.MARK)
                                RecorderHub.send(ctx, RecorderHub.ACTION_BOOKMARK, l)
                            })
                        }
                    }
                }
            }
        }
    }
    if (active) {
        Text(
            S(R.string.tap_to_bookmark_hold_for_a),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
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
                Text(S(R.string.saved), style = MaterialTheme.typography.labelSmall, color = VColors.Good)
                Text(r.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(formatDuration(r.durationMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
