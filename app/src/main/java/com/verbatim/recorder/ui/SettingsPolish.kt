@file:OptIn(ExperimentalLayoutApi::class)

package com.verbatim.recorder.ui

import com.verbatim.recorder.S
import com.verbatim.recorder.R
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
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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

    SectionLabel(S(R.string.appearance))
    card {
        if (Build.VERSION.SDK_INT >= 33) {
            LanguageRow()
            SettingsDivider()
        }
        Text(S(R.string.theme), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("dark" to S(R.string.dark), "light" to S(R.string.light), "system" to S(R.string.system)).forEach { (k, l) ->
                FilterChip(
                    selected = mode == k, onClick = { s.setThemeMode(k) }, label = { Text(l) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer),
                )
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            SettingsDivider()
            SettingSwitch(S(R.string.colours_from_wallpaper), S(R.string.material_you_match_your_phone_s), dynamic) { s.setDynamicColor(it) }
        }
        if (!dynamic || Build.VERSION.SDK_INT < 31) {
            SettingsDivider()
            Text(S(R.string.accent), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ACCENTS.forEachIndexed { i, (name, d, l) ->
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (dark) d else l)
                            .border(if (accent == i) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .clickable(onClickLabel = S(R.string.accent_n, i + 1)) { s.setAccent(i) },
                        contentAlignment = Alignment.Center,
                    ) { if (accent == i) Icon(Icons.Filled.Check, S(R.string.accent_n, i + 1), tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(18.dp)) }
                }
            }
        }
        SettingsDivider()
        SettingSwitch(S(R.string.haptics), S(R.string.small_vibrations_when_you_record_stop), haptics) { s.setHaptics(it) }
        SettingsDivider()
        val hc by s.highContrast.collectAsStateWithLifecycle()
        SettingSwitch(S(R.string.high_contrast), S(R.string.stronger_text_and_outlines_for_easier), hc) { s.setHighContrast(it) }
    }
}

/** Languages Verbatim's own screens are translated into (BCP-47). Keep in sync with res/xml/locales_config.xml. */
val APP_LANGUAGES = listOf("en", "es", "fr", "de", "pt-BR", "hi", "ja", "ar")

/** A language's name in that language ("Español", "日本語"), so people can always find their own. */
fun languageName(tag: String): String {
    val l = java.util.Locale.forLanguageTag(tag)
    return l.getDisplayName(l).replaceFirstChar { it.titlecase(l) }
}

