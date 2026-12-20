package com.verbatim.recorder.backup

import com.verbatim.recorder.S
import com.verbatim.recorder.R

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.verbatim.recorder.Graph
import com.verbatim.recorder.data.Library
import java.util.concurrent.TimeUnit

/**
 * Copies new recordings into a folder the user picked (SD card, USB drive, or any
 * cloud/sync app that offers folders to Android, e.g. Nextcloud or Syncthing).
 */
object FolderBackup {
    fun enqueue(context: Context, id: String) {
        if (Graph.settings.backupFolder.value.isBlank()) return
        val req = OneTimeWorkRequestBuilder<FolderBackupWorker>()
            .setInputData(workDataOf("id" to id))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("folder_$id", ExistingWorkPolicy.KEEP, req)
    }

    fun enqueueAll(context: Context): Int {
        val pending = Graph.library.items.value.filter { it.trashedAt == null && !it.folderBackedUp && !it.isPrivate }
        pending.forEach { enqueue(context, it.id) }
        return pending.size
    }

    fun folderName(context: Context): String? {
        val uri = Graph.settings.backupFolder.value.takeIf { it.isNotBlank() } ?: return null
        return runCatching { DocumentFile.fromTreeUri(context, Uri.parse(uri))?.name }.getOrNull() ?: S(R.string.selected_folder)
    }
}

class FolderBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val tree = Graph.settings.backupFolder.value.takeIf { it.isNotBlank() } ?: return Result.success()
        val id = inputData.getString("id") ?: return Result.failure()
        val lib = Graph.library
        val r = lib.get(id) ?: return Result.success()
        if (r.folderBackedUp || r.trashedAt != null || r.isPrivate) return Result.success()
        val src = lib.file(r)
        if (!src.exists()) return Result.success()
        return try {
            val dir = DocumentFile.fromTreeUri(applicationContext, Uri.parse(tree)) ?: return Result.failure()
            if (!dir.canWrite()) return Result.failure()
            val name = Library.safeName(r.title) + "." + r.extension
            dir.findFile(name)?.delete()
            val target = dir.createFile(r.format.mime, name) ?: return Result.retry()
            applicationContext.contentResolver.openOutputStream(target.uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
                ?: return Result.retry()
            lib.update(id) { it.copy(folderBackedUp = true) }
            Result.success()
        } catch (e: SecurityException) {
            Result.failure() // folder access was revoked
        } catch (e: Exception) {
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }
}
