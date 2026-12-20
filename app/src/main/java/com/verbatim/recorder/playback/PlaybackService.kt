package com.verbatim.recorder.playback

import com.verbatim.recorder.S
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.verbatim.recorder.Graph
import com.verbatim.recorder.R
import com.verbatim.recorder.data.Bookmark
import com.verbatim.recorder.data.Recording
import com.verbatim.recorder.service.RecorderHub
import com.verbatim.recorder.ui.MainActivity
import com.verbatim.recorder.ui.formatDuration

/**
 * Media session + browsable library. Powers the playback notification, lock screen,
 * headset buttons, and Android Auto (browse Recent / Starred / Folders, play, and
 * Bookmark / Record memo buttons on the car screen).
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null

    private val cmdBookmark = SessionCommand(CMD_BOOKMARK, Bundle.EMPTY)
    private val cmdRecord = SessionCommand(CMD_RECORD, Bundle.EMPTY)

    override fun onCreate() {
        super.onCreate()
        val open = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_PLAYER).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val buttons = ImmutableList.of(
            CommandButton.Builder().setDisplayName(S(R.string.bookmark)).setIconResId(R.drawable.ic_w_flag).setSessionCommand(cmdBookmark).build(),
            CommandButton.Builder().setDisplayName(S(R.string.record_memo)).setIconResId(R.drawable.ic_stat_mic).setSessionCommand(cmdRecord).build(),
        )
        session = MediaLibrarySession.Builder(this, Playback.player(this), Callback(buttons))
            .setSessionActivity(open)
            .setCustomLayout(buttons)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0 || p.playbackState == Player.STATE_ENDED) stopSelf()
    }

    override fun onDestroy() {
        session?.release()
        session = null
        Playback.onServiceDestroyed()
        super.onDestroy()
    }

    // --- Browsable library ---------------------------------------------------------------

    private fun folderItem(id: String, title: String) = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()
        ).build()

    private fun playable(r: Recording) = MediaItem.Builder()
        .setMediaId(r.id)
        .setUri(Uri.fromFile(Graph.library.file(r)))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(r.title)
                .setArtist("Verbatim · " + formatDuration(r.durationMs))
                .setIsBrowsable(false).setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .build()
        ).build()

    private fun visible() = Graph.library.items.value.filter { it.trashedAt == null && !it.isPrivate }.sortedByDescending { it.createdAt }

    private fun children(parentId: String): List<MediaItem> = when {
        parentId == ROOT -> buildList {
            add(folderItem(RECENT, S(R.string.recent)))
            add(folderItem(STARRED, S(R.string.starred)))
            Graph.library.folders().forEach { add(folderItem("$FOLDER$it", it)) }
        }
        parentId == RECENT -> visible().take(50).map(::playable)
        parentId == STARRED -> visible().filter { it.starred }.map(::playable)
        parentId.startsWith(FOLDER) -> visible().filter { it.folder == parentId.removePrefix(FOLDER) }.map(::playable)
        else -> emptyList()
    }

    private inner class Callback(private val buttons: ImmutableList<CommandButton>) : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(cmdBookmark).add(cmdRecord).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .setCustomLayout(buttons)
                .build()
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(folderItem(ROOT, S(R.string.verbatim)), params))

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String,
            page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val all = children(parentId)
            val from = (page * pageSize).coerceAtMost(all.size)
            val to = (from + pageSize).coerceAtMost(all.size)
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, to)), params))
        }

        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> {
            val r = Graph.library.get(mediaId)
            return Futures.immediateFuture(
                if (r != null) LibraryResult.ofItem(playable(r), null) else LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
            )
        }

        /** Car/assistant requests only carry ids: turn them back into playable files. */
        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.mapNotNull { m -> Graph.library.get(m.mediaId)?.let(::playable) ?: m.takeIf { it.localConfiguration != null } }.toMutableList())

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                CMD_BOOKMARK -> {
                    val id = session.player.currentMediaItem?.mediaId
                    val at = session.player.currentPosition
                    if (id != null) Graph.library.update(id) { it.copy(bookmarks = (it.bookmarks + Bookmark(at, S(R.string.from_car))).sortedBy { b -> b.ms }) }
                }
                CMD_RECORD -> {
                    // Android may block starting the mic from the background on some versions;
                    // report that instead of failing silently.
                    session.player.pause()
                    val ok = runCatching { RecorderHub.start(this@PlaybackService, title = S(R.string.voice_memo)) }.isSuccess
                    if (!ok) return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_PERMISSION_DENIED))
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    companion object {
        private const val ROOT = "root"
        private const val RECENT = "recent"
        private const val STARRED = "starred"
        private const val FOLDER = "folder:"
        const val CMD_BOOKMARK = "verbatim.BOOKMARK"
        const val CMD_RECORD = "verbatim.RECORD"
    }
}
