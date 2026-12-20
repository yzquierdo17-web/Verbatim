@file:OptIn(ExperimentalLayoutApi::class)

package com.verbatim.recorder.ui

import com.verbatim.recorder.P

import com.verbatim.recorder.S
import com.verbatim.recorder.R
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

    SectionLabel(S(R.string.transcription_ai))
    card {
        SettingSwitch(S(R.string.live_transcription), S(R.string.captions_while_you_record_transcript_ready), live && reason == null, enabled = reason == null) { s.setLiveTranscribe(it) }
        reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = VColors.Warn, modifier = Modifier.padding(top = 4.dp)) }
        SettingsDivider()
        SettingSwitch(S(R.string.label_speakers), S(R.string.group_transcript_lines_by_voice_speaker), speakers) { s.setLabelSpeakers(it) }
        SettingsDivider()
        SettingSwitch(S(R.string.smart_titles), S(R.string.name_recordings_from_what_was_said), autoTitle) { s.setAutoTitle(it) }
        Text(
            S(R.string.summaries_use_gemini_nano_on_supported),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }

    SectionLabel(S(R.string.language_meetings))
    card {
        val lang by s.txLanguage.collectAsStateWithLifecycle()
        var langOpen by remember { mutableStateOf(false) }
        val langName = com.verbatim.recorder.transcribe.TranscriptTranslator.SPEECH_LANGUAGES.firstOrNull { it.first == lang }?.second ?: lang
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(S(R.string.transcription_language), style = MaterialTheme.typography.bodyLarge)
                Text(S(R.string.the_language_people_speak_in_your), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            S(R.string.other_languages_work_offline_once_your),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SettingsDivider()
        val cal by s.calendarTitles.collectAsStateWithLifecycle()
        val calPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> s.setCalendarTitles(ok) }
        SettingSwitch(S(R.string.meeting_mode), S(R.string.name_recordings_after_the_calendar_event), cal) { on ->
            if (on && !com.verbatim.recorder.meeting.CalendarLookup.hasPermission(ctx)) calPermission.launch(android.Manifest.permission.READ_CALENDAR)
            else s.setCalendarTitles(on)
        }
    }

    SectionLabel(S(R.string.long_recordings))
    card {
        Text(S(R.string.split_into_a_new_file_every), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 6.dp))
        val options = listOf(0 to S(R.string.off), 30 to "30 min", 60 to "1 hour", 120 to "2 hours")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (v, l) ->
                FilterChip(
                    selected = split == v, onClick = { s.setSplitMinutes(v) }, label = { Text(l) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer),
                )
            }
        }
        Text(S(R.string.recording_continues_without_a_gap_each), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
fun ScheduleSection(card: @Composable (@Composable () -> Unit) -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Scheduler.load(ctx) }
    val items by Scheduler.items.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<ScheduledRecording?>(null) }
    var refresh by remember { mutableIntStateOf(0) }

    SectionLabel(S(R.string.scheduled_recordings))
    card {
        if (items.isEmpty()) {
            Text(S(R.string.start_recording_automatically_for_a_class), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                IconButton(onClick = { Scheduler.remove(ctx, item.id) }) { Icon(Icons.Filled.Delete, S(R.string.delete_schedule)) }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = {
            val now = LocalTime.now().plusMinutes(5)
            editing = ScheduledRecording(Scheduler.nextId(), S(R.string.scheduled_recording), now.hour, now.minute, 60, date = LocalDate.now().toString())
        }) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text(S(R.string.add_schedule)) }

        // Permission nudges (re-checked after returning from system settings)
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
        androidx.compose.runtime.key(refresh) {
            if (!Scheduler.canExact(ctx) && Build.VERSION.SDK_INT >= 31) {
                PermissionHint(S(R.string.allow_exact_alarms_so_recordings_start)) {
                    ctx.startActivity(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}")))
                }
            }
            if (!Scheduler.canFullScreen(ctx) && Build.VERSION.SDK_INT >= 34) {
                PermissionHint(S(R.string.allow_full_screen_alerts_so_verbatim)) {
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
        TextButton(onClick = onFix) { Text(S(R.string.allow)) }
    }
}

@Composable
private fun ScheduleDialog(initial: ScheduledRecording, onDismiss: () -> Unit, onSave: (ScheduledRecording) -> Unit) {
    val ctx = LocalContext.current
    var item by remember { mutableStateOf(initial) }
    val dayLetters = java.time.DayOfWeek.entries.map { it.getDisplayName(java.time.format.TextStyle.NARROW, java.util.Locale.getDefault()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(S(R.string.scheduled_recording_2)) },
        text = {
            Column {
                OutlinedTextField(value = item.title, onValueChange = { item = item.copy(title = it) }, label = { Text(S(R.string.title)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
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
                Text(S(R.string.repeat), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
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
                Text(S(R.string.length), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(15, 30, 45, 60, 90, 120, 180).forEach { m ->
                        FilterChip(selected = item.durationMin == m, onClick = { item = item.copy(durationMin = m) }, label = { Text(if (m < 60) S(R.string.m, m) else S(R.string.h, m / 60) + if (m % 60 > 0) "${m % 60}" else "") })
                    }
                }
                val next = Scheduler.nextTrigger(item)
                Text(
                    next?.let { S(R.string.next_2) + it.format(DateTimeFormatter.ofPattern("EEE, MMM d 'at' h:mm a")) } ?: S(R.string.that_time_has_already_passed),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (next == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(item.copy(enabled = true, title = item.title.ifBlank { S(R.string.scheduled_recording) })) }, enabled = Scheduler.nextTrigger(item) != null) { Text(S(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S(R.string.cancel)) } },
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
        if (n > 0) Toast.makeText(ctx, P(R.plurals.backing_up_n, n), Toast.LENGTH_SHORT).show()
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val ok = runCatching { Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data).accessToken != null }.getOrDefault(false)
        if (ok) turnOn() else error = S(R.string.drive_not_granted)
    }

    SectionLabel(S(R.string.backup))
    card {
        val folder by s.backupFolder.collectAsStateWithLifecycle()
        val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                runCatching {
                    ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
                s.setBackupFolder(uri.toString())
                val n = com.verbatim.recorder.backup.FolderBackup.enqueueAll(ctx)
                Toast.makeText(ctx, S(R.string.copying_recordings_to_the_folder, n), Toast.LENGTH_SHORT).show()
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(S(R.string.backup_folder), style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (folder.isBlank()) S(R.string.copy_new_recordings_to_an_sd)
                    else S(R.string.copying_to) + (com.verbatim.recorder.backup.FolderBackup.folderName(ctx) ?: "folder"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (folder.isBlank()) TextButton(onClick = { pickFolder.launch(null) }) { Text(S(R.string.choose)) }
            else TextButton(onClick = { s.setBackupFolder("") }) { Text(S(R.string.stop)) }
        }
        SettingsDivider()
        SettingSwitch(S(R.string.google_drive), S(R.string.upload_every_new_recording_to_a), enabled) { on ->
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
            Text(S(R.string.of_recordings_in_drive, backedUp, total), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            if (backedUp < total) TextButton(onClick = { DriveBackup.enqueueAll(ctx) }) { Text(S(R.string.back_up_the_rest_now)) }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp)) }
        Text(S(R.string.verbatim_can_only_see_files_it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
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