@androidx.annotation.RequiresApi(33)
@Composable
private fun LanguageRow() {
    val ctx = LocalContext.current
    val lm = remember { ctx.getSystemService(android.app.LocaleManager::class.java) }
    var open by remember { mutableStateOf(false) }
    val current = remember(open) { lm.applicationLocales.takeIf { !it.isEmpty }?.get(0)?.toLanguageTag() }
    val chosen = APP_LANGUAGES.firstOrNull { current != null && (it == current || it == current.substringBefore('-')) }
    NavRow(Icons.Filled.Language, S(R.string.app_language), chosen?.let { languageName(it) } ?: S(R.string.phone_default)) { open = true }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(S(R.string.app_language)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                (listOf<String?>(null) + APP_LANGUAGES).forEach { tag ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .clickable {
                                open = false
                                // The system restarts the screen in the new language
                                lm.applicationLocales = if (tag == null) android.os.LocaleList.getEmptyLocaleList() else android.os.LocaleList.forLanguageTags(tag)
                            }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(selected = tag == chosen, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(tag?.let { languageName(it) } ?: S(R.string.phone_default), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(S(R.string.cancel)) } },
    )
}

@Composable
fun PrivacySection(card: @Composable (@Composable () -> Unit) -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? FragmentActivity
    val lock by Graph.settings.appLock.collectAsStateWithLifecycle()
    SectionLabel(S(R.string.privacy))
    card {
        SettingSwitch(S(R.string.app_lock), S(R.string.fingerprint_face_or_pin_when_opening), lock) { on ->
            if (activity == null) return@SettingSwitch
            if (on && !AppLock.canAuthenticate(activity)) {
                Toast.makeText(ctx, S(R.string.set_up_a_screen_lock_on), Toast.LENGTH_LONG).show()
                return@SettingSwitch
            }
            // Confirm it's really you before changing the lock either way
            AppLock.authenticate(activity, if (on) S(R.string.turn_on_app_lock) else S(R.string.turn_off_app_lock)) { ok -> if (ok) Graph.settings.setAppLock(on) }
        }
        Text(
            S(R.string.recordings_moved_to_private_from_the),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
fun StorageRow() {
    var open by remember { mutableStateOf(false) }
    NavRow(Icons.Filled.Storage, S(R.string.manage_storage), S(R.string.see_what_uses_space_shrink_large)) { open = true }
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
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
        title = { Text(S(R.string.storage)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(S(R.string.in_recordings, formatSize(total), live.size), style = MaterialTheme.typography.titleMedium)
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
                        Text(S(R.string.trash_2, formatSize(trash.sumOf { it.sizeBytes })), modifier = Modifier.weight(1f))
                        TextButton(onClick = { lib.emptyTrash() }) { Text(S(R.string.empty)) }
                    }
                }
                if (largest.isNotEmpty()) {
                    Text(S(R.string.largest), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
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
                        S(R.string.lossless_recordings_use_converting_to_m4a, lossless.size, formatSize(losslessBytes), formatSize((losslessBytes * 0.85).toLong())),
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
                                Toast.makeText(ctx, S(R.string.converted_recordings, done), Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.padding(top = 6.dp),
                    ) { Text(S(R.string.shrink_to_m4a)) }
                }
                working?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }
                Text(S(R.string.auto_delete_old_recordings), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to S(R.string.never), 30 to "30 days", 90 to "90 days", 365 to "1 year").forEach { (d, l) ->
                        FilterChip(selected = autoDelete == d, onClick = { Graph.settings.setAutoDeleteDays(d) }, label = { Text(l) })
                    }
                }
                Text(S(R.string.starred_recordings_are_always_kept_old), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(S(R.string.done)) } },
    )
}

@Composable
fun AboutExtras() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var reporting by remember { mutableStateOf(false) }
    NavRow(Icons.Filled.BugReport, S(R.string.report_a_problem), S(R.string.creates_a_report_with_recent_errors)) { reporting = true }
    NavRow(Icons.Filled.PrivacyTip, S(R.string.privacy_policy), S(R.string.what_verbatim_stores_and_why_nothing)) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_URL))) }
    }
    NavRow(Icons.Filled.Replay, S(R.string.show_welcome_again), S(R.string.re_run_the_first_time_setup)) { Graph.settings.setOnboarded(false) }
    var keys by remember { mutableStateOf(false) }
    NavRow(Icons.Filled.Keyboard, S(R.string.keyboard_shortcuts), S(R.string.for_chromebooks_and_tablets_with_a)) { keys = true }
    if (keys) {
        AlertDialog(
            onDismissRequest = { keys = false },
            title = { Text(S(R.string.keyboard_shortcuts)) },
            text = {
                Column {
                    Shortcuts.help.forEach { (k, d) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(k, style = MaterialTheme.typography.labelLarge.copy(fontFamily = Mono), modifier = Modifier.width(130.dp))
                            Text(d, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(S(R.string.right_click_a_recording_for_more), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = { TextButton(onClick = { keys = false }) { Text(S(R.string.close)) } },
        )
    }
    if (reporting) {
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { reporting = false },
            title = { Text(S(R.string.report_a_problem)) },
            text = {
                Column {
                    Text(S(R.string.describe_what_happened_the_report_includes), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = note, onValueChange = { note = it }, minLines = 3, placeholder = { Text(S(R.string.what_went_wrong)) }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    reporting = false
                    scope.launch {
                        val f = withContext(Dispatchers.IO) { CrashLog.buildReport(ctx, note) }
                        ctx.startActivity(CrashLog.shareIntent(ctx, f))
                    }
                }) { Text(S(R.string.create_report)) }
            },
            dismissButton = { TextButton(onClick = { reporting = false }) { Text(S(R.string.cancel)) } },
        )
    }
}
