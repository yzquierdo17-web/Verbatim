package com.verbatim.recorder.audio.decode

import java.io.EOFException
import java.io.RandomAccessFile

/** Little/big-endian helpers over a RandomAccessFile. */
internal class Reader(val raf: RandomAccessFile) {
    val length = raf.length()
    var pos: Long
        get() = raf.filePointer
        set(v) = raf.seek(v)

    fun bytes(n: Int): ByteArray = ByteArray(n).also { raf.readFully(it) }
    fun fourcc(): String = String(bytes(4), Charsets.ISO_8859_1)
    fun u8(): Int = raf.read().also { if (it < 0) throw EOFException() }
    fun le16(): Int { val b = bytes(2); return (b[0].toInt() and 0xff) or ((b[1].toInt() and 0xff) shl 8) }
    fun le32(): Long { val b = bytes(4); return le32(b, 0).toLong() and 0xffffffffL }
    fun le64(): Long { val b = bytes(8); return (le32(b, 0).toLong() and 0xffffffffL) or (le32(b, 4).toLong() shl 32) }
    fun be16(): Int { val b = bytes(2); return ((b[0].toInt() and 0xff) shl 8) or (b[1].toInt() and 0xff) }
    fun be32(): Long { val b = bytes(4); return be32(b, 0).toLong() and 0xffffffffL }
    fun be64(): Long = (be32() shl 32) or be32()
    fun beDouble(): Double = java.lang.Double.longBitsToDouble(be64())

    companion object {
        fun le32(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or
            ((b[o + 2].toInt() and 0xff) shl 16) or ((b[o + 3].toInt() and 0xff) shl 24)
        fun be32(b: ByteArray, o: Int) = ((b[o].toInt() and 0xff) shl 24) or ((b[o + 1].toInt() and 0xff) shl 16) or
            ((b[o + 2].toInt() and 0xff) shl 8) or (b[o + 3].toInt() and 0xff)
    }
}

/** How uncompressed samples are laid out. */
internal data class PcmLayout(
    val bytesPerSample: Int,
    val bigEndian: Boolean,
    val float: Boolean = false,
    /** 8-bit WAV is unsigned; everything else is signed. */
    val unsigned8: Boolean = false,
    /** G.711 instead of linear PCM (bytesPerSample = 1). */
    val g711: IntArray? = null,
)

/** Reads [byteCount] bytes of interleaved samples from [r] and writes them to [sink]. */
internal fun pumpPcm(r: Reader, start: Long, byteCount: Long, layout: PcmLayout, channels: Int, sink: PcmSink, onProgress: (Float) -> Unit) {
    val bps = layout.bytesPerSample
    val frameBytes = bps * channels
    val framesPerRead = (256 * 1024) / frameBytes
    val raw = ByteArray(framesPerRead * frameBytes)
    val ints = IntArray(framesPerRead * channels)
    val floats = if (layout.float) FloatArray(framesPerRead * channels) else null
    r.pos = start
    var left = byteCount - byteCount % frameBytes
    val total = left.coerceAtLeast(1)
    while (left > 0) {
        val want = minOf(left, raw.size.toLong()).toInt()
        val got = r.raf.read(raw, 0, want)
        if (got <= 0) break
        val frames = got / frameBytes
        val n = frames * channels
        var o = 0
        when {
            layout.g711 != null -> { val t = layout.g711; for (i in 0 until n) ints[i] = t[raw[i].toInt() and 0xff] }
            layout.float && bps == 4 -> for (i in 0 until n) {
                val bits = if (layout.bigEndian) Reader.be32(raw, o) else Reader.le32(raw, o)
                floats!![i] = java.lang.Float.intBitsToFloat(bits); o += 4
            }
            layout.float && bps == 8 -> for (i in 0 until n) {
                val lo = if (layout.bigEndian) Reader.be32(raw, o + 4) else Reader.le32(raw, o)
                val hi = if (layout.bigEndian) Reader.be32(raw, o) else Reader.le32(raw, o + 4)
                floats!![i] = java.lang.Double.longBitsToDouble((hi.toLong() shl 32) or (lo.toLong() and 0xffffffffL)).toFloat(); o += 8
            }
            bps == 1 -> for (i in 0 until n) ints[i] = if (layout.unsigned8) (raw[i].toInt() and 0xff) - 128 else raw[i].toInt()
            else -> for (i in 0 until n) {
                // Assemble big-endian or little-endian into the top of an Int, then sign-shift down
                var v = 0
                if (layout.bigEndian) for (b in 0 until bps) v = (v shl 8) or (raw[o + b].toInt() and 0xff)
                else for (b in bps - 1 downTo 0) v = (v shl 8) or (raw[o + b].toInt() and 0xff)
                ints[i] = (v shl (32 - 8 * bps)) shr (32 - 8 * bps)
                o += bps
            }
        }
        if (layout.float) sink.floats(floats!!, frames)
        else sink.ints(ints, frames, if (layout.g711 != null) 16 else 8 * bps)
        left -= got
        if (got < want) break
        onProgress(1f - left.toFloat() / total)
    }
}

/** RIFF WAVE, RF64 and BW64: PCM 8–32 bit, float, A-law, μ-law, IMA ADPCM and MS ADPCM. */
internal object WavDecoder {
    private const val PCM = 1
    private const val MS_ADPCM = 2
    private const val FLOAT = 3
    private const val ALAW = 6
    private const val ULAW = 7
    private const val IMA_ADPCM = 0x11
    private const val EXTENSIBLE = 0xFFFE

