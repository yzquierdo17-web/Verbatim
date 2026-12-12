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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.concurrent.thread

/**
 * Private, offline transcription using the phone's built-in on-device speech model
 * (Android 13+). The recording is decoded, converted to 16 kHz mono and streamed into
 * the recogniser as a segmented session, so long recordings work and no audio ever
 * leaves the phone.
 */
object Transcriber {

    fun isSupported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    suspend fun transcribe(context: Context, file: File, onPartial: (String) -> Unit): String {
        if (Build.VERSION.SDK_INT < 33) throw UnsupportedOperationException("On-device transcription needs Android 13 or newer")
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            throw UnsupportedOperationException("This phone has no on-device speech model. On Pixels, open Settings › System › Languages › Speech and download your language.")
        }
        val pcm = File(context.cacheDir, "transcribe.pcm")
        val info = withContext(Dispatchers.IO) { Codec.decode(file, pcm) }
        try {
            return withContext(Dispatchers.Main) { recognize(context, pcm, info.rate, info.channels, onPartial) }
        } finally {
            pcm.delete()
        }
    }

    @RequiresApi(33)
    private suspend fun recognize(context: Context, pcm: File, rate: Int, channels: Int, onPartial: (String) -> Unit): String =
        suspendCancellableCoroutine { cont ->
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            val pipe = ParcelFileDescriptor.createPipe()
            val readSide = pipe[0]
            val writeSide = pipe[1]
            val segments = mutableListOf<String>()
            var finished = false

            fun done(error: Throwable?) {
                if (finished) return
                finished = true
                runCatching { recognizer.destroy() }
                runCatching { readSide.close() }
                if (!cont.isActive) return
                val text = segments.joinToString(" ").trim()
                when {
                    error == null || text.isNotEmpty() -> cont.resume(text)
                    else -> cont.resumeWithException(error)
                }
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
                    segmentResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                            segments += it.trim()
                            onPartial(segments.joinToString(" "))
                        }
                }

                override fun onEndOfSegmentedSession() = done(null)

                override fun onResults(results: Bundle?) {
                    results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { segments += it.trim() }
                    done(null)
                }

                override fun onError(error: Int) {
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech was detected"
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                            "Your language's offline speech model isn't downloaded yet"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed for transcription"
                        else -> "Transcription stopped (code $error)"
                    }
                    done(IllegalStateException(msg))
                }
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readSide)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            }
            recognizer.startListening(intent)

            // Feed audio from a background thread; closing the pipe ends the session.
            thread(name = "verbatim-transcribe-feed") {
                runCatching {
                    ParcelFileDescriptor.AutoCloseOutputStream(writeSide).use { out ->
                        BufferedInputStream(FileInputStream(pcm), 256 * 1024).use { ins ->
                            PcmMath.toMono16k(ins, out, rate, channels)
                        }
                    }
                }
            }

            cont.invokeOnCancellation {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    runCatching { recognizer.cancel() }
                    finished = true
                    runCatching { recognizer.destroy() }
                    runCatching { readSide.close() }
                }
            }
        }
}
