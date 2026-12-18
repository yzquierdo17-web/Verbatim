@file:OptIn(ExperimentalLayoutApi::class)

package com.verbatim.recorder.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.auth.api.identity.Identity
import com.verbatim.recorder.Graph
import com.verbatim.recorder.backup.DriveBackup
import com.verbatim.recorder.schedule.ScheduledRecording
import com.verbatim.recorder.schedule.Scheduler
import com.verbatim.recorder.transcribe.Transcriber
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

@Composable
fun AiSettingsSection(card: @Composable (@Composable () -> Unit) -> Unit) {
    val ctx = LocalContext.current
    val s = Graph.settings
    val live by s.liveTranscribe.collectAsStateWithLifecycle()
    val speakers by s.labelSpeakers.collectAsStateWithLifecycle()
    val autoTitle by s.autoTitle.collectAsStateWithLifecycle()
    val split by s.splitMinutes.collectAsStateWithLifecycle()
    val reason = remember { Transcriber.unsupportedReason(ctx) }

    SectionLabel("Transcription & AI")
    card {
        SettingSwitch("Live transcription", "Captions while you record; transcript ready the moment you stop", live && reason == null, enabled = reason == null) { s.setLiveTranscribe(it) }
        reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = VColors.Warn, modifier = Modifier.padding(top = 4.dp)) }
        SettingsDivider()
        SettingSwitch("Label speakers", "Group transcript lines by voice (Speaker 1, Speaker 2…)", speakers) { s.setLabelSpeakers(it) }
        SettingsDivider()
        SettingSwitch("Smart titles", "Name recordings from what was said, e.g. \"Budget Review · Mike\"", autoTitle) { s.setAutoTitle(it) }
        Text(
            "Summaries use Gemini Nano on supported phones and a built-in offline engine everywhere else. Nothing is uploaded.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }

    SectionLabel("Language & meetings")
    card {
        val lang by s.txLanguage.collectAsStateWithLifecycle()
        var langOpen by remember { mutableStateOf(false) }
        val langName = com.verbatim.recorder.transcribe.TranscriptTranslator.SPEECH_LANGUAGES.firstOrNull { it.first == lang }?.second ?: lang
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Transcription language", style = MaterialTheme.typography.bodyLarge)
                Text("The language people speak in your recordings", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            androidx.compose.foundation.layout.Box {
                TextButton(onClick = { langOpen = true }) { Text(langName) }
                androidx.compose.material3.DropdownMenu(expanded = langOpen, onDismissRequest = { langOpen = false }) {
                    com.verbatim.recorder.transcribe.TranscriptTranslator.SPEECH_LANGUAGES.forEach { (tag, name) ->
                        androidx.compose.material3.DropdownMenuItem(text = { Text(name) }, onClick = { s.setTxLanguage(tag); langOpen = false })
                    }
                }
            }
        }
        Text(
            "Other languages work offline once your phone has their speech pack (Settings › System › Languages › Speech on Pixels).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SettingsDivider()
        val cal by s.calendarTitles.collectAsStateWithLifecycle()
        val calPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> s.setCalendarTitles(ok) }
        SettingSwitch("Meeting mode", "Name recordings after the calendar event happening now; attendees become speaker-name suggestions", cal) { on ->
            if (on && !com.verbatim.recorder.meeting.CalendarLookup.hasPermission(ctx)) calPermission.launch(android.Manifest.permission.READ_CALENDAR)
            else s.setCalendarTitles(on)
        }
    }

    SectionLabel("Long recordings")
    card {
        Text("Split into a new file every", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 6.dp))
        val options = listOf(0 to "Off", 30 to "30 min", 60 to "1 hour", 120 to "2 hours")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (v, l) ->
                FilterChip(
                    selected = split == v, onClick = { s.setSplitMinutes(v) }, label = { Text(l) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer),
                )
            }
        }
        Text("Recording continues without a gap; each part is saved as soon as it's done.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
fun ScheduleSection(card: @Composable (@Composable () -> Unit) -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Scheduler.load(ctx) }
    val items by Scheduler.items.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<ScheduledRecording?>(null) }
    var refresh by remember { mutableIntStateOf(0) }

    SectionLabel("Scheduled recordings")
    card {
        if (items.isEmpty()) {
            Text("Start recording automatically for a class, meeting or show.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items.sortedBy { it.hour * 60 + it.minute }.forEachIndexed { i, item ->
            if (i > 0) SettingsDivider()
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    TextButton(onClick = { editing = item }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                        Column {
                            Text(item.title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                            Text(Scheduler.describe(item), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Switch(checked = item.enabled, onCheckedChange = { Scheduler.upsert(ctx, item.copy(enabled = it)) })
                IconButton(onClick = { Scheduler.remove(ctx, item.id) }) { Icon(Icons.Filled.Delete, "Delete schedule") }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = {
            val now = LocalTime.now().plusMinutes(5)
            editing = ScheduledRecording(Scheduler.nextId(), "Scheduled recording", now.hour, now.minute, 60, date = LocalDate.now().toString())
        }) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Add schedule") }

        // Permission nudges (re-checked after returning from system settings)
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
        androidx.compose.runtime.key(refresh) {
            if (!Scheduler.canExact(ctx) && Build.VERSION.SDK_INT >= 31) {
                PermissionHint("Allow exact alarms so recordings start on time.") {
                    ctx.startActivity(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}")))
                }
            }
            if (!Scheduler.canFullScreen(ctx) && Build.VERSION.SDK_INT >= 34) {
                PermissionHint("Allow full-screen alerts so Verbatim can open and start recording while your phone is locked.") {
                    ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${ctx.packageName}")))
                }
            }
        }
    }
    editing?.let { e -> ScheduleDialog(e, onDismiss = { editing = null }) { Scheduler.upsert(ctx, it); editing = null } }
}

@Composable
private fun PermissionHint(text: String, onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = VColors.Warn, modifier = Modifier.weight(1f))
        TextButton(onClick = onFix) { Text("Allow") }
    }
}

@Composable
private fun ScheduleDialog(initial: ScheduledRecording, onDismiss: () -> Unit, onSave: (ScheduledRecording) -> Unit) {
    val ctx = LocalContext.current
    var item by remember { mutableStateOf(initial) }
    val dayLetters = listOf("M", "T", "W", "T", "F", "S", "S")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scheduled recording") },
        text = {
            Column {
                OutlinedTextField(value = item.title, onValueChange = { item = item.copy(title = it) }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        TimePickerDialog(ctx, { _, h, m -> item = item.copy(hour = h, minute = m) }, item.hour, item.minute, false).show()
                    }) { Text(LocalTime.of(item.hour, item.minute).format(DateTimeFormatter.ofPattern("h:mm a"))) }
                    if (item.days.isEmpty()) {
                        val d = item.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now()
                        OutlinedButton(onClick = {
                            DatePickerDialog(ctx, { _, y, mo, day -> item = item.copy(date = LocalDate.of(y, mo + 1, day).toString()) }, d.year, d.monthValue - 1, d.dayOfMonth).show()
                        }) { Text(d.format(DateTimeFormatter.ofPattern("EEE, MMM d"))) }
                    }
                }
                Text("Repeat", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (1..7).forEach { d ->
                        FilterChip(
                            selected = d in item.days,
                            onClick = {
                                val days = if (d in item.days) item.days - d else item.days + d
                                item = item.copy(days = days, date = if (days.isEmpty()) (item.date ?: LocalDate.now().toString()) else item.date)
                            },
                            label = { Text(dayLetters[d - 1]) },
                        )
                    }
                }
                Text("Length", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(15, 30, 45, 60, 90, 120, 180).forEach { m ->
                        FilterChip(selected = item.durationMin == m, onClick = { item = item.copy(durationMin = m) }, label = { Text(if (m < 60) "${m}m" else "${m / 60}h" + if (m % 60 > 0) "${m % 60}" else "") })
                    }
                }
                val next = Scheduler.nextTrigger(item)
                Text(
                    next?.let { "Next: " + it.format(DateTimeFormatter.ofPattern("EEE, MMM d 'at' h:mm a")) } ?: "That time has already passed",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (next == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(item.copy(enabled = true, title = item.title.ifBlank { "Scheduled recording" })) }, enabled = Scheduler.nextTrigger(item) != null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun DriveSection(card: @Composable (@Composable () -> Unit) -> Unit) {
    val ctx = LocalContext.current
    val s = Graph.settings
    val enabled by s.driveBackup.collectAsStateWithLifecycle()
    val items by Graph.library.items.collectAsStateWithLifecycle()
    var error by remember { mutableStateOf<String?>(null) }
    val backedUp = items.count { it.driveFileId != null && it.trashedAt == null }
    val total = items.count { it.trashedAt == null }

    fun turnOn() {
        s.setDriveBackup(true)
        error = null
        val n = DriveBackup.enqueueAll(ctx)
        if (n > 0) Toast.makeText(ctx, "Backing up $n recording${if (n == 1) "" else "s"}", Toast.LENGTH_SHORT).show()
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val ok = runCatching { Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data).accessToken != null }.getOrDefault(false)
        if (ok) turnOn() else error = "Google Drive access wasn't granted."
    }

    SectionLabel("Backup")
    card {
        val folder by s.backupFolder.collectAsStateWithLifecycle()
        val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                runCatching {
                    ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
                s.setBackupFolder(uri.toString())
                val n = com.verbatim.recorder.backup.FolderBackup.enqueueAll(ctx)
                Toast.makeText(ctx, "Copying $n recordings to the folder", Toast.LENGTH_SHORT).show()
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Backup folder", style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (folder.isBlank()) "Copy new recordings to an SD card, USB drive or a sync app's folder"
                    else "Copying to: " + (com.verbatim.recorder.backup.FolderBackup.folderName(ctx) ?: "folder"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (folder.isBlank()) TextButton(onClick = { pickFolder.launch(null) }) { Text("Choose") }
            else TextButton(onClick = { s.setBackupFolder("") }) { Text("Stop") }
        }
        SettingsDivider()
        SettingSwitch("Google Drive", "Upload every new recording to a Verbatim folder in your Drive", enabled) { on ->
            if (!on) { s.setDriveBackup(false); return@SettingSwitch }
            Identity.getAuthorizationClient(ctx).authorize(DriveBackup.authRequest())
                .addOnSuccessListener { r ->
                    val pi = r.pendingIntent
                    if (r.hasResolution() && pi != null) consent.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                    else turnOn()
                }
                .addOnFailureListener { e ->
                    error = "Couldn't connect to Google Drive (${e.message?.take(80)}). The app's Google Cloud project needs to be set up once; see the README."
                }
        }
        if (enabled) {
            Text("$backedUp of $total recordings in Drive", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            if (backedUp < total) TextButton(onClick = { DriveBackup.enqueueAll(ctx) }) { Text("Back up the rest now") }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp)) }
        Text("Verbatim can only see files it creates in your Drive.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
fun SettingSwitch(title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
fun SettingsDivider() = HorizontalDivider(Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
