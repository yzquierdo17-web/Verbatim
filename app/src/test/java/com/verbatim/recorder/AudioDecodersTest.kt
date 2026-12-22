package com.verbatim.recorder

import com.verbatim.recorder.audio.decode.AudioDecoders
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * Verbatim's own decoders against fixtures made with FFmpeg. Each expected hash was checked
 * sample-for-sample against FFmpeg's decode (rounded to 16-bit) before being recorded here.
 */
class AudioDecodersTest {
    private data class Case(val file: String, val rate: Int, val channels: Int, val source: Int, val codec: String,
                            val lossless: Boolean, val samples: Int, val sha256: String)

    private val cases = listOf(
        Case("alac16.caf", 16000, 2, 2, "ALAC", true, 9600, "e828883d06d473e58f141e4b77b973cfdffab49f4f63ca7b525a770e520ddd11"),
        Case("alac16.m4a", 16000, 2, 2, "ALAC", true, 9600, "e828883d06d473e58f141e4b77b973cfdffab49f4f63ca7b525a770e520ddd11"),
        Case("alac16_mono.m4a", 16000, 1, 1, "ALAC", true, 4800, "f4ab5521b93b419ca20815384259d616707be0e7caf9e293a9ac36d41aa7e68b"),
        Case("alac24.caf", 16000, 2, 2, "ALAC", true, 9600, "e4324595e23b71d9eb3bc6867faf905adc81d89501b0bf80c18f52c6141c33cb"),
        Case("alac24.m4a", 16000, 2, 2, "ALAC", true, 9600, "e4324595e23b71d9eb3bc6867faf905adc81d89501b0bf80c18f52c6141c33cb"),
        Case("alaw.wav", 16000, 2, 2, "A-law", false, 9600, "906c68edba407ade5038010c81ba894010601c3ffe29f9cf9a51ae309270a0b4"),
        Case("f32.aifc", 16000, 2, 2, "PCM float", true, 9600, "e4324595e23b71d9eb3bc6867faf905adc81d89501b0bf80c18f52c6141c33cb"),
        Case("f32.caf", 16000, 2, 2, "PCM float", true, 9600, "e4324595e23b71d9eb3bc6867faf905adc81d89501b0bf80c18f52c6141c33cb"),
        Case("f32.wav", 16000, 2, 2, "PCM float", true, 9600, "e4324595e23b71d9eb3bc6867faf905adc81d89501b0bf80c18f52c6141c33cb"),
        Case("ima.wav", 16000, 2, 2, "IMA ADPCM", false, 10170, "977f1e47fed91cbe7fd692c9e14598946122b11bf64fe98a96067772549cd0ab"),
        Case("ima4.aifc", 16000, 2, 2, "IMA4", false, 9600, "b06d22d81f6cb7e15128a0b92c101b2d7a45c0259a7c20ee73ca6af0b6c620ff"),
        Case("ima4.caf", 16000, 2, 2, "IMA4", false, 9600, "b06d22d81f6cb7e15128a0b92c101b2d7a45c0259a7c20ee73ca6af0b6c620ff"),
        Case("ima_mono.wav", 16000, 1, 1, "IMA ADPCM", false, 6123, "a9c248d5b6b8fc6a7f3b13c5e88218114a1bc8dcdc9ef7e0bfe4cafc5e5103df"),
        Case("ms.wav", 16000, 2, 2, "MS ADPCM", false, 10120, "cf56e4ddb5c02698bc75a17adc324fb945c391d7f7ab56de2beef1b4611cff8e"),
        Case("ms_mono.wav", 16000, 1, 1, "MS ADPCM", false, 6108, "f9462dab94528aa876b1c399377789bb29e0de67981dda4d9d89bf7a36954cea"),
        Case("rf64.wav", 16000, 2, 2, "PCM 16-bit", true, 9600, "e828883d06d473e58f141e4b77b973cfdffab49f4f63ca7b525a770e520ddd11"),
        Case("s16.aiff", 16000, 2, 2, "PCM 16-bit", true, 9600, "e828883d06d473e58f141e4b77b973cfdffab49f4f63ca7b525a770e520ddd11"),
        Case("s24.aiff", 16000, 2, 2, "PCM 24-bit", true, 9600, "e4324595e23b71d9eb3bc6867faf905adc81d89501b0bf80c18f52c6141c33cb"),
        Case("s24.caf", 16000, 2, 2, "PCM 24-bit", true, 9600, "e4324595e23b71d9eb3bc6867faf905adc81d89501b0bf80c18f52c6141c33cb"),
        Case("s24.wav", 16000, 2, 2, "PCM 24-bit", true, 9600, "e4324595e23b71d9eb3bc6867faf905adc81d89501b0bf80c18f52c6141c33cb"),
        Case("sowt.aifc", 16000, 2, 2, "PCM 16-bit", true, 9600, "e828883d06d473e58f141e4b77b973cfdffab49f4f63ca7b525a770e520ddd11"),
        Case("surround.wav", 16000, 2, 6, "PCM 16-bit", true, 9600, "2efed9456e003eb4ed8d8fc1c9324e68dad7042ae4b9aa7bcca3e97893613eb6"),
        Case("u8.wav", 16000, 2, 2, "PCM 8-bit", false, 9600, "634e7990237cca86840b6e4f1d9a46050146e107bb33079bd584dd42892ea30e"),
        Case("ulaw.aifc", 16000, 2, 2, "?-law", false, 9600, "0c3b6aa201f776dd84671b36fb94179d2873b66969e4995c507a3dec12a3f780"),
        Case("ulaw.wav", 16000, 2, 2, "?-law", false, 9600, "0c3b6aa201f776dd84671b36fb94179d2873b66969e4995c507a3dec12a3f780"),
    )

