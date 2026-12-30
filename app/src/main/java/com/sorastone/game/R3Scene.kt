package com.sorastone.game

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * Turns the Rust run view into a list of 3D draws. The rules work in path coordinates
 * (distance, sideways, height); this file bends that path at junctions.
 */

const val R3_WHITE = 0xFFFFFF

class R3Draw(val mesh: String, val model: FloatArray, val color: Int, val alpha: Float, val emis: Float)

class R3Frame(
    val viewProj: FloatArray,
    val skyTop: Int,
    val skyBottom: Int,
    val fogNear: Float,
    val fogFar: Float,
    val sun: Float,
    val solid: List<R3Draw>,
    val glass: List<R3Draw>,
)

/** Colours of one hero skin. */
class R3Look(val vanara: Boolean, val body: Int, val accent: Int, val skin: Int, val legs: Int, val chudel: Boolean, val pet: String = "")

val R3_SKINS: Map<String, IntArray> = mapOf( // body, accent, skin, legs
    "h_explorer" to intArrayOf(0x2F8F6F, 0xF2B84B, 0xD99A6C, 0x4A3B2A),
    "h_road" to intArrayOf(0xE8473F, 0xFFFFFF, 0xC98A5E, 0x23272F),
    "h_sea" to intArrayOf(0x1E7FB8, 0x8FF3E0, 0xD99A6C, 0x12324A),
    "h_space" to intArrayOf(0xE9ECF5, 0x3DE0FF, 0xD99A6C, 0x9AA3BA),
    "h_surya" to intArrayOf(0xFFB300, 0xFF5A1F, 0xC98A5E, 0x7A1F1F),
    "v_forest" to intArrayOf(0x8A5A32, 0xE8473F, 0xE3B186, 0x6E4526),
    "v_snow" to intArrayOf(0xE8EEF6, 0x3D7BFF, 0xF0C4A8, 0xC3CDDC),
    "v_ember" to intArrayOf(0xB03A1E, 0xFFC93C, 0xE3B186, 0x7C2814),
    "v_lunar" to intArrayOf(0x7E86A8, 0x9DF7FF, 0xD9C3D9, 0x585F80),
    "v_suvarna" to intArrayOf(0xE9A800, 0xD7263D, 0xF3C9A0, 0xB57F00),
)

val R3_BIOME_COLORS = intArrayOf(0x2FA84F, 0x7C8798, 0xE2A24B, 0xBFE4FF, 0x2196C9, 0xA9ADC4, 0x8E7F72, 0x1FB5B0, 0x7A5CFF, 0x135E9E)
private fun wide(b: Int) = b == 2 || b == 4 || b == 5 || b == 7 || b == 9
private fun water(b: Int) = b == 4 || b == 7

private const val TURN_LEN = 14f

private fun JSONArray?.items(): List<JSONArray> = if (this == null) emptyList() else (0 until length()).map { getJSONArray(it) }
private fun JSONArray.f(i: Int) = getDouble(i).toFloat()

