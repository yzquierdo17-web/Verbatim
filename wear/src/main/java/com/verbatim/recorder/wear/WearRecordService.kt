package com.verbatim.recorder.wear

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.abs

enum class WearStatus { IDLE, RECORDING, SENDING, SENT, FAILED }

data class WearState(val status: WearStatus = WearStatus.IDLE, val elapsedMs: Long = 0, val level: Float = 0f, val message: String = "")

object WearHub {
    val state = MutableStateFlow(WearState())
}

/**
 * Records on the watch's own mic (16 kHz mono, plenty for speech), encodes to M4A and
 * streams the file to the phone, where it lands in the Verbatim library.
 */
class WearRecordService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var running = false
    private var thread: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var pcm: File? = null
    private var startedAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start()
            ACTION_STOP -> stop()
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun start() {
        if (running) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("rec", "Recording", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, WearActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, "rec")
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle("Recording")
            .setOngoing(true)
            .setContentIntent(open)
            .setUsesChronometer(true)
            .build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)

        val rate = 16000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf * 4, rate))
        }.getOrNull()
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            WearHub.state.value = WearState(WearStatus.FAILED, message = "Mic unavailable")
            finish(); return
        }
        val file = File(cacheDir, "watch_${System.currentTimeMillis()}.pcm")
        pcm = file
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Verbatim:watch").apply { acquire(4 * 3600 * 1000L) }
        running = true
        startedAt = SystemClock.elapsedRealtime()
        rec.startRecording()
        WearHub.state.value = WearState(WearStatus.RECORDING)
        thread = Thread {
            val buf = ShortArray(rate / 20)
            val bytes = ByteArray(buf.size * 2)
            BufferedOutputStream(FileOutputStream(file), 32 * 1024).use { out ->
                while (running) {
                    val k = rec.read(buf, 0, buf.size)
                    if (k <= 0) continue
                    var peak = 0
                    for (i in 0 until k) {
                        val v = buf[i].toInt()
                        if (abs(v) > peak) peak = abs(v)
                        bytes[2 * i] = (v and 0xff).toByte()
                        bytes[2 * i + 1] = ((v shr 8) and 0xff).toByte()
                    }
                    out.write(bytes, 0, k * 2)
                    WearHub.state.value = WearHub.state.value.copy(elapsedMs = SystemClock.elapsedRealtime() - startedAt, level = peak / 32768f)
                }
            }
            runCatching { rec.stop() }
            rec.release()
        }.apply { start() }
    }

    private fun stop() {
        if (!running) return
        running = false
        scope.launch {
            thread?.join(3000)
            wakeLock?.let { if (it.isHeld) it.release() }
            val raw = pcm ?: return@launch finish()
            WearHub.state.value = WearState(WearStatus.SENDING, message = "Saving…")
            val m4a = File(cacheDir, raw.nameWithoutExtension + ".m4a")
            val ok = runCatching { encodeM4a(raw, m4a, 16000) }.isSuccess
            raw.delete()
            if (!ok) {
                WearHub.state.value = WearState(WearStatus.FAILED, message = "Couldn't save")
                finish(); return@launch
            }
            WearHub.state.value = WearState(WearStatus.SENDING, message = "Sending to phone…")
            val sent = runCatching { sendToPhone(this@WearRecordService, m4a) }.getOrDefault(false)
            if (sent) m4a.delete()
            WearHub.state.value = if (sent) WearState(WearStatus.SENT, message = "Saved on your phone")
            else WearState(WearStatus.FAILED, message = "Phone not reachable. Kept on watch, will retry.")
            finish()
            delay(3000)
            if (WearHub.state.value.status == WearStatus.SENT) WearHub.state.value = WearState()
        }
    }

    private fun finish() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.verbatim.recorder.wear.START"
        const val ACTION_STOP = "com.verbatim.recorder.wear.STOP"

        /** Streams a file to the paired phone; returns true once it arrived. */
        suspend fun sendToPhone(context: Context, file: File): Boolean {
            val nodes = Wearable.getNodeClient(context).connectedNodes.await()
            val node = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull() ?: return false
            val client = Wearable.getChannelClient(context)
            val channel = client.openChannel(node.id, "/verbatim/recording/${file.name}").await()
            val done = MutableStateFlow<Boolean?>(null)
            val cb = object : ChannelClient.ChannelCallback() {
                override fun onOutputClosed(ch: ChannelClient.Channel, closeReason: Int, appSpecificErrorCode: Int) {
                    if (ch.path == channel.path) done.value = closeReason == CLOSE_REASON_NORMAL
                }
            }
            client.registerChannelCallback(channel, cb).await()
            try {
                client.sendFile(channel, Uri.fromFile(file)).await()
                return withTimeoutOrNull(10 * 60_000L) {
                    while (done.value == null) delay(200)
                    done.value
                } ?: false
            } finally {
                runCatching { client.unregisterChannelCallback(channel, cb) }
            }
        }

        /** Re-sends recordings that couldn't reach the phone earlier. */
        suspend fun retryPending(context: Context) {
            context.cacheDir.listFiles { f -> f.name.startsWith("watch_") && f.extension == "m4a" }?.forEach { f ->
                if (runCatching { sendToPhone(context, f) }.getOrDefault(false)) f.delete()
            }
        }

        fun encodeM4a(pcm: File, out: File, rate: Int) {
            val mf = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, 48_000)
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(mf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var track = -1
            var muxing = false
            val info = MediaCodec.BufferInfo()
            val chunk = ByteArray(16 * 1024)
            var read = 0L
            var inputDone = false
            try {
                BufferedInputStream(FileInputStream(pcm)).use { ins ->
                    while (true) {
                        if (!inputDone) {
                            val idx = codec.dequeueInputBuffer(10_000)
                            if (idx >= 0) {
                                val b = codec.getInputBuffer(idx)!!
                                b.clear()
                                val want = minOf(b.capacity(), chunk.size) / 2 * 2
                                var n = 0
                                while (n < want) { val r = ins.read(chunk, n, want - n); if (r < 0) break; n += r }
                                n = n / 2 * 2
                                val pts = read / 2 * 1_000_000L / rate
                                if (n <= 0) { codec.queueInputBuffer(idx, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                                else { b.put(chunk, 0, n); codec.queueInputBuffer(idx, 0, n, pts, 0); read += n }
                            }
                        }
                        val o = codec.dequeueOutputBuffer(info, 10_000)
                        if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            track = muxer.addTrack(codec.outputFormat); muxer.start(); muxing = true
                        } else if (o >= 0) {
                            val ob = codec.getOutputBuffer(o)!!
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (info.size > 0 && muxing) { ob.position(info.offset); ob.limit(info.offset + info.size); muxer.writeSampleData(track, ob, info) }
                            codec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        }
                    }
                }
            } finally {
                runCatching { codec.stop() }
                codec.release()
                if (muxing) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
        }
    }
}
