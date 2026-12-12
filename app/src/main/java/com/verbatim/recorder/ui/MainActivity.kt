package com.verbatim.recorder.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verbatim.recorder.Graph
import com.verbatim.recorder.service.RecorderHub

class MainActivity : ComponentActivity() {
    private var quickRecord by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        quickRecord = savedInstanceState == null && intent?.action == ACTION_QUICK_RECORD
        setContent {
            VerbatimTheme {
                VerbatimRoot(quickRecord = quickRecord, onQuickConsumed = { quickRecord = false })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_QUICK_RECORD) quickRecord = true
    }

    companion object {
        const val ACTION_QUICK_RECORD = "com.verbatim.recorder.QUICK_RECORD"
    }
}

@Composable
fun VerbatimRoot(quickRecord: Boolean, onQuickConsumed: () -> Unit) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val state by RecorderHub.state.collectAsStateWithLifecycle()
    val keepOn by Graph.settings.keepScreenOn.collectAsStateWithLifecycle()

    val perms = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.RECORD_AUDIO] == true) RecorderHub.start(ctx)
        else Toast.makeText(ctx, "Verbatim needs microphone access to record", Toast.LENGTH_LONG).show()
    }
    val startRecording: () -> Unit = {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) RecorderHub.start(ctx)
        else launcher.launch(perms)
    }

    LaunchedEffect(quickRecord) {
        if (quickRecord) {
            tab = 0
            openId = null
            if (state.status == com.verbatim.recorder.service.RecStatus.IDLE) startRecording()
            onQuickConsumed()
        }
    }

    val view = LocalView.current
    DisposableEffect(keepOn, state.active) {
        view.keepScreenOn = keepOn && state.active
        onDispose { view.keepScreenOn = false }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    val items = listOf(
                        Triple("Record", Icons.Filled.Mic, 0),
                        Triple("Library", Icons.Filled.LibraryMusic, 1),
                        Triple("Settings", Icons.Filled.Tune, 2),
                    )
                    items.forEach { (label, icon, i) ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { tab = i },
                            icon = { Icon(if (i == 0 && state.active) Icons.Filled.GraphicEq else icon, contentDescription = label) },
                            label = { Text(label) },
                            colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer),
                        )
                    }
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (tab) {
                    0 -> RecordScreen(state = state, onStart = startRecording, onOpen = { openId = it })
                    1 -> LibraryScreen(onOpen = { openId = it })
                    else -> SettingsScreen()
                }
            }
        }
        openId?.let { id -> PlayerScreen(id = id, onClose = { openId = null }) }
    }
}
