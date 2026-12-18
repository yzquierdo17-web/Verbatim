package com.verbatim.recorder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verbatim.recorder.BuildConfig
import com.verbatim.recorder.Graph
import com.verbatim.recorder.audio.AudioFormatType
import com.verbatim.recorder.audio.MicSource
import com.verbatim.recorder.service.RecorderHub
import kotlin.math.roundToInt

@Composable
fun SettingsScreen() {
    val s = Graph.settings
    val cfg by s.config.collectAsStateWithLifecycle()
    val autoBackup by s.autoBackup.collectAsStateWithLifecycle()
    val keepOn by s.keepScreenOn.collectAsStateWithLifecycle()
    val rec by RecorderHub.state.collectAsStateWithLifecycle()
    val items by Graph.library.items.collectAsStateWithLifecycle()
    val storage = remember(items) { Graph.library.storageBytes() }
    val locked = rec.active

    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
    Column(
        Modifier.widthIn(max = 720.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(20.dp))
        Text("Settings", style = MaterialTheme.typography.titleLarge)
        if (locked) {
            Text("Recording in progress: changes apply to the next recording.", style = MaterialTheme.typography.bodySmall, color = VColors.Warn)
        }

        AppearanceSection { c -> Card(c) }

        SectionLabel("Format")
        Card {
            val formats = AudioFormatType.entries.filter { it.encodable && (it != AudioFormatType.OPUS || android.os.Build.VERSION.SDK_INT >= 29) }
            ChipRow(formats.map { it.label.substringBefore(" ·") }, formats.indexOf(cfg.format)) { i ->
                val f = formats[i]
                s.updateConfig {
                    it.copy(
                        format = f,
                        bitrateKbps = when (f) {
                            AudioFormatType.OPUS -> if (it.bitrateKbps in 16..128) it.bitrateKbps else 32
                            AudioFormatType.M4A -> if (it.bitrateKbps < 48) 96 else it.bitrateKbps
                            else -> it.bitrateKbps
                        },
                    )
                }
            }
            Hint(
                when (cfg.format) {
                    AudioFormatType.M4A -> "Plays everywhere. Best all-round choice."
                    AudioFormatType.OPUS -> "Smallest files for speech: hours of lectures in a few MB."
                    AudioFormatType.FLAC -> "Lossless and about 40% smaller than WAV."
                    AudioFormatType.WAV -> "Uncompressed, studio quality. Large files."
                    else -> ""
                }
            )
            Divider()
            Label("Sample rate")
            val rates = listOf(16000, 44100, 48000)
            ChipRow(listOf("16 kHz", "44.1 kHz", "48 kHz"), rates.indexOf(cfg.sampleRate)) { i -> s.updateConfig { it.copy(sampleRate = rates[i]) } }
            if (cfg.effectiveSampleRate != cfg.sampleRate) Hint("Opus records at 48 kHz.")
            Divider()
            Label("Channels")
            ChipRow(listOf("Mono", "Stereo"), cfg.channels - 1) { i -> s.updateConfig { it.copy(channels = i + 1) } }
            if (cfg.format == AudioFormatType.M4A || cfg.format == AudioFormatType.OPUS) {
                Divider()
                val range = if (cfg.format == AudioFormatType.OPUS) 16f..128f else 48f..320f
                Label("Bitrate · ${cfg.bitrateKbps} kbps")
                Slider(
                    value = cfg.bitrateKbps.toFloat().coerceIn(range),
                    onValueChange = { v -> s.updateConfig { it.copy(bitrateKbps = (v / 8).roundToInt() * 8) } },
                    valueRange = range,
                )
            }
            Hint("About ${formatSize(cfg.bytesPerHour())} per hour")
        }

        SectionLabel("Microphone")
        Card {
            MicSource.entries.forEachIndexed { i, src ->
                if (i > 0) Divider()
                Row(
                    Modifier.fillMaxWidth().selectable(selected = cfg.source == src, onClick = { s.updateConfig { it.copy(source = src) } }).padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = cfg.source == src, onClick = { s.updateConfig { it.copy(source = src) } })
                    Column {
                        Text(src.label, style = MaterialTheme.typography.bodyLarge)
                        Text(src.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        SectionLabel("Processing")
        Card {
            SwitchRow("Noise reduction", "Cuts fans, traffic and hum", cfg.noiseSuppression) { v -> s.updateConfig { it.copy(noiseSuppression = v) } }
            Divider()
            SwitchRow("Auto level", "Evens out quiet and loud voices", cfg.autoGain) { v -> s.updateConfig { it.copy(autoGain = v) } }
            Divider()
            SwitchRow("Echo cancellation", "Helps in echoey rooms", cfg.echoCancel) { v -> s.updateConfig { it.copy(echoCancel = v) } }
            Divider()
            SwitchRow("Skip silence", "Leaves out long pauses while recording", cfg.skipSilence) { v -> s.updateConfig { it.copy(skipSilence = v) } }
            Divider()
            Label("Input boost · +${cfg.gainDb} dB")
            Slider(
                value = cfg.gainDb.toFloat(),
                onValueChange = { v -> s.updateConfig { it.copy(gainDb = v.roundToInt()) } },
                valueRange = 0f..18f,
                steps = 5,
            )
            Hint("For distant speakers. Watch the meter for CLIP.")
        }

        AiSettingsSection { c -> Card(c) }
        ScheduleSection { c -> Card(c) }
        DriveSection { c -> Card(c) }

        PrivacySection { c -> Card(c) }

        SectionLabel("Storage & safety")
        Card {
            SwitchRow("Back up to Recordings folder", "Copies every new recording to Recordings › Verbatim, so it survives even if the app is removed", autoBackup) { s.setAutoBackup(it) }
            Divider()
            SwitchRow("Keep screen on", "While recording with the app open", keepOn) { s.setKeepScreenOn(it) }
            Divider()
            Hint("${items.count { it.trashedAt == null }} recordings · ${formatSize(storage)} used. Crashed or interrupted recordings are recovered automatically.")
            Divider()
            StorageRow()
        }

        SectionLabel("About")
        Card {
            Text("Verbatim ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyLarge)
            Hint("No ads, no account, no tracking. Recording and transcription happen entirely on your phone.")
            Divider()
            AboutExtras()
        }
        Spacer(Modifier.height(32.dp))
    }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) { content() }
    }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 6.dp))

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))

@Composable
private fun ChipRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, l ->
            FilterChip(
                selected = i == selected,
                onClick = { onSelect(i) },
                label = { Text(l) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer),
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