private fun mix(a: Int, b: Int, t: Float): Int {
    fun ch(s: Int) = (((a shr s) and 255) * (1f - t) + ((b shr s) and 255) * t).toInt().coerceIn(0, 255)
    return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

private fun hash(i: Int, k: Int): Float {
    var h = i * 374761393 + k * 668265263
    h = (h xor (h shr 13)) * 1274126177
    return ((h xor (h shr 16)) and 0x7fffffff) / 2147483647f
}

/** The bent path, sampled every 2 m around the hero. */
private class PathMap(val hero: Float, val turns: List<FloatArray>) {
    private val from = -14f
    private val n = 60
    private val px = FloatArray(n)
    private val pz = FloatArray(n)

    fun heading(s: Float): Float {
        var h = 0f
        for (t in turns) {
            val k = ((s - t[0]) / TURN_LEN).coerceIn(0f, 1f)
            h += t[1] * 1.5707964f * k * k * (3f - 2f * k)
        }
        return h
    }

    private val base = heading(hero)
    fun rel(s: Float) = heading(s) - base

    init {
        // integrate both ways from the hero (index 7 is offset 0)
        val zero = 7
        for (i in zero + 1 until n) {
            val h = rel(hero + from + (i - 0.5f) * 2f)
            px[i] = px[i - 1] + sin(h) * 2f
            pz[i] = pz[i - 1] - cos(h) * 2f
        }
        for (i in zero - 1 downTo 0) {
            val h = rel(hero + from + (i + 0.5f) * 2f)
            px[i] = px[i + 1] - sin(h) * 2f
            pz[i] = pz[i + 1] + cos(h) * 2f
        }
    }

    /** World placement of path point (s, x, y). */
    fun at(s: Float, x: Float, y: Float): FloatArray {
        val f = ((s - hero - from) / 2f).coerceIn(0f, n - 1.001f)
        val i = f.toInt()
        val t = f - i
        val h = rel(s)
        return M4.mul(
            M4.translate(px[i] * (1 - t) + px[i + 1] * t + cos(h) * x, y, pz[i] * (1 - t) + pz[i + 1] * t + sin(h) * x),
            M4.rotY(-h),
        )
    }
}

private class Draws {
    val solid = ArrayList<R3Draw>(400)
    val glass = ArrayList<R3Draw>(80)
    fun add(mesh: String, m: FloatArray, color: Int = R3_WHITE, emis: Float = 0f, alpha: Float = 1f) {
        (if (alpha < 1f) glass else solid).add(R3Draw(mesh, m, color, alpha, emis))
    }

    fun box(at: FloatArray, x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, color: Int, emis: Float = 0f, alpha: Float = 1f) =
        add("box", M4.mul(at, M4.mul(M4.translate(x, y, z), M4.scale(sx, sy, sz))), color, emis, alpha)

    fun ball(at: FloatArray, x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, color: Int, emis: Float = 0f, alpha: Float = 1f) =
        add("ball", M4.mul(at, M4.mul(M4.translate(x, y, z), M4.scale(sx, sy, sz))), color, emis, alpha)

    fun put(mesh: String, at: FloatArray, x: Float, y: Float, z: Float, s: Float = 1f, ry: Float = 0f, color: Int = R3_WHITE, emis: Float = 0f) =
        add(mesh, M4.mul(at, M4.mul(M4.translate(x, y, z), M4.mul(M4.rotY(ry), M4.scale(s, s, s)))), color, emis)
}

object R3Scene {
    // sky top, horizon (= fog) per biome, for day; dusk and night are blended from these
    private val SKY = arrayOf(
        intArrayOf(0x2E86D8, 0xBFEBD0), intArrayOf(0x3A8FE0, 0xD6ECFF), intArrayOf(0x3F8FD8, 0xFFE0AE),
        intArrayOf(0x5C8FC4, 0xE4F1FF), intArrayOf(0x2A7BC8, 0xBDEBF5), intArrayOf(0x02030A, 0x171B33),
        intArrayOf(0x3F74C0, 0xD8E6F5), intArrayOf(0x1E8FE0, 0xC9F4FF), intArrayOf(0x01010A, 0x241447), intArrayOf(0x032B55, 0x0E6F93),
    )
    private val GROUND = intArrayOf(0x7A5A36, 0x4A505C, 0xE0B46A, 0xEAF4FF, 0x1C79B0, 0x8D90A0, 0x8A7A68, 0x148FA8, 0x3B4058, 0xC9B07A)
    private val SIDE = intArrayOf(0x2F6B38, 0x6FA05A, 0xD29A52, 0xD5E6F7, 0x3F7F4A, 0x6D7084, 0x5E6A55, 0x0F7E99, 0x14162A, 0x9C8A5E)

    /** `v` is the run view from Rust; `chase` intro and camera shake are handled here. */
    fun build(v: JSONObject, look: R3Look, time: Float, aspect: Float, quality: Int, shake: Boolean, ghosts: List<FloatArray> = emptyList(), showcase: Boolean = false): R3Frame {
        val d = v.optDouble("d").toFloat()
        val hx = v.optDouble("x").toFloat()
        val hy = v.optDouble("y").toFloat()
        val biome = v.optInt("biome").coerceIn(0, 9)
        val weather = v.optInt("weather")
        val tod = v.optInt("tod")
        val pose = v.optString("pose", "run")
        val segs = v.optJSONArray("segs").items()
        val turns = segs.filter { it.getInt(3) != 0 }.map { floatArrayOf(it.f(1), it.getInt(3).toFloat()) }
        val path = PathMap(d, turns)
        val out = Draws()
        val far = floatArrayOf(58f, 78f, 92f)[quality.coerceIn(0, 2)]

        val ravines = v.optJSONArray("ravines")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
        fun inRavine(s: Float) = ravines.any { s > it.optDouble("from") && s < it.optDouble("to") }
        fun segAt(s: Float): JSONArray? = if (segs.isNotEmpty() && s < segs[0].f(0)) segs[0] else segs.firstOrNull { s >= it.f(0) && s < it.f(1) }

        // ---------------- ground and scenery
        var i = floor((d - 10f) / 4f).toInt()
        val last = floor((d + far) / 4f).toInt()
        while (i <= last) {
            val s = i * 4f + 2f
            val seg = segAt(s)
            i++
            if (seg == null) continue
            val idx = i - 1
            val b = seg.getInt(2)
            val at = path.at(s, 0f, 0f)
            val half = if (wide(b)) 4.8f else 3.1f
            if (inRavine(s)) {
                out.box(at, 0f, -9f, 0f, 26f, 0.2f, 4.6f, 0x0B1A12)
                if (idx % 2 == 0) { out.put("tree1", at, -7.5f, -8f, 0f, 1.4f); out.put("tree2", at, 7.8f, -8.5f, 1f, 1.4f) }
                continue
            }
            val water = water(b)
            val ground = if (idx % 2 == 0) GROUND[b] else mix(GROUND[b], 0x000000, 0.07f)
            out.box(at, 0f, if (water) -0.45f else -0.3f, 0f, half * 2, 0.6f, 4.5f, ground)
            out.box(at, -half - 7f, -0.55f, 0f, 14f, 0.6f, 4.6f, SIDE[b])
            out.box(at, half + 7f, -0.55f, 0f, 14f, 0.6f, 4.6f, SIDE[b])
            when (b) {
                1 -> { // kerbs and lane paint
                    for (sx in intArrayOf(-1, 1)) out.box(at, sx * half, 0.02f, 0f, 0.22f, 0.1f, 4.4f, 0xDAD6C8)
                    for (sx in intArrayOf(-1, 1)) out.box(at, sx * 0.9f, 0.01f, 0f, 0.09f, 0.02f, 1.7f, 0xF6E7A1, 0.3f)
                }
                4 -> for (k in 0..2) { // moving foam
                    val fx = (hash(idx, k) * 2f - 1f) * (half - 0.4f)
                    out.box(at, fx, -0.13f + sin(time * 2f + idx + k) * 0.03f, hash(idx, k + 5) * 4f - 2f, 0.7f, 0.02f, 0.1f, 0xD8F6FF, 0.6f)
                }
                3 -> out.box(at, sin(idx * 1.3f), 0.01f, 0f, 1.4f, 0.02f, 2.4f, 0xC4E6FF, 0.25f)
                5 -> if (idx % 3 == 0) out.ball(at, (hash(idx, 2) * 2f - 1f) * 3.5f, 0f, 0f, 1.1f, 0.08f, 1.1f, 0x6E7182)
                0 -> if (quality > 0) for (k in 0..1) out.ball(at, (hash(idx, k) * 2f - 1f) * 2.7f, 0f, hash(idx, k + 3) * 3f - 1.5f, 0.35f, 0.07f, 0.5f, 0x5E4427)
                6 -> if (quality > 0) out.ball(at, (hash(idx, 4) * 2f - 1f) * 2.6f, 0f, 0f, 0.5f, 0.12f, 0.6f, 0x6F6257)
                7 -> for (k in 0..2) out.box(at, (hash(idx, k) * 2f - 1f) * (half - 0.4f), -0.13f + sin(time * 2.4f + idx + k) * 0.05f, hash(idx, k + 5) * 4f - 2f, 1.1f, 0.02f, 0.14f, 0xE8FBFF, 0.7f)
                8 -> { for (sx in intArrayOf(-1, 1)) out.box(at, sx * half, 0.02f, 0f, 0.14f, 0.08f, 4.4f, 0x7A5CFF, 1f); if (idx % 2 == 0) out.box(at, 0f, 0.01f, 0f, half * 1.8f, 0.02f, 0.12f, 0x3DE0FF, 0.8f) }
                9 -> if (quality > 0) { out.ball(at, (hash(idx, 7) * 2f - 1f) * 3.8f, 0f, 0f, 0.3f, 0.14f, 0.3f, 0xF2D7B0)
                    val p = (time * 0.3f + hash(idx, 8)) % 1f
                    out.ball(at, (hash(idx, 9) * 2f - 1f) * 5f, p * 5f, 0f, 0.1f, 0.1f, 0.1f, 0xCFF4FF, 0.6f, 0.5f) }
                else -> {}
            }
            // scenery, fixed for a given tile so it never flickers
            for (side in intArrayOf(-1, 1)) {
                val k = if (side < 0) 11 else 29
                val r = hash(idx, k)
                val off = side * (half + 1.1f + hash(idx, k + 1) * 1.6f)
                val ry = hash(idx, k + 2) * 6.28f
                when (b) {
                    0 -> {
                        out.put("tree${(r * 2.99f).toInt()}", at, off + side * 0.6f, -0.2f, 0f, 0.85f + hash(idx, k + 3) * 0.4f, ry)
                        if (r > 0.45f) out.put("bush", at, side * (half + 0.4f), -0.2f, 1.6f, 1f, ry)
                        if (quality > 1) out.put("tree${(hash(idx, k + 4) * 2.99f).toInt()}", at, off + side * 4f, -0.3f, 2f, 1.3f, ry)
                    }
                    1 -> {
                        if (idx % 2 == 0) out.put("house${(r * 2.99f).toInt()}", at, off + side * 2.3f, -0.25f, 0f, 1f, -side * 1.5708f)
                        if (idx % 3 == 0) out.put("lamp", at, side * (half + 0.45f), 0f, 0f, 1f, if (side < 0) 0f else 3.14f)
                        if (r > 0.7f) out.put("bush", at, side * (half + 1f), -0.2f, 1.8f)
                    }
                    2 -> {
                        if (r > 0.45f) out.put("cactus", at, off, -0.2f, 0f, 0.8f + r * 0.5f, ry)
                        if (r < 0.2f) out.put("rock", at, off, -0.2f, 1f, 1.2f, ry, 0xF0C890)
                        if (idx % 7 == 0) out.put("mesa", at, side * (half + 11f), -0.6f, 0f, 1.3f + r, ry)
                    }
                    3 -> {
                        out.put("pine", at, off + side * 0.5f, -0.25f, 0f, 0.8f + r * 0.6f, ry)
                        if (r > 0.75f) out.put("ice", at, side * (half + 0.7f), -0.2f, 1.6f, 0.7f, ry)
                    }
                    4 -> {
                        if (r > 0.35f) out.put("tree${(r * 2.99f).toInt()}", at, off + side * 2f, -0.3f, 0f, 0.9f, ry)
                        out.put("rock", at, side * (half + 0.5f), -0.35f, 1.3f, 0.8f + r * 0.5f, ry)
                    }
                    6 -> {
                        out.put("rock", at, side * (half + 0.9f), -0.3f, 0f, 1.2f + r, ry)
                        if (r > 0.4f) out.put("pine", at, off + side * 1.5f, -0.3f, 1.4f, 0.7f + r * 0.4f, ry)
                        if (idx % 4 == 0) out.put("peak", at, side * (half + 9f + r * 5f), -0.8f, 0f, 1f + r, ry)
                    }
                    7 -> {
                        if (r > 0.7f) out.put("rock", at, side * (half + 1.2f), -0.4f, 0f, 1f + r, ry)
                        if (r > 0.82f) out.put("palm", at, side * (half + 1.3f), 0f, 0f, 1.1f, ry)
                        if (idx % 9 == 0 && side < 0) out.put("boat", at, off - 4f, -0.35f + sin(time * 1.5f + idx) * 0.08f, 0f, 1.2f, ry)
                    }
                    8 -> {
                        if (idx % 3 == 0) out.put("pylon", at, side * (half + 0.8f), -0.2f, 0f, 1f, if (side < 0) 0f else 3.14f)
                        if (r > 0.85f) out.ball(at, side * (half + 8f + r * 6f), 3f + hash(idx, k + 3) * 6f, 0f, 1.4f, 1.4f, 1.4f, if (idx % 2 == 0) 0xE07A5F else 0x6FA8DC, 0.5f)
                        if (r < 0.3f) out.put("dish", at, off + side * 2f, -0.3f, 0f, 0.8f, ry)
                    }
                    9 -> {
                        out.put("weed", at, off, -0.3f, hash(idx, k + 4) * 2f - 1f, 0.6f + r, ry)
                        if (r > 0.4f) out.put("coral", at, side * (half + 0.6f), -0.3f, 1.4f, 0.8f + r * 0.5f, ry)
                        if (r > 0.8f) out.put("fish", at, side * (half + 0.4f) + sin(time + idx) * 1.2f, 1.6f + hash(idx, k + 6) * 2.4f, 0f, 1f, if (side < 0) 0f else 3.14f)
                    }
                    else -> {
                        if (r > 0.6f) out.put("crater", at, off + side, -0.25f, 0f, 1f + r, ry)
                        if (idx % 6 == 0 && side < 0) out.put("dish", at, off - 2f, -0.25f, 0f, 1.2f, ry)
                        if (r < 0.3f) out.put("moonrock", at, off, -0.2f, 1f, 1.3f, ry)
                    }
                }
            }
        }

        // connector arch at every biome change, so the switch is always visible
        for (s in segs) {
            val start = s.f(0)
            if (start > 1f && start > d - 8f && start < d + far) {
                val at = path.at(start + 1f, 0f, 0f)
                val c = R3_BIOME_COLORS[s.getInt(2)]
                val half = if (wide(s.getInt(2))) 5.1f else 3.5f
                for (sx in intArrayOf(-1, 1)) { out.box(at, sx * half, 2.2f, 0f, 0.5f, 4.6f, 0.6f, 0x4B4F63); out.box(at, sx * half, 2.2f, 0.32f, 0.12f, 4.2f, 0.05f, c, 1f) }
                out.box(at, 0f, 4.6f, 0f, half * 2 + 0.5f, 0.45f, 0.6f, 0x4B4F63)
                out.box(at, 0f, 4.34f, 0.32f, half * 2 - 0.4f, 0.14f, 0.05f, c, 1f)
            }
        }

        // ---------------- junction: side roads and route signs
        val j = v.optJSONObject("junction")
        if (j != null) {
            val end = d + j.optDouble("dist").toFloat()
            val pick = j.optInt("pick")
            val base = path.at(end, 0f, 0f)
            for (e in j.optJSONArray("exits").items()) {
                val dir = e.getInt(0)
                val c = R3_BIOME_COLORS[e.getInt(1)]
                if (dir != pick) {
                    val arm = M4.mul(base, M4.rotY(-dir * 1.5708f))
                    for (k in 0..4) out.box(arm, 0f, -0.34f, -3f - k * 4f, 5f, 0.6f, 4.1f, mix(GROUND[e.getInt(1)], 0x000000, 0.1f))
                }
                val sx = dir * 2.1f
                val chosen = dir == pick
                out.box(base, sx, 3.3f, 0f, 1.5f, 0.8f, 0.12f, c, if (chosen) 1f else 0.25f)
                // arrow
                out.box(base, sx, 3.3f, 0.09f, 0.7f, 0.12f, 0.03f, 0xFFFFFF, 1f)
                if (dir == 0) out.box(base, sx, 3.3f, 0.09f, 0.12f, 0.6f, 0.03f, 0xFFFFFF, 1f)
                else out.box(base, sx + dir * 0.3f, 3.3f, 0.09f, 0.14f, 0.42f, 0.03f, 0xFFFFFF, 1f)
                if (e.getBoolean(2)) out.ball(base, sx, 4.0f + sin(time * 4f) * 0.08f, 0f, 0.35f, 0.45f, 0.35f, 0xFF5A1F, 1f)
                if (chosen) out.add("ring", M4.mul(base, M4.mul(M4.translate(sx, 3.3f, 0.1f), M4.scale(1.6f, 1.1f, 1f))), 0xFFE066, 1f)
            }
            out.box(base, 0f, 4.45f, 0f, 6.6f, 0.2f, 0.2f, 0x4B4F63)
            for (sx in intArrayOf(-1, 1)) out.box(base, sx * 3.3f, 2.2f, 0f, 0.2f, 4.6f, 0.2f, 0x4B4F63)
        }

        // ---------------- obstacles, platforms, branches, coins, power-ups
        for (o in v.optJSONArray("obs").items()) {
            val s = o.f(0)
            val b = segAt(s)?.getInt(2) ?: biome
            val at = path.at(s, o.f(1), 0f)
            val name = when (o.getInt(2)) {
                0 -> when (b) { 1 -> "barrier"; 3 -> "snowpile"; 2, 5, 6, 9 -> "moonrock"; 8 -> "barrier"; else -> "log" }
                1 -> when (b) { 1, 2 -> "gate"; 3 -> "icearch"; 5, 8 -> "laser"; 7, 9 -> "gate"; else -> "highbranch" }
                2, 4 -> when (b) { 1 -> "car"; 2, 6 -> "boulder"; 3 -> "icepillar"; 4, 7, 9 -> "rock"; 5, 8 -> "crate"; else -> "trunk" }
                else -> if (water(b)) "whirl" else "pit"
            }
            when {
                name == "whirl" -> out.put(name, at, 0f, -0.1f, 0f, 1f, -time * 4f)
                name == "rock" && (water(b) || b == 9) -> out.put(name, at, 0f, -0.2f, 0f, 1.35f)
                name == "boulder" && o.getInt(2) == 4 -> out.add(name, M4.mul(at, M4.mul(M4.translate(0f, 0.8f, 0f), M4.mul(M4.rotZ(time * 3f), M4.translate(0f, -0.8f, 0f)))))
                name == "moonrock" && b == 2 -> out.put(name, at, 0f, 0f, 0f, 1f, 0f, 0xF0C890)
                else -> out.put(name, at, 0f, 0f, 0f)
            }
        }
        for (p in v.optJSONArray("plats").items()) {
            val from = p.f(0)
            val to = p.f(1)
            val road = (segAt(from)?.getInt(2) ?: biome) == 1
            var s = from + 1f
            while (s < to) {
                val at = path.at(s, p.f(2), 0f)
                out.box(at, 0f, p.f(3) - 0.16f, 0f, 1.6f, 0.3f, 2.15f, if (road) 0xB4503C else 0x7A5230)
                if (!road) out.ball(at, 0.95f, p.f(3) - 0.2f, 0f, 0.6f, 0.4f, 0.8f, 0x2F8F46)
                out.box(at, -0.7f, p.f(3) / 2 - 0.2f, 0f, 0.14f, p.f(3) - 0.2f, 0.14f, 0x5B3D22)
                s += 2f
            }
        }
        for (rv in ravines) if (!rv.isNull("zip")) {
            val x = rv.optDouble("zip").toFloat()
            val from = rv.optDouble("from").toFloat()
            val to = rv.optDouble("to").toFloat()
            var s = from - 1f
            while (s < to + 1f) { out.box(path.at(s + 1f, x, 3.9f), 0f, 0f, 0f, 0.035f, 0.035f, 2.05f, 0xC9A24A, 0.3f); s += 2f }
            for (end in floatArrayOf(from - 1f, to + 1f)) {
                val at = path.at(end, x, 0f)
                for (sx in intArrayOf(-1, 1)) out.box(at, sx * 1.1f, 2f, 0f, 0.18f, 4.2f, 0.18f, 0x6B4A2B)
                out.box(at, 0f, 4.05f, 0f, 2.4f, 0.16f, 0.16f, 0x6B4A2B)
            }
        }
        val target = v.optJSONArray("target")
        for (rv in ravines) for (a in rv.optJSONArray("a").items()) {
            val weak = a.getBoolean(2)
            val at = path.at(a.f(0), a.f(1), 4.52f) // where the raised hands are
            val sway = if (weak) sin(time * 9f) * 0.03f else sin(time * 1.6f + a.f(0)) * 0.04f
            val m = M4.mul(at, M4.rotZ(sway))
            out.add("anchor", m, if (weak) 0xC0532F else 0x6B4A2B)
            out.add("leaves", m)
            if (target != null && abs(target.f(0) - a.f(0)) < 0.1f && abs(target.f(1) - a.f(1)) < 0.1f) {
                val p = 1.15f + sin(time * 10f) * 0.12f
                out.add("ring", M4.mul(at, M4.scale(p, p, p)), 0xFFE066, 1f)
            }
        }
        for (c in v.optJSONArray("coins").items()) out.put("coin", path.at(c.f(0), c.f(1), c.f(2)), 0f, 0f, 0f, 1f, time * 3.5f + c.f(0), R3_WHITE, 0.55f)
        for (p in v.optJSONArray("pows").items()) {
            val at = path.at(p.f(0), p.f(1), 1f + sin(time * 3f) * 0.12f)
            val name = arrayOf("p_magnet", "p_shield", "p_board", "p_double")[p.getInt(2).coerceIn(0, 3)]
            out.put(name, at, 0f, 0f, 0f, 1.25f, time * 2f, R3_WHITE, 0.45f)
            out.add("ring", M4.mul(at, M4.rotY(time)), 0xFFFFFF, 1f, 0.55f)
        }

        // ---------------- hero, pursuer, other players
        val heroAt = path.at(d, hx, hy)
        val floorAt = path.at(d, hx, 0f)
        val overRavine = inRavine(d)
        if (!overRavine && water(biome) && (pose == "swim" || pose == "dive")) {
            for (k in 0..1) {
                val p = (time * 1.4f + k * 0.5f) % 1f
                out.add("ring", M4.mul(floorAt, M4.mul(M4.translate(0f, -0.1f, 0f), M4.mul(M4.rotX(1.5708f), M4.scale(0.8f + p * 1.6f, 0.8f + p * 1.6f, 0.3f)))), 0xE8FBFF, 1f, 0.7f * (1f - p))
            }
        } else if (!overRavine) {
            val k = max(0.35f, 1f - hy * 0.25f)
            out.add("disc", M4.mul(floorAt, M4.mul(M4.translate(0f, 0.03f, 0f), M4.scale(1.0f * k, 1f, 1.0f * k))), 0x000000, 1f, 0.32f)
        }
        if (pose == "ride") {
            if (biome == 5 || biome == 8) { // rover
                out.box(heroAt, 0f, 0.18f, 0f, 1.3f, 0.24f, 1.7f, 0xC9CDD8)
                out.box(heroAt, 0f, 0.34f, -0.6f, 0.9f, 0.14f, 0.4f, 0x3DE0FF, 0.7f)
                for (sx in intArrayOf(-1, 1)) for (sz in intArrayOf(-1, 1)) out.add("disc", M4.mul(heroAt, M4.mul(M4.translate(sx * 0.72f, 0.14f, sz * 0.62f), M4.mul(M4.rotZ(1.5708f), M4.scale(0.46f, 9f, 0.46f)))), 0x23272F)
            } else {
                val ride = if (water(biome)) "raft" else "board"
                out.add(ride, M4.mul(heroAt, M4.translate(0f, 0.1f, 0f)), intArrayOf(0x8B5A2B, 0x8B5CFF, 0xE8A33D, 0x3DC8FF, 0xA9713F, 0xC9CDD8, 0xB4503C, 0x8B5A2B, 0x7A5CFF, 0xFFB43C)[biome])
            }
        }
        val blink = v.optDouble("safe") > 0.0 && v.optInt("mode_blink", 1) == 1 && (time * 12f).toInt() % 2 == 0 && pose != "hang" && pose != "swing"
        // on the menu the hero turns round to face the player
        if (!blink) hero(out, if (showcase) M4.mul(heroAt, M4.rotY(2.7f)) else heroAt, look, pose, time, biome)
        if (look.pet.isNotEmpty()) pet(out, if (showcase) path.at(d, hx + 0.2f, hy) else heroAt, look.pet, time)
        if (v.optDouble("shield") > 0.0) out.ball(heroAt, 0f, 0.95f, 0f, 1.7f, 2.2f, 1.7f, 0x3DC8FF, 1f, 0.22f)
        if (v.optDouble("magnet") > 0.0) out.add("ring", M4.mul(heroAt, M4.mul(M4.translate(0f, 1f, 0f), M4.mul(M4.rotY(time * 4f), M4.scale(1.5f, 1.5f, 1.5f)))), 0xFF3D5A, 1f)

        val chase = v.optDouble("chase").toFloat()
        val intro = if (v.optDouble("t", 9.0) < 3.0) (1f - v.optDouble("t").toFloat() / 3f) else 0f
        val near = max(chase, max(intro, if (v.optBoolean("over") && v.optString("cause") == "caught") 1.2f else 0f))
        if (near > 0.02f) {
            val back = 8.4f - 4.9f * min(1.2f, near)
            pursuer(out, path.at(d - back, hx * 0.6f + 0.95f, 0f), look.chudel, time)
        }
        for (g in ghosts) { // [distance, x]
            if (g[0] > d - 8f && g[0] < d + far) {
                val at = path.at(g[0], g[1], 0f)
                out.ball(at, 0f, 1.0f, 0f, 0.55f, 1.2f, 0.45f, 0x8FE9FF, 1f, 0.38f)
                out.ball(at, 0f, 1.85f, 0f, 0.45f, 0.45f, 0.45f, 0x8FE9FF, 1f, 0.38f)
            }
        }

        // ---------------- weather and dust
        val drops = if (quality == 0) 30 else 70
        if (weather == 1 && biome != 2 && biome != 5 && biome != 8 && biome != 9) {
            val snow = biome == 3
            for (k in 0 until drops) {
                val fall = (time * (if (snow) 0.25f else 1.3f) + hash(k, 3)) % 1f
                val x = hash(k, 1) * 12f - 6f + if (snow) sin(time + k) * 0.3f else 0f
                val m = M4.mul(M4.translate(x, 7f * (1f - fall), 3f - hash(k, 2) * 20f), M4.scale(if (snow) 0.07f else 0.018f, if (snow) 0.07f else 0.42f, if (snow) 0.07f else 0.018f))
                out.add("box", m, 0xEAF6FF, 1f, 0.7f)
            }
        }
        if ((pose == "run" || pose == "slide" || pose == "ride" || pose == "swim") && quality > 0) {
            for (k in 0..5) {
                val p = (time * 2.4f + k / 6f) % 1f
                val c = if (water(biome)) 0xE8FBFF else mix(GROUND[biome], 0xFFFFFF, 0.4f)
                out.ball(floorAt, (hash(k, 9) - 0.5f) * 0.9f, 0.08f + p * 0.35f, 0.25f + p * 1.8f, 0.16f * (1 - p), 0.16f * (1 - p), 0.16f * (1 - p), c, 0.4f, 0.6f)
            }
        }

        // ---------------- sky and camera
        var top = SKY[biome][0]
        var bottom = SKY[biome][1]
        var sun = 1f
        val outdoors = biome != 5 && biome != 8 && biome != 9
        if (outdoors) {
            if (tod == 1) { top = mix(top, 0x3B1F5C, 0.6f); bottom = mix(bottom, 0xFF8A4C, 0.7f); sun = 0.85f }
            if (tod == 2) { top = 0x060B24; bottom = 0x1E2E5A; sun = 0.5f }
            if (weather == 1 || weather == 2) { top = mix(top, 0x6C7686, 0.4f); bottom = mix(bottom, 0x9AA5B5, 0.4f); sun *= 0.85f }
        }
        val starry = biome == 5 || biome == 8 || (tod == 2 && outdoors)
        if (starry) for (k in 0 until 40) {
            val m = M4.mul(M4.translate((hash(k, 41) - 0.5f) * 70f, 7f + hash(k, 42) * 30f, -62f), M4.scale(0.16f, 0.16f, 0.16f))
            out.add("ball", m, 0xFFFFFF, 1f)
        }
        if (biome == 5) out.add("ball", M4.mul(M4.translate(10f, 15f, -60f), M4.scale(7f, 7f, 7f)), 0x3A86E8, 0.75f)
        else if (biome == 8) out.add("ball", M4.mul(M4.translate(12f, 13f, -60f), M4.scale(9f, 9f, 9f)), 0xE07A5F, 0.7f)
        else if (biome != 9) out.add("ball", M4.mul(M4.translate(-11f, if (tod == 1) 6f else 17f, -62f), M4.scale(4f, 4f, 4f)), if (tod == 2) 0xDDE6FF else if (tod == 1) 0xFFB35A else 0xFFF3B0, 1f)

        val jolt = if (shake && v.optDouble("chase") > 0.85) sin(time * 70f) * 0.12f else 0f
        val high = pose == "hang" || pose == "swing" || pose == "zip"
        // on a zipline look from above and to one side, so the cable does not cover the hero
        val zip = pose == "zip"
        val camY = 4.1f + hy * (if (high) 0.25f else 0.45f) + (if (zip) 1.3f else 0f)
        val camX = hx * 0.78f + jolt + (if (zip) (if (hx > 0f) -1.6f else 1.6f) else 0f)
        val view = if (showcase) M4.lookAt(0f, 2.4f, 6.4f, 0f, -0.3f, 0f) else M4.lookAt(camX, camY, 6.6f, (if (zip) hx else camX * 0.75f), 1.35f + hy * 0.45f, -6f)
        val proj = M4.perspective(if (aspect < 0.7f) 68f else 58f, aspect, 0.3f, 140f)
        val fogMul = if (weather == 2) 0.65f else 1f
        return R3Frame(M4.mul(proj, view), top, bottom, 30f * fogMul, far * fogMul, sun, out.solid, out.glass)
    }

    private fun limb(out: Draws, at: FloatArray, x: Float, y: Float, z: Float, a: Float, bend: Float, len: Float, thick: Float, color: Int, tip: Int) {
        val upper = M4.mul(at, M4.mul(M4.translate(x, y, z), M4.rotX(a)))
        out.add("limb", M4.mul(upper, M4.scale(thick, len, thick)), color)
        val lower = M4.mul(upper, M4.mul(M4.translate(0f, -len, 0f), M4.rotX(bend)))
        out.add("limb", M4.mul(lower, M4.scale(thick * 0.82f, len, thick * 0.82f)), color)
        out.ball(lower, 0f, -len, -0.04f, thick * 1.05f, thick * 0.8f, thick * 1.35f, tip)
    }

    /** Procedural rig: athletic human sprint biomechanics computed live from time. */
    private fun hero(out: Draws, at: FloatArray, k: R3Look, pose: String, time: Float, biome: Int) {
        val c = time * 13.8f
        val sc = sin(c)
        val cc = cos(c)
        // Natural athletic forward sprint lean (-X tilts top toward -Z forward) + dynamic knee drive
        var lean = -0.20f
        var crouch = 0f
        var legL = sc * 1.05f + 0.14f
        var legR = -sc * 1.05f + 0.14f
        var kneeL = -max(0f, -cc) * 1.55f - 0.18f
        var kneeR = -max(0f, cc) * 1.55f - 0.18f
        var armL = -sc * 1.02f + 0.15f
        var armR = sc * 1.02f + 0.15f
        var elbow = 1.45f
        var bob = abs(sc) * 0.095f
        var swayX = if (pose == "run") cc * 0.035f else 0f
        var root = at
        when (pose) {
            "jump" -> { lean = -0.14f; legL = 0.95f; legR = -0.25f; kneeL = -1.65f; kneeR = -1.05f; armL = 2.35f; armR = 2.0f; elbow = 0.55f; bob = 0f }
            "slide" -> { root = M4.mul(at, M4.mul(M4.translate(0f, 0.3f, 0.2f), M4.rotX(1.25f))); crouch = 0.62f; lean = 0f; legL = 0.25f; legR = 0.1f; kneeL = -0.2f; kneeR = -0.7f; armL = -0.5f; armR = -0.3f; bob = 0f }
            "zip" -> { lean = -0.08f; legL = 0.35f + sin(time * 3f) * 0.1f; legR = 0.1f; kneeL = -0.7f; kneeR = -0.5f; armL = 3.0f; armR = 3.0f; elbow = 0.12f; bob = 0f }
            "glide" -> { lean = -0.55f; legL = -0.35f; legR = -0.55f; kneeL = -0.3f; kneeR = -0.5f; armL = 1.7f; armR = 1.7f; elbow = 0.15f; bob = sin(time * 8f) * 0.03f }
            "vault" -> { root = M4.mul(at, M4.mul(M4.translate(0f, 0.2f, 0f), M4.rotZ(0.45f))); lean = -0.45f; legL = 1.5f; legR = 1.1f; kneeL = -1.7f; kneeR = -1.4f; armL = 0.9f; armR = 2.4f; elbow = 0.3f; bob = 0f }
            "hang", "swing" -> {
                val sw = if (pose == "hang") sin(time * 4.2f) * 0.45f else 0.6f
                root = M4.mul(at, M4.mul(M4.translate(0f, 1.6f, 0f), M4.mul(M4.rotX(sw), M4.translate(0f, -1.6f, 0f))))
                lean = 0f; legL = sw * 0.8f; legR = sw * 0.4f - 0.2f; kneeL = -0.6f; kneeR = -0.9f; armL = 3.05f; armR = if (pose == "hang") 3.05f else 1.9f; elbow = 0.1f; bob = 0f
            }
            "swim", "dive" -> {
                val down = if (pose == "dive") -0.6f else 0f
                root = M4.mul(at, M4.mul(M4.translate(0f, -0.92f + down, 0.3f), M4.rotX(-0.75f)))
                lean = 0f; legL = sin(c * 0.7f) * 0.4f; legR = -legL; kneeL = -0.3f; kneeR = -0.3f
                armL = (time * 6f) % 6.283f; armR = (time * 6f + 3.14f) % 6.283f; elbow = 0.2f; bob = sin(time * 3f) * 0.04f
            }
            "ride" -> { lean = -0.22f; crouch = 0.14f; legL = 0.55f; legR = -0.45f; kneeL = -0.9f; kneeR = -0.5f; armL = 0.5f; armR = -0.6f; elbow = 0.5f; bob = sin(time * 6f) * 0.03f }
            "fall" -> { lean = 0.45f; armL = 2.6f; armR = -1.2f; legL = -0.5f; legR = 0.8f; kneeL = -1.2f; kneeR = -0.6f; bob = 0f }
        }
        val v = k.vanara
        val hipY = 0.94f - crouch * 0.35f + bob
        // Counter-rotating shoulders and hips for realistic human sprint!
        val twist = if (pose == "run" || pose == "ride") sc * 0.18f else 0f
        val hipRoll = if (pose == "run") sc * 0.055f else 0f
        val body = M4.mul(root, M4.mul(M4.translate(swayX, hipY, 0f), M4.mul(M4.rotX(lean), M4.mul(M4.rotY(twist), M4.rotZ(-hipRoll)))))
        fun part(mesh: String, p: FloatArray, x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, color: Int, emis: Float = 0f) =
            out.add(mesh, M4.mul(p, M4.mul(M4.translate(x, y, z), M4.scale(sx, sy, sz))), color, emis)

        // Athletic V-taper torso & pelvis (no floating gap!)
        val wide = if (v) 0.72f else 0.58f
        part("torso", body, 0f, -0.02f, 0f, wide, 0.76f, wide * 0.84f, k.body)
        part("sball", body, 0f, 0.02f, 0f, 0.42f, 0.25f, 0.31f, k.legs) // pelvis
        part("sball", body, 0f, 0.11f, 0f, 0.44f, 0.075f, 0.33f, k.accent) // athletic belt/waistband
        for (s in intArrayOf(-1, 1)) part("sball", body, s * 0.26f, 0.63f, 0f, 0.19f, 0.19f, 0.19f, k.body) // sculpted deltoids
        part("slimb", body, 0f, 0.89f, -0.01f, 0.135f, 0.17f, 0.135f, k.skin) // neck

        // Realistic human head scale & stabilization looking forward down the track
        val head = M4.mul(body, M4.mul(M4.translate(0f, 0.99f, -0.015f), M4.mul(M4.rotX(-lean * 0.75f), M4.rotY(-twist * 0.55f))))
        part("head", head, 0f, 0f, 0f, 0.30f, 0.33f, 0.31f, if (v) k.body else k.skin)
        for (s in intArrayOf(-1, 1)) {
            part("sball", head, s * 0.145f, 0f, 0.01f, 0.048f, 0.09f, 0.06f, k.skin) // ears
            part("sball", head, s * 0.056f, 0.022f, -0.142f, 0.050f, 0.032f, 0.024f, 0xF6F4F0) // eyes
            part("sball", head, s * 0.056f, 0.022f, -0.155f, 0.024f, 0.024f, 0.014f, 0x24160E, 0.18f)
            part("box", head, s * 0.058f, 0.058f, -0.148f, 0.064f, 0.013f, 0.018f, 0x1E140F) // brows
        }
        part("sball", head, 0f, -0.025f, -0.155f, 0.040f, 0.068f, 0.056f, k.skin) // nose
        part("box", head, 0f, -0.082f, -0.135f, 0.068f, 0.014f, 0.016f, 0x9C4A42) // mouth
        if (v) {
            part("sball", head, 0f, -0.062f, -0.105f, 0.19f, 0.13f, 0.14f, k.skin) // muzzle
            part("box", head, 0f, -0.092f, -0.174f, 0.072f, 0.014f, 0.018f, 0x5A2A20)
            part("head", head, 0f, 0.098f, 0.022f, 0.32f, 0.16f, 0.32f, k.body)
            part("slimb", head, 0f, 0.168f, 0f, 0.37f, 0.038f, 0.37f, 0xFFD34D, 0.35f) // crown
            part("cone", head, 0f, 0.16f, -0.03f, 0.11f, 0.14f, 0.11f, 0xFFD34D, 0.35f)
        } else {
            // Swept athletic hair + headband
            part("head", head, 0f, 0.074f, 0.025f, 0.328f, 0.23f, 0.335f, 0x1E1410)
            part("sball", head, 0f, -0.01f, 0.105f, 0.26f, 0.22f, 0.15f, 0x1E1410)
            part("sball", head, 0f, 0.02f, 0.16f, 0.18f, 0.12f, 0.14f, 0x1E1410) // flowing back tuft
            part("slimb", head, 0f, 0.108f, 0f, 0.328f, 0.032f, 0.336f, k.accent) // headband
        }

        // Athletic arms with forearm wristbands
        val arm = if (v) 0.39f else 0.33f
        person(out, body, -0.32f, 0.62f, armL, elbow, arm, 0.145f, k.body, k.skin, k.skin, hand = true, band = k.accent)
        person(out, body, 0.32f, 0.62f, armR, elbow, arm, 0.145f, k.body, k.skin, k.skin, hand = true, band = k.accent)

        // Athletic legs with sculpted calves & running shoes
        val hips = M4.mul(root, M4.mul(M4.translate(swayX, hipY, 0f), M4.rotZ(hipRoll)))
        val shoe = if (v) k.skin else k.accent
        person(out, hips, -0.12f, 0f, legL, kneeL, 0.45f, 0.205f, k.legs, if (v) k.legs else k.skin, shoe, hand = false, band = k.accent)
        person(out, hips, 0.12f, 0f, legR, kneeR, 0.45f, 0.205f, k.legs, if (v) k.legs else k.skin, shoe, hand = false, band = k.accent)

        if (v) {
            var tail = M4.mul(hips, M4.mul(M4.translate(0f, 0.05f, 0.16f), M4.rotX(-2.0f)))
            for (s in 0..6) {
                out.add("slimb", M4.mul(tail, M4.scale(0.11f - s * 0.008f, 0.16f, 0.11f - s * 0.008f)), k.body)
                tail = M4.mul(tail, M4.mul(M4.translate(0f, -0.15f, 0f), M4.rotX(-0.25f + sin(time * 5f + s) * 0.16f)))
            }
        } else {
            part("sball", body, 0f, 0.45f, 0.19f, 0.30f, 0.38f, 0.16f, k.accent) // sleek runner pack
            for (s in intArrayOf(-1, 1)) part("box", body, s * 0.11f, 0.50f, 0.15f, 0.042f, 0.36f, 0.042f, 0x3D2A1C)
        }
        if (pose == "glide") for (s in intArrayOf(-1, 1)) {
            val flap = M4.mul(body, M4.mul(M4.translate(s * 0.2f, 0.72f, 0.24f), M4.rotZ(s * (0.1f + sin(time * 9f) * 0.05f))))
            for (i in 0..2) out.box(flap, s * (0.14f + i * 0.26f), -0.2f + i * 0.08f, i * 0.02f, 0.27f, 0.5f - i * 0.13f, 0.03f, mix(k.accent, 0xB03A1E, 0.3f + i * 0.2f), 0.1f)
        }
    }

    /** Arm or leg with sculpted joint, cuff/sock band, and hand or running sneaker at the end. */
    private fun person(out: Draws, at: FloatArray, x: Float, y: Float, a: Float, bend: Float, len: Float, thick: Float, upperColor: Int, lowerColor: Int, tip: Int, hand: Boolean, band: Int = 0) {
        val upper = M4.mul(at, M4.mul(M4.translate(x, y, 0f), M4.rotX(a)))
        out.add("slimb", M4.mul(upper, M4.scale(thick, len, thick)), upperColor)
        val lower = M4.mul(upper, M4.mul(M4.translate(0f, -len, 0f), M4.rotX(bend)))
        out.ball(lower, 0f, 0f, 0f, thick * 0.68f, thick * 0.68f, thick * 0.68f, upperColor)
        out.add("slimb", M4.mul(lower, M4.scale(thick * 0.76f, len, thick * 0.76f)), lowerColor)
        if (hand) {
            if (band != 0) out.add("slimb", M4.mul(lower, M4.mul(M4.translate(0f, -len * 0.76f, 0f), M4.scale(thick * 0.72f, 0.06f, thick * 0.72f))), band)
            out.add("sball", M4.mul(lower, M4.mul(M4.translate(0f, -len - 0.04f, 0f), M4.scale(thick * 0.55f, thick * 0.80f, thick * 0.72f))), tip)
            out.add("sball", M4.mul(lower, M4.mul(M4.translate(0f, -len - 0.015f, -thick * 0.34f), M4.scale(thick * 0.22f, thick * 0.45f, thick * 0.22f))), tip)
        } else {
            if (band != 0) out.add("slimb", M4.mul(lower, M4.mul(M4.translate(0f, -len * 0.80f, 0f), M4.scale(thick * 0.66f, 0.09f, thick * 0.66f))), 0xF4F7FF) // ankle sock
            out.add("shoe", M4.mul(lower, M4.mul(M4.translate(0f, -len + 0.01f, 0.01f), M4.scale(thick * 1.45f, thick * 1.45f, thick * 1.45f))), tip)
        }
    }

    private fun pet(out: Draws, hero: FloatArray, id: String, time: Float) {
        val at = M4.mul(hero, M4.translate(-0.95f + sin(time * 1.7f) * 0.15f, 1.75f + sin(time * 3f) * 0.14f, 0.25f))
        if (id == "pet_firefly") {
            out.ball(at, 0f, 0f, 0f, 0.14f, 0.14f, 0.14f, 0xFFF27A, 1f)
            out.ball(at, 0f, 0f, 0f, 0.4f, 0.4f, 0.4f, 0xFFF27A, 1f, 0.25f)
            return
        }
        val gold = id == "pet_garuda"
        val body = if (gold) 0xFFB300 else 0x2FBF5B
        out.ball(at, 0f, 0f, 0f, 0.26f, 0.24f, 0.4f, body)
        out.ball(at, 0f, 0.17f, -0.2f, 0.2f, 0.2f, 0.2f, if (gold) 0xFFF4D6 else body)
        out.ball(at, 0f, 0.15f, -0.32f, 0.07f, 0.07f, 0.12f, 0xFF5A1F)
        for (s in intArrayOf(-1, 1)) out.box(M4.mul(at, M4.rotZ(s * sin(time * 16f) * 0.7f)), s * 0.3f, 0.03f, 0f, 0.4f, 0.04f, 0.24f, if (gold) 0xD7263D else 0x1F8FCB)
        out.box(at, 0f, -0.02f, 0.32f, 0.1f, 0.04f, 0.3f, if (gold) 0xD7263D else 0x1F8FCB)
    }

    private fun pursuer(out: Draws, at: FloatArray, chudel: Boolean, time: Float) {
        val c = time * 11f
        if (chudel) {
            val body = M4.mul(at, M4.translate(0f, 0.4f + sin(time * 3f) * 0.15f, 0f))
            out.add("cone", M4.mul(body, M4.scale(1.2f, 1.7f, 0.9f)), 0x2A1240)
            out.ball(body, 0f, 1.75f, 0f, 0.55f, 0.6f, 0.55f, 0xB9C7B0)
            for (k in -3..3) out.add("limb", M4.mul(body, M4.mul(M4.translate(k * 0.09f, 2.0f, 0.12f), M4.mul(M4.rotX(-0.5f + sin(time * 4f + k) * 0.2f), M4.scale(0.11f, 1.1f, 0.11f)))), 0xD8D8E4)
            for (s in intArrayOf(-1, 1)) {
                out.ball(body, s * 0.12f, 1.82f, -0.26f, 0.09f, 0.09f, 0.06f, 0xFF2233, 1f)
                limb(out, body, s * 0.45f, 1.45f, 0f, 1.6f + sin(time * 5f + s) * 0.3f, 0.3f, 0.45f, 0.13f, 0x2A1240, 0xB9C7B0)
            }
        } else {
            val hips = M4.mul(at, M4.translate(0f, 1.0f + abs(sin(c)) * 0.1f, 0f))
            out.ball(hips, 0f, 0.45f, 0f, 0.9f, 1.05f, 0.6f, 0x4A2F22)
            out.box(hips, 0f, 0.5f, 0.3f, 0.75f, 1.0f, 0.1f, 0x6E1F1F)
            out.ball(hips, 0f, 1.2f, 0f, 0.52f, 0.52f, 0.52f, 0xC88A62)
            out.add("disc", M4.mul(hips, M4.mul(M4.translate(0f, 1.38f, 0f), M4.scale(1.0f, 4f, 1.0f))), 0x2A1C12)
            out.add("cone", M4.mul(hips, M4.mul(M4.translate(0f, 1.4f, 0f), M4.scale(0.55f, 0.45f, 0.55f))), 0x2A1C12)
            limb(out, hips, -0.55f, 0.8f, 0f, -sin(c) * 0.9f, 1.1f, 0.45f, 0.24f, 0x4A2F22, 0xC88A62)
            limb(out, hips, 0.55f, 0.8f, 0f, 2.2f, 0.5f, 0.45f, 0.24f, 0x4A2F22, 0xC88A62)
            out.add("ring", M4.mul(hips, M4.mul(M4.translate(0.6f, 1.75f, -0.5f), M4.scale(0.9f, 0.9f, 0.9f))), 0xD8C48A, 0.3f)
            limb(out, hips, -0.24f, 0f, 0f, sin(c) * 0.8f, -0.9f * max(0f, -cos(c)), 0.5f, 0.3f, 0x2B2119, 0x14100C)
            limb(out, hips, 0.24f, 0f, 0f, -sin(c) * 0.8f, -0.9f * max(0f, cos(c)), 0.5f, 0.3f, 0x2B2119, 0x14100C)
        }
    }
}
