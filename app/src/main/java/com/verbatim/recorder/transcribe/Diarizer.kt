package com.verbatim.recorder.transcribe

import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Lightweight on-device speaker grouping. Each speech chunk gets a small voice
 * fingerprint (median pitch, brightness, zero-crossing rate); chunks are then grouped
 * with average-linkage clustering. It's an approximation (no neural model), tuned to
 * separate clearly different voices such as two people in an interview.
 */
object Diarizer {
    data class Voice(val pitch: Float, val zcr: Float, val bright: Float, val voiced: Boolean)

    /** [pcm16k] is 16 kHz mono 16-bit samples for one chunk. */
    fun features(pcm16k: ShortArray): Voice {
        // Work at 8 kHz for pitch: plenty for 70–350 Hz voices, 4x cheaper
        val n8 = pcm16k.size / 2
        val x = FloatArray(n8) { (pcm16k[2 * it] + pcm16k[2 * it + 1]) / 2f }
        val win = 320 // 40 ms
        val minLag = 8000 / 350
        val maxLag = 8000 / 70
        val frames = (n8 - win - maxLag) / 160
        if (frames <= 0) return Voice(0f, 0f, 0f, false)
        val step = maxOf(1, frames / 60) // at most ~60 analysed frames per chunk
        val pitches = ArrayList<Float>()
        val zcrs = ArrayList<Float>()
        val brights = ArrayList<Float>()
        var f = 0
        while (f < frames) {
            val off = f * 160
            var energy = 0.0
            var diffEnergy = 0.0
            var crossings = 0
            for (i in 0 until win) {
                val v = x[off + i]
                energy += v * v
                if (i > 0) {
                    val d = v - x[off + i - 1]
                    diffEnergy += d * d
                    if ((v >= 0) != (x[off + i - 1] >= 0)) crossings++
                }
            }
            val rms = sqrt(energy / win)
            if (rms > 300) {
                var best = 0.0
                var bestLag = 0
                for (lag in minLag..maxLag) {
                    var c = 0.0
                    var e2 = 0.0
                    for (i in 0 until win) {
                        val a = x[off + i]
                        val b = x[off + i + lag]
                        c += a * b
                        e2 += b * b
                    }
                    val norm = c / (sqrt(energy * e2) + 1e-9)
                    if (norm > best) { best = norm; bestLag = lag }
                }
                if (best > 0.45 && bestLag > 0) pitches += 8000f / bestLag
                zcrs += crossings.toFloat() / win
                brights += (diffEnergy / (energy + 1e-9)).toFloat()
            }
            f += step
        }
        if (zcrs.isEmpty()) return Voice(0f, 0f, 0f, false)
        return Voice(median(pitches), median(zcrs), median(brights), pitches.size >= 3)
    }

    private fun median(v: List<Float>): Float = if (v.isEmpty()) 0f else v.sorted()[v.size / 2]

    /**
     * Returns a speaker index per chunk (0-based, in order of first appearance), or all -1
     * when everything sounds like one person.
     */
    fun cluster(voices: List<Voice>, durationsMs: List<Long>, maxSpeakers: Int = 6, threshold: Double = 1.15): List<Int> {
        val idx = voices.indices.filter { voices[it].voiced }
        if (idx.size < 2) return List(voices.size) { -1 }
        val vecs = idx.map { i -> doubleArrayOf(ln(voices[i].pitch.toDouble().coerceAtLeast(50.0)), voices[i].zcr.toDouble(), voices[i].bright.toDouble()) }
        // z-score each dimension; pitch weighted most (it separates voices best)
        val weights = doubleArrayOf(1.6, 0.6, 0.8)
        for (d in 0 until 3) {
            val mean = vecs.sumOf { it[d] } / vecs.size
            val sd = sqrt(vecs.sumOf { (it[d] - mean) * (it[d] - mean) } / vecs.size).coerceAtLeast(1e-6)
            // Small spread overall = probably one speaker: don't inflate noise into clusters
            val scale = if (d == 0 && sd < 0.06) 0.06 else sd
            vecs.forEach { it[d] = (it[d] - mean) / scale * weights[d] }
        }
        val clusters = idx.indices.map { mutableListOf(it) }.toMutableList()
        fun dist(a: List<Int>, b: List<Int>): Double {
            var s = 0.0
            for (i in a) for (j in b) {
                var d = 0.0
                for (k in 0 until 3) { val t = vecs[i][k] - vecs[j][k]; d += t * t }
                s += sqrt(d)
            }
            return s / (a.size * b.size)
        }
        while (clusters.size > 1) {
            var bi = 0; var bj = 1; var bd = Double.MAX_VALUE
            for (i in clusters.indices) for (j in i + 1 until clusters.size) {
                val d = dist(clusters[i], clusters[j])
                if (d < bd) { bd = d; bi = i; bj = j }
            }
            if (bd > threshold && clusters.size <= maxSpeakers) break
            clusters[bi].addAll(clusters[bj])
            clusters.removeAt(bj)
        }
        // Tiny clusters (a cough, one short word) are folded into the nearest big one
        val big = clusters.filter { c -> c.sumOf { durationsMs[idx[it]] } >= 4000 || c.size >= 3 }
        val final = if (big.size >= 2) big else listOf(clusters.flatten())
        if (final.size < 2) return List(voices.size) { -1 }
        val label = IntArray(voices.size) { -1 }
        for ((ci, c) in final.withIndex()) for (m in c) label[idx[m]] = ci
        for ((m, _) in idx.withIndex()) if (label[idx[m]] < 0) {
            label[idx[m]] = final.indices.minByOrNull { ci -> dist(listOf(m), final[ci]) } ?: 0
        }
        // Unvoiced/short chunks inherit the previous speaker
        for (i in voices.indices) if (label[i] < 0) label[i] = if (i > 0) label[i - 1] else -1
        for (i in voices.indices.reversed()) if (label[i] < 0 && i + 1 < voices.size) label[i] = label[i + 1]
        // Renumber by first appearance
        val order = LinkedHashMap<Int, Int>()
        return label.map { l -> if (l < 0) 0 else order.getOrPut(l) { order.size } }
    }
}
