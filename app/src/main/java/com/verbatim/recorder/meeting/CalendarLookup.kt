package com.verbatim.recorder.meeting

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat

/** Finds the calendar event happening right now, for meeting-mode titles and speaker names. */
object CalendarLookup {
    data class Event(val id: Long, val title: String, val attendees: List<String>)

    fun hasPermission(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun currentEvent(context: Context, now: Long = System.currentTimeMillis()): Event? {
        if (!hasPermission(context)) return null
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now - 6 * 3600_000L)
            ContentUris.appendId(it, now + 15 * 60_000L)
        }.build()
        val cols = arrayOf(
            CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY,
        )
        var best: Triple<Long, String, Long>? = null
        runCatching {
            context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    if (c.getInt(4) == 1) continue
                    val begin = c.getLong(2)
                    val end = c.getLong(3)
                    // In progress, or starting within 10 minutes
                    if (end < now || begin > now + 10 * 60_000L) continue
                    val title = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                    val distance = kotlin.math.abs(begin - now)
                    if (best == null || distance < best!!.third) best = Triple(c.getLong(0), title, distance)
                }
            }
        }
        val (id, title, _) = best ?: return null
        return Event(id, title, attendees(context, id))
    }

    private fun attendees(context: Context, eventId: Long): List<String> {
        val out = mutableListOf<String>()
        runCatching {
            context.contentResolver.query(
                CalendarContract.Attendees.CONTENT_URI,
                arrayOf(CalendarContract.Attendees.ATTENDEE_NAME, CalendarContract.Attendees.ATTENDEE_EMAIL),
                "${CalendarContract.Attendees.EVENT_ID} = ?", arrayOf(eventId.toString()), null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0)?.takeIf { it.isNotBlank() }
                        ?: c.getString(1)?.substringBefore('@')?.replace('.', ' ')?.split(' ')?.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
                    if (!name.isNullOrBlank()) out += name.trim()
                }
            }
        }
        return out.distinct().take(12)
    }
}
