package com.sorastone.game

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The app's own background music, composed here and synthesized on the phone: no audio files, no
 * downloaded or copyrighted songs. Every track is a loop; notes that ring past the end wrap round
 * to the start, so there is no seam. Pure Kotlin (no Android classes).
 */
object MusicScore {
    const val RATE = 22050
    val TRACKS = listOf("home", "space", "lounge", "action", "calm")

    private const val TAU = (2.0 * PI).toFloat()
    private val SINE = FloatArray(4096) { sin(2.0 * PI * it / 4096.0).toFloat() }
    private fun sn(cycles: Float): Float = SINE[(cycles * 4096f).toInt() and 4095]
    private fun hz(midi: Float): Float = 440f * 2f.pow((midi - 69f) / 12f)

    private class Loop(val bpm: Float, val beats: Int) {
        val out = FloatArray((beats * 60f / bpm * RATE).toInt())
        private var seed = 7
        fun at(beat: Float): Int = (beat * 60f / bpm * RATE).toInt()
        fun sec(beats: Float): Float = beats * 60f / bpm
        private fun noise(): Float {
            seed = seed * 1103515245 + 12345
            return ((seed shr 16) and 0x7fff) / 16384f - 1f
        }

        private inline fun write(beat: Float, seconds: Float, sample: (Float) -> Float) {
            var i = at(beat) % out.size
            val n = (seconds * RATE).toInt()
            for (k in 0 until n) {
                out[i] += sample(k.toFloat() / RATE)
                i++
                if (i == out.size) i = 0
            }
        }

        private fun env(t: Float, len: Float, attack: Float, release: Float): Float =
            min(1f, t / attack) * min(1f, (len - t) / release).coerceAtLeast(0f)

        /** Bamboo flute: a soft tone with vibrato that swells in, plus a little breath. */
        fun flute(beat: Float, beats: Float, midi: Float, amp: Float, glideFrom: Float = midi) {
            val len = sec(beats) + 0.12f
            var phase = 0f
            var breath = 0f
            val f = hz(midi)
            val f0 = hz(glideFrom)
            write(beat, len) { t ->
                val glide = min(1f, t / 0.09f)
                val vib = 1f + 0.006f * sn(t * 5.3f) * min(1f, t / 0.45f)
                phase += (f0 + (f - f0) * glide) * vib / RATE
                breath += (noise() - breath) * 0.22f
                (sn(phase) + 0.22f * sn(phase * 2f) + 0.07f * sn(phase * 3f) + 0.05f * breath) *
                    amp * env(t, len, 0.07f, 0.16f)
            }
        }

        /** Plucked string (santoor, guitar or synth pluck depending on the decay). */
        fun pluck(beat: Float, midi: Float, amp: Float, ring: Float = 0.9f, bright: Float = 0.35f) {
            val f = hz(midi)
            write(beat, ring) { t ->
                val d = exp(-5f * t / ring)
                (sn(f * t) + bright * d * sn(f * 2f * t) + bright * 0.5f * d * sn(f * 3.01f * t)) *
                    amp * d * min(1f, t / 0.004f)
            }
        }

        /** Soft wide chord that fades in and out. */
        fun pad(beat: Float, beats: Float, notes: IntArray, amp: Float) {
            val len = sec(beats) + 0.9f
            for (m in notes) {
                val f = hz(m.toFloat())
                write(beat, len) { t ->
                    (sn(f * t) + sn(f * 1.004f * t + 0.33f) + 0.12f * sn(f * 2f * t)) *
                        amp * env(t, len, 0.8f, 0.9f)
                }
            }
        }

        /** Tanpura: one long string with a slowly moving shimmer. */
        fun drone(beat: Float, midi: Float, amp: Float) {
            val f = hz(midi)
            val len = 3.2f
            write(beat, len) { t ->
                val sweep = 0.5f + 0.5f * sn(t * 0.55f)
                (sn(f * t) + 0.5f * sn(f * 2f * t) + 0.35f * sweep * sn(f * 3f * t) +
                    0.25f * (1f - sweep) * sn(f * 5f * t)) * amp * exp(-1.1f * t) * min(1f, t / 0.02f)
            }
        }

