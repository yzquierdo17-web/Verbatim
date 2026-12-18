package com.verbatim.recorder

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.verbatim.recorder.data.Library
import com.verbatim.recorder.data.Settings
import com.verbatim.recorder.backup.DriveBackup
import com.verbatim.recorder.diag.CrashLog
import com.verbatim.recorder.schedule.Scheduler
import com.verbatim.recorder.service.Finalizer
import kotlin.concurrent.thread

/** App-wide singletons (small app: no DI framework needed). */
object Graph {
    lateinit var library: Library
    lateinit var settings: Settings
}

class VerbatimApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        Graph.settings = Settings(this)
        Graph.library = Library(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_RECORDING, "Recording", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows while Verbatim is recording"
                setShowBadge(false)
            }
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_SCHEDULED, "Scheduled recordings", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Starts scheduled recordings"
            }
        )
        // New recordings go to Google Drive when backup is on
        Graph.library.onAdded = { r ->
            if (Graph.settings.driveBackup.value) DriveBackup.enqueue(this, r.id)
            if (Graph.settings.backupFolder.value.isNotBlank()) com.verbatim.recorder.backup.FolderBackup.enqueue(this, r.id)
            com.verbatim.recorder.ui.AppShortcuts.update(this)
        }
        thread(name = "verbatim-housekeeping") {
            Graph.library.awaitLoaded()
            com.verbatim.recorder.ui.AppShortcuts.update(this)
            runCatching { Scheduler.syncAll(this) }
            runCatching { Graph.library.purgeTrash() }
            runCatching { Graph.library.autoDelete(Graph.settings.autoDeleteDays.value) }
            runCatching { Finalizer.recoverOrphans(this) }
        }
    }

    companion object {
        const val CHANNEL_RECORDING = "recording"
        const val CHANNEL_SCHEDULED = "scheduled"
    }
}
