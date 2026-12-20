package com.verbatim.recorder.widget

import com.verbatim.recorder.S
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.verbatim.recorder.Graph
import com.verbatim.recorder.R
import com.verbatim.recorder.service.RecStatus
import com.verbatim.recorder.service.RecorderHub
import com.verbatim.recorder.service.RecordingService
import com.verbatim.recorder.ui.MainActivity

/** Home-screen widget: one-tap record, live timer, pause and bookmark. */
class RecordWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.update(context)
    }
}

object WidgetUpdater {
    fun update(context: Context) {
        runCatching {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, RecordWidget::class.java))
            if (ids.isEmpty()) return
            mgr.updateAppWidget(ids, build(context))
        }
    }

    private fun service(context: Context, action: String, req: Int) = PendingIntent.getService(
        context, 100 + req,
        Intent(context, RecordingService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun build(context: Context): RemoteViews {
        val st = RecorderHub.state.value
        val v = RemoteViews(context.packageName, R.layout.widget_record)
        val openApp = PendingIntent.getActivity(
            context, 200, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        v.setOnClickPendingIntent(R.id.widget_root, openApp)
        when (st.status) {
            RecStatus.IDLE -> {
                // Recording must start from a visible activity (Android 14+ microphone rules)
                val record = PendingIntent.getActivity(
                    context, 201,
                    Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_QUICK_RECORD).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                v.setImageViewResource(R.id.w_main, R.drawable.ic_stat_mic)
                v.setOnClickPendingIntent(R.id.w_main, record)
                v.setViewVisibility(R.id.w_status, View.VISIBLE)
                v.setTextViewText(R.id.w_status, S(R.string.tap_to_record))
                v.setViewVisibility(R.id.w_chrono, View.GONE)
                v.setChronometer(R.id.w_chrono, SystemClock.elapsedRealtime(), null, false)
                v.setTextViewText(R.id.w_sub, Graph.settings.presetLabel() + S(R.string.preset))
                v.setViewVisibility(R.id.w_pause, View.GONE)
                v.setViewVisibility(R.id.w_flag, View.GONE)
            }
            RecStatus.RECORDING, RecStatus.PAUSED -> {
                val paused = st.status == RecStatus.PAUSED
                v.setImageViewResource(R.id.w_main, R.drawable.ic_w_stop)
                v.setOnClickPendingIntent(R.id.w_main, service(context, RecorderHub.ACTION_STOP, 1))
                v.setViewVisibility(R.id.w_status, View.GONE)
                v.setViewVisibility(R.id.w_chrono, View.VISIBLE)
                v.setChronometer(R.id.w_chrono, SystemClock.elapsedRealtime() - st.elapsedMs, null, !paused)
                v.setTextViewText(R.id.w_sub, if (paused) S(R.string.paused_2) else S(R.string.recording) + if (st.bookmarks.isNotEmpty()) S(R.string.marks, st.bookmarks.size) else "")
                v.setViewVisibility(R.id.w_pause, View.VISIBLE)
                v.setImageViewResource(R.id.w_pause, if (paused) R.drawable.ic_stat_mic else R.drawable.ic_w_pause)
                v.setOnClickPendingIntent(R.id.w_pause, service(context, RecorderHub.ACTION_TOGGLE_PAUSE, 2))
                v.setViewVisibility(R.id.w_flag, if (paused) View.GONE else View.VISIBLE)
                v.setOnClickPendingIntent(R.id.w_flag, service(context, RecorderHub.ACTION_BOOKMARK, 3))
            }
            RecStatus.SAVING -> {
                v.setImageViewResource(R.id.w_main, R.drawable.ic_stat_mic)
                v.setViewVisibility(R.id.w_status, View.VISIBLE)
                v.setTextViewText(R.id.w_status, S(R.string.saving_2))
                v.setViewVisibility(R.id.w_chrono, View.GONE)
                v.setTextViewText(R.id.w_sub, "")
                v.setViewVisibility(R.id.w_pause, View.GONE)
                v.setViewVisibility(R.id.w_flag, View.GONE)
            }
        }
        return v
    }
}