        fun bass(beat: Float, beats: Float, midi: Float, amp: Float) {
            val f = hz(midi)
            val len = sec(beats)
            write(beat, len) { t ->
                (sn(f * t) + 0.3f * sn(f * 2f * t)) * amp * env(t, len, 0.008f, 0.06f) * exp(-1.4f * t)
            }
        }

        /** Small bell for the space track. */
        fun bell(beat: Float, midi: Float, amp: Float) {
            val f = hz(midi)
            write(beat, 2.6f) { t ->
                (sn(f * t) + 0.4f * sn(f * 2.76f * t) * exp(-3f * t)) * amp * exp(-1.7f * t) * min(1f, t / 0.003f)
            }
        }

        /** Tabla / kick: a drum whose pitch falls quickly. */
        fun drum(beat: Float, from: Float, to: Float, amp: Float, ring: Float = 0.22f) {
            var phase = 0f
            write(beat, ring) { t ->
                phase += (to + (from - to) * exp(-28f * t)) / RATE
                sn(phase) * amp * exp(-4.5f * t / ring) * min(1f, t / 0.002f)
            }
        }

        fun hiss(beat: Float, amp: Float, ring: Float) {
            var last = 0f
            write(beat, ring) { t ->
                val n = noise()
                val high = n - last
                last = n
                high * amp * exp(-5f * t / ring)
            }
        }

        /** A few fading repeats, a dotted eighth apart, wrapped round the loop. */
        fun echo(gain: Float) {
            val d = at(0.75f)
            val dry = out.copyOf()
            for (i in out.indices) {
                out[i] += dry[(i - d + out.size) % out.size] * gain +
                    dry[((i - 2 * d) % out.size + out.size) % out.size] * gain * gain
            }
        }
    }

    /** Melody written as (beat, length, midi) triples. */
    private fun Loop.sing(amp: Float, line: FloatArray, shift: Float = 0f) {
        var prev = line[2]
        var i = 0
        while (i + 2 < line.size) {
            flute(line[i] + shift, line[i + 1], line[i + 2], amp, prev)
            prev = line[i + 2]
            i += 3
        }
    }

    /** "Saanjh": raga Bhupali (S R G P D) on flute over tanpura and soft tabla. */
    private fun home(): Loop {
        val l = Loop(84f, 32)
        for (bar in 0 until 8) {
            val b = bar * 4f
            l.drone(b, 50f, 0.055f)
            l.drone(b + 1f, 57f, 0.04f)
            l.drone(b + 2f, 57f, 0.04f)
            l.drone(b + 3f, 45f, 0.055f)
            // keherwa-like tabla
            l.drum(b, 150f, 98f, 0.20f, 0.35f)
            l.drum(b + 0.5f, 380f, 300f, 0.07f, 0.12f)
            l.drum(b + 1f, 380f, 300f, 0.10f, 0.12f)
            l.drum(b + 2f, 140f, 110f, 0.12f, 0.25f)
            l.drum(b + 2.5f, 380f, 300f, 0.07f, 0.12f)
            l.drum(b + 3f, 380f, 300f, 0.09f, 0.12f)
            l.drum(b + 3.5f, 380f, 300f, 0.06f, 0.10f)
        }
        // Sa = D (74), Re 76, Ga 78, Pa 81, Dha 83
        l.sing(0.15f, floatArrayOf(
            0f, 1f, 78f, 1f, 0.5f, 76f, 1.5f, 0.5f, 74f, 2f, 1.8f, 76f,
            4f, 0.5f, 78f, 4.5f, 0.5f, 81f, 5f, 1f, 83f, 6f, 1.8f, 81f,
            8f, 1f, 83f, 9f, 0.5f, 86f, 9.5f, 0.5f, 83f, 10f, 1f, 81f, 11f, 0.8f, 78f,
            12f, 0.5f, 81f, 12.5f, 0.5f, 78f, 13f, 1f, 76f, 14f, 1.8f, 74f,
            16f, 1.5f, 81f, 17.5f, 0.5f, 83f, 18f, 1.8f, 86f,
            20f, 0.5f, 88f, 20.5f, 0.5f, 86f, 21f, 1f, 83f, 22f, 1.8f, 81f,
            24f, 0.5f, 78f, 24.5f, 0.5f, 81f, 25f, 0.5f, 83f, 25.5f, 0.5f, 81f, 26f, 1f, 78f, 27f, 0.8f, 76f,
            28f, 0.5f, 74f, 28.5f, 0.5f, 76f, 29f, 0.5f, 71f, 29.5f, 0.5f, 69f, 30f, 1.8f, 74f,
        ))
        val santoor = intArrayOf(62, 69, 74, 69, 64, 69, 71, 69)
        for (k in 0 until 64) l.pluck(k * 0.5f, santoor[k % 8].toFloat(), 0.035f, 0.7f)
        l.echo(0.16f)
        return l
    }

