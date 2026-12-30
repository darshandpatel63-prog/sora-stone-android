package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ============================================================================ look: themes / palettes / stickers / effects

class NmTheme(val name: String, val bg: Int, val bg2: Int, val panel: Int, val slot: Int, val text: Int, val muted: Int, val accent: Int)

private fun nc(s: String) = Color.parseColor(s)

val NM_THEMES = listOf(
    NmTheme("Midnight", nc("#0B1026"), nc("#17204A"), nc("#1B2550"), nc("#26316A"), nc("#F2F4FF"), nc("#8D97C9"), nc("#6C8CFF")),
    NmTheme("Sunset", nc("#2A0F2E"), nc("#5A1E3C"), nc("#4A1B38"), nc("#64294A"), nc("#FFF1E8"), nc("#D79BB0"), nc("#FF8A4C")),
    NmTheme("Aurora", nc("#041F24"), nc("#0A4A4A"), nc("#0B3A3E"), nc("#14565A"), nc("#E8FFFA"), nc("#7FC7BE"), nc("#3DF0C0")),
    NmTheme("Candy", nc("#FFE9F3"), nc("#FFD0E6"), nc("#FFC2DD"), nc("#FFDCEB"), nc("#5A1E3C"), nc("#A8638A"), nc("#FF4FA0")),
    NmTheme("Mono", nc("#000000"), nc("#111111"), nc("#1C1C1C"), nc("#2E2E2E"), nc("#FFFFFF"), nc("#B0B0B0"), nc("#FFFFFF")),
    NmTheme("Lava", nc("#1C0603"), nc("#4A0E06"), nc("#3A0F08"), nc("#591A0E"), nc("#FFEDE0"), nc("#D69A80"), nc("#FF5A1F"))
)
val NM_PALETTE_NAMES = listOf("Vivid", "Pastel", "Colour-blind")
val NM_STICKERS = listOf("", "⭐", "❤", "🍀", "🔥", "💎")
val NM_STICKER_NAMES = listOf("None", "Stars", "Hearts", "Clover", "Fire", "Gems")
val NM_EFFECT_NAMES = listOf("Burst", "Stars", "Shockwave", "Confetti")

private val OKABE = intArrayOf(nc("#E69F00"), nc("#56B4E9"), nc("#009E73"), nc("#F0E442"), nc("#0072B2"), nc("#D55E00"), nc("#CC79A7"), nc("#999999"))

fun hsv(h: Float, s: Float, v: Float): Int {
    val hh = ((h % 360f) + 360f) % 360f / 60f
    val i = floor(hh).toInt()
    val f = hh - i
    val p = v * (1f - s)
    val q = v * (1f - s * f)
    val t = v * (1f - s * (1f - f))
    val (r, g, b) = when (i % 6) { 0 -> Triple(v, t, p); 1 -> Triple(q, v, p); 2 -> Triple(p, v, t); 3 -> Triple(p, q, v); 4 -> Triple(t, p, v); else -> Triple(v, p, q) }
    return Color.rgb((r * 255f).toInt(), (g * 255f).toInt(), (b * 255f).toInt())
}

/** Deterministic colour for ANY value (no fixed table to run out of). Value text is always drawn too. */
fun nmTileColor(v: Long, palette: Int): Int {
    if (v <= 0L) return Color.TRANSPARENT
    val band = floor(ln(v.toDouble()) / ln(1.5)).toInt().coerceAtLeast(0)
    return when (palette) {
        1 -> hsv(band * 53f + 10f, 0.36f, 1.0f)
        2 -> {
            val base = OKABE[band % 8]
            val k = (band / 8) % 3
            if (k == 0) base else if (k == 1) Color.rgb((Color.red(base) * 0.7f).toInt(), (Color.green(base) * 0.7f).toInt(), (Color.blue(base) * 0.7f).toInt()) else Color.rgb(min(255, Color.red(base) + 60), min(255, Color.green(base) + 60), min(255, Color.blue(base) + 60))
        }
        else -> hsv(band * 53f + 10f, 0.72f, 0.95f)
    }
}

// ============================================================================ animation state

class NmFx(
    val kind: String,
    val start: Long,
    val before: LongArray,
    val beforeLabels: List<String>,
    val fallFrom: Map<Int, Int>, // to -> from
    val spawnDrop: Map<Int, Int>, // cell -> rows
    val removed: Set<Int>,
    val path: List<Int>,
    val anchor: Int,
    val size: Int,
    val effect: Int
) {
    val phase1 = when (kind) { "merge" -> 110L; "remove", "bomb" -> 150L; else -> 0L }
}

class NmUi {
    var fx: NmFx? = null
    var path = ArrayList<Int>()
    var fingerX = 0f
    var fingerY = 0f
    var busyUntil = 0L
    var overAt = 0L
    var confirm = 0 // 0 none, 1 restart game, 2 reset all progress
    var settings = false
    var bannerText = ""
    var bannerAt = 0L
    var shakeAt = 0L
    var shakeAmp = 0f
    val board = RectF()
    var cs = 0f
    var cols = 5
    var rows = 8

    fun animating(t: Long, hasHint: Boolean, over: Boolean): Boolean =
        path.isNotEmpty() || (fx != null && t - fx!!.start < 1200L) || t - bannerAt < 2000L || hasHint || (over && t - overAt < 900L)

