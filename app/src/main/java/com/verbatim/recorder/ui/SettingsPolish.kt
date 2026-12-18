@file:OptIn(ExperimentalLayoutApi::class)

package com.verbatim.recorder.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verbatim.recorder.Graph
import com.verbatim.recorder.audio.AudioFormatType
import com.verbatim.recorder.diag.CrashLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val PRIVACY_URL = "https://github.com/yzquierdo17-web/Verbatim/blob/main/PRIVACY.md"

@Composable
fun AppearanceSection(card: @Composable (@Composable () -> Unit) -> Unit) {
    val s = Graph.settings
    val mode by s.themeMode.collectAsStateWithLifecycle()
    val dynamic by s.dynamicColor.collectAsStateWithLifecycle()
    val accent by s.accent.collectAsStateWithLifecycle()
    val haptics by s.haptics.collectAsStateWithLifecycle()
    val dark = isAppDark()

    SectionLabel("Appearance")
    card {
        Text("Theme", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("dark" to "Dark", "light" to "Light", "system" to "System").forEach { (k, l) ->
                FilterChip(
                    selected = mode == k, onClick = { s.setThemeMode(k) }, label = { Text(l) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer),
                )
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            SettingsDivider()
            SettingSwitch("Colours from wallpaper", "Material You: match your phone's palette", dynamic) { s.setDynamicColor(it) }
        }
        if (!dynamic || Build.VERSION.SDK_INT < 31) {
            SettingsDivider()
            Text("Accent", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ACCENTS.forEachIndexed { i, (name, d, l) ->
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (dark) d else l)
                            .border(if (accent == i) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .clickable(onClickLabel = "$name accent") { s.setAccent(i) },
                        contentAlignment = Alignment.Center,
                    ) { if (accent == i) Icon(Icons.Filled.Check, name, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(18.dp)) }
                }
            }
        }
        SettingsDivider()
        SettingSwitch("Haptics", "Small vibrations when you record, stop or bookmark", haptics) { s.setHaptics(it) }
        SettingsDivider()
        val hc by s.highContrast.collectAsStateWithLifecycle()
        SettingSwitch("High contrast", "Stronger text and outlines for easier reading", hc) { s.setHighContrast(it) }
    }
}

