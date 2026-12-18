package com.verbatim.recorder.wear

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.flow.MutableStateFlow

/** Recording status of the paired phone, mirrored on the watch. */
data class PhoneStatus(val status: String = "IDLE", val startedAt: Long = 0, val elapsed: Long = 0, val bookmarks: Int = 0) {
    val active get() = status == "RECORDING" || status == "PAUSED"
    fun elapsedNow(): Long = if (status == "RECORDING") System.currentTimeMillis() - startedAt else elapsed
}

object PhoneLink {
    val status = MutableStateFlow(PhoneStatus())
}

class PhoneStatusListener : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        for (e in events) {
            if (e.type != DataEvent.TYPE_CHANGED || e.dataItem.uri.path != "/verbatim/status") continue
            val m = DataMapItem.fromDataItem(e.dataItem).dataMap
            PhoneLink.status.value = PhoneStatus(
                status = m.getString("status") ?: "IDLE",
                startedAt = m.getLong("startedAt"),
                elapsed = m.getLong("elapsed"),
                bookmarks = m.getInt("bookmarks"),
            )
            RecordTile.refresh(this)
        }
    }
}