    fun reset() {
        fx = null; path.clear(); busyUntil = 0L; overAt = 0L; confirm = 0; settings = false; bannerAt = 0L
    }
}

fun nmEase(p: Float): Float = 1f - (1f - p.coerceIn(0f, 1f)).let { it * it * it }

// ============================================================================ events

fun GameView.nmOnEvent(e: JSONObject, now: Long) {
    val gs = game.state.getJSONObject("nm")
    val st = gs.getJSONObject("settings")
    val reduced = st.getBoolean("reducedMotion") || this.reduced
    when (e.getString("t")) {
        "nm_fx" -> {
            val bj = e.getJSONArray("before")
            val before = LongArray(bj.length()) { bj.getLong(it) }
            val bl = e.getJSONArray("beforeLabels")
            val labels = (0 until bl.length()).map { bl.getString(it) }
            val ff = HashMap<Int, Int>()
            val fa = e.getJSONArray("falls")
            for (i in 0 until fa.length()) { val a = fa.getJSONArray(i); ff[a.getInt(1)] = a.getInt(0) }
            val sd = HashMap<Int, Int>()
            val sa = e.getJSONArray("spawns")
            for (i in 0 until sa.length()) { val a = sa.getJSONArray(i); sd[a.getInt(0)] = a.getInt(1) }
            val rm = HashSet<Int>()
            val ra = e.getJSONArray("removed")
            for (i in 0 until ra.length()) rm.add(ra.getInt(i))
            val ex = e.getJSONObject("extra")
            val pj = ex.optJSONArray("path")
            val path = if (pj == null) emptyList() else (0 until pj.length()).map { pj.getInt(it) }
            val kind = e.getString("kind")
            nm.fx = NmFx(kind, now, before, labels, ff, sd, rm, path, ex.optInt("anchor", -1), ex.optInt("size", 0), st.getInt("effect"))
            nm.path.clear()
            nm.busyUntil = now + if (reduced) 120L else 420L
            if (kind == "merge") {
                val size = ex.optInt("size", 0)
                if (size >= 6 && !reduced) { nm.shakeAt = now; nm.shakeAmp = min(8f, size * 0.9f) }
            }
        }
        "nm_newmax" -> { nm.bannerText = "👑 NEW MAX!  " + gs.getString("maxLabel"); nm.bannerAt = now }
        "nm_target" -> { nm.bannerText = "🎯 Target ${e.getString("label")} reached!"; nm.bannerAt = now }
        "nm_over" -> nm.overAt = now
    }
}

// ============================================================================ drawing

private fun GameView.nmTile(c: Canvas, th: NmTheme, palette: Int, sticker: Int, x: Float, y: Float, s: Float, v: Long, label: String, scale: Float, alpha: Float) {
    if (v <= 0L) return
    val cx = x + s / 2f
    val cy = y + s / 2f
    val sz = s * scale
    rect.set(cx - sz / 2f, cy - sz / 2f, cx + sz / 2f, cy + sz / 2f)
    val col = nmTileColor(v, palette)
    fillRR(c, RectF(rect).apply { offset(0f, sz * 0.04f) }, sz * 0.2f, al(Color.BLACK, 0.28f * alpha))
    fillRR(c, rect, sz * 0.2f, al(col, alpha))
    rect.set(rect.left + sz * 0.06f, rect.top + sz * 0.05f, rect.right - sz * 0.06f, rect.top + sz * 0.3f)
    fillRR(c, rect, sz * 0.12f, al(Color.WHITE, 0.16f * alpha))
    val fg = if (luminance(col) > 0.6f) nc("#20242F") else Color.WHITE
    val base = when (label.length) { 1, 2 -> 0.44f; 3 -> 0.36f; 4 -> 0.30f; else -> 0.25f }
    textC(c, label, cx, cy + sz * 0.02f, fit(label, sz * base, sz * 0.84f, true), al(fg, alpha), true)
    if (sticker > 0 && sticker < NM_STICKERS.size) textC(c, NM_STICKERS[sticker], x + s * 0.2f, y + s * 0.2f, s * 0.22f, al(Color.WHITE, 0.95f * alpha))
}