    /** "Nakshatra": wide slow chords and far bells. */
    private fun space(): Loop {
        val l = Loop(60f, 32)
        val chords = arrayOf(
            intArrayOf(45, 52, 59, 64), intArrayOf(41, 48, 57, 64),
            intArrayOf(48, 55, 59, 64), intArrayOf(43, 50, 57, 62),
        )
        for ((i, ch) in chords.withIndex()) {
            l.pad(i * 8f, 8f, ch, 0.05f)
            l.bass(i * 8f, 7.5f, (ch[0] - 12).toFloat(), 0.09f)
        }
        val stars = floatArrayOf(
            1f, 88f, 2.5f, 83f, 5f, 81f, 9f, 84f, 10f, 88f, 13.5f, 81f,
            17f, 91f, 18.5f, 88f, 21f, 83f, 25f, 86f, 26f, 81f, 29f, 79f, 30.5f, 83f,
        )
        var i = 0
        while (i + 1 < stars.size) {
            l.bell(stars[i], stars[i + 1], 0.055f)
            i += 2
        }
        l.sing(0.06f, floatArrayOf(6f, 2f, 76f, 14f, 1.8f, 72f, 22f, 2f, 79f, 30f, 1.8f, 74f))
        l.echo(0.35f)
        return l
    }

    /** "Baithak": easy swing for the tables (carrom, pool, cards, board games). */
    private fun lounge(): Loop {
        val l = Loop(88f, 32)
        val chords = arrayOf(
            intArrayOf(57, 60, 64, 67), intArrayOf(55, 57, 60, 64), intArrayOf(53, 57, 60, 64), intArrayOf(55, 59, 62, 65),
        )
        val roots = intArrayOf(38, 45, 41, 43)
        for (bar in 0 until 8) {
            val b = bar * 4f
            val ch = chords[bar % 4]
            for (n in ch) {
                l.pluck(b, n.toFloat(), 0.042f, 1.5f, 0.2f)
                l.pluck(b + 2.66f, n.toFloat(), 0.03f, 0.9f, 0.2f)
            }
            l.bass(b, 1.4f, roots[bar % 4].toFloat(), 0.16f)
            l.bass(b + 2f, 1f, (roots[bar % 4] + 7).toFloat(), 0.11f)
            l.bass(b + 3.66f, 0.34f, (roots[bar % 4] + 5).toFloat(), 0.08f)
            l.drum(b, 120f, 55f, 0.16f)
            l.drum(b + 2.66f, 120f, 55f, 0.10f)
            l.hiss(b + 1f, 0.05f, 0.14f)
            l.hiss(b + 3f, 0.05f, 0.14f)
            for (k in 0 until 4) l.hiss(b + k + 0.66f, 0.018f, 0.05f)
        }
        val tune = floatArrayOf(
            0f, 76f, 0.66f, 79f, 1f, 81f, 2.66f, 79f, 4f, 76f, 5.66f, 72f, 8f, 69f, 8.66f, 72f, 9f, 76f, 10.66f, 74f, 12f, 71f, 13.66f, 74f,
            16f, 81f, 16.66f, 84f, 17f, 81f, 18.66f, 79f, 20f, 76f, 21.66f, 79f, 24f, 72f, 24.66f, 76f, 25f, 81f, 26.66f, 79f, 28f, 74f, 29.66f, 71f,
        )
        var i = 0
        while (i + 1 < tune.size) {
            l.pluck(tune[i], tune[i + 1], 0.085f, 1.1f)
            i += 2
        }
        l.echo(0.18f)
        return l
    }

