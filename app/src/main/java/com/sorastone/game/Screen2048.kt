package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ============================================================================ themes

class G2048Theme(
    val name: String,
    val bg: Int,
    val panel: Int,
    val empty: Int,
    val text: Int,
    val muted: Int,
    val accent: Int,
    val tiles: IntArray, // values 2 .. 2048
    val beyond: Int, // colour for every value above the palette (4096, 8192 …)
    val glow: Boolean
)

private fun hx(s: String): Int = Color.parseColor(s)

private fun pal(vararg s: String) = IntArray(s.size) { hx(s[it]) }

val G2048_THEMES: List<G2048Theme> = listOf(
    G2048Theme(
        "Classic", hx("#FAF8EF"), hx("#BBADA0"), hx("#CDC1B4"), hx("#776E65"), hx("#9C8F82"), hx("#F67C5F"),
        pal("#EEE4DA", "#EDE0C8", "#F2B179", "#F59563", "#F67C5F", "#F65E3B", "#EDCF72", "#EDCC61", "#EDC850", "#EDC53F", "#EDC22E"),
        hx("#3C3A32"), false
    ),
    G2048Theme(
        "Dark", hx("#121214"), hx("#26262B"), hx("#34343B"), hx("#E8E8EC"), hx("#8C8C96"), hx("#5B8CFF"),
        pal("#3E4A63", "#44577A", "#4C6A9E", "#547EC2", "#5B8CFF", "#4DA3E8", "#3FB8C9", "#3CC4A0", "#55CC7A", "#8BD24F", "#E8C547"),
        hx("#FF6B8A"), false
    ),
    G2048Theme(
        "Neon", hx("#080816"), hx("#12122A"), hx("#1C1C3C"), hx("#E6E6FF"), hx("#7C7CB0"), hx("#00F0FF"),
        pal("#1B2B55", "#1D3C70", "#0E5A8A", "#00829E", "#00A88A", "#2ACB5A", "#9BE000", "#FFD300", "#FF8A00", "#FF3D7F", "#E100FF"),
        hx("#FFFFFF"), true
    ),
    G2048Theme(
        "Ocean", hx("#E6F5F9"), hx("#4F8FA8"), hx("#6FA9BF"), hx("#0E3B4D"), hx("#4C7F93"), hx("#0AA6C2"),
        pal("#D6F1F7", "#B7E6F0", "#8FD8E8", "#64C8DE", "#3DB5D0", "#2A9CBE", "#2183A8", "#1B6A91", "#16557A", "#124565", "#0E3650"),
        hx("#082838"), false
    ),
    G2048Theme(
        "Forest", hx("#EEF2E3"), hx("#6F8259"), hx("#889B72"), hx("#2F3A23"), hx("#6A7A55"), hx("#C0792B"),
        pal("#E3EBCB", "#CFE0A6", "#B5D17E", "#98BF5C", "#7BAA45", "#5F9438", "#8C7B3A", "#A06A2C", "#B5572A", "#8E3E22", "#6B2D1A"),
        hx("#2A1A10"), false
    ),
    G2048Theme(
        "Mono", hx("#FFFFFF"), hx("#111111"), hx("#2B2B2B"), hx("#000000"), hx("#555555"), hx("#000000"),
        pal("#F4F4F4", "#E0E0E0", "#C8C8C8", "#ADADAD", "#8E8E8E", "#6E6E6E", "#505050", "#3A3A3A", "#262626", "#161616", "#000000"),
        hx("#000000"), false
    )
)

fun luminance(c: Int): Float = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

fun G2048Theme.tileColor(v: Int): Int {
    val i = Integer.numberOfTrailingZeros(v) - 1
    return if (i < 0) empty else if (i >= tiles.size) beyond else tiles[i]
}

// ============================================================================ animation state

const val G_SLIDE = 150L
const val G_POP = 190L
const val G_SPAWN = 180L

class G2048Ui {
    var moveAt = 0L
    var moves: List<IntArray> = emptyList() // [from, to, value]
    var merged: Map<Int, Int> = emptyMap()
    var spawn = -1
    var big = 0
    var overAt = 0L
    var winAt = 0L
    var confirmNew = false
    var paused = false
    var settings = false
    var swipeFired = false
    var reducedNow = false
    val board = RectF()