private fun GameView.nmBurst(c: Canvas, x: Float, y: Float, color: Int, age: Long, effect: Int, strength: Int, reduced: Boolean, cs: Float) {
    val dur = 650L
    if (age < 0 || age > dur) return
    val p = age / dur.toFloat()
    val fade = 1f - p
    if (reduced) {
        strokeRR(c, RectF(x - cs * 0.5f * (1f + p), y - cs * 0.5f * (1f + p), x + cs * 0.5f * (1f + p), y + cs * 0.5f * (1f + p)), cs, al(color, fade), 3f * u)
        return
    }
    val n = (8 + strength * 2).coerceAtMost(26)
    val rnd = java.util.Random(x.toLong() * 31 + y.toLong())
    when (effect) {
        1 -> for (i in 0 until n.coerceAtMost(14)) {
            val ang = rnd.nextFloat() * 6.2831f
            val d = cs * (0.3f + rnd.nextFloat() * 1.3f) * nmEase(p)
            textC(c, "⭐", x + cos(ang) * d, y + sin(ang) * d - p * cs * 0.3f, cs * 0.26f * (1f - p * 0.5f), al(Color.WHITE, fade))
        }
        2 -> {
            for (k in 0 until 2) {
                val pp = (p - k * 0.18f).coerceIn(0f, 1f)
                val r = cs * (0.4f + 1.9f * nmEase(pp))
                strokeRR(c, RectF(x - r, y - r, x + r, y + r), r, al(if (k == 0) color else Color.WHITE, (1f - pp) * 0.9f), (5f - 3f * pp) * u)
            }
            for (i in 0 until 8) { val ang = i * PI.toFloat() / 4f; val d = cs * 1.4f * nmEase(p); circle(c, x + cos(ang) * d, y + sin(ang) * d, 3.5f * u * fade, al(color, fade)) }
        }
        3 -> {
            val cols = intArrayOf(color, Color.WHITE, nc("#FFD54A"), nc("#4FC3F7"), nc("#F06292"))
            for (i in 0 until n) {
                val ang = rnd.nextFloat() * 6.2831f
                val sp = cs * (0.5f + rnd.nextFloat() * 1.4f)
                val px = x + cos(ang) * sp * nmEase(p)
                val py = y + sin(ang) * sp * nmEase(p) + p * p * cs * 1.2f
                fillP.shader = null
                fillP.color = al(cols[i % cols.size], fade)
                c.save(); c.rotate(p * 540f + i * 20f, px, py)
                c.drawRect(px - 4f * u, py - 2.4f * u, px + 4f * u, py + 2.4f * u, fillP)
                c.restore()
            }
        }
        else -> for (i in 0 until n) {
            val ang = rnd.nextFloat() * 6.2831f
            val d = cs * (0.3f + rnd.nextFloat() * 1.2f) * nmEase(p)
            val sz = (3f + rnd.nextFloat() * 4f) * u * (1f - p * 0.6f)
            circle(c, x + cos(ang) * d, y + sin(ang) * d, sz, al(if (i % 3 == 0) Color.WHITE else color, fade))
        }
    }
}

