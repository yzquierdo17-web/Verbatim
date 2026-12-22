package com.verbatim.recorder.audio.decode

/** MSB-first bit reader over one compressed frame. */
internal class BitReader(private val buf: ByteArray, private val start: Int, length: Int) {
    private val end = start + length
    var pos = 0
        private set
    val bitsLeft get() = (end - start) * 8 - pos

    /** Up to 32 bits without consuming them. */
    fun peek(n: Int): Int {
        if (n == 0) return 0
        val b = start + (pos ushr 3)
        var w = 0L
        for (i in 0 until 5) w = (w shl 8) or (if (b + i < end) (buf[b + i].toLong() and 0xff) else 0L)
        val sh = 40 - (pos and 7) - n
        return ((w ushr sh) and ((1L shl n) - 1)).toInt()
    }

    fun read(n: Int): Int = peek(n).also { pos += n }
    fun skip(n: Int) { pos += n }
    fun readSigned(n: Int): Int = (read(n) shl (32 - n)) shr (32 - n)

    /** Leading 1-bits, at most 9; the terminating 0 is consumed when present. */
    fun unary09(): Int {
        val p = peek(9)
        val ones = Integer.numberOfLeadingZeros((p shl 23).inv())
        return if (ones >= 9) { pos += 9; 9 } else { pos += ones + 1; ones }
    }
}

/**
 * Apple Lossless decoder, following Apple's open-source reference (and FFmpeg's port of it):
 * adaptive Rice coding, adaptive FIR prediction and mid/side-style stereo decorrelation.
 */
internal class AlacDecoder(cookie: ByteArray) {
    val frameLength: Int
    val bitDepth: Int
    private val pb: Int
    private val mb: Int
    private val kb: Int
    val channels: Int
    val sampleRate: Int

    init {
        // The cookie may be wrapped in 'frma' and 'alac' atoms (CAF), or be the bare 24-byte config
        var o = 0
        fun tag(at: Int) = if (cookie.size >= at + 8) String(cookie, at + 4, 4, Charsets.ISO_8859_1) else ""
        if (tag(o) == "frma") o += 12
        if (tag(o) == "alac") o += 12
        if (cookie.size < o + 24) throw UnsupportedAudioException("Short ALAC config")
        frameLength = Reader.be32(cookie, o)
        bitDepth = cookie[o + 5].toInt() and 0xff
        pb = cookie[o + 6].toInt() and 0xff
        mb = cookie[o + 7].toInt() and 0xff
        kb = cookie[o + 8].toInt() and 0xff
        channels = cookie[o + 9].toInt() and 0xff
        sampleRate = Reader.be32(cookie, o + 20)
        if (frameLength <= 0 || frameLength > 1 shl 20 || bitDepth !in intArrayOf(16, 20, 24, 32) || channels !in 1..8)
            throw UnsupportedAudioException("Unsupported ALAC config")
    }

    private val outBuf = Array(channels) { IntArray(frameLength) }
    private val errBuf = Array(2) { IntArray(frameLength) }
    private val extraBuf = Array(2) { IntArray(frameLength) }

    /** Element order to output channel (FL FR FC LFE BL BR ...), per channel count. */
    private val layout = arrayOf(
        intArrayOf(0), intArrayOf(0, 1), intArrayOf(2, 0, 1), intArrayOf(2, 0, 1, 3), intArrayOf(2, 0, 1, 3, 4),
        intArrayOf(2, 0, 1, 4, 5, 3), intArrayOf(2, 0, 1, 4, 5, 6, 3), intArrayOf(2, 6, 7, 0, 1, 4, 5, 3),
    )[channels - 1]