    fun onMove(e: JSONObject, now: Long) {
        moveAt = now
        val m = e.getJSONArray("moves")
        moves = (0 until m.length()).map { val a = m.getJSONArray(it); intArrayOf(a.getInt(0), a.getInt(1), a.getInt(2)) }
        val mg = e.getJSONArray("merged")
        val map = HashMap<Int, Int>()
        for (i in 0 until mg.length()) { val a = mg.getJSONArray(i); map[a.getInt(0)] = a.getInt(1) }
        merged = map
        val sp = e.optJSONArray("spawn")
        spawn = if (sp == null) -1 else sp.getInt(0)
        big = e.optInt("big", 0)
    }

    fun reset() {
        moveAt = 0L; moves = emptyList(); merged = emptyMap(); spawn = -1; big = 0
        overAt = 0L; winAt = 0L; confirmNew = false; paused = false; settings = false
    }

    fun animating(t: Long, hasHint: Boolean, wonPending: Boolean): Boolean =
        t - moveAt < 700L || hasHint || wonPending || (overAt > 0L && t - overAt < 900L)

    /** Any overlay that must swallow board gestures. */
    fun blocking(): Boolean = confirmNew || paused || settings
}

// ============================================================================ screen

private fun GameView.gTile(c: Canvas, th: G2048Theme, x: Float, y: Float, s: Float, v: Int, scale: Float, alpha: Float) {
    val cx = x + s / 2f
    val cy = y + s / 2f
    val sz = s * scale
    rect.set(cx - sz / 2f, cy - sz / 2f, cx + sz / 2f, cy + sz / 2f)
    val col = th.tileColor(v)
    if (th.glow && v >= 8) fillRR(c, RectF(rect).apply { inset(-sz * 0.06f, -sz * 0.06f) }, sz * 0.2f, al(col, 0.30f * alpha))
    fillRR(c, rect, sz * 0.14f, al(col, alpha))
    if (th.name == "Mono") strokeRR(c, rect, sz * 0.14f, al(Color.BLACK, alpha), 2f * u)
    val txt = v.toString()
    val base = when (txt.length) { 1, 2 -> 0.44f; 3 -> 0.36f; 4 -> 0.30f; 5 -> 0.25f; else -> 0.2f }
    val fg = if (th.name == "Mono") (if (luminance(col) > 0.5f) Color.BLACK else Color.WHITE)
    else if (luminance(col) > 0.62f) th.text else Color.WHITE
    textC(c, txt, cx, cy, fit(txt, sz * base, sz * 0.86f, true), al(fg, alpha), true)
}

private fun ease(p: Float): Float = 1f - (1f - p.coerceIn(0f, 1f)).let { it * it * it }