fun GameView.drawNm(c: Canvas) {
    val g = nm
    val gs = game.state.getJSONObject("nm")
    val st = gs.getJSONObject("settings")
    val th = NM_THEMES[st.getInt("theme").coerceIn(0, NM_THEMES.size - 1)]
    val palette = st.getInt("palette")
    val sticker = st.getInt("sticker")
    val red = reduced || st.getBoolean("reducedMotion")
    val over = gs.getBoolean("over")
    val cols = gs.getInt("cols")
    val rows = gs.getInt("rows")
    g.cols = cols; g.rows = rows
    val vals = gs.getJSONArray("board")
    val labels = gs.getJSONArray("labels")
    val tool = gs.getString("tool")
    val hintArr: JSONArray? = gs.optJSONArray("hint")
    if (over && g.overAt == 0L) g.overAt = t - 1000L
    if (!over) g.overAt = 0L

    // background
    fillP.color = Color.WHITE; fillP.colorFilter = null
    fillP.shader = android.graphics.LinearGradient(0f, 0f, 0f, h, th.bg2, th.bg, android.graphics.Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, w, h, fillP)
    fillP.shader = null
    val onPanel = th.text

    // header
    val back = RectF(10f * u, 8f * u, 52f * u, 50f * u)
    fillRR(c, back, 14f * u, th.panel)
    textC(c, "‹", back.centerX(), back.centerY() - 2f * u, 28f * u, onPanel, true)
    addHit(back) { exitNm() }
    textL(c, "Number Merge", 62f * u, 29f * u, fit("Number Merge", 21f * u, w - 140f * u, true), onPanel, true)
    val gear = RectF(w - 52f * u, 8f * u, w - 10f * u, 50f * u)
    fillRR(c, gear, 14f * u, th.panel)
    textC(c, "⚙", gear.centerX(), gear.centerY(), 20f * u, onPanel, true)
    addHit(gear) { g.settings = true }

    // HUD: target (with preview tile) | max | score
    val hudTop = 56f * u
    val hudH = 54f * u
    val gap = 8f * u
    val cw = (w - 24f * u - 2f * gap) / 3f
    val c1 = RectF(12f * u, hudTop, 12f * u + cw, hudTop + hudH)
    val c2 = RectF(c1.right + gap, hudTop, c1.right + gap + cw, hudTop + hudH)
    val c3 = RectF(c2.right + gap, hudTop, c2.right + gap + cw, hudTop + hudH)
    for (r in listOf(c1, c2, c3)) { fillRR(c, r, 14f * u, th.panel); strokeRR(c, r, 14f * u, al(th.accent, 0.35f), 1.2f * u) }
    // target card
    val target = gs.getLong("target")
    val maxTile = gs.getLong("maxTile")
    val tl = gs.getString("targetLabel")
    nmTile(c, th, palette, 0, c1.left + 6f * u, c1.top + 7f * u, 40f * u, target, tl, 1f, 1f)
    textL(c, "TARGET", c1.left + 50f * u, c1.top + 13f * u, 9.5f * u, th.muted, true)
    textL(c, tl, c1.left + 50f * u, c1.top + 29f * u, fit(tl, 16f * u, c1.width() - 56f * u, true), onPanel, true)
    progressBar(c, RectF(c1.left + 50f * u, c1.bottom - 12f * u, c1.right - 8f * u, c1.bottom - 7f * u), (maxTile.toFloat() / target.toFloat()).coerceIn(0f, 1f), th.accent)
    // max card
    textC(c, "👑 MAX", c2.centerX(), c2.top + 13f * u, 10f * u, th.muted, true)
    val ml = gs.getString("maxLabel")
    textC(c, ml, c2.centerX(), c2.top + 34f * u, fit(ml, 20f * u, c2.width() - 12f * u, true), onPanel, true)
    // score card
    textC(c, "SCORE", c3.centerX(), c3.top + 13f * u, 10f * u, th.muted, true)
    val sl = gs.getString("scoreLabel")
    textC(c, sl, c3.centerX(), c3.top + 34f * u, fit(sl, 20f * u, c3.width() - 12f * u, true), th.accent, true)

    // geometry
    val toolsH = 60f * u
    val toolsTop = h - toolsH - 8f * u
    val bTop = hudTop + hudH + 22f * u
    val availH = toolsTop - 10f * u - bTop
    val cs = min((w - 28f * u) / cols, availH / rows)
    g.cs = cs
    val bw = cs * cols
    val bh = cs * rows
    val bx = (w - bw) / 2f
    val by = bTop + (availH - bh) / 2f
    g.board.set(bx, by, bx + bw, by + bh)
    fun cx(i: Int) = bx + (i % cols) * cs
    fun cy(i: Int) = by + (i / cols) * cs

    // banner (target / new max)
    val ba = t - g.bannerAt
    if (g.bannerText.isNotEmpty() && ba in 0..1900L) {
        val k = if (ba < 200) ba / 200f else if (ba > 1600) (1900 - ba) / 300f else 1f
        textC(c, g.bannerText, w / 2f, hudTop + hudH + 11f * u, fit(g.bannerText, 14f * u, w - 24f * u, true), al(th.accent, k), true)
    }

    // shake
    val shaking = !red && t - g.shakeAt < 260L
    c.save()
    if (shaking) {
        val k = 1f - (t - g.shakeAt) / 260f
        c.translate(sin(t / 18.0).toFloat() * g.shakeAmp * u * k, cos(t / 23.0).toFloat() * g.shakeAmp * u * k * 0.7f)
    }

    // board panel + slots
    rect.set(bx - 6f * u, by - 6f * u, bx + bw + 6f * u, by + bh + 6f * u)
    fillRR(c, rect, 18f * u, th.panel)
    strokeRR(c, rect, 18f * u, al(th.accent, 0.4f), 1.5f * u)
    for (i in 0 until cols * rows) {
        rect.set(cx(i) + 2f * u, cy(i) + 2f * u, cx(i) + cs - 2f * u, cy(i) + cs - 2f * u)
        fillRR(c, rect, cs * 0.18f, th.slot)
    }

    // tiles
    val fx = g.fx
    val a = if (fx == null) 99999L else t - fx.start
    val animating = fx != null && !red && a < 700L
    val tile = cs - 4f * u
    c.save()
    c.clipRect(RectF(g.board).apply { inset(-6f * u, -6f * u) })
    if (animating && fx != null && a < fx.phase1) {
        // phase 1: pre-merge board, path tiles slide into the anchor / removed tiles shrink
        val k = nmEase(a / fx.phase1.toFloat())
        for (i in 0 until cols * rows) {
            val v = fx.before[i]
            if (v <= 0L) continue
            if (fx.kind == "merge" && fx.path.contains(i) && fx.anchor >= 0) {
                val x = cx(i) + (cx(fx.anchor) - cx(i)) * k
                val y = cy(i) + (cy(fx.anchor) - cy(i)) * k
                nmTile(c, th, palette, sticker, x + 2f * u, y + 2f * u, tile, v, fx.beforeLabels[i], 1f, 1f - 0.3f * k)
            } else if (fx.removed.contains(i)) {
                nmTile(c, th, palette, sticker, cx(i) + 2f * u, cy(i) + 2f * u, tile, v, fx.beforeLabels[i], 1f - k, 1f - k)
            } else nmTile(c, th, palette, sticker, cx(i) + 2f * u, cy(i) + 2f * u, tile, v, fx.beforeLabels[i], 1f, 1f)
        }
    } else {
        val t1 = fx?.phase1 ?: 0L
        for (i in 0 until cols * rows) {
            val v = vals.getLong(i)
            if (v <= 0L) continue
            var x = cx(i)
            var y = cy(i)
            var sc = 1f
            var al0 = 1f
            if (animating && fx != null) {
                val p = ((a - t1) / 280f).coerceIn(0f, 1f)
                val drop = fx.spawnDrop[i]
                val from = fx.fallFrom[i]
                if (drop != null) {
                    y -= drop * cs * (1f - nmEase(p)); al0 = 0.3f + 0.7f * p
                } else if (from != null) {
                    x = cx(from) + (cx(i) - cx(from)) * nmEase(p)
                    y = cy(from) + (cy(i) - cy(from)) * nmEase(p)
                } else if (i == fx.anchor && fx.kind == "merge") {
                    val pp = ((a - t1) / 240f).coerceIn(0f, 1f)
                    sc = 0.6f + 0.58f * sin(PI.toFloat() * pp * 0.9f).coerceAtLeast(0f) + 0.4f * pp
                    sc = sc.coerceAtMost(1.18f)
                } else if (fx.kind == "shuffle" || fx.kind == "undo") {
                    sc = 0.8f + 0.2f * nmEase(a / 220f)
                }
            }
            nmTile(c, th, palette, sticker, x + 2f * u, y + 2f * u, tile, v, labels.getString(i), sc, al0)
        }
    }
    c.restore()

    // particles
    if (fx != null && a < 800L) {
        if (fx.kind == "merge" && fx.anchor >= 0) {
            val color = nmTileColor(vals.getLong(fx.anchor), palette)
            nmBurst(c, cx(fx.anchor) + cs / 2f, cy(fx.anchor) + cs / 2f, color, a - 60L, fx.effect, fx.size, red, cs)
        } else if (fx.kind == "remove" || fx.kind == "bomb") {
            for (i in fx.removed) nmBurst(c, cx(i) + cs / 2f, cy(i) + cs / 2f, nmTileColor(fx.before[i], palette), a, fx.effect, 2, red, cs)
        }
        // combo callout
        if (fx.kind == "merge" && a < 950L) {
            val p = a / 950f
            val txt = "COMBO ×${fx.size}"
            val pop = if (a < 160L) 0.7f + 0.3f * (a / 160f) else 1f
            val colr = hsv(40f + fx.size * 22f, 0.8f, 1f)
            val fade = if (p > 0.7f) (1f - p) / 0.3f else 1f
            textC(c, txt, w / 2f, by + bh * 0.42f - p * 30f * u, fit(txt, (24f + fx.size * 1.6f) * u * pop, w - 30f * u, true), al(Color.BLACK, 0.4f * fade), true)
            textC(c, txt, w / 2f, by + bh * 0.42f - p * 30f * u - 2f * u, fit(txt, (24f + fx.size * 1.6f) * u * pop, w - 30f * u, true), al(colr, fade), true)
        }
    }

    // hint
    if (hintArr != null && hintArr.length() >= 2 && !animating) {
        val pulse = 0.5f + 0.4f * sin(t / 200.0).toFloat()
        for (k in 0 until hintArr.length()) {
            val i = hintArr.getInt(k)
            rect.set(cx(i) + 1f * u, cy(i) + 1f * u, cx(i) + cs - 1f * u, cy(i) + cs - 1f * u)
            strokeRR(c, rect, cs * 0.2f, al(Color.WHITE, pulse), 3f * u)
        }
    }

    // live traced path
    if (g.path.isNotEmpty()) {
        strokeP.color = al(th.accent, 0.9f)
        strokeP.strokeWidth = cs * 0.16f
        for (k in 1 until g.path.size) {
            val p0 = g.path[k - 1]; val p1 = g.path[k]
            c.drawLine(cx(p0) + cs / 2f, cy(p0) + cs / 2f, cx(p1) + cs / 2f, cy(p1) + cs / 2f, strokeP)
        }
        for (i in g.path) {
            rect.set(cx(i) + 1f * u, cy(i) + 1f * u, cx(i) + cs - 1f * u, cy(i) + cs - 1f * u)
            strokeRR(c, rect, cs * 0.2f, Color.WHITE, 3.2f * u)
        }
        val last = g.path.last()
        if (g.path.size >= 2) {
            val bx2 = cx(last) + cs / 2f
            val by2 = cy(last) - cs * 0.05f
            circle(c, bx2, by2, cs * 0.24f, th.accent)
            textC(c, "×${g.path.size}", bx2, by2, cs * 0.24f, if (luminance(th.accent) > 0.6f) Color.BLACK else Color.WHITE, true)
        }
    }
    c.restore()

    // swap selection markers
    val selArr = gs.optJSONArray("sel")
    if (selArr != null) for (k in 0 until selArr.length()) {
        val i = selArr.getInt(k)
        rect.set(cx(i) + 1f * u, cy(i) + 1f * u, cx(i) + cs - 1f * u, cy(i) + cs - 1f * u)
        strokeRR(c, rect, cs * 0.2f, Color.WHITE, 3.6f * u)
        circle(c, cx(i) + cs * 0.82f, cy(i) + cs * 0.18f, cs * 0.17f, th.accent)
        textC(c, (k + 1).toString(), cx(i) + cs * 0.82f, cy(i) + cs * 0.18f, cs * 0.2f, if (luminance(th.accent) > 0.6f) Color.BLACK else Color.WHITE, true)
    }

    // armed tool hint
    if (tool.isNotEmpty()) {
        val msg = when (tool) {
            "bomb" -> "💣 Tap a tile — blasts a 3×3 area"
            "swap2" -> "⇄ Tap two touching tiles to swap them"
            "swap4" -> "✣ Tap 4 tiles anywhere: 1↔2 and 3↔4 swap"
            else -> "🔨 Tap a tile to remove it"
        }
        textC(c, msg, w / 2f, bTop - 10f * u, fit(msg, 13f * u, w - 24f * u, true), th.accent, true)
    }

    // tools row
    val ch = gs.getJSONObject("charges")
    class Tl(val icon: String, val label: String, val n: Int, val enabled: Boolean, val armed: Boolean, val tap: () -> Unit)
    val tls = listOf(
        Tl("↶", "Undo", ch.getInt("undo"), gs.getBoolean("canUndo") && !over, false) { cmd("nm_undo") },
        Tl("💡", "Hint", ch.getInt("hint"), !over, false) { cmd("nm_hint") },
        Tl("🔀", "Shuffle", ch.getInt("shuffle"), true, false) { cmd("nm_shuffle") },
        Tl("🔨", "Remove", ch.getInt("remove"), !over, tool == "remove") { cmd("nm_tool", args("kind" to "remove")) },
        Tl("💣", "Bomb", ch.getInt("bomb"), !over, tool == "bomb") { cmd("nm_tool", args("kind" to "bomb")) },
        Tl("⇄", "Swap", ch.getInt("swap2"), !over, tool == "swap2") { cmd("nm_tool", args("kind" to "swap2")) },
        Tl("✣", "Swap 4", ch.getInt("swap4"), !over, tool == "swap4") { cmd("nm_tool", args("kind" to "swap4")) }
    )
    val tgap = 5f * u
    val tw = (w - 24f * u - tgap * 6f) / 7f
    for ((k, tt) in tls.withIndex()) {
        val r = RectF(12f * u + k * (tw + tgap), toolsTop, 12f * u + k * (tw + tgap) + tw, toolsTop + toolsH)
        fillRR(c, r, 14f * u, if (tt.armed) th.accent else th.panel)
        strokeRR(c, r, 14f * u, al(th.accent, 0.4f), 1.2f * u)
        val fg = if (tt.armed) (if (luminance(th.accent) > 0.6f) Color.BLACK else Color.WHITE) else onPanel
        textC(c, tt.icon, r.centerX(), r.top + toolsH * 0.38f, 19f * u, al(fg, if (tt.enabled) 1f else 0.4f), true)
        textC(c, tt.label, r.centerX(), r.bottom - 11f * u, fit(tt.label, 9.5f * u, tw - 2f * u, true), al(fg, if (tt.enabled) 0.9f else 0.4f), true)
        if (tt.enabled) {
            val isAd = tt.n <= 0
            circle(c, r.right - 9f * u, r.top + 9f * u, 8f * u, if (isAd) nc("#E5484D") else th.accent)
            val b = if (isAd) "AD" else tt.n.toString()
            textC(c, b, r.right - 9f * u, r.top + 9f * u, fit(b, 8f * u, 13f * u, true), if (isAd || luminance(th.accent) <= 0.6f) Color.WHITE else Color.BLACK, true)
            addHit(r, tt.tap)
        }
    }

    // overlays
    if (adPurpose != null) return
    drawNmOverlays(c, th, gs, st, over)
}