    /**
     * Decodes one packet into [dest] (interleaved, at [bitDepth] bits, [channels] wide).
     * Returns the number of frames.
     */
    fun decodePacket(data: ByteArray, off: Int, len: Int, dest: IntArray): Int {
        val br = BitReader(data, off, len)
        var ch = 0
        var frames = frameLength
        while (br.bitsLeft >= 3) {
            val element = br.read(3)
            if (element == 7) break // END
            if (element > 1 && element != 3) throw UnsupportedAudioException("ALAC element $element")
            val n = if (element == 1) 2 else 1
            if (ch + n > channels) throw UnsupportedAudioException("ALAC channel overflow")
            frames = decodeElement(br, ch, n)
            ch += n
        }
        for (f in 0 until frames) for (c in 0 until channels) dest[f * channels + layout[c]] = outBuf[c][f]
        return frames
    }

    private fun decodeElement(br: BitReader, ch0: Int, n: Int): Int {
        br.skip(4 + 12)
        val hasSize = br.read(1) == 1
        val extraBits = br.read(2) shl 3
        val bps = bitDepth - extraBits + n - 1
        if (bps > 32 || bps <= 0) throw UnsupportedAudioException("Bad ALAC sample size")
        val compressed = br.read(1) == 0
        val frames = if (hasSize) br.read(32) else frameLength
        if (frames <= 0 || frames > frameLength) throw UnsupportedAudioException("Bad ALAC frame size")

        var shift = 0
        var weight = 0
        var extra = extraBits
        if (compressed) {
            shift = br.read(8)
            weight = br.read(8)
            val ptype = IntArray(2); val quant = IntArray(2); val mult = IntArray(2); val order = IntArray(2)
            val coefs = Array(2) { IntArray(32) }
            for (c in 0 until n) {
                ptype[c] = br.read(4); quant[c] = br.read(4); mult[c] = br.read(3); order[c] = br.read(5)
                if (quant[c] == 0) throw UnsupportedAudioException("Bad ALAC LPC")
                for (i in order[c] - 1 downTo 0) coefs[c][i] = br.readSigned(16)
            }
            if (extraBits > 0) for (i in 0 until frames) for (c in 0 until n) extraBuf[c][i] = br.read(extraBits)
            for (c in 0 until n) {
                rice(br, errBuf[c], frames, bps, mult[c] * pb / 4)
                if (ptype[c] == 15) lpc(errBuf[c], errBuf[c], frames, bps, null, 31, 0)
                lpc(errBuf[c], outBuf[ch0 + c], frames, bps, coefs[c], order[c], quant[c])
            }
        } else {
            for (i in 0 until frames) for (c in 0 until n) outBuf[ch0 + c][i] = br.readSigned(bitDepth)
            extra = 0
        }

        if (n == 2 && weight != 0) {
            val a = outBuf[ch0]; val b = outBuf[ch0 + 1]
            for (i in 0 until frames) {
                var x = a[i]; var y = b[i]
                x -= (y * weight) shr shift
                y += x
                a[i] = y; b[i] = x
            }
        }
        if (extra > 0) for (c in 0 until n) {
            val o = outBuf[ch0 + c]; val e = extraBuf[c]
            for (i in 0 until frames) o[i] = (o[i] shl extra) or e[i]
        }
        return frames
    }

    private fun scalar(br: BitReader, k: Int, bps: Int): Int {
        var x = br.unary09()
        if (x > 8) return br.read(bps)
        if (k != 1) {
            val extra = br.peek(k)
            x = (x shl k) - x
            if (extra > 1) { x += extra - 1; br.skip(k) } else br.skip(k - 1)
        }
        return x
    }

    private fun log2(v: Int) = 31 - Integer.numberOfLeadingZeros(v or 1)