    fun decode(r: Reader, out: java.io.OutputStream, onProgress: (Float) -> Unit): DecodeResult {
        r.pos = 0
        val riff = r.fourcc()
        r.le32()
        if (r.fourcc() != "WAVE") throw UnsupportedAudioException("Not a WAVE file")
        var tag = -1; var channels = 0; var rate = 0; var blockAlign = 0; var bits = 0; var samplesPerBlock = 0
        var dataStart = -1L; var dataSize = -1L; var ds64Data = -1L
        while (r.pos + 8 <= r.length) {
            val id = r.fourcc()
            val size = r.le32()
            val body = r.pos
            when (id) {
                "ds64" -> { r.le64(); ds64Data = r.le64() }
                "fmt " -> {
                    tag = r.le16(); channels = r.le16(); rate = r.le32().toInt(); r.le32(); blockAlign = r.le16(); bits = r.le16()
                    if (size >= 18) {
                        val cb = r.le16()
                        if (tag == EXTENSIBLE && cb >= 22) { r.le16(); r.le32(); tag = r.le16() }
                        else if ((tag == IMA_ADPCM || tag == MS_ADPCM) && cb >= 2) samplesPerBlock = r.le16()
                    }
                }
                "data" -> {
                    dataStart = body
                    dataSize = if ((riff == "RF64" || riff == "BW64") && size == 0xffffffffL && ds64Data >= 0) ds64Data else size
                    // Writers that never finalised the header leave 0 or a too-big size: play to the end
                    if (dataSize == 0L || dataStart + dataSize > r.length) dataSize = r.length - dataStart
                    break
                }
            }
            r.pos = body + size + (size and 1)
        }
        if (tag < 0 || dataStart < 0 || channels <= 0 || rate <= 0) throw UnsupportedAudioException("Incomplete WAV header")
        val sink = PcmSink(out, channels)
        val codec: String
        val lossless: Boolean
        when (tag) {
            PCM -> {
                val bps = if (blockAlign > 0) blockAlign / channels else (bits + 7) / 8
                if (bps !in 1..4) throw UnsupportedAudioException("Unsupported PCM depth $bits")
                pumpPcm(r, dataStart, dataSize, PcmLayout(bps, bigEndian = false, unsigned8 = bps == 1), channels, sink, onProgress)
                codec = "PCM ${bits}-bit"; lossless = bps >= 2
            }
            FLOAT -> {
                val bps = if (blockAlign > 0) blockAlign / channels else bits / 8
                if (bps != 4 && bps != 8) throw UnsupportedAudioException("Unsupported float size")
                pumpPcm(r, dataStart, dataSize, PcmLayout(bps, bigEndian = false, float = true), channels, sink, onProgress)
                codec = "PCM float"; lossless = true
            }
            ALAW, ULAW -> {
                pumpPcm(r, dataStart, dataSize, PcmLayout(1, false, g711 = if (tag == ALAW) G711.ALAW else G711.ULAW), channels, sink, onProgress)
                codec = if (tag == ALAW) "A-law" else "μ-law"; lossless = false
            }
            IMA_ADPCM -> {
                if (bits != 4 || blockAlign <= 4 * channels) throw UnsupportedAudioException("Unsupported IMA ADPCM variant")
                imaBlocks(r, dataStart, dataSize, channels, blockAlign, sink, onProgress)
                codec = "IMA ADPCM"; lossless = false
            }
            MS_ADPCM -> {
                if (channels > 2 || blockAlign <= 7 * channels) throw UnsupportedAudioException("Unsupported MS ADPCM variant")
                msBlocks(r, dataStart, dataSize, channels, blockAlign, sink, onProgress)
                codec = "MS ADPCM"; lossless = false
            }
            else -> throw UnsupportedAudioException("WAV codec 0x${tag.toString(16)}")
        }
        sink.flush()
        return DecodeResult(rate, sink.channels, channels, codec, lossless)
    }

