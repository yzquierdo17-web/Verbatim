package com.verbatim.recorder.ui

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import com.verbatim.recorder.diag.CrashLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verbatim.recorder.Graph
import com.verbatim.recorder.playback.Playback
import com.verbatim.recorder.service.RecStatus
import com.verbatim.recorder.service.RecorderHub
import kotlinx.coroutines.delay

/** One-shot request coming from a tile, shortcut, widget, schedule or notification. */
data class LaunchRequest(val action: String, val durationMin: Int = 0, val title: String? = null, val recordingId: String? = null, val uris: List<android.net.Uri> = emptyList())

class MainActivity : FragmentActivity() {
    private var request by mutableStateOf<LaunchRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) request = intent?.toRequest()
        setContent {
            VerbatimTheme {
                VerbatimRoot(request = request, onRequestConsumed = { request = null })
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun showOverLockScreen(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(on)
            setTurnScreenOn(on)
        } else {
            val flags = android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            if (on) window.addFlags(flags) else window.clearFlags(flags)
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (super.dispatchKeyEvent(event)) return true
        if (event.action != android.view.KeyEvent.ACTION_DOWN || event.repeatCount > 0) return false
        return Shortcuts.handle(this, event)
    }

    override fun onStart() {
        super.onStart()
        AppLock.onStart()
    }

    override fun onStop() {
        super.onStop()
        showOverLockScreen(false)
        AppLock.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.toRequest()?.let { request = it }
    }

    private fun Intent.toRequest(): LaunchRequest? {
        // Scheduled recordings: clear the alarm notification once we're on screen
        val notifId = getIntExtra(EXTRA_NOTIFICATION_ID, -1)
        if (notifId >= 0) getSystemService(android.app.NotificationManager::class.java).cancel(notifId)
        if (action == ACTION_QUICK_RECORD && notifId >= 0) {
            // Only scheduled starts may appear over the lock screen; the library stays private
            showOverLockScreen(true)
        }
        return toRequestInner()
    }

    private fun Intent.toRequestInner(): LaunchRequest? = when (action) {
        ACTION_QUICK_RECORD, ACTION_OPEN_PLAYER, ACTION_OPEN_LIBRARY, ACTION_OPEN_RECORDING ->
            LaunchRequest(action!!, getIntExtra(EXTRA_DURATION_MIN, 0), getStringExtra(EXTRA_TITLE), getStringExtra(EXTRA_RECORDING_ID))
        // "Share to Verbatim" and "Open with Verbatim" from other apps
        Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE, Intent.ACTION_VIEW -> sharedUris().takeIf { it.isNotEmpty() }?.let { LaunchRequest(ACTION_IMPORT, uris = it) }
        else -> null
    }

    @Suppress("DEPRECATION")
    private fun Intent.sharedUris(): List<android.net.Uri> {
        val out = LinkedHashSet<android.net.Uri>()
        when (action) {
            Intent.ACTION_VIEW -> data?.let(out::add)
            Intent.ACTION_SEND -> (getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? android.net.Uri)?.let(out::add)
            Intent.ACTION_SEND_MULTIPLE -> getParcelableArrayListExtra<android.os.Parcelable>(Intent.EXTRA_STREAM)?.filterIsInstance<android.net.Uri>()?.let(out::addAll)
        }
        clipData?.let { c -> for (i in 0 until c.itemCount) c.getItemAt(i).uri?.let(out::add) }
        return out.filter { it.scheme == "content" || it.scheme == "file" }
    }

    companion object {
        const val ACTION_QUICK_RECORD = "com.verbatim.recorder.QUICK_RECORD"
        const val ACTION_OPEN_PLAYER = "com.verbatim.recorder.OPEN_PLAYER"
        const val ACTION_OPEN_LIBRARY = "com.verbatim.recorder.OPEN_LIBRARY"
        const val ACTION_OPEN_RECORDING = "com.verbatim.recorder.OPEN_RECORDING"
        const val ACTION_IMPORT = "com.verbatim.recorder.IMPORT"
        const val EXTRA_RECORDING_ID = "recording_id"
        const val EXTRA_DURATION_MIN = "duration_min"
        const val EXTRA_TITLE = "title"
        const val EXTRA_NOTIFICATION_ID = "notification_id"
    }
}

@Composable
fun VerbatimRoot(request: LaunchRequest?, onRequestConsumed: () -> Unit) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val state by RecorderHub.state.collectAsStateWithLifecycle()
    val keepOn by Graph.settings.keepScreenOn.collectAsStateWithLifecycle()
    val nowPlaying by Playback.currentId.collectAsStateWithLifecycle()
    var pendingStart by remember { mutableStateOf<LaunchRequest?>(null) }

    val perms = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.RECORD_AUDIO] == true) {
            val r = pendingStart
            RecorderHub.start(ctx, maxDurationMin = r?.durationMin ?: 0, title = r?.title)
        } else {
            Toast.makeText(ctx, S(R.string.verbatim_needs_microphone_access_to_record), Toast.LENGTH_LONG).show()
        }
        pendingStart = null
    }
    fun startRecording(r: LaunchRequest? = null) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            RecorderHub.start(ctx, maxDurationMin = r?.durationMin ?: 0, title = r?.title)
        } else {
            pendingStart = r
            launcher.launch(perms)
        }
    }

    LaunchedEffect(request) {
        val r = request ?: return@LaunchedEffect
        when (r.action) {
            MainActivity.ACTION_QUICK_RECORD -> {
                tab = 0
                openId = null
                if (state.status == RecStatus.IDLE) startRecording(r)
            }
            MainActivity.ACTION_OPEN_PLAYER -> Playback.currentId.value?.let { openId = it }
            MainActivity.ACTION_OPEN_LIBRARY -> { tab = 1; openId = null }
            MainActivity.ACTION_OPEN_RECORDING -> r.recordingId?.let { tab = 1; openId = it }
            MainActivity.ACTION_IMPORT -> {
                tab = 1
                openId = null
                // A single shared file opens straight in the player once it's in
                Importer.import(ctx, r.uris) { recs -> if (r.uris.size == 1 && recs.size == 1) openId = recs[0].id }
            }
        }
        onRequestConsumed()
    }

    LaunchedEffect(Unit) {
        Shortcuts.ui.collect { sc ->
            when (sc) {
                UiShortcut.ClosePlayer -> openId = null
                is UiShortcut.Tab -> { tab = sc.index; openId = null }
                UiShortcut.StartRecording -> { tab = 0; startRecording() }
            }
        }
    }

    val view = LocalView.current
    DisposableEffect(keepOn, state.active) {
        view.keepScreenOn = keepOn && state.active
        onDispose { view.keepScreenOn = false }
    }

    val onboarded by Graph.settings.onboarded.collectAsStateWithLifecycle()
    val lockOn by Graph.settings.appLock.collectAsStateWithLifecycle()
    val locked by AppLock.locked.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        UndoBus.events.collect { e ->
            snackbar.currentSnackbarData?.dismiss()
            val res = snackbar.showSnackbar(e.message, actionLabel = e.action?.let { e.actionLabel }, duration = SnackbarDuration.Short)
            if (res == SnackbarResult.ActionPerformed) e.action?.invoke()
        }
    }
    LaunchedEffect(Unit) {
        if (CrashLog.consumeCrashFlag(ctx)) {
            val res = snackbar.showSnackbar(S(R.string.verbatim_closed_unexpectedly_last_time), actionLabel = S(R.string.send_report), duration = SnackbarDuration.Long)
            if (res == SnackbarResult.ActionPerformed) {
                val f = withContext(Dispatchers.IO) { CrashLog.buildReport(ctx) }
                ctx.startActivity(CrashLog.shareIntent(ctx, f))
            }
        }
    }
    if (!onboarded) {
        Onboarding(onDone = { Graph.settings.setOnboarded(true) })
        return
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Window size classes: compact phone < 600dp ≤ medium (foldable/tablet portrait) < 840dp ≤ expanded
        val useRail = maxWidth >= 600.dp
        val wide = maxWidth >= 840.dp
        val threePane = maxWidth >= 1200.dp
        val splitLibrary = wide && tab == 1
        var lastOpen by remember { mutableStateOf<String?>(null) }
        if (openId != null) lastOpen = openId
        val tabs = listOf(
            Triple(S(R.string.nav_record), Icons.Filled.Mic, 0),
            Triple(S(R.string.nav_library), Icons.Filled.LibraryMusic, 1),
            Triple(S(R.string.nav_settings), Icons.Filled.Tune, 2),
        )

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                Column {
                    if (nowPlaying != null && openId == null) MiniPlayer(onOpen = { openId = nowPlaying })
                    if (!useRail) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        tabs.forEach { (label, icon, i) ->
                            NavigationBarItem(
                                selected = tab == i,
                                onClick = { tab = i },
                                icon = { Icon(if (i == 0 && state.active) Icons.Filled.GraphicEq else icon, contentDescription = label) },
                                label = { Text(label) },
                                colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer),
                            )
                        }
                    }
                }
            },
        ) { pad ->
            Row(Modifier.padding(pad).fillMaxSize()) {
                if (useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Spacer(Modifier.size(12.dp))
                        tabs.forEach { (label, icon, i) ->
                            NavigationRailItem(
                                selected = tab == i,
                                onClick = { tab = i },
                                icon = { Icon(if (i == 0 && state.active) Icons.Filled.GraphicEq else icon, contentDescription = label) },
                                label = { Text(label) },
                                colors = NavigationRailItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer),
                            )
                        }
                    }
                }
            Crossfade(targetState = tab, animationSpec = tween(220), modifier = Modifier.weight(1f).fillMaxHeight(), label = "tabs") { t ->
                Box(Modifier.fillMaxSize()) {
                when (t) {
                    0 -> RecordScreen(state = state, onStart = { startRecording() }, onOpen = { openId = it })
                    1 -> if (splitLibrary) {
                        Row(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(if (threePane) 0.3f else 0.42f).fillMaxHeight()) { LibraryScreen(onOpen = { openId = it }, selectedId = openId) }
                            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Box(Modifier.weight(if (threePane) 0.7f else 0.58f).fillMaxHeight()) {
                                val id = openId
                                if (id != null) PlayerScreen(id = id, onClose = { openId = null }, embedded = true, twoPane = threePane)
                                else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(S(R.string.select_a_recording), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    } else LibraryScreen(onOpen = { openId = it })
                    else -> SettingsScreen()
                }
                }
            }
            }
        }
        AnimatedVisibility(
            visible = !splitLibrary && openId != null,
            enter = slideInHorizontally(tween(260)) { it } + fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(220)) { it } + fadeOut(tween(180)),
        ) {
            lastOpen?.let { id -> PlayerScreen(id = id, onClose = { openId = null }, twoPane = wide) }
        }
        if (lockOn && locked) LockScreen(recording = state.active)
    }
}