    private fun rice(br: BitReader, out: IntArray, frames: Int, bps: Int, histMult: Int) {
        var history = mb.toLong()
        var signMod = 0
        var i = 0
        while (i < frames) {
            if (br.bitsLeft <= 0) throw UnsupportedAudioException("ALAC data ended early")
            val k = minOf(log2(((history ushr 9) + 3).toInt()), kb)
            val x = (scalar(br, k, bps).toLong() and 0xffffffffL) + signMod
            signMod = 0
            out[i] = ((x ushr 1).toInt()) xor -((x and 1).toInt())
            history = if (x > 0xffff) 0xffff else (history + x * histMult - ((history * histMult) ushr 9)) and 0xffffffffL
            if (history < 128 && i + 1 < frames) {
                val k2 = minOf(7 - log2(history.toInt()) + ((history.toInt() + 16) shr 6), kb)
                var block = scalar(br, k2, 16)
                if (block > 0) {
                    if (block >= frames - i) block = frames - i - 1
                    java.util.Arrays.fill(out, i + 1, i + 1 + block, 0)
                    i += block
                }
                if (block <= 0xffff) signMod = 1
                history = 0
            }
            i++
        }
    }

    private fun signExtend(v: Int, bits: Int) = (v shl (32 - bits)) shr (32 - bits)
    private fun signOnly(v: Int) = if (v < 0) -1 else if (v > 0) 1 else 0

    private fun lpc(err: IntArray, out: IntArray, frames: Int, bps: Int, coefs: IntArray?, order: Int, quant: Int) {
        out[0] = err[0]
        if (frames <= 1) return
        if (order == 0) { System.arraycopy(err, 1, out, 1, frames - 1); return }
        if (order == 31) {
            for (i in 1 until frames) out[i] = signExtend(out[i - 1] + err[i], bps)
            return
        }
        var i = 1
        while (i <= order && i < frames) { out[i] = signExtend(out[i - 1] + err[i], bps); i++ }
        val c = coefs!!
        val round = 1L shl (quant - 1)
        while (i < frames) {
            val base = i - order - 1
            val d = out[base]
            var v = 0
            for (j in 0 until order) v += (out[base + 1 + j] - d) * c[j]
            v = ((v.toLong() + round) shr quant).toInt()
            var errVal = err[i]
            v += d + errVal
            out[i] = signExtend(v, bps)
            val es = signOnly(errVal)
            if (es != 0) {
                var j = 0
                while (j < order && errVal * es > 0) {
                    var t = d - out[base + 1 + j]
                    val sign = signOnly(t) * es
                    c[j] -= sign
                    t *= sign
                    errVal -= (t shr quant) * (j + 1)
                    j++
                }
            }
            i++
        }
    }
}

/** Feeds ALAC packets from any container into a [PcmSink]. */
internal fun pumpAlac(
    r: Reader, alac: AlacDecoder, packets: Sequence<LongArray>, totalBytes: Long, validFrames: Long,
    sink: PcmSink, onProgress: (Float) -> Unit,
) {
    var buf = ByteArray(64 * 1024)
    val pcm = IntArray(alac.frameLength * alac.channels)
    var done = 0L
    var written = 0L
    for ((offset, size) in packets.map { it[0] to it[1] }) {
        if (size <= 0 || size > 16L shl 20) throw UnsupportedAudioException("Bad ALAC packet size")
        if (buf.size < size) buf = ByteArray(size.toInt())
        r.pos = offset
        r.raf.readFully(buf, 0, size.toInt())
        var frames = alac.decodePacket(buf, 0, size.toInt(), pcm)
        if (validFrames > 0 && written + frames > validFrames) frames = (validFrames - written).toInt().coerceAtLeast(0)
        sink.ints(pcm, frames, alac.bitDepth)
        written += frames
        done += size
        onProgress(done.toFloat() / totalBytes.coerceAtLeast(1))
    }
}