    private fun imaBlocks(r: Reader, start: Long, size: Long, ch: Int, blockAlign: Int, sink: PcmSink, onProgress: (Float) -> Unit) {
        val block = ByteArray(blockAlign)
        val maxSamples = (blockAlign - 4 * ch) * 2 / ch + 1
        val pcm = IntArray(maxSamples * ch)
        val st = Array(ch) { Adpcm.Ima() }
        r.pos = start
        var left = size
        while (left > 4L * ch) {
            val n = r.raf.read(block, 0, minOf(left, blockAlign.toLong()).toInt())
            if (n <= 4 * ch) break
            left -= n
            for (c in 0 until ch) {
                st[c].predictor = ((block[4 * c].toInt() and 0xff) or (block[4 * c + 1].toInt() shl 8)).toShort().toInt()
                st[c].index = (block[4 * c + 2].toInt() and 0xff).coerceAtMost(88)
                pcm[c] = st[c].predictor
            }
            // 4-byte groups per channel, 8 samples each, low nibble first
            val groups = (n - 4 * ch) / (4 * ch)
            var o = 4 * ch
            for (g in 0 until groups) {
                for (c in 0 until ch) {
                    var s = 1 + g * 8
                    for (b in 0 until 4) {
                        val v = block[o++].toInt() and 0xff
                        pcm[s * ch + c] = st[c].nibbleWav(v and 0x0F); s++
                        pcm[s * ch + c] = st[c].nibbleWav(v shr 4); s++
                    }
                }
            }
            sink.ints(pcm, 1 + groups * 8, 16)
            onProgress(1f - left.toFloat() / size)
        }
    }

    private fun msBlocks(r: Reader, start: Long, size: Long, ch: Int, blockAlign: Int, sink: PcmSink, onProgress: (Float) -> Unit) {
        val block = ByteArray(blockAlign)
        val pcm = IntArray(((blockAlign - 7 * ch) * 2 / ch + 2) * ch)
        val st = Array(ch) { Adpcm.Ms() }
        r.pos = start
        var left = size
        fun s16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xff) or (b[o + 1].toInt() shl 8)).toShort().toInt()
        while (left > 7L * ch) {
            val n = r.raf.read(block, 0, minOf(left, blockAlign.toLong()).toInt())
            if (n <= 7 * ch) break
            left -= n
            var o = 0
            for (c in 0 until ch) {
                val p = block[o++].toInt() and 0xff
                if (p > 6) throw UnsupportedAudioException("Bad MS ADPCM predictor")
                st[c].coef1 = Adpcm.MS_COEF1[p]; st[c].coef2 = Adpcm.MS_COEF2[p]
            }
            for (c in 0 until ch) { st[c].delta = s16(block, o); o += 2 }
            for (c in 0 until ch) { st[c].s1 = s16(block, o); o += 2 }
            for (c in 0 until ch) { st[c].s2 = s16(block, o); o += 2 }
            var k = 0
            for (c in 0 until ch) pcm[k++] = st[c].s2
            for (c in 0 until ch) pcm[k++] = st[c].s1
            // Each byte: high nibble to channel 0, low nibble to the last channel
            while (o < n) {
                val v = block[o++].toInt() and 0xff
                pcm[k++] = st[0].nibble(v shr 4)
                pcm[k++] = st[ch - 1].nibble(v and 0x0F)
            }
            sink.ints(pcm, k / ch, 16)
            onProgress(1f - left.toFloat() / size)
        }
    }
}