private fun GameView.drawNmOverlays(c: Canvas, th: NmTheme, gs: JSONObject, st: JSONObject, over: Boolean) {
    val g = nm
    val cardBg = if (luminance(th.bg) > 0.5f) Color.WHITE else th.panel
    val fg = th.text
    val onAcc = if (luminance(th.accent) > 0.6f) Color.BLACK else Color.WHITE
    fun dim() { fillRR(c, RectF(0f, 0f, w, h), 0f, Color.argb(175, 0, 0, 0)) }
    fun card(top: Float, height: Float): RectF {
        val r = RectF(22f * u, top, w - 22f * u, top + height)
        fillRR(c, r, 24f * u, cardBg); strokeRR(c, r, 24f * u, th.accent, 2f * u)
        return r
    }
    if (g.confirm != 0) {
        hits.clear(); dim()
        val r = card(h * 0.3f, 230f * u)
        val title = if (g.confirm == 1) "Restart the game?" else "Reset ALL progress?"
        val sub = if (g.confirm == 1) "New board from the beginning. Your records are kept." else "Erases records, targets and best values too."
        textC(c, title, r.centerX(), r.top + 40f * u, fit(title, 22f * u, r.width() - 24f * u, true), fg, true)
        textC(c, sub, r.centerX(), r.top + 74f * u, fit(sub, 12.5f * u, r.width() - 24f * u), al(fg, 0.7f))
        val mode = g.confirm
        button(c, RectF(r.left + 24f * u, r.top + 106f * u, r.right - 24f * u, r.top + 156f * u), "Yes, restart", th.accent, onAcc, true, 16f * u) {
            g.reset(); cmd(if (mode == 1) "nm_new" else "nm_reset_all")
        }
        button(c, RectF(r.left + 24f * u, r.top + 164f * u, r.right - 24f * u, r.top + 208f * u), "Cancel", al(fg, 0.12f), fg, true, 14f * u) { g.confirm = 0 }
    } else if (g.settings) {
        drawNmSettings(c, th, st, cardBg)
    } else if (over && t - g.overAt >= 600L) {
        hits.clear(); dim()
        val r = card(h * 0.16f, 400f * u)
        textC(c, "No more groups!", r.centerX(), r.top + 40f * u, fit("No more groups!", 24f * u, r.width() - 24f * u, true), fg, true)
        textC(c, gs.getString("scoreLabel"), r.centerX(), r.top + 92f * u, fit(gs.getString("scoreLabel"), 44f * u, r.width() - 24f * u, true), th.accent, true)
        textC(c, "SCORE", r.centerX(), r.top + 120f * u, 11f * u, al(fg, 0.6f), true)
        textL(c, "Highest tile", r.left + 28f * u, r.top + 152f * u, 14f * u, al(fg, 0.65f))
        textR(c, gs.getString("maxLabel"), r.right - 28f * u, r.top + 152f * u, 16f * u, fg, true)
        textL(c, "Best ever", r.left + 28f * u, r.top + 180f * u, 14f * u, al(fg, 0.65f))
        textR(c, gs.getString("bestMaxLabel"), r.right - 28f * u, r.top + 180f * u, 16f * u, fg, true)
        val free = gs.getJSONObject("charges").getInt("shuffle")
        button(c, RectF(r.left + 24f * u, r.top + 208f * u, r.right - 24f * u, r.top + 260f * u), if (free > 0) "🔀  Shuffle board (free)" else "▶  Watch ad · Shuffle board", th.accent, onAcc, true, 15f * u) { cmd("nm_shuffle") }
        button(c, RectF(r.left + 24f * u, r.top + 270f * u, r.right - 24f * u, r.top + 318f * u), "New game", al(fg, 0.12f), fg, true, 15f * u) { g.reset(); cmd("nm_new") }
        button(c, RectF(r.left + 24f * u, r.top + 328f * u, r.right - 24f * u, r.top + 372f * u), "Home", al(fg, 0.12f), fg, true, 14f * u) { exitNm() }
    }
}

