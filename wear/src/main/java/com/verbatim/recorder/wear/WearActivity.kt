package com.verbatim.recorder.wear

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

private val Record = Color(0xFFFF5A5F)

class WearActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val startNow = savedInstanceState == null && intent?.getStringExtra(EXTRA_START) != null
        setContent { MaterialTheme { WearApp(startNow) } }
    }

    companion object {
        const val EXTRA_START = "start_recording"
    }
}

private suspend fun sendControl(ctx: android.content.Context, path: String) {
    runCatching {
        val nodes = Wearable.getNodeClient(ctx).connectedNodes.await()
        nodes.forEach { Wearable.getMessageClient(ctx).sendMessage(it.id, path, ByteArray(0)).await() }
    }
}

@Composable
private fun WearApp(startNow: Boolean) {
    val ctx = LocalContext.current
    val st by WearHub.state.collectAsStateWithLifecycle()
    val phone by PhoneLink.status.collectAsStateWithLifecycle()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) ctx.startForegroundService(Intent(ctx, WearRecordService::class.java).setAction(WearRecordService.ACTION_START))
    }
    LaunchedEffect(Unit) { WearRecordService.retryPending(ctx) }
    // Started from the tile or watch-face complication
    LaunchedEffect(startNow) {
        if (startNow && WearHub.state.value.status == WearStatus.IDLE) {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                ctx.startForegroundService(Intent(ctx, WearRecordService::class.java).setAction(WearRecordService.ACTION_START))
            } else permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    LaunchedEffect(st.status) { RecordTile.refresh(ctx) }
    val recording = st.status == WearStatus.RECORDING
    if (phone.active && !recording) {
        PhoneRecordingScreen(phone)
        return
    }

    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        TimeText()
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            val secs = st.elapsedMs / 1000
            Text(
                if (recording) "%02d:%02d".format(secs / 60, secs % 60) else when (st.status) {
                    WearStatus.SENDING, WearStatus.SENT, WearStatus.FAILED -> st.message
                    else -> "Verbatim"
                },
                fontFamily = if (recording) FontFamily.Monospace else FontFamily.Default,
                fontSize = if (recording) 30.sp else 15.sp,
                textAlign = TextAlign.Center,
                color = if (st.status == WearStatus.FAILED) Record else Color.White,
            )
            if (recording) {
                Spacer(Modifier.height(6.dp))
                Box(Modifier.width(90.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF262A33))) {
                    Box(Modifier.width((90 * st.level.coerceIn(0f, 1f)).dp).height(4.dp).background(Record))
                }
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    if (recording) {
                        ctx.startService(Intent(ctx, WearRecordService::class.java).setAction(WearRecordService.ACTION_STOP))
                    } else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        ctx.startForegroundService(Intent(ctx, WearRecordService::class.java).setAction(WearRecordService.ACTION_START))
                    } else permission.launch(Manifest.permission.RECORD_AUDIO)
                },
                enabled = st.status != WearStatus.SENDING,
                colors = ButtonDefaults.buttonColors(backgroundColor = Record),
                modifier = Modifier.size(ButtonDefaults.LargeButtonSize),
            ) {
                Icon(if (recording) Icons.Filled.Stop else Icons.Filled.Mic, if (recording) "Stop" else "Record")
            }
            if (!recording) {
                Spacer(Modifier.height(8.dp))
                PhoneControls()
            }
        }
    }
}

/** Controls a recording that's running on the phone. */
@Composable
private fun PhoneControls() {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CompactChip(
            onClick = { scope.launch { sendControl(ctx, "/verbatim/control/bookmark") } },
            label = { Text("Mark", fontSize = 11.sp) },
            icon = { Icon(Icons.Filled.Flag, null, Modifier.size(14.dp)) },
        )
        CompactChip(
            onClick = { scope.launch { sendControl(ctx, "/verbatim/control/stop") } },
            label = { Text("Stop phone", fontSize = 11.sp) },
            icon = { Icon(Icons.Filled.Stop, null, Modifier.size(14.dp)) },
        )
    }
}

/** Shown while the phone is recording: live timer and remote controls. */
@Composable
private fun PhoneRecordingScreen(phone: PhoneStatus) {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var now by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(phone.elapsedNow()) }
    LaunchedEffect(phone) {
        while (true) { now = phone.elapsedNow(); kotlinx.coroutines.delay(250) }
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        TimeText()
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (phone.status == "PAUSED") "Phone paused" else "● Phone recording", fontSize = 13.sp, color = if (phone.status == "PAUSED") Color(0xFFF0A030) else Record)
            val secs = now / 1000
            Text(
                if (secs >= 3600) "%d:%02d:%02d".format(secs / 3600, secs / 60 % 60, secs % 60) else "%02d:%02d".format(secs / 60, secs % 60),
                fontFamily = FontFamily.Monospace, fontSize = 30.sp, color = Color.White,
            )
            if (phone.bookmarks > 0) Text("${phone.bookmarks} marks", fontSize = 11.sp, color = Color(0xFF8AB4FF))
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = { scope.launch { sendControl(ctx, "/verbatim/control/bookmark") } },
                    colors = ButtonDefaults.secondaryButtonColors(),
                    modifier = Modifier.size(ButtonDefaults.SmallButtonSize),
                ) { Icon(Icons.Filled.Flag, "Bookmark") }
                Button(
                    onClick = { scope.launch { sendControl(ctx, "/verbatim/control/pause") } },
                    colors = ButtonDefaults.secondaryButtonColors(),
                    modifier = Modifier.size(ButtonDefaults.SmallButtonSize),
                ) { Icon(if (phone.status == "PAUSED") Icons.Filled.Mic else Icons.Filled.Pause, if (phone.status == "PAUSED") "Resume" else "Pause") }
                Button(
                    onClick = { scope.launch { sendControl(ctx, "/verbatim/control/stop") } },
                    colors = ButtonDefaults.buttonColors(backgroundColor = Record),
                    modifier = Modifier.size(ButtonDefaults.SmallButtonSize),
                ) { Icon(Icons.Filled.Stop, "Stop and save") }
            }
        }
    }
}