/** Core Audio Format: linear PCM, μ-law, A-law, IMA4 and ALAC. */
internal object CafDecoder {
    fun decode(r: Reader, out: java.io.OutputStream, onProgress: (Float) -> Unit): DecodeResult {
        r.pos = 0
        if (r.fourcc() != "caff") throw UnsupportedAudioException("Not CAF")
        r.be32()
        var rate = 0.0; var format = ""; var flags = 0L; var bytesPerPacket = 0L; var framesPerPacket = 0L
        var channels = 0; var bits = 0
        var dataStart = -1L; var dataSize = 0L
        var cookie: ByteArray? = null
        var packetSizes: LongArray? = null
        var validFrames = 0L
        while (r.pos + 12 <= r.length) {
            val id = r.fourcc()
            val size = r.be64()
            val body = r.pos
            when (id) {
                "desc" -> {
                    rate = r.beDouble(); format = r.fourcc(); flags = r.be32(); bytesPerPacket = r.be32()
                    framesPerPacket = r.be32(); channels = r.be32().toInt(); bits = r.be32().toInt()
                }
                "kuki" -> cookie = r.bytes(size.toInt().coerceIn(0, 1 shl 16))
                "pakt" -> {
                    val count = r.be64(); validFrames = r.be64(); r.be32(); r.be32()
                    if (count in 1..(50_000_000L)) {
                        // Variable-length big-endian integers, 7 bits per byte
                        val sizes = LongArray(count.toInt())
                        val table = r.bytes((size - 24).coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
                        var o = 0
                        for (p in 0 until count.toInt()) {
                            var v = 0L
                            while (o < table.size) {
                                val b = table[o++].toInt() and 0xff
                                v = (v shl 7) or (b and 0x7f).toLong()
                                if (b and 0x80 == 0) break
                            }
                            sizes[p] = v
                        }
                        packetSizes = sizes
                    }
                }
                "data" -> {
                    dataStart = body + 4
                    dataSize = if (size == -1L || body + size > r.length) r.length - dataStart else size - 4
                }
            }
            if (size < 0) break // data chunk of unknown size is always last
            r.pos = body + size
        }
        if (dataStart < 0 || channels <= 0 || rate <= 0) throw UnsupportedAudioException("Incomplete CAF header")
        val sink = PcmSink(out, channels)
        val codec: String
        val lossless: Boolean
        when (format) {
            "lpcm" -> {
                val isFloat = flags and 1L != 0L
                val bps = if (bytesPerPacket > 0) (bytesPerPacket / channels).toInt() else (bits + 7) / 8
                pumpPcm(r, dataStart, dataSize, PcmLayout(bps, bigEndian = flags and 2L == 0L, float = isFloat), channels, sink, onProgress)
                codec = if (isFloat) "PCM float" else "PCM $bits-bit"; lossless = isFloat || bps >= 2
            }
            "ulaw", "alaw" -> {
                pumpPcm(r, dataStart, dataSize, PcmLayout(1, false, g711 = if (format == "alaw") G711.ALAW else G711.ULAW), channels, sink, onProgress)
                codec = if (format == "alaw") "A-law" else "μ-law"; lossless = false
            }
            "ima4" -> { AiffDecoder.ima4(r, dataStart, dataSize, channels, sink, onProgress); codec = "IMA4"; lossless = false }
            "alac" -> {
                val alac = AlacDecoder(cookie ?: throw UnsupportedAudioException("ALAC without config"))
                val sizes = packetSizes ?: throw UnsupportedAudioException("ALAC without packet table")
                var off = dataStart
                val packets = sequence { for (s in sizes) { yield(longArrayOf(off, s)); off += s } }
                if (alac.channels != channels) throw UnsupportedAudioException("ALAC channel mismatch")
                pumpAlac(r, alac, packets, dataSize, validFrames, sink, onProgress)
                codec = "ALAC"; lossless = true
            }
            else -> throw UnsupportedAudioException("CAF codec $format")
        }
        sink.flush()
        return DecodeResult(Math.round(rate).toInt(), sink.channels, channels, codec, lossless)
    }
}

/** Finds an ALAC track in an MP4/M4A file and decodes it. Other MP4 audio is left to Android. */
internal object Mp4AlacDecoder {
    private class Track(var cookie: ByteArray? = null, var sizes: LongArray? = null, var fixedSize: Long = 0, var count: Int = 0,
                        var chunkOffsets: LongArray? = null, var stsc: IntArray? = null)

    fun findAlac(r: Reader): Boolean = runCatching { parse(r) != null }.getOrDefault(false)

