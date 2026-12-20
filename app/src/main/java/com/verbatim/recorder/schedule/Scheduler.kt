package com.verbatim.recorder.schedule

import com.verbatim.recorder.S
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.verbatim.recorder.R
import com.verbatim.recorder.VerbatimApp
import com.verbatim.recorder.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * A recording that starts by itself. [days] uses ISO numbers (1 = Monday … 7 = Sunday);
 * empty means a one-off on [date].
 */
@Serializable
data class ScheduledRecording(
    val id: Int,
    val title: String,
    val hour: Int,
    val minute: Int,
    val durationMin: Int,
    val days: Set<Int> = emptySet(),
    val date: String? = null, // ISO yyyy-MM-dd for one-offs
    val enabled: Boolean = true,
)

object Scheduler {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(ScheduledRecording.serializer())
    private val _items = MutableStateFlow<List<ScheduledRecording>>(emptyList())
    val items: StateFlow<List<ScheduledRecording>> = _items
    private var loaded = false
    const val EXTRA_ID = "schedule_id"

    private fun prefs(context: Context) = context.getSharedPreferences("verbatim_schedules", Context.MODE_PRIVATE)

    fun load(context: Context) {
        if (loaded) return
        _items.value = prefs(context).getString("items", null)
            ?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()
        loaded = true
    }

    private fun save(context: Context, list: List<ScheduledRecording>) {
        _items.value = list
        prefs(context).edit().putString("items", json.encodeToString(serializer, list)).apply()
        syncAll(context)
    }

    fun upsert(context: Context, item: ScheduledRecording) =
        save(context, _items.value.filterNot { it.id == item.id } + item)

    fun remove(context: Context, id: Int) {
        cancel(context, id)
        save(context, _items.value.filterNot { it.id == id })
    }

    fun nextTrigger(item: ScheduledRecording, now: LocalDateTime = LocalDateTime.now()): LocalDateTime? {
        val time = LocalTime.of(item.hour, item.minute)
        if (item.days.isEmpty()) {
            val d = item.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
            return LocalDateTime.of(d, time).takeIf { it.isAfter(now) }
        }
        for (i in 0..7) {
            val d = now.toLocalDate().plusDays(i.toLong())
            val t = LocalDateTime.of(d, time)
            if (d.dayOfWeek.value in item.days && t.isAfter(now)) return t
        }
        return null
    }

    fun canExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun canFullScreen(context: Context): Boolean =
        Build.VERSION.SDK_INT < 34 || context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    private fun alarmIntent(context: Context, id: Int) = PendingIntent.getBroadcast(
        context, 5000 + id,
        Intent(context, ScheduleReceiver::class.java).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun cancel(context: Context, id: Int) {
        context.getSystemService(AlarmManager::class.java).cancel(alarmIntent(context, id))
    }

    fun syncAll(context: Context) {
        load(context)
        val am = context.getSystemService(AlarmManager::class.java)
        for (item in _items.value) {
            cancel(context, item.id)
            if (!item.enabled) continue
            val next = nextTrigger(item) ?: continue
            val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val pi = alarmIntent(context, item.id)
            if (canExact(context)) {
                val show = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
                am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        }
    }

    fun describe(item: ScheduledRecording): String {
        val time = LocalTime.of(item.hour, item.minute).format(java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT))
        val whenText = when {
            item.days.isEmpty() -> item.date?.let { runCatching { LocalDate.parse(it).format(java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d")) }.getOrNull() } ?: S(R.string.schedule_once)
            item.days.size == 7 -> S(R.string.schedule_every_day)
            item.days == setOf(1, 2, 3, 4, 5) -> S(R.string.schedule_weekdays)
            else -> item.days.sorted().joinToString(" ") { DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()) }
        }
        return "$whenText · $time · " + S(R.string.n_minutes_short, item.durationMin)
    }

    fun nextId(): Int = (_items.value.maxOfOrNull { it.id } ?: 0) + 1
}

/** Fires at the scheduled time and brings Verbatim up to start recording. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Scheduler.load(context)
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> { Scheduler.syncAll(context); return }
        }
        val id = intent.getIntExtra(Scheduler.EXTRA_ID, -1)
        val item = Scheduler.items.value.firstOrNull { it.id == id } ?: return

        val start = PendingIntent.getActivity(
            context, 6000 + id,
            Intent(context, MainActivity::class.java)
                .setAction(MainActivity.ACTION_QUICK_RECORD)
                .putExtra(MainActivity.EXTRA_DURATION_MIN, item.durationMin)
                .putExtra(MainActivity.EXTRA_TITLE, item.title)
                .putExtra(MainActivity.EXTRA_NOTIFICATION_ID, NOTIFY_BASE + id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, VerbatimApp.CHANNEL_SCHEDULED)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle(S(R.string.scheduled_recording, item.title))
            .setContentText(S(R.string.starting_now_for_min_tap_if, item.durationMin))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(start)
            .setFullScreenIntent(start, true)
            .addAction(0, S(R.string.start_recording), start)
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(NOTIFY_BASE + id, n) }

        // One-offs switch themselves off; repeating ones re-arm for next time
        if (item.days.isEmpty()) Scheduler.upsert(context, item.copy(enabled = false)) else Scheduler.syncAll(context)
    }

    companion object {
        const val NOTIFY_BASE = 7000
    }
}
