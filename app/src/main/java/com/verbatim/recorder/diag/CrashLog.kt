package com.verbatim.recorder.diag

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import androidx.core.content.FileProvider
import com.verbatim.recorder.BuildConfig
import com.verbatim.recorder.Graph
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Keeps a local record of crashes and builds a "Report a problem" file (device info,
 * settings, recent crashes and the app's own log). Nothing is sent anywhere unless the
 * user shares it.
 */
object CrashLog {
    private fun dir(context: Context) = File(context.filesDir, "logs").apply { mkdirs() }
    private fun marker(context: Context) = File(dir(context), "crashed_last_time")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                File(dir(app), "crash-$stamp.txt").writeText("Thread: ${thread.name}\n\n$sw")
                marker(app).writeText(stamp)
                // Keep only the 10 most recent crash files
                dir(app).listFiles { f -> f.name.startsWith("crash-") }?.sortedByDescending { it.name }?.drop(10)?.forEach { it.delete() }
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** True once after a crash, so the app can offer to send a report. */
    fun consumeCrashFlag(context: Context): Boolean {
        val m = marker(context)
        return if (m.exists()) { m.delete(); true } else false
    }

    fun buildReport(context: Context, userNote: String = ""): File {
        val sb = StringBuilder()
        sb.appendLine("Verbatim problem report")
        sb.appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("Time: ${LocalDateTime.now()}")
        if (userNote.isNotBlank()) sb.appendLine("\nWhat happened:\n$userNote")
        runCatching {
            sb.appendLine("\nSettings: ${Graph.settings.config.value.summary()} · preset ${Graph.settings.preset.value}")
            sb.appendLine("Library: ${Graph.library.items.value.size} recordings")
        }
        dir(context).listFiles { f -> f.name.startsWith("crash-") }?.sortedByDescending { it.name }?.take(3)?.forEach {
            sb.appendLine("\n===== ${it.name} =====").appendLine(it.readText().take(8000))
        }
        sb.appendLine("\n===== App log =====")
        runCatching {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "1500", "--pid=${Process.myPid()}"))
            sb.append(p.inputStream.bufferedReader().use { it.readText() }.takeLast(200_000))
        }.onFailure { sb.appendLine("(log unavailable: ${it.message})") }
        val out = File(File(context.cacheDir, "share").apply { mkdirs() }, "verbatim-report.txt")
        out.writeText(sb.toString())
        return out
    }

    fun shareIntent(context: Context, report: File): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", report)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Verbatim problem report")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, S(R.string.send_report))
    }
}