    private fun parse(r: Reader): Track? {
        var found: Track? = null
        var current: Track? = null
        fun walk(start: Long, end: Long, path: String) {
            var p = start
            while (p + 8 <= end && found == null) {
                r.pos = p
                var size = r.be32()
                val type = r.fourcc()
                var header = 8L
                if (size == 1L) { size = r.be64(); header = 16 } else if (size == 0L) size = end - p
                if (size < header || p + size > end) return
                val body = p + header
                when {
                    type in setOf("moov", "trak", "mdia", "minf", "stbl") -> {
                        if (type == "trak") {
                            val t = Track()
                            current = t
                            walk(body, p + size, "$path/$type")
                            if (t.cookie != null && t.chunkOffsets != null && (t.sizes != null || t.fixedSize > 0)) found = t
                        } else walk(body, p + size, "$path/$type")
                    }
                    type == "stsd" -> {
                        r.pos = body + 8 // version/flags + entry count
                        val entrySize = r.be32()
                        val fmt = r.fourcc()
                        if (fmt == "alac") {
                            // AudioSampleEntry is 28 bytes after the 8-byte box header; the config box follows
                            var q = body + 8 + 8 + 28
                            val entryEnd = body + 8 + entrySize
                            while (q + 8 <= entryEnd) {
                                r.pos = q
                                val s = r.be32(); val t = r.fourcc()
                                if (t == "alac" && s >= 36) { r.be32(); current?.cookie = r.bytes(24); break }
                                if (s < 8) break
                                q += s
                            }
                        }
                    }
                    type == "stsz" -> {
                        r.pos = body + 4
                        val fixed = r.be32(); val n = r.be32().toInt()
                        current?.count = n
                        if (fixed > 0) current?.fixedSize = fixed
                        else if (n in 0..50_000_000) current?.sizes = LongArray(n) { r.be32() }
                    }
                    type == "stco" || type == "co64" -> {
                        r.pos = body + 4
                        val n = r.be32().toInt()
                        if (n in 0..50_000_000) current?.chunkOffsets = LongArray(n) { if (type == "co64") r.be64() else r.be32() }
                    }
                    type == "stsc" -> {
                        r.pos = body + 4
                        val n = r.be32().toInt()
                        if (n in 0..10_000_000) current?.stsc = IntArray(n * 2).also { a ->
                            for (i in 0 until n) { a[2 * i] = r.be32().toInt(); a[2 * i + 1] = r.be32().toInt(); r.be32() }
                        }
                    }
                }
                p += size
            }
        }
        walk(0, r.length, "")
        return found
    }

    fun decode(r: Reader, out: java.io.OutputStream, onProgress: (Float) -> Unit): DecodeResult {
        val t = parse(r) ?: throw UnsupportedAudioException("No ALAC track")
        val alac = AlacDecoder(t.cookie!!)
        val count = if (t.sizes != null) t.sizes!!.size else t.count
        val sizeOf = { i: Int -> t.sizes?.get(i) ?: t.fixedSize }
        val offsets = t.chunkOffsets!!
        val stsc = t.stsc ?: intArrayOf(1, 1)
        // Expand sample-to-chunk runs into a byte offset for every packet
        val packets = sequence {
            var sample = 0
            var run = 0
            for (chunk in offsets.indices) {
                while (run + 1 < stsc.size / 2 && stsc[2 * (run + 1)] - 1 <= chunk) run++
                var off = offsets[chunk]
                repeat(stsc[2 * run + 1]) {
                    if (sample >= count) return@sequence
                    val s = sizeOf(sample)
                    yield(longArrayOf(off, s)); off += s; sample++
                }
            }
        }
        val total = (0 until count).sumOf { sizeOf(it) }
        val sink = PcmSink(out, alac.channels)
        pumpAlac(r, alac, packets, total, 0, sink, onProgress)
        sink.flush()
        return DecodeResult(alac.sampleRate, sink.channels, alac.channels, "ALAC", true)
    }
}
