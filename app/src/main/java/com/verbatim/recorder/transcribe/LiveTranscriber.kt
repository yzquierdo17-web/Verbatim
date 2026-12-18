package com.verbatim.recorder.transcribe

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import com.verbatim.recorder.audio.MonoResampler
import com.verbatim.recorder.data.TranscriptSegment
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Captions while recording. The capture loop hands us the same audio it writes to disk;
 * we downsample it and stream it into an on-device recogniser session, so the mic is only
 * opened once and the transcript is ready the moment you stop.
 *
 * Timestamps are on the recording's own timeline ([elapsedMs] when each phrase lands).
 */
@RequiresApi(33)
class LiveTranscriber(
    private val context: Context,
    rate: Int,
    channels: Int,
    private val elapsedMs: () -> Long,
    private val onUpdate: (segments: List<TranscriptSegment>, partial: String) -> Unit,
) {
    private val resampler = MonoResampler(rate, channels)
    private val queue = LinkedBlockingQueue<ByteArray>(400)
    private val main = Handler(Looper.getMainLooper())
    private val segments = mutableListOf<TranscriptSegment>()
    private var recognizer: SpeechRecognizer? = null
    private var writer: Thread? = null
    private var pipeRead: ParcelFileDescriptor? = null
    @Volatile private var running = false
    private var lastEnd = 0L
    private var offsetMs = 0L
    private var ended = false

    /** Must be called on the main thread. */
    fun start() {
        val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        recognizer = r
        r.setRecognitionListener(listener)
        running = true
        openSession()
    }

    private fun openSession() {
        val r = recognizer ?: return
        val pipe = ParcelFileDescriptor.createPipe()
        pipeRead = pipe[0]
        val write = pipe[1]
        ended = false
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            com.verbatim.recorder.Graph.settings.txLanguage.value.takeIf { it.isNotBlank() }?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
            putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
        }
        r.startListening(intent)
        writer = thread(name = "verbatim-live-feed") {
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                    while (running) {
                        val b = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                        if (b.isEmpty()) break
                        out.write(b)
                    }
                }
            }
        }
    }

    /** Called from the capture thread with the processed samples being saved. Never blocks. */
    fun feed(samples: ShortArray, n: Int) {
        if (!running) return
        val bytes = resampler.process(samples, n)
        if (bytes.isNotEmpty()) queue.offer(bytes)
    }

    /** New part after an auto-split: timestamps restart from zero. Returns the finished part's lines. */
    fun rotate(partStartMs: Long): List<TranscriptSegment> = synchronized(segments) {
        val done = segments.toList()
        segments.clear()
        offsetMs = partStartMs
        lastEnd = partStartMs
        done
    }

    /** Stops and returns the final lines (waits briefly for the last phrase). */
    fun stop(): List<TranscriptSegment> {
        running = false
        queue.offer(ByteArray(0))
        writer?.join(1500)
        val latch = java.util.concurrent.CountDownLatch(1)
        main.post {
            if (ended) latch.countDown() else main.postDelayed({ latch.countDown() }, 1500)
            pendingLatch = latch
        }
        latch.await(2500, TimeUnit.MILLISECONDS)
        main.post { runCatching { recognizer?.destroy() }; recognizer = null; runCatching { pipeRead?.close() } }
        return synchronized(segments) { segments.toList() }
    }

    private var pendingLatch: java.util.concurrent.CountDownLatch? = null

    private fun addPhrase(text: String) {
        if (text.isBlank()) return
        val now = elapsedMs()
        synchronized(segments) {
            val start = lastEnd.coerceAtMost(now)
            segments += TranscriptSegment(start - offsetMs, now - offsetMs, text.trim())
            lastEnd = now
        }
        onUpdate(synchronized(segments) { segments.toList() }, "")
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onPartialResults(partialResults: Bundle?) {
            val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            onUpdate(synchronized(segments) { segments.toList() }, p)
        }
        override fun onSegmentResults(segmentResults: Bundle) {
            addPhrase(segmentResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty())
        }
        override fun onResults(results: Bundle?) {
            addPhrase(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty())
            sessionEnded()
        }
        override fun onEndOfSegmentedSession() = sessionEnded()
        override fun onError(error: Int) = sessionEnded()
    }

    private fun sessionEnded() {
        ended = true
        pendingLatch?.countDown()
        // The recogniser can end a session on its own (long silence, errors): reopen it
        if (running) main.postDelayed({ if (running) { runCatching { pipeRead?.close() }; openSession() } }, 300)
    }

    companion object {
        fun supported(context: Context) = Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    }
}
