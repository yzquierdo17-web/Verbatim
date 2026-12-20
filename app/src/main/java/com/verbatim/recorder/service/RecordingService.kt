package com.verbatim.recorder.service

import com.verbatim.recorder.S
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
import com.verbatim.recorder.meeting.CalendarLookup
import com.verbatim.recorder.transcribe.LiveTranscriber
import com.verbatim.recorder.ui.MainActivity
import com.verbatim.recorder.ui.formatDuration
import com.verbatim.recorder.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val saveLock = Mutex()
    private var recorder: Recorder? = null
    private var meta: PartialMeta? = null
    private var ticker: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var routedBluetooth = false
    private var live: LiveTranscriber? = null
    private var maxDurationMs = 0L
    private var splitMs = 0L
    private var partStartMs = 0L
    private var partNo = 1
    private var baseTitle = ""
    private val hub get() = RecorderHub.mutableState

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            RecorderHub.ACTION_START -> startRecording(
                intent.getIntExtra(RecorderHub.EXTRA_MAX_MIN, 0),
                intent.getStringExtra(RecorderHub.EXTRA_TITLE),
            )
            RecorderHub.ACTION_PAUSE -> setPaused(true)
            RecorderHub.ACTION_RESUME -> setPaused(false)
            RecorderHub.ACTION_TOGGLE_PAUSE -> setPaused(hub.value.status == RecStatus.RECORDING)
            RecorderHub.ACTION_BOOKMARK -> bookmark(intent.getStringExtra(RecorderHub.EXTRA_LABEL).orEmpty())
            RecorderHub.ACTION_STOP -> stopRecording(save = true)
            RecorderHub.ACTION_DISCARD -> stopRecording(save = false)
        }
        if (recorder == null && hub.value.status == RecStatus.IDLE) stopSelf()
        return START_NOT_STICKY
    }

    private fun newMeta(title: String, now: Long = System.currentTimeMillis()) = PartialMeta(
        id = "rec_$now",
        title = title,
        preset = Graph.settings.presetLabel(),
        createdAt = now,
        config = Graph.settings.config.value,
    )

    private fun startRecording(maxMin: Int, titleOverride: String?) {
        if (recorder != null || hub.value.status == RecStatus.SAVING) return
        val cfg = Graph.settings.config.value
        val now = System.currentTimeMillis()
        val presetLabel = Graph.settings.presetLabel()
        baseTitle = titleOverride?.takeIf { it.isNotBlank() }
            ?: ("$presetLabel · " + DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "MMMdjmm")).format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())))
        // Meeting mode: name it after the calendar event happening now
        val event = if (titleOverride.isNullOrBlank() && Graph.settings.calendarTitles.value) runCatching { CalendarLookup.currentEvent(this) }.getOrNull() else null
        if (event != null) baseTitle = event.title
        val m = newMeta(baseTitle, now).copy(
            attendees = event?.attendees.orEmpty(),
            fixedTitle = event != null || !titleOverride.isNullOrBlank(),
        )
        hub.value = hub.value.copy(status = RecStatus.RECORDING, elapsedMs = 0, bookmarks = emptyList(), error = null, lastSavedId = null, liveSegments = emptyList(), livePartial = "")
        goForeground()

        val device = AudioInputs.resolve(this, Graph.settings.inputDevice.value)
        if (device != null && AudioInputs.isBluetooth(device)) routeBluetooth(device)

        RecorderHub.activeId = m.id
        Finalizer.writeMeta(m)
        val r = Recorder(cfg, Finalizer.pcmFile(m.id), device)
        try {
            r.start()
        } catch (e: Exception) {
            RecorderHub.activeId = null
            Finalizer.metaFile(m.id).delete()
            Finalizer.pcmFile(m.id).delete()
            releaseBluetooth()
            hub.value = RecState(error = e.message ?: S(R.string.couldn_t_start_recording))
            StatusSync.update(this)
            finish()
            return
        }
        recorder = r
        meta = m
        maxDurationMs = maxMin * 60_000L
        splitMs = Graph.settings.splitMinutes.value * 60_000L
        partStartMs = 0
        partNo = 1
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Verbatim:recording")
            .apply { setReferenceCounted(false); acquire(12 * 60 * 60 * 1000L) }

        if (Graph.settings.liveTranscribe.value && LiveTranscriber.supported(this) && Build.VERSION.SDK_INT >= 33) {
            runCatching {
                val lt = LiveTranscriber(this, r.sampleRate, r.channels, elapsedMs = { r.elapsedMs() }) { segs, partial ->
                    hub.value = hub.value.copy(liveSegments = segs, livePartial = partial)
                }
                lt.start()
                r.tap = { samples, n -> lt.feed(samples, n) }
                live = lt
            }
        }
        StatusSync.update(this)

        ticker = scope.launch {
            while (isActive) {
                val elapsed = r.elapsedMs()
                hub.value = hub.value.copy(elapsedMs = elapsed, level = r.level, live = r.liveLevels(), warning = r.quality)
                if (maxDurationMs > 0 && elapsed >= maxDurationMs) {
                    stopRecording(save = true)
                    return@launch
                }
                if (splitMs > 0 && elapsed - partStartMs >= splitMs) rotatePart(r, elapsed)
                r.error?.let {
                    hub.value = hub.value.copy(error = it)
                    stopRecording(save = true)
                    return@launch
                }
                // Fast updates only while a screen is showing them; saves battery on long recordings
                delay(if (RecorderHub.mutableState.subscriptionCount.value > 0) 50 else 500)
            }
        }
    }

    /** Auto-split: close the current part and keep recording into a new file, no gap. */
    private fun rotatePart(r: Recorder, elapsed: Long) {
        val old = meta ?: return
        partNo++
        if (partNo == 2) {
            // Name the first part now that we know there will be more than one
            val renamed = old.copy(title = S(R.string.part_1, baseTitle))
            meta = renamed
            runCatching { Finalizer.writeMeta(renamed) }
        }
        val next = newMeta("$baseTitle · part $partNo").copy(attendees = old.attendees, fixedTitle = old.fixedTitle)
        Finalizer.writeMeta(next)
        val oldPeaks = r.rotate(Finalizer.pcmFile(next.id))
        val oldSegments = live?.rotate(elapsed).orEmpty()
        val finished = (meta ?: old).copy(segments = oldSegments)
        RecorderHub.activeId = next.id
        meta = next
        partStartMs = elapsed
        hub.value = hub.value.copy(bookmarks = emptyList(), bookmarkLabels = emptyList(), liveSegments = emptyList())
        scope.launch { saveLock.withLock { runCatching { Finalizer.finalize(this@RecordingService, finished, oldPeaks) } } }
    }

    private fun setPaused(paused: Boolean) {
        val r = recorder ?: return
        r.paused = paused
        hub.value = hub.value.copy(status = if (paused) RecStatus.PAUSED else RecStatus.RECORDING)
        notifyUpdate()
        StatusSync.update(this)
    }

    private fun bookmark(label: String) {
        val r = recorder ?: return
        val m = meta ?: return
        val ms = r.elapsedMs() - partStartMs
        val labels = m.bookmarkLabels + List((m.bookmarks.size - m.bookmarkLabels.size).coerceAtLeast(0)) { "" }
        val updated = m.copy(bookmarks = m.bookmarks + ms, bookmarkLabels = labels + label)
        meta = updated
        runCatching { Finalizer.writeMeta(updated) } // crash-safe bookmarks
        hub.value = hub.value.copy(bookmarks = updated.bookmarks, bookmarkLabels = updated.bookmarkLabels)
        StatusSync.update(this)
    }

    @Synchronized
    private fun stopRecording(save: Boolean) {
        val r = recorder ?: return
        val m = meta ?: return
        recorder = null
        meta = null
        ticker?.cancel()
        val lt = live
        live = null
        // Set synchronously so onStartCommand doesn't see "idle" and stop the service mid-save
        if (save) hub.value = hub.value.copy(status = RecStatus.SAVING, saveProgress = 0f, level = 0f)
        StatusSync.update(this)
        scope.launch {
            r.tap = null
            r.stop()
            val segments = runCatching { lt?.stop() }.getOrNull().orEmpty()
            releaseBluetooth()
            wakeLock?.let { if (it.isHeld) it.release() }
            if (!save) {
                Finalizer.pcmFile(m.id).delete()
                Finalizer.metaFile(m.id).delete()
                RecorderHub.activeId = null
                hub.value = RecState()
                StatusSync.update(this@RecordingService)
                finish()
                return@launch
            }
            notifyUpdate()
            val saved = saveLock.withLock {
                runCatching {
                    Finalizer.finalize(this@RecordingService, m.copy(segments = segments), r.peaks()) { p ->
                        hub.value = hub.value.copy(saveProgress = p)
                    }
                }
            }
            RecorderHub.activeId = null
            hub.value = RecState(
                lastSavedId = saved.getOrNull()?.id,
                error = hub.value.error ?: saved.exceptionOrNull()?.let { S(R.string.saving_failed_the_raw_audio_is, it.message) },
            )
            StatusSync.update(this@RecordingService)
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
            RecStatus.RECORDING -> b.setContentTitle(if (partNo > 1) S(R.string.recording_part, partNo) else S(R.string.recording))
                .setUsesChronometer(true)
                .setWhen(System.currentTimeMillis() - st.elapsedMs)
                .setShowWhen(true)
                .addAction(0, S(R.string.pause), action(RecorderHub.ACTION_PAUSE, 1))
                .addAction(0, S(R.string.bookmark), action(RecorderHub.ACTION_BOOKMARK, 2))
                .addAction(0, S(R.string.stop_save), action(RecorderHub.ACTION_STOP, 3))
            RecStatus.PAUSED -> b.setContentTitle(S(R.string.paused, formatDuration(st.elapsedMs)))
                .setShowWhen(false)
                .addAction(0, S(R.string.resume), action(RecorderHub.ACTION_RESUME, 4))
                .addAction(0, S(R.string.stop_save), action(RecorderHub.ACTION_STOP, 3))
            RecStatus.SAVING -> b.setContentTitle(S(R.string.saving_recording)).setProgress(0, 0, true).setShowWhen(false)
            RecStatus.IDLE -> b.setContentTitle(S(R.string.verbatim)).setShowWhen(false)
        }
        if (maxDurationMs > 0 && st.active) b.setSubText(S(R.string.stops_at, formatDuration(maxDurationMs)))
        return b.build()
    }

    override fun onDestroy() {
        // If the system tears us down mid-recording, stop the capture cleanly; the raw
        // audio stays on disk and is recovered on the next launch.
        recorder?.stop()
        if (recorder != null) {
            hub.value = RecState(error = S(R.string.recording_was_interrupted_it_will_be))
            RecorderHub.activeId = null
        }
        releaseBluetooth()
        wakeLock?.let { if (it.isHeld) it.release() }
        scope.cancel()
        StatusSync.update(this)
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 42
    }
}
