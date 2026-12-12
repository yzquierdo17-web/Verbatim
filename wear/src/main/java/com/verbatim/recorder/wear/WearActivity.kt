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
import androidx.compose.material.icons.filled.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
        setContent { MaterialTheme { WearApp() } }
    }
}

private suspend fun sendControl(ctx: android.content.Context, path: String) {
    runCatching {
        val nodes = Wearable.getNodeClient(ctx).connectedNodes.await()
        nodes.forEach { Wearable.getMessageClient(ctx).sendMessage(it.id, path, ByteArray(0)).await() }
    }
}

@Composable
private fun WearApp() {
    val ctx = LocalContext.current
    val st by WearHub.state.collectAsStateWithLifecycle()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) ctx.startForegroundService(Intent(ctx, WearRecordService::class.java).setAction(WearRecordService.ACTION_START))
    }
    LaunchedEffect(Unit) { WearRecordService.retryPending(ctx) }
    val recording = st.status == WearStatus.RECORDING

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