/** AIFF and AIFF-C: big/little-endian PCM, float, μ-law/A-law and Apple IMA4. */
internal object AiffDecoder {
    fun decode(r: Reader, out: java.io.OutputStream, onProgress: (Float) -> Unit): DecodeResult {
        r.pos = 0
        if (r.fourcc() != "FORM") throw UnsupportedAudioException("Not AIFF")
        r.be32()
        val form = r.fourcc()
        if (form != "AIFF" && form != "AIFC") throw UnsupportedAudioException("Not AIFF")
        var channels = 0; var frames = 0L; var bits = 0; var rate = 0.0; var comp = "NONE"
        var dataStart = -1L; var dataSize = 0L
        while (r.pos + 8 <= r.length) {
            val id = r.fourcc()
            val size = r.be32()
            val body = r.pos
            when (id) {
                "COMM" -> {
                    channels = r.be16(); frames = r.be32(); bits = r.be16()
                    // 80-bit IEEE extended sample rate
                    val ex = r.be16(); val mant = r.be64()
                    rate = if (mant == 0L) 0.0 else java.lang.Math.scalb(
                        (mant ushr 11).toDouble(), (ex and 0x7fff) - 16383 - 52)
                    if (form == "AIFC" && size >= 22) comp = r.fourcc()
                }
                "SSND" -> {
                    val offset = r.be32()
                    r.be32()
                    dataStart = body + 8 + offset
                    dataSize = (size - 8 - offset).let { if (it <= 0 || dataStart + it > r.length) r.length - dataStart else it }
                }
            }
            r.pos = body + size + (size and 1)
        }
        if (channels <= 0 || dataStart < 0 || rate <= 0) throw UnsupportedAudioException("Incomplete AIFF header")
        val sink = PcmSink(out, channels)
        val bps = (bits + 7) / 8
        val lossless: Boolean
        val codec: String
        when (comp) {
            "NONE", "twos", "sowt", "raw ", "in24", "in32", "42ni" -> {
                // 'raw ' is unsigned 8-bit; 'sowt' and '42ni' are little-endian
                val size = when (comp) { "in24" -> 3; "in32" -> 4; else -> bps }
                pumpPcm(r, dataStart, minOf(dataSize, frames * size * channels).takeIf { frames > 0 } ?: dataSize,
                    PcmLayout(size, bigEndian = comp != "sowt" && comp != "42ni", unsigned8 = comp == "raw "), channels, sink, onProgress)
                codec = "PCM ${bits}-bit"; lossless = size >= 2
            }
            "fl32", "FL32", "fl64", "FL64" -> {
                pumpPcm(r, dataStart, dataSize, PcmLayout(if (comp.endsWith("32")) 4 else 8, bigEndian = true, float = true), channels, sink, onProgress)
                codec = "PCM float"; lossless = true
            }
            "ulaw", "ULAW", "alaw", "ALAW" -> {
                val a = comp.lowercase() == "alaw"
                pumpPcm(r, dataStart, dataSize, PcmLayout(1, false, g711 = if (a) G711.ALAW else G711.ULAW), channels, sink, onProgress)
                codec = if (a) "A-law" else "μ-law"; lossless = false
            }
            "ima4" -> { ima4(r, dataStart, dataSize, channels, sink, onProgress); codec = "IMA4"; lossless = false }
            else -> throw UnsupportedAudioException("AIFF-C codec $comp")
        }
        sink.flush()
        return DecodeResult(Math.round(rate).toInt(), sink.channels, channels, codec, lossless)
    }

    /** Apple IMA4: 34-byte packets, one per channel in turn, 64 frames per packet set. */
    fun ima4(r: Reader, start: Long, size: Long, ch: Int, sink: PcmSink, onProgress: (Float) -> Unit) {
        val setBytes = 34 * ch
        val sets = 256
        val buf = ByteArray(setBytes * sets)
        val pcm = IntArray(64 * ch * sets)
        val st = Array(ch) { Adpcm.Ima() }
        r.pos = start
        var left = size - size % setBytes
        while (left > 0) {
            val n = r.raf.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            if (n < setBytes) break
            val count = n / setBytes
            for (p in 0 until count) for (c in 0 until ch)
                Adpcm.ima4Packet(buf, p * setBytes + c * 34, st[c], pcm, p * 64 * ch + c, ch)
            sink.ints(pcm, count * 64, 16)
            left -= n
            onProgress(1f - left.toFloat() / size.coerceAtLeast(1))
        }
    }
}