fun GameView.drawG2048(c: Canvas) {
    val g = g2048
    val gs = game.state.getJSONObject("g2048")
    val st = gs.getJSONObject("settings")
    val th = G2048_THEMES[st.getInt("theme").coerceIn(0, G2048_THEMES.size - 1)]
    val red = reduced || st.getBoolean("reducedMotion")
    val over = gs.getBoolean("over")
    val won = gs.getBoolean("wonPending")
    val board = gs.getJSONArray("board")
    val score = gs.getLong("score")
    val best = gs.getLong("best")
    val hintDir = if (gs.isNull("hint")) -1 else gs.getInt("hint")

    if (over && g.overAt == 0L) g.overAt = t - 1000L
    if (!over) g.overAt = 0L
    if (won && g.winAt == 0L) g.winAt = t - 1000L
    if (!won) g.winAt = 0L

    fillP.shader = null
    fillP.color = th.bg
    c.drawRect(0f, 0f, w, h, fillP)

    val landscape = w > h * 1.1f

    // ------------------------------------------------ board geometry
    val pad = 18f * u
    val side: Float
    val bxx: Float
    val byy: Float
    if (!landscape) {
        side = min(min(w - 2f * pad, 520f * u), h - 90f * u - 112f * u)
        bxx = (w - side) / 2f
        byy = 92f * u
    } else {
        side = min(min(h - 2f * 14f * u, w * 0.56f), 520f * u)
        bxx = 16f * u
        byy = (h - side) / 2f
    }
    g.board.set(bxx, byy, bxx + side, byy + side)

    // ------------------------------------------------ header
    val px = if (landscape) bxx + side + 18f * u else 0f
    val pw = if (landscape) w - px - 14f * u else w
    val back = RectF(px + 10f * u, 10f * u, px + 54f * u, 54f * u)
    fillRR(c, back, 14f * u, th.panel)
    textC(c, "‹", back.centerX(), back.centerY() - 2f * u, 30f * u, if (luminance(th.panel) > 0.5f) th.text else Color.WHITE, true)
    addHit(back) { exit2048() }
    textL(c, "2048", px + 66f * u, 32f * u, 26f * u, th.text, true)
    val bw = 66f * u
    val sb = RectF(px + pw - 14f * u - bw, 10f * u, px + pw - 14f * u, 54f * u)
    val bb = RectF(sb.left - 8f * u - bw, 10f * u, sb.left - 8f * u, 54f * u)
    for ((r, lab, v) in listOf(Triple(bb, "BEST", best), Triple(sb, "SCORE", score))) {
        fillRR(c, r, 10f * u, th.panel)
        textC(c, lab, r.centerX(), r.top + 13f * u, 9.5f * u, al(Color.WHITE, 0.75f), true)
        val s = fmt(v)
        textC(c, s, r.centerX(), r.top + 31f * u, fit(s, 15f * u, r.width() - 8f * u, true), Color.WHITE, true)
    }
    if (!landscape) {
        val line = "Join the tiles — no limit, play until the board is full!"
        textC(c, line, w / 2f, 72f * u, fit(line, 12f * u, w - 2f * pad), th.muted)
    }

    // ------------------------------------------------ board
    val gap = side * 0.03f
    val cell = (side - gap * 5f) / 4f
    fillRR(c, g.board, side * 0.025f, th.panel)
    fun cx(i: Int) = bxx + gap + (i % 4) * (cell + gap)
    fun cy(i: Int) = byy + gap + (i / 4) * (cell + gap)
    for (i in 0 until 16) {
        rect.set(cx(i), cy(i), cx(i) + cell, cy(i) + cell)
        fillRR(c, rect, cell * 0.14f, th.empty)
    }
    val anim = t - g.moveAt
    val sliding = !red && g.moves.isNotEmpty() && anim < G_SLIDE
    if (sliding) {
        val k = ease(anim / G_SLIDE.toFloat())
        for (m in g.moves) {
            val x = cx(m[0]) + (cx(m[1]) - cx(m[0])) * k
            val y = cy(m[0]) + (cy(m[1]) - cy(m[0])) * k
            gTile(c, th, x, y, cell, m[2], 1f, 1f)
        }
    } else {
        val since = if (red) 10_000L else anim - G_SLIDE
        for (i in 0 until 16) {
            val v = board.getInt(i)
            if (v == 0) continue
            var sc = 1f
            var a = 1f
            if (!red && g.moves.isNotEmpty()) {
                if (i == g.spawn && since in 0 until G_SPAWN) {
                    val p = since / G_SPAWN.toFloat()
                    sc = 0.3f + 0.7f * ease(p); a = ease(p)
                } else if (g.merged.containsKey(i) && since in 0 until G_POP) {
                    sc = 1f + 0.18f * sin(PI.toFloat() * since / G_POP)
                }
            }
            if (i == g.spawn && !red && since < 0) continue
            gTile(c, th, cx(i), cy(i), cell, v, sc, a)
        }
        // merge rings + sparks
        if (!red) for ((i, v) in g.merged) {
            val p = since / 420f
            if (p in 0f..1f) {
                val ccx = cx(i) + cell / 2f
                val ccy = cy(i) + cell / 2f
                strokeRR(c, RectF(ccx - cell * (0.5f + 0.5f * p), ccy - cell * (0.5f + 0.5f * p), ccx + cell * (0.5f + 0.5f * p), ccy + cell * (0.5f + 0.5f * p)), cell * 0.3f, al(th.accent, 1f - p), 3f * u)
                if (v >= 64) for (k in 0 until 8) {
                    val ang = k * (PI.toFloat() / 4f)
                    val d = cell * (0.55f + 0.7f * ease(p))
                    circle(c, ccx + cos(ang) * d, ccy + sin(ang) * d, 3.2f * u * (1f - p), al(th.accent, 1f - p))
                }
            }
        }
    }

    // ------------------------------------------------ hint arrow
    if (hintDir >= 0 && !over) {
        val pulse = 0.55f + 0.35f * sin(t / 220.0).toFloat()
        val mx = g.board.centerX()
        val my = g.board.centerY()
        val r = side * 0.16f
        val path = Path()
        when (hintDir) {
            0 -> { path.moveTo(g.board.left + r * 0.2f, my); path.lineTo(g.board.left + r * 1.5f, my - r); path.lineTo(g.board.left + r * 1.5f, my + r) }
            1 -> { path.moveTo(g.board.right - r * 0.2f, my); path.lineTo(g.board.right - r * 1.5f, my - r); path.lineTo(g.board.right - r * 1.5f, my + r) }
            2 -> { path.moveTo(mx, g.board.top + r * 0.2f); path.lineTo(mx - r, g.board.top + r * 1.5f); path.lineTo(mx + r, g.board.top + r * 1.5f) }
            else -> { path.moveTo(mx, g.board.bottom - r * 0.2f); path.lineTo(mx - r, g.board.bottom - r * 1.5f); path.lineTo(mx + r, g.board.bottom - r * 1.5f) }
        }
        path.close()
        fillP.shader = null
        fillP.color = al(th.accent, pulse)
        c.drawPath(path, fillP)
    }

    // ------------------------------------------------ controls
    val canUndo = gs.getBoolean("canUndo")
    val uc = gs.getInt("undoCharges")
    val hc = gs.getInt("hintCharges")
    class Ctl(val icon: String, val label: String, val badge: String, val enabled: Boolean, val tap: () -> Unit)
    val ctls = listOf(
        Ctl("↶", "Undo", if (uc > 0) "$uc" else "AD", canUndo && !over && !won) { cmd("2048_undo") },
        Ctl("💡", "Hint", if (hc > 0) "$hc" else "AD", !over && !won) { cmd("2048_hint") },
        Ctl("⟳", "New", "", true) { if (gs.getInt("moves") > 0 && !over) g.confirmNew = true else { g.reset(); cmd("2048_new") } },
        Ctl("⏸", "Pause", "", !over) { g.paused = true },
        Ctl("⚙", "Settings", "", true) { g.settings = true }
    )
    val panelFg = if (luminance(th.panel) > 0.5f) th.text else Color.WHITE
    val ctlArea = if (!landscape) RectF(pad, g.board.bottom + 16f * u, w - pad, g.board.bottom + 16f * u + 58f * u)
    else RectF(px + 14f * u, 120f * u, px + pw, 120f * u + 3f * 66f * u)
    val cols = if (landscape) 2 else 5
    val rows = (ctls.size + cols - 1) / cols
    val cgap = 8f * u
    val cw = (ctlArea.width() - cgap * (cols - 1)) / cols
    val ch = if (landscape) 58f * u else ctlArea.height()
    for ((i, ct) in ctls.withIndex()) {
        val col = i % cols
        val row = i / cols
        val r = RectF(ctlArea.left + col * (cw + cgap), ctlArea.top + row * (ch + cgap), ctlArea.left + col * (cw + cgap) + cw, ctlArea.top + row * (ch + cgap) + ch)
        fillRR(c, r, 14f * u, if (ct.enabled) th.panel else al(th.panel, 0.45f))
        textC(c, ct.icon, r.centerX(), r.top + ch * 0.38f, 21f * u, al(panelFg, if (ct.enabled) 1f else 0.5f), true)
        textC(c, ct.label, r.centerX(), r.bottom - 11f * u, fit(ct.label, 10.5f * u, cw - 6f * u, true), al(panelFg, if (ct.enabled) 0.9f else 0.5f), true)
        if (ct.badge.isNotEmpty() && ct.enabled) {
            val bx2 = r.right - 4f * u
            val by2 = r.top + 4f * u
            val isAd = ct.badge == "AD"
            circle(c, bx2 - 8f * u, by2 + 8f * u, 9f * u, if (isAd) hx("#E5484D") else th.accent)
            textC(c, ct.badge, bx2 - 8f * u, by2 + 8f * u, fit(ct.badge, 9f * u, 16f * u, true), Color.WHITE, true)
        }
        if (ct.enabled) addHit(r, ct.tap)
    }
    if (!landscape) {
        val info = "Moves ${gs.getInt("moves")}   ·   Highest ${gs.getInt("maxTile")}"
        textC(c, info, w / 2f, ctlArea.bottom + 26f * u, 12.5f * u, th.muted, true)
    }

    // ------------------------------------------------ overlays
    val dimC = Color.argb(170, 0, 0, 0)
    fun dim() { fillRR(c, RectF(0f, 0f, w, h), 0f, dimC) }
    val ovFg = th.text
    fun card(top: Float, height: Float): RectF {
        val r = RectF(24f * u, top, w - 24f * u, top + height)
        fillRR(c, r, 24f * u, if (luminance(th.bg) > 0.5f) Color.WHITE else th.panel)
        strokeRR(c, r, 24f * u, th.accent, 2f * u)
        return r
    }
    val cardFg = if (luminance(th.bg) > 0.5f) th.text else Color.WHITE
    val dummy = ovFg

    if (adPurpose != null) return // rewarded ad overlay is drawn by drawOverlays

    if (g.paused) {
        hits.clear(); dim()
        val r = card(h * 0.3f, 190f * u)
        textC(c, "Paused", r.centerX(), r.top + 44f * u, 26f * u, cardFg, true)
        textC(c, "Take a breath — your board is safe", r.centerX(), r.top + 78f * u, fit("Take a breath — your board is safe", 12.5f * u, r.width() - 24f * u), al(cardFg, 0.65f))
        button(c, RectF(r.left + 24f * u, r.top + 110f * u, r.right - 24f * u, r.top + 164f * u), "▶  Resume", th.accent, if (luminance(th.accent) > 0.6f) Color.BLACK else Color.WHITE, true, 17f * u) { g.paused = false }
    } else if (g.confirmNew) {
        hits.clear(); dim()
        val r = card(h * 0.3f, 220f * u)
        textC(c, "Start a new game?", r.centerX(), r.top + 42f * u, fit("Start a new game?", 22f * u, r.width() - 24f * u, true), cardFg, true)
        textC(c, "Your current progress will be lost.", r.centerX(), r.top + 76f * u, 13f * u, al(cardFg, 0.65f))
        button(c, RectF(r.left + 24f * u, r.top + 104f * u, r.right - 24f * u, r.top + 154f * u), "Yes, new game", th.accent, if (luminance(th.accent) > 0.6f) Color.BLACK else Color.WHITE, true, 16f * u) { g.reset(); cmd("2048_new") }
        button(c, RectF(r.left + 24f * u, r.top + 162f * u, r.right - 24f * u, r.top + 206f * u), "Keep playing", al(cardFg, 0.12f), cardFg, true, 14f * u) { g.confirmNew = false }
    } else if (g.settings) {
        drawG2048Settings(c, th, st, cardFg)
    } else if (won && t - g.winAt >= 450L) {
        hits.clear(); dim()
        confetti(c, th, t - g.winAt)
        val r = card(h * 0.26f, 250f * u)
        textC(c, "🎉 2048!", r.centerX(), r.top + 48f * u, 36f * u, cardFg, true)
        textC(c, "You made the 2048 tile", r.centerX(), r.top + 86f * u, 14f * u, al(cardFg, 0.7f), true)
        textC(c, "Score " + fmt(score), r.centerX(), r.top + 112f * u, 14f * u, th.accent, true)
        button(c, RectF(r.left + 24f * u, r.top + 136f * u, r.right - 24f * u, r.top + 188f * u), "Continue playing", th.accent, if (luminance(th.accent) > 0.6f) Color.BLACK else Color.WHITE, true, 16f * u) { cmd("2048_continue") }
        button(c, RectF(r.left + 24f * u, r.top + 196f * u, r.right - 24f * u, r.top + 238f * u), "New game", al(cardFg, 0.12f), cardFg, true, 14f * u) { g.reset(); cmd("2048_new") }
    } else if (over && t - g.overAt >= 650L) {
        hits.clear(); dim()
        val left = gs.getInt("revivesLeft")
        val hasRevive = left > 0
        val r = card(h * 0.14f, if (hasRevive) 440f * u else 380f * u)
        textC(c, "GAME OVER", r.centerX(), r.top + 40f * u, 26f * u, cardFg, true)
        textC(c, fmt(score), r.centerX(), r.top + 92f * u, fit(fmt(score), 46f * u, r.width() - 24f * u, true), th.accent, true)
        textC(c, if (score >= best && score > 0) "★ NEW BEST ★" else "BEST " + fmt(best), r.centerX(), r.top + 128f * u, 13f * u, al(cardFg, 0.7f), true)
        textL(c, "Highest tile", r.left + 30f * u, r.top + 164f * u, 14f * u, al(cardFg, 0.65f))
        textR(c, gs.getInt("maxTile").toString(), r.right - 30f * u, r.top + 164f * u, 16f * u, cardFg, true)
        textL(c, "Moves", r.left + 30f * u, r.top + 192f * u, 14f * u, al(cardFg, 0.65f))
        textR(c, gs.getInt("moves").toString(), r.right - 30f * u, r.top + 192f * u, 16f * u, cardFg, true)
        var yy = r.top + 220f * u
        val fgOnAccent = if (luminance(th.accent) > 0.6f) Color.BLACK else Color.WHITE
        if (hasRevive) {
            button(c, RectF(r.left + 24f * u, yy, r.right - 24f * u, yy + 54f * u), "▶  Watch ad · Extra life ($left left)", th.accent, fgOnAccent, true, 15f * u) { cmd("2048_revive") }
            yy += 64f * u
        }
        button(c, RectF(r.left + 24f * u, yy, r.right - 24f * u, yy + 50f * u), "New game", if (hasRevive) al(cardFg, 0.12f) else th.accent, if (hasRevive) cardFg else fgOnAccent, true, 16f * u) { g.reset(); cmd("2048_new") }
        yy += 60f * u
        button(c, RectF(r.left + 24f * u, yy, r.right - 24f * u, yy + 44f * u), "Home", al(cardFg, 0.12f), cardFg, true, 14f * u) { exit2048() }
    }
    if (dummy == 0) return
}