private fun GameView.drawNmSettings(c: Canvas, th: NmTheme, st: JSONObject, cardBg: Int) {
    val g = nm
    hits.clear()
    fillRR(c, RectF(0f, 0f, w, h), 0f, Color.argb(175, 0, 0, 0))
    val r = RectF(14f * u, 14f * u, w - 14f * u, h - 14f * u)
    fillRR(c, r, 24f * u, cardBg); strokeRR(c, r, 24f * u, th.accent, 2f * u)
    val fg = th.text
    val onAcc = if (luminance(th.accent) > 0.6f) Color.BLACK else Color.WHITE
    textC(c, "Number Merge · Settings", r.centerX(), r.top + 28f * u, fit("Number Merge · Settings", 18f * u, r.width() - 24f * u, true), fg, true)
    val done = RectF(r.left + 20f * u, r.bottom - 58f * u, r.right - 20f * u, r.bottom - 12f * u)
    button(c, done, "Done", th.accent, onAcc, true, 16f * u) { g.settings = false }
    val vp = RectF(r.left, r.top + 48f * u, r.right, r.bottom - 66f * u)
    val contentH = 1010f * u
    beginScroll(c, "nmset", vp, contentH)
    var y = vp.top + 4f * u
    fun toggle(label: String, key: String, on: Boolean) {
        val rr = RectF(r.left + 16f * u, y, r.right - 16f * u, y + 44f * u)
        fillRR(c, rr, 12f * u, al(fg, 0.08f))
        textL(c, label, rr.left + 14f * u, rr.centerY(), 14f * u, fg, true)
        val sw = RectF(rr.right - 58f * u, rr.centerY() - 13f * u, rr.right - 12f * u, rr.centerY() + 13f * u)
        fillRR(c, sw, 13f * u, if (on) th.accent else al(fg, 0.25f))
        circle(c, if (on) sw.right - 13f * u else sw.left + 13f * u, sw.centerY(), 10f * u, Color.WHITE)
        addHit(rr) { cmd("nm_settings", args("patch" to JSONObject().put(key, !on))) }
        y += 50f * u
    }
    fun head(s: String) { textL(c, s, r.left + 20f * u, y + 8f * u, 11f * u, al(fg, 0.6f), true); y += 24f * u }
    toggle("Sound", "sound", st.getBoolean("sound"))
    toggle("Haptics", "haptics", st.getBoolean("haptics"))
    toggle("Reduced motion", "reducedMotion", st.getBoolean("reducedMotion"))
    y += 6f * u
    head("BOARD THEME")
    val sel = st.getInt("theme")
    val tw3 = (r.width() - 32f * u - 2f * 10f * u) / 3f
    for ((i, tt) in NM_THEMES.withIndex()) {
        val rr = RectF(r.left + 16f * u + (i % 3) * (tw3 + 10f * u), y + (i / 3) * 78f * u, r.left + 16f * u + (i % 3) * (tw3 + 10f * u) + tw3, y + (i / 3) * 78f * u + 68f * u)
        fillRR(c, rr, 14f * u, tt.bg2)
        strokeRR(c, rr, 14f * u, if (i == sel) tt.accent else al(Color.GRAY, 0.5f), if (i == sel) 3.5f * u else 1.2f * u)
        for (k in 0 until 3) {
            val sq = RectF(rr.left + 10f * u + k * 26f * u, rr.top + 10f * u, rr.left + 32f * u + k * 26f * u, rr.top + 32f * u)
            fillRR(c, sq, 6f * u, nmTileColor(longArrayOf(1, 4, 32)[k], st.getInt("palette")))
        }
        textC(c, tt.name, rr.centerX(), rr.bottom - 14f * u, fit(tt.name, 12f * u, rr.width() - 8f * u, true), tt.text, true)
        addHit(rr) { cmd("nm_settings", args("patch" to JSONObject().put("theme", i))) }
    }
    y += 2 * 78f * u + 8f * u
    fun chips(title: String, names: List<String>, selIdx: Int, key: String, glyphs: List<String>? = null) {
        head(title)
        val cw = (r.width() - 32f * u - (names.size.coerceAtMost(3) - 1) * 8f * u) / names.size.coerceAtMost(3)
        for ((i, nme) in names.withIndex()) {
            val rr = RectF(r.left + 16f * u + (i % 3) * (cw + 8f * u), y + (i / 3) * 46f * u, r.left + 16f * u + (i % 3) * (cw + 8f * u) + cw, y + (i / 3) * 46f * u + 38f * u)
            fillRR(c, rr, 12f * u, if (i == selIdx) th.accent else al(fg, 0.1f))
            val f2 = if (i == selIdx) onAcc else fg
            val lab = (glyphs?.get(i) ?: "") + (if (glyphs != null && glyphs[i].isNotEmpty()) " " else "") + nme
            textC(c, lab, rr.centerX(), rr.centerY(), fit(lab, 12.5f * u, rr.width() - 8f * u, true), f2, true)
            addHit(rr) { cmd("nm_settings", args("patch" to JSONObject().put(key, i))) }
        }
        y += ((names.size + 2) / 3) * 46f * u + 8f * u
    }
    chips("TILE COLOURS", NM_PALETTE_NAMES, st.getInt("palette"), "palette")
    chips("STICKERS", NM_STICKER_NAMES, st.getInt("sticker"), "sticker", NM_STICKERS)
    chips("MERGE EFFECTS", NM_EFFECT_NAMES, st.getInt("effect"), "effect")
    head("GAME")
    val b1 = RectF(r.left + 16f * u, y, r.right - 16f * u, y + 46f * u)
    button(c, b1, "↻  Restart game from the beginning", al(fg, 0.12f), fg, true, 14f * u) { g.settings = false; g.confirm = 1 }
    y += 54f * u
    val b2 = RectF(r.left + 16f * u, y, r.right - 16f * u, y + 46f * u)
    button(c, b2, "⚠  Reset ALL progress (records too)", nc("#E5484D"), Color.WHITE, true, 14f * u) { g.settings = false; g.confirm = 2 }
    endScroll(c)
}

