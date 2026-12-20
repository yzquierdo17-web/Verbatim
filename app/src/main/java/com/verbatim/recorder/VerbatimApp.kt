package com.verbatim.recorder

import android.app.Application
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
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
/** Localised string from anywhere (composables, services, workers). */
fun S(@StringRes id: Int, vararg args: Any?): String =
    if (args.isEmpty()) Graph.app.getString(id) else Graph.app.getString(id, *args)

/** Localised plural ("1 recording" / "5 recordings"). */
fun P(@PluralsRes id: Int, count: Int, vararg args: Any?): String =
    Graph.app.resources.getQuantityString(id, count, *(if (args.isEmpty()) arrayOf<Any?>(count) else args))

object Graph {
    lateinit var app: Application
    lateinit var library: Library
    lateinit var settings: Settings
}

class VerbatimApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Graph.app = this
        CrashLog.install(this)
        Graph.settings = Settings(this)
        Graph.library = Library(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_RECORDING, S(R.string.recording), NotificationManager.IMPORTANCE_LOW).apply {
                description = S(R.string.shows_while_verbatim_is_recording)
                setShowBadge(false)
            }
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_SCHEDULED, S(R.string.scheduled_recordings), NotificationManager.IMPORTANCE_HIGH).apply {
                description = S(R.string.starts_scheduled_recordings)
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
