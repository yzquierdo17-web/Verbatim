package com.verbatim.recorder.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.verbatim.recorder.Graph
import com.verbatim.recorder.R
import com.verbatim.recorder.VerbatimApp
import com.verbatim.recorder.audio.AudioInputs
import com.verbatim.recorder.audio.Recorder
import com.verbatim.recorder.ui.MainActivity
import com.verbatim.recorder.ui.formatDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var recorder: Recorder? = null
    private var meta: PartialMeta? = null
    private var ticker: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var routedBluetooth = false
    private val hub get() = RecorderHub.mutableState

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            RecorderHub.ACTION_START -> startRecording()
            RecorderHub.ACTION_PAUSE -> setPaused(true)
            RecorderHub.ACTION_RESUME -> setPaused(false)
            RecorderHub.ACTION_BOOKMARK -> bookmark()
            RecorderHub.ACTION_STOP -> stopRecording(save = true)
            RecorderHub.ACTION_DISCARD -> stopRecording(save = false)
        }
        if (recorder == null && hub.value.status == RecStatus.IDLE) stopSelf()
        return START_NOT_STICKY
    }

    private fun startRecording() {
        if (recorder != null || hub.value.status == RecStatus.SAVING) return
        val cfg = Graph.settings.config.value
        val now = System.currentTimeMillis()
        val id = "rec_$now"
        val presetLabel = Graph.settings.presetLabel()
        val m = PartialMeta(
            id = id,
            title = "$presetLabel · " + DateTimeFormatter.ofPattern("MMM d, h:mm a").format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())),
            preset = presetLabel,
            createdAt = now,
            config = cfg,
        )
        hub.value = hub.value.copy(status = RecStatus.RECORDING, elapsedMs = 0, bookmarks = emptyList(), error = null, lastSavedId = null)
        goForeground()

        val device = AudioInputs.resolve(this, Graph.settings.inputDevice.value)
        if (device != null && AudioInputs.isBluetooth(device)) routeBluetooth(device)

        RecorderHub.activeId = id
        Finalizer.writeMeta(m)
        val r = Recorder(cfg, Finalizer.pcmFile(id), device)
        try {
            r.start()
        } catch (e: Exception) {
            RecorderHub.activeId = null
            Finalizer.metaFile(id).delete()
            Finalizer.pcmFile(id).delete()
            releaseBluetooth()
            hub.value = RecState(error = e.message ?: "Couldn't start recording")
            finish()
            return
        }
        recorder = r
        meta = m
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Verbatim:recording")
            .apply { setReferenceCounted(false); acquire(12 * 60 * 60 * 1000L) }

        ticker = scope.launch {
            while (isActive) {
                hub.value = hub.value.copy(elapsedMs = r.elapsedMs(), level = r.level, live = r.liveLevels())
                r.error?.let {
                    hub.value = hub.value.copy(error = it)
                    stopRecording(save = true)
                    return@launch
                }
                delay(50)
            }
        }
    }

    private fun setPaused(paused: Boolean) {
        val r = recorder ?: return
        r.paused = paused
        hub.value = hub.value.copy(status = if (paused) RecStatus.PAUSED else RecStatus.RECORDING)
        notifyUpdate()
    }

    private fun bookmark() {
        val r = recorder ?: return
        val m = meta ?: return
        val ms = r.elapsedMs()
        val updated = m.copy(bookmarks = m.bookmarks + ms)
        meta = updated
        runCatching { Finalizer.writeMeta(updated) } // crash-safe bookmarks
        hub.value = hub.value.copy(bookmarks = updated.bookmarks)
    }

    @Synchronized
    private fun stopRecording(save: Boolean) {
        val r = recorder ?: return
        val m = meta ?: return
        recorder = null
        meta = null
        ticker?.cancel()
        // Set synchronously so onStartCommand doesn't see "idle" and stop the service mid-save
        if (save) hub.value = hub.value.copy(status = RecStatus.SAVING, saveProgress = 0f, level = 0f)
        scope.launch {
            r.stop()
            releaseBluetooth()
            wakeLock?.let { if (it.isHeld) it.release() }
            if (!save) {
                Finalizer.pcmFile(m.id).delete()
                Finalizer.metaFile(m.id).delete()
                RecorderHub.activeId = null
                hub.value = RecState()
                finish()
                return@launch
            }
            hub.value = hub.value.copy(status = RecStatus.SAVING, saveProgress = 0f, level = 0f)
            notifyUpdate()
            val saved = runCatching {
                Finalizer.finalize(this@RecordingService, m, r.peaks()) { p ->
                    hub.value = hub.value.copy(saveProgress = p)
                }
            }
            RecorderHub.activeId = null
            hub.value = RecState(
                lastSavedId = saved.getOrNull()?.id,
                error = hub.value.error ?: saved.exceptionOrNull()?.let { "Saving failed: ${it.message}. The raw audio is kept and will be recovered on next launch." },
            )
            finish()
        }
    }

    private fun finish() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // --- Bluetooth mic routing -------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun routeBluetooth(device: AudioDeviceInfo) {
        val am = getSystemService(AudioManager::class.java)
        runCatching {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= 31) {
                am.availableCommunicationDevices.firstOrNull { it.type == device.type }?.let { am.setCommunicationDevice(it) }
            } else {
                am.startBluetoothSco()
                am.isBluetoothScoOn = true
            }
            routedBluetooth = true
        }
    }

    @Suppress("DEPRECATION")
    private fun releaseBluetooth() {
        if (!routedBluetooth) return
        val am = getSystemService(AudioManager::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice()
            else { am.isBluetoothScoOn = false; am.stopBluetoothSco() }
            am.mode = AudioManager.MODE_NORMAL
        }
        routedBluetooth = false
    }

    // --- Notification ------------------------------------------------------------------

    private fun goForeground() {
        val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
    }

    private fun notifyUpdate() {
        runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification()) }
    }

    private fun action(action: String, req: Int): PendingIntent =
        PendingIntent.getService(this, req, Intent(this, RecordingService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun buildNotification(): Notification {
        val st = hub.value
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(this, VerbatimApp.CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
        when (st.status) {
            RecStatus.RECORDING -> b.setContentTitle("Recording")
                .setUsesChronometer(true)
                .setWhen(System.currentTimeMillis() - st.elapsedMs)
                .setShowWhen(true)
                .addAction(0, "Pause", action(RecorderHub.ACTION_PAUSE, 1))
                .addAction(0, "Bookmark", action(RecorderHub.ACTION_BOOKMARK, 2))
                .addAction(0, "Stop & save", action(RecorderHub.ACTION_STOP, 3))
            RecStatus.PAUSED -> b.setContentTitle("Paused · ${formatDuration(st.elapsedMs)}")
                .setShowWhen(false)
                .addAction(0, "Resume", action(RecorderHub.ACTION_RESUME, 4))
                .addAction(0, "Stop & save", action(RecorderHub.ACTION_STOP, 3))
            RecStatus.SAVING -> b.setContentTitle("Saving recording…").setProgress(0, 0, true).setShowWhen(false)
            RecStatus.IDLE -> b.setContentTitle("Verbatim").setShowWhen(false)
        }
        return b.build()
    }

    override fun onDestroy() {
        // If the system tears us down mid-recording, stop the capture cleanly; the raw
        // audio stays on disk and is recovered on the next launch.
        recorder?.stop()
        if (recorder != null) {
            hub.value = RecState(error = "Recording was interrupted. It will be recovered when you reopen Verbatim.")
            RecorderHub.activeId = null
        }
        releaseBluetooth()
        wakeLock?.let { if (it.isHeld) it.release() }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 42
    }
}
