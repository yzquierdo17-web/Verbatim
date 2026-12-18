package com.verbatim.recorder.transcribe

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import com.verbatim.recorder.audio.Codec
import com.verbatim.recorder.audio.PcmMath
import com.verbatim.recorder.audio.Vad
import com.verbatim.recorder.data.TranscriptSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

/**
 * Private, offline transcription using the phone's built-in on-device speech model
 * (Android 13+). The audio is split into speech chunks at natural pauses; each chunk is
 * recognised separately, which gives every line an exact timestamp and lets us group
 * chunks by speaker. No audio ever leaves the phone.
 */
object Transcriber {

    data class Result(val segments: List<TranscriptSegment>, val speakers: Int)

    fun isSupported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    fun unsupportedReason(context: Context): String? = when {
        Build.VERSION.SDK_INT < 33 -> "On-device transcription needs Android 13 or newer"
        !SpeechRecognizer.isOnDeviceRecognitionAvailable(context) ->
            "This phone has no on-device speech model. On Pixels, open Settings › System › Languages › Speech and download your language."
        else -> null
    }

    /** Plain text, with speaker names when labelled. */
    fun plainText(segments: List<TranscriptSegment>, name: (Int) -> String): String {
        val sb = StringBuilder()
        var last = Int.MIN_VALUE
        for (s in segments) {
            if (s.speaker >= 0 && s.speaker != last) {
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append(name(s.speaker)).append(": ")
            } else if (sb.isNotEmpty()) sb.append(' ')
            sb.append(s.text)
            last = s.speaker
        }
        return sb.toString().trim()
    }

    suspend fun transcribe(
        context: Context,
        file: File,
        labelSpeakers: Boolean,
        onProgress: (Float, List<TranscriptSegment>) -> Unit,
    ): Result {
        unsupportedReason(context)?.let { throw UnsupportedOperationException(it) }
        val pcm = File(context.cacheDir, "tx_full.pcm")
        val mono = File(context.cacheDir, "tx_16k.pcm")
        try {
            val chunks = withContext(Dispatchers.IO) {
                val info = Codec.decode(file, pcm) { p -> onProgress(p * 0.1f, emptyList()) }
                BufferedInputStream(FileInputStream(pcm), 256 * 1024).use { ins ->
                    BufferedOutputStream(FileOutputStream(mono), 256 * 1024).use { out -> PcmMath.toMono16k(ins, out, info.rate, info.channels) }
                }
                pcm.delete()
                val energies = BufferedInputStream(FileInputStream(mono), 256 * 1024).use { Vad.frameEnergies(it) }
                Vad.chunks(energies)
            }
            if (chunks.isEmpty()) return Result(emptyList(), 0)

            val texts = ArrayList<String>(chunks.size)
            val voices = ArrayList<Diarizer.Voice>(chunks.size)
            val segments = ArrayList<TranscriptSegment>()
            RandomAccessFile(mono, "r").use { raf ->
                val recognizer = withContext(Dispatchers.Main) { createRecognizer(context) }
                try {
                    for ((i, range) in chunks.withIndex()) {
                        coroutineContext.ensureActive()
                        val bytes = withContext(Dispatchers.IO) { readRange(raf, range) }
                        val text = recognizeChunk(recognizer, bytes)
                        texts += text
                        if (labelSpeakers) voices += withContext(Dispatchers.Default) { Diarizer.features(toShorts(bytes)) }
                        if (text.isNotBlank()) segments += TranscriptSegment(range.first, range.last, text)
                        onProgress(0.1f + 0.85f * (i + 1) / chunks.size, segments.toList())
                    }
                } finally {
                    withContext(Dispatchers.Main) { runCatching { recognizer.destroy() } }
                }
            }

            var speakers = 0
            val labelled = if (labelSpeakers && voices.size == chunks.size) {
                val labels = Diarizer.cluster(voices, chunks.map { it.last - it.first })
                speakers = labels.filter { it >= 0 }.distinct().size
                var k = 0
                chunks.indices.mapNotNull { i ->
                    if (texts[i].isBlank()) null
                    else segments[k++].copy(speaker = if (speakers >= 2) labels[i] else -1)
                }
            } else segments
            onProgress(1f, labelled)
            return Result(mergeShort(labelled), if (speakers >= 2) speakers else 0)
        } finally {
            pcm.delete(); mono.delete()
        }
    }

