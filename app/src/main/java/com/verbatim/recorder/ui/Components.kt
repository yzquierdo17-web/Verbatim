package com.verbatim.recorder.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

fun formatDuration(ms: Long, tenths: Boolean = false): String {
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    val base = if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    return if (tenths) base + "." + ((ms % 1000) / 100) else base
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
    else -> "${(bytes / 1024).coerceAtLeast(1)} KB"
}

private fun zoned(ts: Long) = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault())

fun formatTime(ts: Long): String = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(zoned(ts))

fun formatDateTime(ts: Long): String = DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a").format(zoned(ts))

fun dayLabel(ts: Long): String {
    val d = zoned(ts).toLocalDate()
    val today = LocalDate.now()
    return when {
        d == today -> "Today"
        d == today.minusDays(1) -> "Yesterday"
        d.year == today.year -> DateTimeFormatter.ofPattern("EEEE, MMM d").format(d)
        else -> DateTimeFormatter.ofPattern("MMM d, yyyy").format(d)
    }
}

/** Scrolling live input bars while recording. */
@Composable
fun LiveWaveform(levels: List<Float>, active: Boolean, modifier: Modifier = Modifier) {
    val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier) {
        val n = 90
        val barW = size.width / n
        val mid = size.height / 2
        val minH = 2.dp.toPx()
        for (i in 0 until n) {
            val v = levels.getOrNull(levels.size - n + i) ?: 0f
            val h = max(minH, sqrt(v) * size.height * 0.95f)
            drawRoundRect(
                color = color.copy(alpha = 0.25f + 0.75f * i / n),
                topLeft = Offset(i * barW + barW * 0.2f, mid - h / 2),
                size = Size(barW * 0.6f, h),
                cornerRadius = CornerRadius(barW * 0.3f),
            )
        }
    }
}

/** Input level meter with a dBFS readout and clip warning. */
@Composable
fun LevelMeter(level: Float, active: Boolean, modifier: Modifier = Modifier) {
    val db = if (level > 0.0001f) 20 * log10(level) else -90f
    val clipping = level > 0.97f
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .weight(1f)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (active) {
                Box(
                    Modifier
                        .fillMaxWidth(((db + 60f) / 60f).coerceIn(0f, 1f))
                        .height(6.dp)
                        .background(Brush.horizontalGradient(listOf(VColors.Good, VColors.Warn, VColors.Record)))
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = when {
                !active -> "— dB"
                clipping -> "CLIP"
                else -> "%.0f dB".format(db.coerceAtLeast(-60f))
            },
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono),
            color = if (clipping) VColors.Record else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(56.dp),
        )
    }
}

/** Full-recording waveform: tap or drag to seek, bookmark ticks, playhead. */
@Composable
fun SeekWaveform(
    peaks: ByteArray,
    progress: Float,
    markers: List<Float>,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    dimOutside: ClosedFloatingPointRange<Float>? = null,
) {
    val seek by rememberUpdatedState(onSeek)
    val played = MaterialTheme.colorScheme.primary
    val unplayed = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    val marker = MaterialTheme.colorScheme.secondary
    val head = MaterialTheme.colorScheme.onSurface
    Canvas(
        modifier
            .pointerInput(Unit) { detectTapGestures { seek((it.x / size.width).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ -> seek((change.position.x / size.width).coerceIn(0f, 1f)) }
            }
    ) {
        val step = 3.dp.toPx()
        val bars = (size.width / step).toInt().coerceAtLeast(1)
        val mid = size.height / 2
        for (b in 0 until bars) {
            var v = 0.04f
            if (peaks.isNotEmpty()) {
                val from = b * peaks.size / bars
                val to = max(from + 1, (b + 1) * peaks.size / bars).coerceAtMost(peaks.size)
                var m = 0
                for (k in from until to) m = max(m, peaks[k].toInt() and 0xff)
                v = max(0.04f, sqrt(m / 255f))
            }
            val f = b.toFloat() / bars
            val inside = dimOutside == null || f in dimOutside
            val h = v * size.height * 0.92f
            val c = if (f <= progress) played else unplayed
            drawRoundRect(
                color = if (inside) c else c.copy(alpha = 0.12f),
                topLeft = Offset(b * step, mid - h / 2),
                size = Size(step * 0.6f, h),
                cornerRadius = CornerRadius(step * 0.3f),
            )
        }
        markers.forEach { m ->
            val x = m * size.width
            drawLine(marker, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5.dp.toPx())
            drawCircle(marker, radius = 3.5.dp.toPx(), center = Offset(x, 3.5.dp.toPx()))
        }
        if (dimOutside == null) {
            val x = progress * size.width
            drawLine(head, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
        }
    }
}

@Composable
fun TextFieldDialog(
    title: String,
    initial: String,
    confirmLabel: String = "Save",
    suggestions: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (suggestions.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    suggestions.take(6).forEach { s ->
                        TextButton(onClick = { text = s }) { Text(s) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = 20.dp, bottom = 8.dp),
    )
}

