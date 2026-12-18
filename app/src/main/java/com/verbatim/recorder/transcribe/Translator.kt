package com.verbatim.recorder.transcribe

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
        val source = detect(lines.joinToString(" ")) ?: throw IllegalStateException("Couldn't tell what language this is in")
        val src = TranslateLanguage.fromLanguageTag(source) ?: throw IllegalStateException("Translating from ${Locale.forLanguageTag(source).displayLanguage} isn't supported")
        val dst = TranslateLanguage.fromLanguageTag(target) ?: throw IllegalStateException("That language isn't supported")
        if (src == dst) return lines
        val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(dst).build())
        try {
            onProgress(0f, "Downloading the language pack (first time only)…")
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            return lines.mapIndexed { i, line ->
                onProgress((i + 1f) / lines.size, "Translating…")
                if (line.isBlank()) line else translator.translate(line).await()
            }
        } finally {
            translator.close()
        }
    }

    /** Common speech-recognition languages for the transcription picker. */
    val SPEECH_LANGUAGES = listOf(
        "" to "Phone default",
        "en-US" to "English (US)", "en-GB" to "English (UK)", "en-IN" to "English (India)",
        "es-ES" to "Spanish (Spain)", "es-US" to "Spanish (US/Latin America)",
        "fr-FR" to "French", "de-DE" to "German", "it-IT" to "Italian",
        "pt-BR" to "Portuguese (Brazil)", "pt-PT" to "Portuguese (Portugal)",
        "nl-NL" to "Dutch", "pl-PL" to "Polish", "sv-SE" to "Swedish", "tr-TR" to "Turkish",
        "ru-RU" to "Russian", "uk-UA" to "Ukrainian", "ar-SA" to "Arabic", "he-IL" to "Hebrew",
        "hi-IN" to "Hindi", "bn-IN" to "Bengali", "id-ID" to "Indonesian", "vi-VN" to "Vietnamese",
        "th-TH" to "Thai", "ja-JP" to "Japanese", "ko-KR" to "Korean", "zh-CN" to "Chinese (Mandarin)",
    )
}