    /** Joins tiny fragments into the previous line from the same speaker. */
    private fun mergeShort(segs: List<TranscriptSegment>): List<TranscriptSegment> {
        val out = ArrayList<TranscriptSegment>()
        for (s in segs) {
            val last = out.lastOrNull()
            if (last != null && last.speaker == s.speaker && s.text.split(' ').size <= 2 && s.startMs - last.endMs < 1500) {
                out[out.size - 1] = last.copy(endMs = s.endMs, text = last.text + " " + s.text)
            } else out += s
        }
        return out
    }

    private fun readRange(raf: RandomAccessFile, range: LongRange): ByteArray {
        val start = range.first * 32 // 16 kHz * 2 bytes / 1000 ms
        val end = minOf(range.last * 32, raf.length())
        val bytes = ByteArray(((end - start) / 2 * 2).toInt().coerceAtLeast(0))
        raf.seek(start)
        raf.readFully(bytes)
        return bytes
    }

    private fun toShorts(bytes: ByteArray): ShortArray {
        val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(sb.remaining()).also { sb.get(it) }
    }

    private fun createRecognizer(context: Context): SpeechRecognizer =
        if (Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else SpeechRecognizer.createSpeechRecognizer(context)

    private suspend fun recognizeChunk(recognizer: SpeechRecognizer, pcm: ByteArray): String {
        if (Build.VERSION.SDK_INT < 33) return ""
        repeat(2) { attempt ->
            val r = withContext(Dispatchers.Main) { recognizeOnce(recognizer, pcm) }
            if (r != null) return r
            if (attempt == 0) delay(250) // recogniser busy: retry once
        }
        return ""
    }

    /** null = recogniser busy/failed (retry), "" = no speech. */
    @RequiresApi(33)
    private suspend fun recognizeOnce(recognizer: SpeechRecognizer, pcm: ByteArray): String? =
        suspendCancellableCoroutine { cont ->
            val pipe = ParcelFileDescriptor.createPipe()
            val readSide = pipe[0]
            val writeSide = pipe[1]
            val parts = mutableListOf<String>()
            var finished = false
            fun done(result: String?) {
                if (finished) return
                finished = true
                runCatching { readSide.close() }
                if (cont.isActive) cont.resume(result)
            }
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onSegmentResults(segmentResults: Bundle) {
                    segmentResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        ?.takeIf { it.isNotBlank() }?.let { parts += it.trim() }
                }
                override fun onEndOfSegmentedSession() = done(parts.joinToString(" "))
                override fun onResults(results: Bundle?) {
                    results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        ?.takeIf { it.isNotBlank() }?.let { parts += it.trim() }
                    done(parts.joinToString(" "))
                }
                override fun onError(error: Int) {
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> done(parts.joinToString(" "))
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> done(if (parts.isEmpty()) null else parts.joinToString(" "))
                        else -> done(parts.joinToString(" "))
                    }
                }
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                com.verbatim.recorder.Graph.settings.txLanguage.value.takeIf { it.isNotBlank() }?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readSide)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            }
            recognizer.startListening(intent)
            thread(name = "verbatim-tx-feed") {
                runCatching { ParcelFileDescriptor.AutoCloseOutputStream(writeSide).use { it.write(pcm) } }
            }
            cont.invokeOnCancellation {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    finished = true
                    runCatching { recognizer.cancel() }
                    runCatching { readSide.close() }
                }
            }
        }
}
