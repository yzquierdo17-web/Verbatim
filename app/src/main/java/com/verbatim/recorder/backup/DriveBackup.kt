package com.verbatim.recorder.backup

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import com.verbatim.recorder.Graph
import com.verbatim.recorder.data.Library
import com.verbatim.recorder.data.Recording
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Automatic backup of new recordings to a "Verbatim" folder in the user's Google Drive.
 * Uses the narrow drive.file scope: the app can only see files it created itself.
 */
object DriveBackup {
    const val SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val FOLDER_KEY = "drive_folder_id"

    fun authRequest(): AuthorizationRequest =
        AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()

    fun enqueue(context: Context, id: String) {
        val req = OneTimeWorkRequestBuilder<DriveUploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf("id" to id))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("drive_$id", ExistingWorkPolicy.KEEP, req)
    }

    fun enqueueAll(context: Context): Int {
        val pending = Graph.library.items.value.filter { it.trashedAt == null && it.driveFileId == null }
        pending.forEach { enqueue(context, it.id) }
        return pending.size
    }

    /** Fresh access token without UI (works once the user has granted access). */
    fun token(context: Context): String? {
        val res = Tasks.await(Identity.getAuthorizationClient(context).authorize(authRequest()), 30, TimeUnit.SECONDS)
        return if (res.hasResolution()) null else res.accessToken
    }

    private val json = Json { ignoreUnknownKeys = true }

    private fun request(method: String, url: String, token: String, body: String? = null, headers: Map<String, String> = emptyMap()): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.setRequestProperty("Authorization", "Bearer $token")
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (body != null) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
        }
        return c
    }

    private fun HttpURLConnection.json(): JsonObject {
        val code = responseCode
        val text = (if (code in 200..299) inputStream else errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw DriveException(code, text.take(300))
        return json.parseToJsonElement(text).jsonObject
    }

    class DriveException(val code: Int, msg: String) : Exception("Drive error $code: $msg")

    private fun folderId(context: Context, token: String): String {
        val prefs = context.getSharedPreferences("verbatim_drive", Context.MODE_PRIVATE)
        prefs.getString(FOLDER_KEY, null)?.let { return it }
        val q = URLEncoder.encode("name='Verbatim' and mimeType='application/vnd.google-apps.folder' and trashed=false", "UTF-8")
        val found = request("GET", "https://www.googleapis.com/drive/v3/files?q=$q&fields=files(id)", token).json()
        val id = found["files"]?.jsonArray?.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.content
            ?: request(
                "POST", "https://www.googleapis.com/drive/v3/files?fields=id", token,
                body = """{"name":"Verbatim","mimeType":"application/vnd.google-apps.folder"}""",
            ).json()["id"]!!.jsonPrimitive.content
        prefs.edit().putString(FOLDER_KEY, id).apply()
        return id
    }

    /** Resumable upload: works for multi-hour recordings on flaky connections. */
    fun upload(context: Context, r: Recording, file: File): String {
        val token = token(context) ?: throw IllegalStateException(S(R.string.google_drive_access_needs_to_be))
        val folder = try {
            folderId(context, token)
        } catch (e: DriveException) {
            context.getSharedPreferences("verbatim_drive", Context.MODE_PRIVATE).edit().remove(FOLDER_KEY).apply()
            throw e
        }
        val name = Library.safeName(r.title) + "." + r.extension
        val meta = """{"name":${jsonString(name)},"parents":["$folder"],"description":${jsonString("Recorded with Verbatim")}}"""
        val start = request(
            "POST", "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id", token,
            body = meta,
            headers = mapOf("X-Upload-Content-Type" to r.format.mime, "X-Upload-Content-Length" to file.length().toString()),
        )
        if (start.responseCode !in 200..299) start.json()
        val location = start.getHeaderField("Location") ?: throw IllegalStateException(S(R.string.drive_didn_t_return_an_upload))
        val put = URL(location).openConnection() as HttpURLConnection
        put.requestMethod = "PUT"
        put.doOutput = true
        put.connectTimeout = 20_000
        put.readTimeout = 120_000
        put.setRequestProperty("Content-Type", r.format.mime)
        put.setFixedLengthStreamingMode(file.length())
        put.outputStream.use { out -> file.inputStream().use { it.copyTo(out, 256 * 1024) } }
        return put.json()["id"]!!.jsonPrimitive.content
    }

    private fun jsonString(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

class DriveUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!Graph.settings.driveBackup.value) return Result.success()
        val id = inputData.getString("id") ?: return Result.failure()
        val lib = Graph.library
        val r = lib.get(id) ?: return Result.success()
        if (r.driveFileId != null || r.trashedAt != null) return Result.success()
        val file = lib.file(r)
        if (!file.exists()) return Result.success()
        return try {
            val driveId = DriveBackup.upload(applicationContext, r, file)
            lib.update(id) { it.copy(driveFileId = driveId) }
            Result.success()
        } catch (e: DriveBackup.DriveException) {
            if (e.code in 400..499 && e.code != 401 && e.code != 403 && e.code != 429) Result.failure() else Result.retry()
        } catch (e: IllegalStateException) {
            Result.failure()
        } catch (e: Exception) {
            if (runAttemptCount < 6) Result.retry() else Result.failure()
        }
    }
}