private fun GameView.confetti(c: Canvas, th: G2048Theme, age: Long) {
    val rnd = java.util.Random(2048)
    val cols = intArrayOf(th.accent, hx("#FFD54A"), hx("#4FC3F7"), hx("#81C784"), hx("#F06292"))
    for (i in 0 until 70) {
        val x0 = rnd.nextFloat() * w
        val sp = 0.10f + rnd.nextFloat() * 0.18f
        val ph = rnd.nextFloat() * 2000f
        val yy = ((age + ph) * sp * u) % (h + 40f * u) - 20f * u
        val xx = x0 + sin((age + ph) / 300.0).toFloat() * 18f * u
        fillP.shader = null
        fillP.color = cols[i % cols.size]
        c.save()
        c.rotate(((age + ph) / 4f) % 360f, xx, yy)
        c.drawRect(xx - 4f * u, yy - 2f * u, xx + 4f * u, yy + 2f * u, fillP)
        c.restore()
    }
}

private fun GameView.drawG2048Settings(c: Canvas, th: G2048Theme, st: JSONObject, cardFg: Int) {
    hits.clear()
    fillRR(c, RectF(0f, 0f, w, h), 0f, Color.argb(170, 0, 0, 0))
    val r = RectF(16f * u, h * 0.06f, w - 16f * u, h * 0.06f + 560f * u)
    fillRR(c, r, 24f * u, if (luminance(th.bg) > 0.5f) Color.WHITE else th.panel)
    strokeRR(c, r, 24f * u, th.accent, 2f * u)
    textC(c, "2048 Settings", r.centerX(), r.top + 34f * u, 20f * u, cardFg, true)
    var y = r.top + 62f * u
    fun row(label: String, key: String, on: Boolean) {
        val rr = RectF(r.left + 14f * u, y, r.right - 14f * u, y + 44f * u)
        fillRR(c, rr, 12f * u, al(cardFg, 0.08f))
        textL(c, label, rr.left + 14f * u, rr.centerY(), 14f * u, cardFg, true)
        val sw = RectF(rr.right - 58f * u, rr.centerY() - 13f * u, rr.right - 12f * u, rr.centerY() + 13f * u)
        fillRR(c, sw, 13f * u, if (on) th.accent else al(cardFg, 0.25f))
        circle(c, if (on) sw.right - 13f * u else sw.left + 13f * u, sw.centerY(), 10f * u, Color.WHITE)
        addHit(rr) { cmd("2048_settings", args("patch" to JSONObject().put(key, !on))) }
        y += 50f * u
    }
    row("Sound", "sound", st.getBoolean("sound"))
    row("Haptics", "haptics", st.getBoolean("haptics"))
    row("Reduced motion", "reducedMotion", st.getBoolean("reducedMotion"))
    y += 6f * u
    textL(c, "THEME", r.left + 18f * u, y + 8f * u, 11f * u, al(cardFg, 0.6f), true)
    y += 24f * u
    val sel = st.getInt("theme")
    val cw = (r.width() - 28f * u - 2f * 10f * u) / 3f
    val chh = 120f * u
    for ((i, tt) in G2048_THEMES.withIndex()) {
        val col = i % 3
        val row = i / 3
        val rr = RectF(r.left + 14f * u + col * (cw + 10f * u), y + row * (chh + 10f * u), r.left + 14f * u + col * (cw + 10f * u) + cw, y + row * (chh + 10f * u) + chh)
        fillRR(c, rr, 14f * u, tt.bg)
        strokeRR(c, rr, 14f * u, if (i == sel) th.accent else al(cardFg, 0.25f), if (i == sel) 3.5f * u else 1.2f * u)
        // mini board preview
        val pb = RectF(rr.left + 10f * u, rr.top + 10f * u, rr.right - 10f * u, rr.top + 10f * u + (rr.width() - 20f * u))
        fillRR(c, pb, 8f * u, tt.panel)
        val ms = (pb.width() - 4f * 3f * u) / 2f
        val vals = intArrayOf(2, 8, 32, 256)
        for (k in 0 until 4) {
            val tx = pb.left + 3f * u + (k % 2) * (ms + 3f * u)
            val ty = pb.top + 3f * u + (k / 2) * (ms + 3f * u)
            rect.set(tx, ty, tx + ms, ty + ms)
            fillRR(c, rect, 5f * u, tt.tileColor(vals[k]))
        }
        textC(c, tt.name, rr.centerX(), rr.bottom - 10f * u, fit(tt.name, 11f * u, rr.width() - 8f * u, true), tt.text, true)
        addHit(rr) { cmd("2048_settings", args("patch" to JSONObject().put("theme", i))) }
    }
    val done = RectF(r.left + 24f * u, r.bottom - 66f * u, r.right - 24f * u, r.bottom - 16f * u)
    button(c, done, "Done", th.accent, if (luminance(th.accent) > 0.6f) Color.BLACK else Color.WHITE, true, 16f * u) { g2048.settings = false }
}

fun GameView.exit2048() {
    g2048.reset()
    cmd("goto_title")
    ui = "title"
}

/** Swipe handling: returns the direction (0 left, 1 right, 2 up, 3 down) or -1 below the 24dp threshold. */
fun swipeDir(dx: Float, dy: Float, minPx: Float): Int {
    if (max(abs(dx), abs(dy)) < minPx) return -1
    return if (abs(dx) >= abs(dy)) (if (dx < 0) 0 else 1) else (if (dy < 0) 2 else 3)
}
