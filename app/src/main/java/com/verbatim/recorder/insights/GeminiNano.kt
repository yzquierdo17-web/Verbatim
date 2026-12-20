package com.verbatim.recorder.insights

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import android.content.Context
import com.google.mlkit.genai.common.DownloadCallback
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.summarization.Summarization
import com.google.mlkit.genai.summarization.SummarizationRequest
import com.google.mlkit.genai.summarization.SummarizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Abstractive summaries with Gemini Nano through ML Kit GenAI (on-device, via AICore).
 * Only on supported phones (recent Pixels and flagships); everything else falls back to
 * the offline [Insights] engine.
 */
object GeminiNano {

    /** Returns bullet points, or null if Gemini Nano isn't available on this phone. */
    suspend fun summarize(context: Context, text: String, conversation: Boolean, onStatus: (String) -> Unit = {}): List<String>? =
        withContext(Dispatchers.IO) {
            runCatching {
                val options = SummarizerOptions.builder(context)
                    .setInputType(if (conversation) SummarizerOptions.InputType.CONVERSATION else SummarizerOptions.InputType.ARTICLE)
                    .setOutputType(SummarizerOptions.OutputType.THREE_BULLETS)
                    .setLanguage(SummarizerOptions.Language.ENGLISH)
                    .build()
                val summarizer = Summarization.getClient(options)
                try {
                    when (summarizer.checkFeatureStatus().get()) {
                        FeatureStatus.UNAVAILABLE -> return@runCatching null
                        FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> {
                            onStatus(S(R.string.downloading_gemini_nano))
                            summarizer.downloadFeature(object : DownloadCallback {
                                override fun onDownloadStarted(bytesToDownload: Long) {}
                                override fun onDownloadProgress(totalBytesDownloaded: Long) {}
                                override fun onDownloadCompleted() {}
                                override fun onDownloadFailed(e: GenAiException) {}
                            }).get()
                        }
                        else -> {}
                    }
                    val pieces = Insights.chunksForModel(text)
                    val bullets = pieces.flatMapIndexed { i, piece ->
                        if (piece.length < 420 && !conversation) return@flatMapIndexed emptyList()
                        onStatus(if (pieces.size > 1) S(R.string.summarising_part_of, i + 1, pieces.size) else S(R.string.summarising_with_gemini_nano))
                        val result = summarizer.runInference(SummarizationRequest.builder(piece).build()).get()
                        result.summary.lines().map { it.trim().trimStart('*', '-', '•', ' ').trim() }.filter { it.isNotBlank() }
                    }
                    bullets.takeIf { it.isNotEmpty() }
                } finally {
                    summarizer.close()
                }
            }.getOrNull()
        }
}