// ============================================================================ navigation + touch

fun GameView.exitNm() {
    nm.reset()
    cmd("goto_title")
    goHome()
}

private fun nmAdjacent(a: Int, b: Int, cols: Int): Boolean =
    a != b && abs(a / cols - b / cols) <= 1 && abs(a % cols - b % cols) <= 1

private fun GameView.nmCellAt(x: Float, y: Float, strict: Boolean): Int {
    val g = nm
    if (g.cs <= 0f) return -1
    val col = floor((x - g.board.left) / g.cs).toInt()
    val row = floor((y - g.board.top) / g.cs).toInt()
    if (col < 0 || row < 0 || col >= g.cols || row >= g.rows) return -1
    if (strict) {
        val dx = x - (g.board.left + (col + 0.5f) * g.cs)
        val dy = y - (g.board.top + (row + 0.5f) * g.cs)
        if (dx * dx + dy * dy > (g.cs * 0.46f) * (g.cs * 0.46f)) return -1
    }
    return row * g.cols + col
}

/** Returns true if the touch started a board interaction (path or tool tap). */
fun GameView.nmDown(x: Float, y: Float): Boolean {
    val g = nm
    val gs = game.state.getJSONObject("nm")
    if (g.settings || g.confirm != 0 || adPurpose != null || t < g.busyUntil || gs.getBoolean("over")) return false
    if (!g.board.contains(x, y)) return false
    val i = nmCellAt(x, y, false)
    if (i < 0) return false
    if (gs.getString("tool").isNotEmpty()) return true // tap handled on UP
    if (gs.getJSONArray("board").getLong(i) <= 0L) return false
    g.path.clear()
    g.path.add(i)
    sfx.play("nm_sel", 1)
    return true
}

