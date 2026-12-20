package com.verbatim.recorder.transcribe

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.tasks.await
import java.util.Locale

/**
 * On-device transcript translation (Google ML Kit). Each language pair's model (~30 MB)
 * downloads once; after that translation works offline.
 */
object TranscriptTranslator {
    data class Lang(val tag: String, val name: String)

    /** Languages ML Kit can translate, named in the phone's language. */
    fun languages(): List<Lang> = TranslateLanguage.getAllLanguages()
        .map { Lang(it, Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()).replaceFirstChar { c -> c.uppercase() }) }
        .sortedBy { it.name }

    suspend fun detect(text: String): String? {
        val client = LanguageIdentification.getClient()
        return try {
            client.identifyLanguage(text.take(2000)).await().takeIf { it != "und" }
        } finally {
            client.close()
        }
    }

    suspend fun translate(lines: List<String>, target: String, onProgress: (Float, String) -> Unit): List<String> {
        val source = detect(lines.joinToString(" ")) ?: throw IllegalStateException(S(R.string.couldn_t_tell_what_language_this))
        val src = TranslateLanguage.fromLanguageTag(source) ?: throw IllegalStateException(S(R.string.translating_from_isn_t_supported, Locale.forLanguageTag(source).displayLanguage))
        val dst = TranslateLanguage.fromLanguageTag(target) ?: throw IllegalStateException(S(R.string.that_language_isn_t_supported))
        if (src == dst) return lines
        val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(dst).build())
        try {
            onProgress(0f, S(R.string.downloading_the_language_pack_first_time))
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            return lines.mapIndexed { i, line ->
                onProgress((i + 1f) / lines.size, S(R.string.translating))
                if (line.isBlank()) line else translator.translate(line).await()
            }
        } finally {
            translator.close()
        }
    }

    private val SPEECH_TAGS = listOf(
        "en-US", "en-GB", "en-IN", "es-ES", "es-US", "fr-FR", "de-DE", "it-IT", "pt-BR", "pt-PT", "nl-NL", "pl-PL",
        "sv-SE", "tr-TR", "ru-RU", "uk-UA", "ar-SA", "he-IL", "hi-IN", "bn-IN", "id-ID", "vi-VN", "th-TH", "ja-JP", "ko-KR", "zh-CN",
    )

    /** Speech-recognition languages for the picker, named in the phone's language. */
    val SPEECH_LANGUAGES: List<Pair<String, String>>
        get() = listOf("" to com.verbatim.recorder.S(com.verbatim.recorder.R.string.phone_default)) +
            SPEECH_TAGS.map { t -> t to Locale.forLanguageTag(t).getDisplayName(Locale.getDefault()).replaceFirstChar { it.uppercase() } }
}