    private fun fixture(name: String): File {
        val res = javaClass.getResourceAsStream("/decode/$name")
        assertNotNull("missing fixture $name", res)
        return File.createTempFile("fixture", "." + name.substringAfterLast('.')).apply {
            deleteOnExit()
            outputStream().use { out -> res!!.use { it.copyTo(out) } }
        }
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test
    fun decodesEveryFixtureExactly() {
        for (c in cases) {
            val out = ByteArrayOutputStream()
            val r = AudioDecoders.decode(fixture(c.file), out)
            assertEquals(c.file, c.rate, r.rate)
            assertEquals(c.file, c.channels, r.channels)
            assertEquals(c.file, c.source, r.sourceChannels)
            assertEquals(c.file, c.codec, r.codec)
            assertEquals(c.file, c.lossless, r.lossless)
            assertEquals(c.file, c.samples, out.size() / 2)
            assertEquals(c.file, c.sha256, sha256(out.toByteArray()))
        }
    }

    @Test
    fun sniffsOnlyWhatItCanHandle() {
        assertEquals(AudioDecoders.Kind.MP4_ALAC, AudioDecoders.sniff(fixture("alac16.m4a")))
        assertEquals(AudioDecoders.Kind.CAF, AudioDecoders.sniff(fixture("alac24.caf")))
        assertEquals(AudioDecoders.Kind.AIFF, AudioDecoders.sniff(fixture("s24.aiff")))
        assertEquals(null, AudioDecoders.sniff(File.createTempFile("junkfile", ".bin").apply { writeBytes(ByteArray(100) { it.toByte() }) }))
    }

    /** Truncated and corrupted files must fail with an Exception (never hang or crash). */
    @Test(timeout = 120_000)
    fun survivesDamagedFiles() {
        val rnd = java.util.Random(42)
        val sink = object : OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) {}
        }
        for (c in cases) {
            val orig = fixture(c.file).readBytes()
            repeat(12) { k ->
                val bytes = if (k % 2 == 0) orig.copyOf(rnd.nextInt(orig.size))
                else orig.copyOf().also { a -> repeat(20) { a[rnd.nextInt(a.size)] = rnd.nextInt(256).toByte() } }
                val f = File.createTempFile("damaged", "." + c.file.substringAfterLast('.')).apply { deleteOnExit(); writeBytes(bytes) }
                try { AudioDecoders.decode(f, sink) } catch (_: Exception) { }
            }
        }
    }
}
