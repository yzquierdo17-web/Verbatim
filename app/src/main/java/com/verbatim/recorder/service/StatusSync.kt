package com.verbatim.recorder.service

import android.content.Context
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.verbatim.recorder.widget.WidgetUpdater

/** Pushes recording status everywhere it's shown outside the app: widget and watch. */
object StatusSync {
    private var lastSent: String? = null

    fun update(context: Context) {
        WidgetUpdater.update(context)
        publishToWatch(context)
    }

    private fun publishToWatch(context: Context) {
        val st = RecorderHub.state.value
        val key = "${st.status}:${st.bookmarks.size}"
        if (key == lastSent) return
        lastSent = key
        runCatching {
            val req = PutDataMapRequest.create("/verbatim/status").apply {
                dataMap.putString("status", st.status.name)
                // The watch computes the live timer itself from these, so we don't spam updates
                dataMap.putLong("startedAt", System.currentTimeMillis() - st.elapsedMs)
                dataMap.putLong("elapsed", st.elapsedMs)
                dataMap.putInt("bookmarks", st.bookmarks.size)
                dataMap.putLong("ts", System.currentTimeMillis())
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(context).putDataItem(req)
        }
    }
}