fun GameView.nmMove(x: Float, y: Float) {
    val g = nm
    if (g.path.isEmpty()) return
    val i = nmCellAt(x, y, true)
    if (i < 0) return
    val last = g.path.last()
    if (i == last) return
    if (g.path.size >= 2 && i == g.path[g.path.size - 2]) { g.path.removeAt(g.path.size - 1); return } // backtrack
    if (g.path.contains(i)) return
    val b = game.state.getJSONObject("nm").getJSONArray("board")
    if (b.getLong(i) != b.getLong(g.path[0]) || !nmAdjacent(last, i, g.cols)) return
    g.path.add(i)
    sfx.play("nm_sel", g.path.size)
    performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
}

fun GameView.nmUp(x: Float, y: Float) {
    val g = nm
    val tool = game.state.getJSONObject("nm").getString("tool")
    if (tool.isNotEmpty()) {
        val i = nmCellAt(x, y, false)
        if (i >= 0) cmd("nm_tap", args("cell" to i)) else cmd("nm_cancel_tool")
        return
    }
    val p = ArrayList(g.path)
    g.path.clear()
    if (p.size >= 2) {
        val arr = JSONArray()
        for (c in p) arr.put(c)
        cmd("nm_commit", JSONObject().put("path", arr))
    }
}

fun GameView.nmCancel() { nm.path.clear() }
