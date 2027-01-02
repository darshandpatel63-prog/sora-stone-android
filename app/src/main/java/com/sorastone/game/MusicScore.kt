package com.sorastone.game

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The app's own game music, composed here and synthesized on the phone: no audio files, no
 * downloaded or copyrighted songs. Every theme has two layers of the same length that play
 * together: "music" (drums, bass, chords) and "song" (the tune), so each has its own switch.
 * Notes that ring past the end wrap round to the start, so the loop has no seam. Pure Kotlin.
 *
 * Tunes are written as text, one character per eighth note (16 = two bars): a hex digit is a
 * step of the theme's scale, '.' lets the note before it ring on, '-' is a rest.
 * Drum lines have 16 steps to the bar: 'x' hit, 'o' soft hit.
 */
object MusicScore {
    const val RATE = 22050
    private const val BARS = 16

    private enum class Voice { MARIMBA, SQUARE, SYNTH, FLUTE, VIBES, KOTO, BELL, EPIANO, HARP }
    private enum class Comp { STRUM, OFFBEAT, PAD, ARP, STAB }
    private enum class Low { BOUNCE, WALK, PUMP, HOLD, FOLK }

    private class Theme(
        val bpm: Float, val root: Int, val scale: IntArray,
        /** chord roots (scale steps) for verse bars and chorus bars */
        val verse: IntArray, val chorus: IntArray,
        val lead: Voice, val comp: Comp, val bass: Low,
        val kick: String, val snare: String, val hat: String, val perc: String,
        /** phrases A, A answered, chorus B, chorus answered */
        val tune: Array<String>,
        val swing: Float = 0f,
    )

    private val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val MINOR = intArrayOf(0, 2, 3, 5, 7, 8, 10)
    private val MIXO = intArrayOf(0, 2, 4, 5, 7, 9, 10)
    private val DORIAN = intArrayOf(0, 2, 3, 5, 7, 9, 10)
    private val PENTA = intArrayOf(0, 2, 4, 7, 9)
    private val KHAMAJ = intArrayOf(0, 2, 4, 5, 7, 9, 10)
    private val INSEN = intArrayOf(0, 2, 3, 7, 8)

    private const val NONE = "----------------"