    /** "Toofan": driving beat for the arcade games. */
    private fun action(): Loop {
        val l = Loop(128f, 32)
        val roots = intArrayOf(40, 40, 36, 38, 40, 40, 43, 38)
        for (bar in 0 until 8) {
            val b = bar * 4f
            val root = roots[bar]
            for (k in 0 until 4) {
                l.drum(b + k, 150f, 48f, 0.30f)
                l.hiss(b + k + 0.5f, 0.05f, 0.07f)
            }
            l.hiss(b + 1f, 0.11f, 0.16f)
            l.hiss(b + 3f, 0.11f, 0.16f)
            for (k in 0 until 8) l.bass(b + k * 0.5f, 0.42f, (root + if (k % 4 == 3) 12 else 0).toFloat(), 0.13f)
            val arp = intArrayOf(24, 31, 36, 31, 27, 31, 36, 39)
            for (k in 0 until 16) l.pluck(b + k * 0.25f, (root + arp[k % 8]).toFloat(), 0.032f, 0.18f, 0.6f)
        }
        val hook = floatArrayOf(
            0f, 76f, 0.75f, 79f, 1.5f, 83f, 3f, 81f, 8f, 79f, 8.75f, 76f, 9.5f, 72f, 11f, 74f,
            16f, 76f, 16.75f, 79f, 17.5f, 83f, 19f, 86f, 24f, 83f, 24.75f, 81f, 25.5f, 79f, 27f, 78f,
        )
        var i = 0
        while (i + 1 < hook.size) {
            l.pluck(hook[i], hook[i + 1], 0.09f, 0.7f, 0.5f)
            i += 2
        }
        l.echo(0.2f)
        return l
    }

    /** "Shanti": gentle plucks for the puzzles. */
    private fun calm(): Loop {
        val l = Loop(72f, 32)
        val chords = arrayOf(
            intArrayOf(48, 55, 64, 71), intArrayOf(45, 52, 60, 67), intArrayOf(41, 48, 57, 64), intArrayOf(43, 50, 59, 62),
        )
        for (bar in 0 until 8) {
            val b = bar * 4f
            val ch = chords[bar % 4]
            l.pad(b, 4f, intArrayOf(ch[1], ch[2]), 0.028f)
            l.bass(b, 3f, (ch[0] - 12).toFloat(), 0.10f)
            val order = intArrayOf(0, 1, 2, 3, 2, 1, 2, 1)
            for (k in 0 until 8) l.pluck(b + k * 0.5f, (ch[order[k]] + 12).toFloat(), 0.05f, 1.2f, 0.15f)
        }
        l.sing(0.055f, floatArrayOf(
            2f, 1.8f, 79f, 6f, 1.8f, 76f, 10f, 1.8f, 81f, 14f, 1.8f, 74f,
            18f, 1.8f, 84f, 22f, 1.8f, 79f, 26f, 1.8f, 76f, 30f, 1.8f, 79f,
        ))
        l.echo(0.25f)
        return l
    }

    fun render(track: String): ShortArray {
        val loop = when (track) {
            "space" -> space()
            "lounge" -> lounge()
            "action" -> action()
            "calm" -> calm()
            else -> home()
        }
        var peak = 0.01f
        for (v in loop.out) peak = maxOf(peak, kotlin.math.abs(v))
        // every track is brought to the same loudness, well under the sound effects
        val gain = 24000f / peak
        return ShortArray(loop.out.size) { (loop.out[it] * gain).toInt().toShort() }
    }
}
