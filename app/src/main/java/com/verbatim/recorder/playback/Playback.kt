package com.verbatim.recorder.playback

import android.content.ComponentName
import android.content.Context
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.verbatim.recorder.audio.Silence
import com.verbatim.recorder.data.Recording
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * App-wide player. Lives outside any screen so playback keeps going in the background,
 * on the lock screen and through Bluetooth/headset media buttons (via [PlaybackService]).
 * All calls must come from the main thread.
 */
@OptIn(UnstableApi::class)
object Playback {
    private var exo: ExoPlayer? = null
    private var controller: ListenableFuture<MediaController>? = null
    private var enhancer: LoudnessEnhancer? = null
    private val main = Handler(Looper.getMainLooper())
    private var loadedFile: String? = null
    private var silences: List<LongRange> = emptyList()

    private val _currentId = MutableStateFlow<String?>(null)
    val currentId: StateFlow<String?> = _currentId
    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title
    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing
    private val _speed = MutableStateFlow(1f)
    val speed: StateFlow<Float> = _speed
    private val _voiceBoost = MutableStateFlow(false)
    val voiceBoost: StateFlow<Boolean> = _voiceBoost
    private val _skipSilence = MutableStateFlow(false)
    val skipSilence: StateFlow<Boolean> = _skipSilence
    private val _loopA = MutableStateFlow<Long?>(null)
    val loopA: StateFlow<Long?> = _loopA
    private val _loopB = MutableStateFlow<Long?>(null)
    val loopB: StateFlow<Long?> = _loopB

    fun player(context: Context): ExoPlayer = exo ?: build(context.applicationContext).also { exo = it }

    private fun build(context: Context): ExoPlayer =
        ExoPlayer.Builder(context)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _playing.value = isPlaying
                        if (isPlaying) { main.removeCallbacks(watch); main.post(watch) }
                    }

                    override fun onAudioSessionIdChanged(audioSessionId: Int) = applyBoost()

                    // Playback started elsewhere (Android Auto, assistant): keep the app in sync
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        val id = mediaItem?.mediaId ?: return
                        if (id == _currentId.value) return
                        _currentId.value = id
                        _title.value = mediaItem.mediaMetadata.title?.toString().orEmpty()
                        loadedFile = mediaItem.localConfiguration?.uri?.path
                        com.verbatim.recorder.Graph.library.get(id)?.let { r ->
                            silences = com.verbatim.recorder.audio.Silence.ranges(com.verbatim.recorder.Graph.library.peaks(r.id) ?: ByteArray(0))
                        }
                    }
                })
            }

    fun load(context: Context, rec: Recording, file: File, peaks: ByteArray) {
        silences = Silence.ranges(peaks)
        _title.value = rec.title
        if (_currentId.value == rec.id && loadedFile == file.path) return
        val p = player(context)
        p.setMediaItem(
            MediaItem.Builder()
                .setUri(Uri.fromFile(file))
                .setMediaId(rec.id)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(rec.title).setArtist("Verbatim").build())
                .build()
        )
        p.prepare()
        p.setPlaybackSpeed(_speed.value)
        loadedFile = file.path
        _currentId.value = rec.id
        _loopA.value = null
        _loopB.value = null
        connect(context)
    }

    /** Binding a controller starts the session service: notification + lock-screen controls. */
    private fun connect(context: Context) {
        if (controller != null) return
        val app = context.applicationContext
        controller = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
    }

    fun toggle() {
        val p = exo ?: return
        if (p.isPlaying) p.pause()
        else {
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
            p.play()
        }
    }

    fun pause() { exo?.pause() }
    fun seekTo(ms: Long) { exo?.seekTo(ms.coerceAtLeast(0)) }
    fun position(): Long = exo?.currentPosition ?: 0L
    fun duration(): Long = exo?.duration?.takeIf { it > 0 } ?: 0L

    fun setSpeed(s: Float) { _speed.value = s; exo?.setPlaybackSpeed(s) }
    fun setVoiceBoost(on: Boolean) { _voiceBoost.value = on; applyBoost() }
    fun setSkipSilence(on: Boolean) { _skipSilence.value = on }
    fun setLoopA(ms: Long) { _loopA.value = ms; if ((_loopB.value ?: Long.MAX_VALUE) <= ms) _loopB.value = null }
    fun setLoopB(ms: Long) { if (ms > (_loopA.value ?: 0L)) _loopB.value = ms }
    fun clearLoop() { _loopA.value = null; _loopB.value = null }

    /** Called when the loaded recording's file changes (trim) or it's deleted. */
    fun unloadIf(id: String) { if (_currentId.value == id) stop() }

    fun stop() {
        exo?.stop()
        exo?.clearMediaItems()
        _currentId.value = null
        loadedFile = null
        controller?.let { MediaController.releaseFuture(it) }
        controller = null
    }

    internal fun onServiceDestroyed() {
        controller = null
    }

    private fun applyBoost() {
        val p = exo ?: return
        runCatching { enhancer?.release() }
        enhancer = null
        val session = p.audioSessionId
        if (_voiceBoost.value && session != C.AUDIO_SESSION_ID_UNSET) {
            enhancer = runCatching {
                LoudnessEnhancer(session).apply { setTargetGain(1100); enabled = true }
            }.getOrNull()
        }
    }

    /** A–B looping and skip-silence run here, so they work with the screen off too. */
    private val watch = object : Runnable {
        override fun run() {
            val p = exo ?: return
            if (!p.isPlaying) return
            val pos = p.currentPosition
            val a = _loopA.value
            val b = _loopB.value
            if (a != null && b != null && pos >= b) {
                p.seekTo(a)
            } else if (_skipSilence.value) {
                silences.firstOrNull { pos in it && (b == null || it.last < b) }?.let { p.seekTo(it.last) }
            }
            main.postDelayed(this, 50)
        }
    }
}