    private val THEMES: Map<String, Theme> = mapOf(
        "home" to Theme(112f, 60, MAJOR, intArrayOf(0, 4, 5, 3), intArrayOf(3, 4, 2, 5), Voice.MARIMBA, Comp.OFFBEAT, Low.BOUNCE,
            "x-------x-x-----", "----x-------x---", "x-x-x-x-x-x-x-x-", NONE,
            arrayOf("4.24.7.54.2.1...", "4.24.7.89.7.4...", "7.789.7.5.57.5..", "9.879.b.a.97....")),
        "space" to Theme(70f, 57, MINOR, intArrayOf(0, 5, 2, 6), intArrayOf(3, 4, 5, 6), Voice.BELL, Comp.PAD, Low.HOLD,
            NONE, NONE, "--------o-------", NONE,
            arrayOf("4.......7...6...", "2.......4.......", "7...9...b.......", "9...7...4.......")),
        "board" to Theme(118f, 62, MAJOR, intArrayOf(0, 3, 4, 0), intArrayOf(5, 3, 0, 4), Voice.MARIMBA, Comp.OFFBEAT, Low.BOUNCE,
            "x---x---x---x---", "----x-------x---", "--x---x---x---x-", "----------o-o---",
            arrayOf("0-2-4-4-5-4-2...", "1-3-5-5-6-4-7...", "7.79.75.4.42.4..", "7.79.b97.9.87...")),
        "cards" to Theme(104f, 55, MIXO, intArrayOf(0, 6, 3, 0), intArrayOf(3, 3, 6, 4), Voice.EPIANO, Comp.STAB, Low.WALK,
            "x-----x---x-----", "----x--o----x--o", "x-xxx-x-x-xxx-x-", NONE,
            arrayOf("7-7-9-7.4-6-7...", "7-7-9-b.9-7-4...", "a.a9.7.9.97.6...", "a.ab.9.7.64.7..."), 0.16f),
        "mind" to Theme(84f, 57, DORIAN, intArrayOf(0, 3, 6, 0), intArrayOf(2, 6, 3, 4), Voice.HARP, Comp.ARP, Low.HOLD,
            "o---------------", NONE, "----o-------o---", NONE,
            arrayOf("4...2.3.4.......", "6...4.3.2.......", "7...9.7.6...4...", "9.b.9...7.......")),
        "puzzle" to Theme(96f, 65, PENTA, intArrayOf(0, 3, 4, 2), intArrayOf(3, 4, 0, 0), Voice.BELL, Comp.ARP, Low.BOUNCE,
            "x-------x-------", "------------o---", "--o---o---o---o-", NONE,
            arrayOf("2.4.5...4.2.4...", "2.4.5...7.5.4...", "7...5.7.8...7...", "5.4.2.4.5.......")),
        "carrom" to Theme(100f, 62, KHAMAJ, intArrayOf(0, 3, 0, 4), intArrayOf(3, 0, 6, 0), Voice.FLUTE, Comp.STRUM, Low.FOLK,
            "x--x----x-------", NONE, "----o-------o---", "--xx--x-x-xx--x-",
            arrayOf("4.45.4.2.24.....", "4.45.7.6.54.....", "7.78.9.87.65.4..", "9.a9.7.654.2.0..")),
        "pool" to Theme(92f, 53, DORIAN, intArrayOf(0, 3, 0, 4), intArrayOf(3, 6, 2, 4), Voice.VIBES, Comp.STAB, Low.WALK,
            "x-------x-------", "----o-------o---", "x---x-xxx---x-xx", NONE,
            arrayOf("7..9b.9.7...4...", "6..79.7.6...3...", "b..a9.7.a..97...", "9.7.6.4.7......."), 0.3f),
        "hockey" to Theme(134f, 52, MINOR, intArrayOf(0, 0, 5, 6), intArrayOf(3, 5, 6, 4), Voice.SQUARE, Comp.STAB, Low.PUMP,
            "x---x---x---x---", "----x-------x---", "--x---x---x---xx", NONE,
            arrayOf("77-7-9-7b.9.7...", "77-7-9-7a.9.6...", "b.b.a.9.7.9.a...", "e.b.9.7.9.b.e...")),
        "sumo" to Theme(116f, 50, INSEN, intArrayOf(0, 0, 2, 0), intArrayOf(3, 2, 4, 0), Voice.KOTO, Comp.PAD, Low.PUMP,
            "x-----x-x-------", "------------x-x-", "----o-------o---", "x--x--x-x-x-xxx-",
            arrayOf("5-5-7-5-3.2.0...", "5-5-7-8-7.5.3...", "a.8.7.5.8.7.5...", "a-a-8-7-5.7.5...")),
        "runner" to Theme(152f, 64, MAJOR, intArrayOf(0, 4, 5, 3), intArrayOf(3, 4, 0, 5), Voice.SQUARE, Comp.OFFBEAT, Low.PUMP,
            "x---x---x---x---", "----x-------x--x", "x-x-x-x-x-x-x-x-", NONE,
            arrayOf("0247-4-75.4.2...", "0247-9-7b.9.7...", "a.a9a.c.b.97....", "c.b9.7.9b.....7.")),
        "combat" to Theme(138f, 50, MINOR, intArrayOf(0, 5, 6, 4), intArrayOf(3, 5, 0, 6), Voice.SYNTH, Comp.STAB, Low.PUMP,
            "x-x---x-x-x---x-", "----x-------x---", "x-x-x-x-x-x-xxxx", "--------------oo",
            arrayOf("7...6.4.7...9.8.", "7...6.4.2...4...", "a.9.7...b.a.9...", "e...b...9.7.6...")),
        "sky" to Theme(126f, 67, MAJOR, intArrayOf(0, 2, 3, 4), intArrayOf(5, 3, 0, 4), Voice.FLUTE, Comp.ARP, Low.BOUNCE,
            "x-------x-----x-", "----o-------o---", "x-x-x-x-x-x-x-x-", NONE,
            arrayOf("4...7.9.8...5...", "4...7.9.b.......", "9.b.c...b.9.7...", "5.7.9...8.......")),
    )

    val TRACKS: List<String> get() = THEMES.keys.toList()