@Composable
fun PrivacySection(card: @Composable (@Composable () -> Unit) -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? FragmentActivity
    val lock by Graph.settings.appLock.collectAsStateWithLifecycle()
    SectionLabel("Privacy")
    card {
        SettingSwitch("App lock", "Fingerprint, face or PIN when opening Verbatim", lock) { on ->
            if (activity == null) return@SettingSwitch
            if (on && !AppLock.canAuthenticate(activity)) {
                Toast.makeText(ctx, "Set up a screen lock on your phone first", Toast.LENGTH_LONG).show()
                return@SettingSwitch
            }
            // Confirm it's really you before changing the lock either way
            AppLock.authenticate(activity, if (on) "Turn on app lock" else "Turn off app lock") { ok -> if (ok) Graph.settings.setAppLock(on) }
        }
        Text(
            "Recordings moved to Private (from the ⋮ menu or by selecting several) are hidden until you unlock them.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
fun StorageRow() {
    var open by remember { mutableStateOf(false) }
    NavRow(Icons.Filled.Storage, "Manage storage", "See what uses space, shrink large files, auto-clean") { open = true }
    if (open) StorageDialog(onDismiss = { open = false })
}

@Composable
private fun NavRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StorageDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val lib = Graph.library
    val items by lib.items.collectAsStateWithLifecycle()
    val autoDelete by Graph.settings.autoDeleteDays.collectAsStateWithLifecycle()
    var working by remember { mutableStateOf<String?>(null) }

    val live = items.filter { it.trashedAt == null }
    val trash = items.filter { it.trashedAt != null }
    val byFormat = live.groupBy { it.extension.uppercase() }.mapValues { (_, v) -> v.sumOf { it.sizeBytes } }.toList().sortedByDescending { it.second }
    val total = live.sumOf { it.sizeBytes }
    val lossless = live.filter { it.format == AudioFormatType.WAV || it.format == AudioFormatType.FLAC }
    val losslessBytes = lossless.sumOf { it.sizeBytes }
    val largest = live.sortedByDescending { it.sizeBytes }.take(5)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Storage") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("${formatSize(total)} in ${live.size} recordings", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                byFormat.forEach { (fmt, bytes) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(fmt, modifier = Modifier.width(56.dp), style = MaterialTheme.typography.labelLarge)
                        LinearProgressIndicator(progress = { if (total > 0) bytes.toFloat() / total else 0f }, modifier = Modifier.weight(1f))
                        Text(formatSize(bytes), modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (trash.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Trash: ${formatSize(trash.sumOf { it.sizeBytes })}", modifier = Modifier.weight(1f))
                        TextButton(onClick = { lib.emptyTrash() }) { Text("Empty") }
                    }
                }
                if (largest.isNotEmpty()) {
                    Text("Largest", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                    largest.forEach { r ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text(r.title, maxLines = 1, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            Text(formatSize(r.sizeBytes), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                if (lossless.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "${lossless.size} lossless recordings use ${formatSize(losslessBytes)}. Converting to M4A saves about ${formatSize((losslessBytes * 0.85).toLong())}.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(
                        enabled = working == null,
                        onClick = {
                            scope.launch {
                                var done = 0
                                for (r in lossless) {
                                    working = "Converting ${done + 1} of ${lossless.size}…"
                                    withContext(Dispatchers.IO) { runCatching { lib.convert(r, AudioFormatType.M4A, 160) } }
                                    done++
                                }
                                working = null
                                Toast.makeText(ctx, "Converted $done recordings", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.padding(top = 6.dp),
                    ) { Text("Shrink to M4A") }
                }
                working?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }
                Text("Auto-delete old recordings", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "Never", 30 to "30 days", 90 to "90 days", 365 to "1 year").forEach { (d, l) ->
                        FilterChip(selected = autoDelete == d, onClick = { Graph.settings.setAutoDeleteDays(d) }, label = { Text(l) })
                    }
                }
                Text("Starred recordings are always kept. Old ones go to the trash first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
fun AboutExtras() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var reporting by remember { mutableStateOf(false) }
    NavRow(Icons.Filled.BugReport, "Report a problem", "Creates a report with recent errors to send to the developer") { reporting = true }
    NavRow(Icons.Filled.PrivacyTip, "Privacy policy", "What Verbatim stores and why (nothing leaves your phone by default)") {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_URL))) }
    }
    NavRow(Icons.Filled.Replay, "Show welcome again", "Re-run the first-time setup") { Graph.settings.setOnboarded(false) }
    var keys by remember { mutableStateOf(false) }
    NavRow(Icons.Filled.Keyboard, "Keyboard shortcuts", "For Chromebooks and tablets with a keyboard") { keys = true }
    if (keys) {
        AlertDialog(
            onDismissRequest = { keys = false },
            title = { Text("Keyboard shortcuts") },
            text = {
                Column {
                    Shortcuts.help.forEach { (k, d) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(k, style = MaterialTheme.typography.labelLarge.copy(fontFamily = Mono), modifier = Modifier.width(130.dp))
                            Text(d, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text("Right-click a recording for more options.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = { TextButton(onClick = { keys = false }) { Text("Close") } },
        )
    }
    if (reporting) {
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { reporting = false },
            title = { Text("Report a problem") },
            text = {
                Column {
                    Text("Describe what happened. The report includes your phone model, app version and recent error logs, but no recordings or transcripts.", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = note, onValueChange = { note = it }, minLines = 3, placeholder = { Text("What went wrong?") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    reporting = false
                    scope.launch {
                        val f = withContext(Dispatchers.IO) { CrashLog.buildReport(ctx, note) }
                        ctx.startActivity(CrashLog.shareIntent(ctx, f))
                    }
                }) { Text("Create report") }
            },
            dismissButton = { TextButton(onClick = { reporting = false }) { Text("Cancel") } },
        )
    }
}
