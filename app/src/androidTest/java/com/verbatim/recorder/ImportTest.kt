package com.verbatim.recorder

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.verbatim.recorder.audio.AudioFormatType
import com.verbatim.recorder.audio.Codec
import com.verbatim.recorder.audio.decode.FfmpegDecoder
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Imports one file of each kind through the real import path on a device: Verbatim's own
 * decoders, Android's, and FFmpeg's. Anything Android can't play must come out converted.
 */
@RunWith(AndroidJUnit4::class)
class ImportTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().context

    private fun asset(name: String, id: String): File {
        val lib = Graph.library
        val dest = File(lib.dir, "$id.${name.substringAfterLast('.')}")
        ctx.assets.open("import/$name").use { ins -> dest.outputStream().use { ins.copyTo(it) } }
        return dest
    }

    @Test
    fun importsEveryKindOfFile() {
        val lib = Graph.library
        lib.awaitLoaded()
        assertTrue("FFmpeg decoders should be bundled in this build", FfmpegDecoder.available)

        // name -> expected format after import (null = whatever Android keeps), converted?
        val cases = listOf(
            Triple("speech.wma", AudioFormatType.M4A, true),        // FFmpeg, lossy
            Triple("archive.wv", AudioFormatType.FLAC, true),       // FFmpeg, lossless
            Triple("movie.ac3", null, null),                        // FFmpeg (or Android where it has AC-3)
            Triple("lossless.m4a", AudioFormatType.FLAC, true),     // Verbatim's ALAC decoder
            Triple("studio.aiff", AudioFormatType.FLAC, true),      // Verbatim's AIFF decoder
            Triple("dictaphone.wav", AudioFormatType.M4A, true),    // Verbatim's MS ADPCM decoder
            Triple("plain24.wav", AudioFormatType.WAV, false),      // plays as-is
            Triple("clip.mp4", AudioFormatType.M4A, true),          // audio pulled out of a video
        )
        val made = mutableListOf<String>()
        try {
            cases.forEachIndexed { i, (name, format, converted) ->
                val id = "imptest_${System.currentTimeMillis()}_$i"
                val (rec, from) = lib.importFileDetailed(asset(name, id), id, name, "Imported")
                made += rec.id
                format?.let { assertEquals(name, it, rec.format) }
                converted?.let { assertEquals("$name converted from $from", it, from != null) }
                assertTrue("$name duration ${rec.durationMs}", rec.durationMs in 250..400)
                assertTrue("$name should be playable", Codec.isPlayable(lib.file(rec)))
                assertTrue("$name should have a waveform", (lib.peaks(rec.id)?.size ?: 0) > 0)
            }
            try {
                val id = "imptest_bad"
                lib.importFileDetailed(asset("notaudio.bin", id), id, "junk", "Imported")
                fail("A non-audio file must be rejected")
            } catch (_: IllegalArgumentException) {
            }
        } finally {
            made.forEach { lib.deleteForever(it) }
        }
    }
}