    class Layers(val music: ShortArray, val song: ShortArray)

    private const val TAU_STEPS = 4096
    private val SINE = FloatArray(TAU_STEPS) { sin(2.0 * PI * it / TAU_STEPS).toFloat() }
    private fun sn(cycles: Float): Float = SINE[(cycles * TAU_STEPS).toInt() and (TAU_STEPS - 1)]
    private fun hz(midi: Int): Float = 440f * 2f.pow((midi - 69) / 12f)

    private class Layer(length: Int) {
        val out = FloatArray(length)
        private var seed = 7
        fun noise(): Float {
            seed = seed * 1103515245 + 12345
            return ((seed shr 16) and 0x7fff) / 16384f - 1f
        }

        inline fun write(start: Int, seconds: Float, sample: (Float) -> Float) {
            var i = start % out.size
            val n = (seconds * RATE).toInt()
            val fade = RATE / 200
            for (k in 0 until n) {
                out[i] += sample(k.toFloat() / RATE) * min(1f, (n - k).toFloat() / fade)
                i++
                if (i == out.size) i = 0
            }
        }

        fun note(voice: Voice, at: Int, len: Float, midi: Int, amp: Float) {
            val f = hz(midi)
            fun hit(t: Float) = min(1f, t / 0.004f)
            fun hold(t: Float, ring: Float, attack: Float) = min(1f, t / attack) * min(1f, (ring - t) / 0.08f).coerceAtLeast(0f)
            when (voice) {
                Voice.MARIMBA -> write(at, 0.5f) { t ->
                    (sn(f * t) * exp(-7f * t) + 0.45f * sn(f * 3.98f * t) * exp(-22f * t)) * amp * hit(t)
                }
                Voice.SQUARE -> write(at, len + 0.04f) { t ->
                    val v = 1f + 0.005f * sn(6f * t) * min(1f, t * 3f)
                    (sn(f * v * t) + 0.33f * sn(3f * f * v * t) + 0.2f * sn(5f * f * v * t) + 0.12f * sn(7f * f * v * t)) *
                        amp * 0.72f * hold(t, len + 0.04f, 0.006f) * (0.65f + 0.35f * exp(-6f * t))
                }
                Voice.SYNTH -> write(at, len + 0.1f) { t ->
                    var v = 0f
                    for (d in floatArrayOf(0.996f, 1.004f)) {
                        val g = f * d * t
                        v += sn(g) + 0.5f * sn(2f * g) + 0.33f * sn(3f * g) + 0.25f * sn(4f * g) * exp(-3f * t)
                    }
                    v * amp * 0.42f * hold(t, len + 0.1f, 0.015f)
                }
                Voice.FLUTE -> write(at, len + 0.1f) { t ->
                    val v = 1f + 0.006f * sn(5.5f * t) * min(1f, t / 0.35f)
                    (sn(f * v * t) + 0.25f * sn(2f * f * v * t) + 0.08f * sn(3f * f * v * t) + 0.03f * noise()) *
                        amp * hold(t, len + 0.1f, 0.04f)
                }
                Voice.VIBES -> write(at, len + 0.5f) { t ->
                    (sn(f * t) + 0.22f * sn(4f * f * t) * exp(-6f * t)) * amp * exp(-2.4f * t) * hit(t) * (1f + 0.22f * sn(5f * t))
                }
                Voice.KOTO -> write(at, 0.8f) { t ->
                    val bend = 1f + 0.012f * exp(-30f * t)
                    val g = f * bend * t
                    (sn(g) + 0.6f * sn(2f * g) * exp(-6f * t) + 0.4f * sn(3f * g) * exp(-10f * t) + 0.25f * sn(5f * g) * exp(-18f * t)) *
                        amp * exp(-4.5f * t) * hit(t)
                }
                Voice.BELL -> write(at, 1.4f) { t ->
                    (sn(f * t) + 0.35f * sn(2.76f * f * t) * exp(-5f * t) + 0.15f * sn(5.4f * f * t) * exp(-9f * t)) *
                        amp * exp(-3f * t) * hit(t)
                }
                Voice.EPIANO -> write(at, len + 0.25f) { t ->
                    sn(f * t + 0.22f * exp(-4f * t) * sn(2f * f * t)) * amp * exp(-2.2f * t) * hit(t)
                }
                Voice.HARP -> write(at, 1.1f) { t ->
                    (sn(f * t) + 0.3f * sn(2f * f * t) * exp(-5f * t) + 0.12f * sn(3f * f * t) * exp(-8f * t)) *
                        amp * exp(-3.4f * t) * hit(t)
                }
            }
        }

