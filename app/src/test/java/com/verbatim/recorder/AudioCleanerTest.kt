package com.verbatim.recorder

import com.verbatim.recorder.audio.AudioCleaner
import com.verbatim.recorder.audio.QualityMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class AudioCleanerTest {
    private val rate = 16000

    @Test
    fun fftRoundTrip() {
        val re = FloatArray(1024) { sin(it * 0.1f) + 0.3f * sin(it * 0.7f) }
        val orig = re.copyOf()
        val im = FloatArray(1024)
        AudioCleaner.fft(re, im, false)
        AudioCleaner.fft(re, im, true)
        for (i in re.indices) assertEquals(orig[i], re[i], 1e-3f)
    }

    @Test
    fun denoiseRemovesBackgroundHiss() {
        val rnd = Random(1)
        // 2 s hiss alone, then 2 s tone + hiss
        val x = FloatArray(rate * 4) { i ->
            val noise = (rnd.nextFloat() - 0.5f) * 0.05f
            if (i < rate * 2) noise else noise + 0.3f * sin(2 * PI * 440 * i / rate).toFloat()
        }
        val y = AudioCleaner.spectral(x, AudioCleaner.Options(denoise = true, dereverb = false, level = false))
        val noiseBefore = AudioCleaner.rmsDb(x.copyOfRange(rate / 2, rate * 2))
        val noiseAfter = AudioCleaner.rmsDb(y.copyOfRange(rate / 2, rate * 2))
        val toneBefore = AudioCleaner.rmsDb(x.copyOfRange(rate * 3, rate * 4))
        val toneAfter = AudioCleaner.rmsDb(y.copyOfRange(rate * 3, rate * 4))
        assertEquals(x.size, y.size)
        assertTrue("noise $noiseBefore -> $noiseAfter", noiseAfter < noiseBefore - 10)
        assertTrue("tone $toneBefore -> $toneAfter", toneAfter > toneBefore - 3)
    }

    @Test
    fun levellingRaisesQuietSpeech() {
        val x = FloatArray(rate * 4) { i -> if ((i / (rate / 4)) % 2 == 0) 0.01f * sin(2 * PI * 200 * i / rate).toFloat() else 0.0005f }
        val y = AudioCleaner.level(x, rate)
        assertEquals(x.size, y.size)
        assertTrue(AudioCleaner.rmsDb(y) > AudioCleaner.rmsDb(x) + 10)
        assertTrue(y.all { kotlin.math.abs(it) <= 0.9f })
    }

    @Test
    fun qualityMeterFlagsClippingAndQuiet() {
        val loud = ShortArray(rate / 50) { if (it % 2 == 0) 32767 else -32768 }
        val q = QualityMeter(rate)
        var r: String? = null
        repeat(160) { r = q.add(loud, loud.size) ?: r }
        assertTrue(r!!.startsWith("Clipping"))
        val quiet = ShortArray(rate / 50) { (300 * sin(2 * PI * 300 * it / rate)).toInt().toShort() }
        val q2 = QualityMeter(rate)
        var r2: String? = null
        repeat(160) { r2 = q2.add(quiet, quiet.size) ?: r2 }
        assertTrue(r2!!.startsWith("Very quiet"))
    }
}
