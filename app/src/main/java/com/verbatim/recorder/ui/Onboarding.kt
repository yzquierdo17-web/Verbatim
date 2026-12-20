@file:OptIn(ExperimentalLayoutApi::class)

package com.verbatim.recorder.ui

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verbatim.recorder.Graph
import com.verbatim.recorder.audio.Preset
import com.verbatim.recorder.transcribe.Transcriber

/** First-run setup: what Verbatim does, permissions, default preset, transcription check. */
@Composable
fun Onboarding(onDone: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val last = 3
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        // Comfortable reading width on tablets and unfolded foldables
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize().safeDrawingPadding().padding(24.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                repeat(last + 1) { i ->
                    Box(
                        Modifier.padding(horizontal = 4.dp).size(if (i == step) 22.dp else 8.dp, 8.dp).clip(CircleShape)
                            .background(if (i <= step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                    )
                }
            }
            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (slideInHorizontally { it * dir / 3 } + fadeIn()) togetherWith (slideOutHorizontally { -it * dir / 3 } + fadeOut())
                },
                modifier = Modifier.weight(1f),
                label = "onboarding",
            ) { s ->
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                    when (s) {
                        0 -> WelcomeStep()
                        1 -> PermissionStep()
                        2 -> PresetStep()
                        else -> TranscriptionStep()
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (step > 0) TextButton(onClick = { step-- }) { Text(S(R.string.back)) } else TextButton(onClick = onDone) { Text(S(R.string.skip)) }
                Spacer(Modifier.weight(1f))
                Button(onClick = { if (step < last) step++ else onDone() }) { Text(if (step < last) S(R.string.next) else S(R.string.start_recording)) }
            }
        }
        }
    }
}

@Composable
private fun Feature(icon: ImageVector, title: String, body: String) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(40.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)) }
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun WelcomeStep() {
    Icon(Icons.Filled.GraphicEq, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
    Spacer(Modifier.height(16.dp))
    Text(S(R.string.welcome_to_verbatim), style = MaterialTheme.typography.headlineMedium)
    Text(S(R.string.a_recorder_that_never_loses_a), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(20.dp))
    Feature(Icons.Filled.Shield, S(R.string.crash_proof), S(R.string.audio_is_saved_every_second_so))
    Feature(Icons.Filled.Subtitles, S(R.string.searchable_transcripts), S(R.string.timestamped_text_with_speakers_made_on))
    Feature(Icons.Filled.AutoAwesome, S(R.string.summaries_answers), S(R.string.key_points_action_items_and_answers))
    Feature(Icons.Filled.Lock, S(R.string.private_label), S(R.string.no_account_no_ads_nothing_uploaded))
}

@Composable
private fun PermissionStep() {
    val ctx = LocalContext.current
    fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    var mic by remember { mutableStateOf(granted(Manifest.permission.RECORD_AUDIO)) }
    var notif by remember { mutableStateOf(Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        res[Manifest.permission.RECORD_AUDIO]?.let { mic = it || mic }
        res[Manifest.permission.POST_NOTIFICATIONS]?.let { notif = it || notif }
    }
    Text(S(R.string.two_quick_permissions), style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(16.dp))
    PermissionRow(Icons.Filled.Mic, S(R.string.microphone), S(R.string.to_record_only_used_while_you), mic)
    PermissionRow(Icons.Filled.Notifications, S(R.string.notifications), S(R.string.shows_the_recording_timer_and_pause), notif)
    Spacer(Modifier.height(16.dp))
    if (!mic || !notif) {
        Button(onClick = {
            launcher.launch(buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }.toTypedArray())
        }, modifier = Modifier.fillMaxWidth()) { Text(S(R.string.allow)) }
    } else {
        Text(S(R.string.all_set), color = VColors.Good)
    }
}

@Composable
private fun PermissionRow(icon: ImageVector, title: String, body: String, ok: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ok) Icon(Icons.Filled.CheckCircle, S(R.string.granted), tint = VColors.Good)
    }
}

@Composable
private fun PresetStep() {
    val preset by Graph.settings.preset.collectAsStateWithLifecycle()
    Text(S(R.string.what_will_you_record_most), style = MaterialTheme.typography.headlineMedium)
    Text(S(R.string.sets_quality_mic_and_noise_reduction), color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(16.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Preset.entries.forEach { p ->
            FilterChip(
                selected = preset == p.name,
                onClick = { Graph.settings.applyPreset(p) },
                label = { Text(p.label) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer),
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    Preset.entries.firstOrNull { it.name == preset }?.let {
        Text(it.description, style = MaterialTheme.typography.bodyLarge)
        Text(it.config.summary(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TranscriptionStep() {
    val ctx = LocalContext.current
    val reason = remember { Transcriber.unsupportedReason(ctx) }
    val live by Graph.settings.liveTranscribe.collectAsStateWithLifecycle()
    Text(S(R.string.transcription), style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(12.dp))
    if (reason == null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CheckCircle, null, tint = VColors.Good)
            Spacer(Modifier.width(8.dp))
            Text(S(R.string.your_phone_can_transcribe_offline), style = MaterialTheme.typography.bodyLarge)
        }
        Spacer(Modifier.height(16.dp))
        Text(S(R.string.show_live_captions_while_recording), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = live, onClick = { Graph.settings.setLiveTranscribe(true) }, label = { Text(S(R.string.yes)) })
            FilterChip(selected = !live, onClick = { Graph.settings.setLiveTranscribe(false) }, label = { Text(S(R.string.not_now)) })
        }
    } else {
        Text(reason, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Start)
        Spacer(Modifier.height(8.dp))
        Text(S(R.string.everything_else_works_normally_and_you), color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = {
            runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS)) }
        }, modifier = Modifier.padding(top = 12.dp)) { Text(S(R.string.open_phone_settings)) }
    }
}