        fun bass(at: Int, len: Float, midi: Int, amp: Float) {
            val f = hz(midi)
            write(at, len) { t ->
                (sn(f * t) + 0.35f * sn(2f * f * t) + 0.12f * sn(3f * f * t) * exp(-8f * t)) *
                    amp * exp(-2f * t) * min(1f, t / 0.006f)
            }
        }

        fun pad(at: Int, len: Float, midi: Int, amp: Float) {
            val f = hz(midi)
            write(at, len + 0.4f) { t ->
                (sn(f * t) + sn(f * 1.005f * t + 0.3f)) * amp * min(1f, t / 0.5f) * min(1f, (len + 0.4f - t) / 0.4f)
            }
        }

        fun kick(at: Int, amp: Float) {
            var phase = 0f
            write(at, 0.22f) { t ->
                phase += (48f + 110f * exp(-32f * t)) / RATE
                sn(phase) * amp * exp(-14f * t) * min(1f, t / 0.002f)
            }
        }

        fun snare(at: Int, amp: Float) {
            write(at, 0.18f) { t -> (noise() * 0.8f * exp(-24f * t) + sn(190f * t) * 0.6f * exp(-30f * t)) * amp }
        }

        fun hat(at: Int, amp: Float) {
            var last = 0f
            write(at, 0.06f) { t ->
                val n = noise()
                val high = n - last
                last = n
                high * amp * exp(-80f * t)
            }
        }

        /** Hand drum: dholak, taiko rim or wood block by pitch. */
        fun tom(at: Int, pitch: Float, amp: Float) {
            var phase = 0f
            write(at, 0.16f) { t ->
                phase += pitch * (1f + 0.45f * exp(-40f * t)) / RATE
                sn(phase) * amp * exp(-22f * t) * min(1f, t / 0.002f)
            }
        }
    }

    private fun degree(th: Theme, d: Int): Int {
        val n = th.scale.size
        val step = ((d % n) + n) % n
        return th.root + 12 * ((d - step) / n) + th.scale[step]
    }

