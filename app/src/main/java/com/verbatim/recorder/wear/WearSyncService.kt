package com.verbatim.recorder.wear

import android.net.Uri
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.verbatim.recorder.Graph
import com.verbatim.recorder.service.RecorderHub
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

/**
 * Receives recordings made on the watch (streamed over the Wear Data Layer) and adds
 * them to the library; also handles Stop / Bookmark / Pause sent from the watch.
 */
class WearSyncService : WearableListenerService() {
    private val incoming = ConcurrentHashMap<String, File>()

    override fun onChannelOpened(channel: ChannelClient.Channel) {
        if (!channel.path.startsWith(PATH_RECORDING)) return
        val ext = channel.path.substringAfterLast('.', "m4a").take(5)
        val id = "watch_" + System.currentTimeMillis()
        val dest = File(Graph.library.dir, "$id.$ext")
        incoming[channel.path] = dest
        Wearable.getChannelClient(this).receiveFile(channel, Uri.fromFile(dest), false)
    }

    override fun onInputClosed(channel: ChannelClient.Channel, closeReason: Int, appSpecificErrorCode: Int) {
        val dest = incoming.remove(channel.path) ?: return
        if (closeReason != ChannelClient.ChannelCallback.CLOSE_REASON_NORMAL || !dest.exists() || dest.length() == 0L) {
            dest.delete(); return
        }
        val id = dest.nameWithoutExtension
        val title = "Watch · " + DateTimeFormatter.ofPattern("MMM d, h:mm a").format(Instant.now().atZone(ZoneId.systemDefault()))
        runCatching { Graph.library.importFile(dest, id, title, "Watch") }
    }

    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            PATH_STOP -> RecorderHub.send(this, RecorderHub.ACTION_STOP)
            PATH_BOOKMARK -> RecorderHub.send(this, RecorderHub.ACTION_BOOKMARK)
            PATH_PAUSE -> RecorderHub.send(this, RecorderHub.ACTION_TOGGLE_PAUSE)
        }
    }

    companion object {
        const val PATH_RECORDING = "/verbatim/recording/"
        const val PATH_STOP = "/verbatim/control/stop"
        const val PATH_BOOKMARK = "/verbatim/control/bookmark"
        const val PATH_PAUSE = "/verbatim/control/pause"
    }
}