@Composable
private fun MiniPlayer(onOpen: () -> Unit) {
    val playing by Playback.playing.collectAsStateWithLifecycle()
    val title by Playback.title.collectAsStateWithLifecycle()
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        while (true) {
            val d = Playback.duration()
            progress = if (d > 0) Playback.position().toFloat() / d else 0f
            if (!playing) break
            delay(250)
        }
    }
    Surface(
        onClick = onOpen,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.GraphicEq, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                IconButton(onClick = { Playback.toggle() }) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) S(R.string.pause) else S(R.string.play_2))
                }
                IconButton(onClick = { Playback.stop() }) { Icon(Icons.Filled.Close, S(R.string.close_player)) }
            }
        }
    }
}

@Composable
private fun LockScreen(recording: Boolean) {
    val activity = LocalContext.current as? FragmentActivity
    LaunchedEffect(Unit) { activity?.let { AppLock.unlockApp(it) } }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
            Icon(Icons.Filled.Lock, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
            Spacer(Modifier.size(16.dp))
            Text(S(R.string.verbatim_is_locked), style = MaterialTheme.typography.titleLarge)
            if (recording) Text(S(R.string.recording_continues_in_the_background), color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.size(20.dp))
            Button(onClick = { activity?.let { AppLock.unlockApp(it) } }) { Text(S(R.string.unlock)) }
        }
    }
}