    /** Both layers of a theme; unknown names get the home theme. */
    fun render(name: String): Layers {
        val th = THEMES[name] ?: THEMES.getValue("home")
        val beat = 60f / th.bpm
        val eighth = beat / 2f
        val length = (BARS * 4 * beat * RATE).toInt()
        val back = Layer(length)
        val tune = Layer(length)
        fun at(bar: Int, eighths: Float): Int {
            // swing pushes the off-beats late
            val late = if (eighths.toInt() % 2 == 1) th.swing * eighth else 0f
            return ((bar * 4 * beat + eighths * eighth + late) * RATE).toInt()
        }

        // 16 bars: verse, verse, chorus, verse — as a song goes
        val order = intArrayOf(0, 1, 0, 2, 2, 3, 0, 1)
        for (bar in 0 until BARS) {
            val chorus = bar in 6..11
            val root = (if (chorus) th.chorus else th.verse)[bar % 4]
            val chord = intArrayOf(degree(th, root), degree(th, root + 2), degree(th, root + 4))
            val bassNote = degree(th, root) - 24
            val fifth = degree(th, root + 4) - 24
            val open = bar >= 2 || th.bpm < 90f

            when (th.bass) {
                Low.BOUNCE -> for ((i, n) in intArrayOf(bassNote, fifth, bassNote, fifth).withIndex()) back.bass(at(bar, i * 2f), eighth * 1.6f, n, 0.20f)
                Low.WALK -> for ((i, d) in intArrayOf(root, root + 2, root + 4, root + 5).withIndex()) back.bass(at(bar, i * 2f), eighth * 1.9f, degree(th, d) - 24, 0.20f)
                Low.PUMP -> for (i in 0 until 8) back.bass(at(bar, i.toFloat()), eighth * 0.85f, if (i % 4 == 3) bassNote + 12 else bassNote, 0.17f)
                Low.HOLD -> back.bass(at(bar, 0f), beat * 3.8f, bassNote, 0.16f)
                Low.FOLK -> for ((p, n) in listOf(0f to bassNote, 3f to bassNote, 4f to fifth, 6f to bassNote)) back.bass(at(bar, p), eighth * 1.5f, n, 0.18f)
            }

            when (th.comp) {
                Comp.STRUM -> for (p in intArrayOf(0, 3, 4, 6)) for ((i, n) in chord.withIndex()) back.note(Voice.HARP, at(bar, p.toFloat()) + i * 220, eighth, n, 0.05f)
                Comp.OFFBEAT -> for (p in intArrayOf(1, 3, 5, 7)) for (n in chord) back.note(Voice.EPIANO, at(bar, p.toFloat()), eighth * 0.6f, n, 0.055f)
                Comp.PAD -> for (n in chord) back.pad(at(bar, 0f), beat * 4f, n - 12, 0.04f)
                Comp.ARP -> for (p in 0 until 8) back.note(Voice.HARP, at(bar, p.toFloat()), eighth, chord[intArrayOf(0, 1, 2, 1, 0, 2, 1, 2)[p]], 0.06f)
                Comp.STAB -> {
                    for (n in chord) back.note(Voice.EPIANO, at(bar, 0f), beat, n, 0.06f)
                    for (n in chord) back.note(Voice.EPIANO, at(bar, 3f), eighth, n, 0.045f)
                }
            }

            if (open) {
                for (s in 0 until 16) {
                    val when_ = at(bar, s / 2f)
                    fun force(c: Char) = if (c == 'x') 1f else if (c == 'o') 0.45f else 0f
                    force(th.kick[s]).let { if (it > 0f) back.kick(when_, 0.42f * it) }
                    force(th.snare[s]).let { if (it > 0f) back.snare(when_, 0.20f * it) }
                    force(th.hat[s]).let { if (it > 0f) back.hat(when_, 0.09f * it) }
                    force(th.perc[s]).let { if (it > 0f) back.tom(when_, if (s % 4 == 0) 130f else 260f, 0.20f * it) }
                }
                // a little fill leads into each new part
                if (bar % 8 == 5 && th.snare != NONE) for (s in 0 until 4) back.tom(at(bar, 6f + s / 2f), 240f - s * 40f, 0.18f)
            }

            // the tune: a two-bar phrase starts on every other bar
            if (bar % 2 == 0) {
                val phrase = th.tune[order[bar / 2]]
                var i = 0
                while (i < phrase.length) {
                    val c = phrase[i]
                    var j = i + 1
                    while (j < phrase.length && phrase[j] == '.') j++
                    val d = Character.digit(c, 16)
                    if (d >= 0) {
                        val midi = degree(th, d)
                        val len = (j - i) * eighth * 0.94f
                        tune.note(th.lead, at(bar, i.toFloat()), len, midi, 0.22f)
                        // the chorus is doubled an octave up, softly
                        if (chorus) tune.note(Voice.BELL, at(bar, i.toFloat()), len, midi + 12, 0.045f)
                    }
                    i = j
                }
            }
        }

        room(back.out, beat, 0.10f)
        room(tune.out, beat, 0.18f)
        // one gain for both, so their balance stays as composed; well under the sound effects
        var peak = 0.01f
        for (i in 0 until length) peak = maxOf(peak, abs(back.out[i]) + abs(tune.out[i]))
        val gain = 26000f / peak
        fun pcm(x: FloatArray) = ShortArray(length) { (x[it] * gain).toInt().coerceIn(-32767, 32767).toShort() }
        return Layers(pcm(back.out), pcm(tune.out))
    }

    /** Two short echoes, wrapped round the loop: gives the dry synth some room. */
    private fun room(x: FloatArray, beat: Float, amount: Float) {
        val dry = x.copyOf()
        val a = (beat * 0.75f * RATE).toInt()
        val b = (0.043f * RATE).toInt()
        val n = x.size
        for (i in 0 until n) x[i] += dry[(i - a + n) % n] * amount + dry[(i - b + n) % n] * amount * 1.3f
    }
}
