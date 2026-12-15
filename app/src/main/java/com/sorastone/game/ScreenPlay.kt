package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private class ToolDef(val key: String, val icon: String)

private val TOOLS = listOf(
    ToolDef("undo", "↶"), ToolDef("hint", "💡"), ToolDef("bomb", "💣"), ToolDef("lightning", "⚡"),
    ToolDef("prism", "🌈"), ToolDef("hammer", "🔨"), ToolDef("refresh", "🔄")
)

private fun easeOutBack(k: Float): Float {
    val c1 = 1.70158f
    val c3 = c1 + 1f
    val x = k - 1f
    return 1f + c3 * x * x * x + c1 * x * x
}

fun GameView.cellRect(row: Int, col: Int, out: RectF) {
    out.set(bx + col * cs, by + row * cs, bx + (col + 1) * cs, by + (row + 1) * cs)
}

fun GameView.drawPlay(c: Canvas) {
    val th = theme
    val r = run
    if (r == null) { ui = "title"; return }
    drawBackdrop(c)
    val pad = 12f * u

    // ------------------------------------------------------------ HUD
    val back = RectF(pad, 10f * u, pad + 40f * u, 50f * u)
    fillRR(c, back, 13f * u, th.surfaceBg); strokeRR(c, back, 13f * u, th.surfaceBorder, 1.2f * u)
    textC(c, "‹", back.centerX(), back.centerY() - 2f * u, 28f * u, th.text, true)
    addHit(back) { cmd("goto_title"); ui = "title" }
    drawWalletAt(c, w - pad, 30f * u)

    textC(c, fmt(r.score), w / 2f, 78f * u, fit(fmt(r.score), 34f * u, w - 40f * u, true), th.text, true)
    if (r.mode == "daily") {
        val done = r.target - r.remaining
        val bar = RectF(w / 2f - 70f * u, 102f * u, w / 2f + 70f * u, 112f * u)
        progressBar(c, bar, if (r.target > 0) done.toFloat() / r.target else 0f, th.blossomCore)
        textR(c, "🌸 $done/${r.target}", bar.left - 8f * u, bar.centerY(), 12f * u, th.text, true)
    } else {
        textC(c, "BEST " + fmt(prof.getLong("bestZenScore")), w / 2f, 104f * u, 12f * u, th.muted, true)
    }
    if (r.streak >= 2) {
        val chip = RectF(w - pad - 74f * u, 94f * u, w - pad, 116f * u)
        fillRR(c, chip, 11f * u, al(th.accent, 0.2f))
        textC(c, "🔥 ×${r.streak}", chip.centerX(), chip.centerY(), 12f * u, th.text, true)
    }

    // ------------------------------------------------------------ geometry
    val hudBottom = 120f * u
    val trayH = 100f * u
    val toolsH = 54f * u
    val frameM = 8f * u
    val avail = h - hudBottom - trayH - toolsH - 34f * u
    val bsz = min(w - 2f * (pad + frameM), avail - 2f * frameM)
    cs = bsz / 9f
    bx = (w - bsz) / 2f
    by = hudBottom + 6f * u + frameM + max(0f, (avail - bsz - 2f * frameM) / 2f)
    val frame = RectF(bx - frameM, by - frameM, bx + bsz + frameM, by + bsz + frameM)
    drawBoardFrame(c, frame, frameM)
    drawBoard(c, r)
    drawHintOutline(c, r)
    drawGhosts(c, r)
    drawBursts(c)

    // ------------------------------------------------------------ tools
    val ty = frame.bottom + 10f * u
    val gap = 6f * u
    val tw = (w - 2f * pad - 6f * gap) / 7f
    for ((i, tdef) in TOOLS.withIndex()) {
        val rc = RectF(pad + i * (tw + gap), ty, pad + i * (tw + gap) + tw, ty + toolsH - 4f * u)
        val active = r.tool == tdef.key || (tdef.key == "lightning" && r.tool.startsWith("lightning"))
        fillRR(c, rc, 14f * u, if (active) th.accent else th.surfaceBg)
        strokeRR(c, rc, 14f * u, if (active) th.accent else th.surfaceBorder, 1.4f * u)
        textC(c, tdef.icon, rc.centerX(), rc.top + rc.height() * 0.38f, 20f * u, if (active) th.accentText else th.text)
        val n = r.charge(tdef.key)
        val label = if (n > 0) "×$n" else "▶ AD"
        textC(c, label, rc.centerX(), rc.bottom - 10f * u, 10.5f * u, if (active) th.accentText else (if (n > 0) th.muted else th.accent), true)
        val key = tdef.key
        if (uiScreen == "playing") addHit(rc) { cmd("booster", args("kind" to key)) }
    }
    if (r.tool != "place") {
        val msg = "Tap the board to use it  ·  tap the tool again to cancel"
        textC(c, msg, w / 2f, ty - 1f * u, fit(msg, 11f * u, w - 24f * u, true), th.accent, true)
    }

    // ------------------------------------------------------------ tray
    val trayTop = ty + toolsH + 6f * u
    val slotGap = 10f * u
    val slotW = (w - 2f * pad - 2f * slotGap) / 3f
    for (i in 0 until 3) {
        val sr = trayRects[i]
        sr.set(pad + i * (slotW + slotGap), trayTop, pad + i * (slotW + slotGap) + slotW, h - 10f * u)
        val hinted = r.hint != null && r.hint[0] == i
        fillRR(c, sr, 18f * u, th.surfaceBg)
        strokeRR(c, sr, 18f * u, if (hinted) th.hint else th.surfaceBorder, if (hinted) 3f * u else 1.2f * u)
        if (i >= r.tray.size) continue
        val p = r.tray[i]
        if (p.used || dragIdx == i) continue
        val tcs = min(min((sr.width() - 18f * u) / p.cols, (sr.height() - 18f * u) / p.rows), cs * 0.72f)
        val ox = sr.centerX() - p.cols * tcs / 2f
        val oy = sr.centerY() - p.rows * tcs / 2f
        val tl = tiles()
        for (cell in p.cells) drawTile(c, ox + cell[1] * tcs, oy + cell[0] * tcs, tcs, tl[p.color.coerceIn(0, tl.size - 1)], 1f, false)
    }

    // dragged piece floats above the finger
    if (dragIdx in 0 until r.tray.size) {
        val p = r.tray[dragIdx]
        val tl = tiles()
        val ox = dragX - p.cols * cs / 2f
        val oy = dragY - 2.6f * cs - p.rows * cs / 2f
        for (cell in p.cells) drawTile(c, ox + cell[1] * cs, oy + cell[0] * cs, cs, tl[p.color.coerceIn(0, tl.size - 1)], 0.95f, false)
    }

    // ------------------------------------------------------------ notice toast
    val n = notice
    if (n != null) {
        val age = t - noticeAt
        if (age > 2400L) notice = null else {
            val a = if (age < 200L) age / 200f else if (age > 2000L) (2400L - age) / 400f else 1f
            val tsz = fit(n, 13f * u, w - 48f * u, true)
            val pw = measure(n, tsz, true) + 28f * u
            val pr = RectF(w / 2f - pw / 2f, hudBottom - 2f * u, w / 2f + pw / 2f, hudBottom + 26f * u)
            fillRR(c, pr, 14f * u, al(if (th.isDark) Color.WHITE else Color.parseColor("#222222"), 0.92f * a))
            textC(c, n, pr.centerX(), pr.centerY(), tsz, al(if (th.isDark) Color.BLACK else Color.WHITE, a), true)
        }
    }
}

fun GameView.drawBoardFrame(c: Canvas, f: RectF, m: Float) {
    val th = theme
    val fid = prof.getString("activeFrame")
    val fr = game.catalog.frame(fid)
    val pulse = 0.5f + 0.5f * sin(t / 280.0).toFloat()
    val outer = if (fid == "classic") th.frameOuter else fr.color
    if (fid == "fire_border" || fid == "crystal_ice" || fid == "neon_arc") {
        for (i in 3 downTo 1) {
            rect.set(f.left - i * 3f * u, f.top - i * 3f * u, f.right + i * 3f * u, f.bottom + i * 3f * u)
            fillRR(c, rect, 22f * u, al(fr.color, 0.10f + 0.10f * pulse))
        }
    }
    fillRR(c, f, 18f * u, outer)
    rect.set(f.left + m * 0.45f, f.top + m * 0.45f, f.right - m * 0.45f, f.bottom - m * 0.45f)
    fillRR(c, rect, 14f * u, th.frameInner)
    if (fid == "gold_trim" || fid == "carved_stone") {
        strokeRR(c, f, 18f * u, al(Color.WHITE, 0.35f), 1.5f * u)
        rect.set(f.left + m * 0.2f, f.top + m * 0.2f, f.right - m * 0.2f, f.bottom - m * 0.2f)
        strokeRR(c, rect, 16f * u, al(Color.BLACK, 0.25f), 1.2f * u)
    }
}

fun GameView.drawBoard(c: Canvas, r: RunV) {
    val th = theme
    val tl = tiles()
    val cr = RectF()
    for (row in 0 until 9) for (col in 0 until 9) {
        cellRect(row, col, cr)
        cr.inset(1.2f * u, 1.2f * u)
        fillRR(c, cr, 5f * u, if (((row / 3) + (col / 3)) % 2 == 0) th.cellLight else th.cellAlt)
    }
    // 3x3 box dividers
    strokeP.color = th.divider
    strokeP.strokeWidth = 2f * u
    for (i in 1..2) {
        c.drawLine(bx + i * 3f * cs, by, bx + i * 3f * cs, by + 9f * cs, strokeP)
        c.drawLine(bx, by + i * 3f * cs, bx + 9f * cs, by + i * 3f * cs, strokeP)
    }
    for (row in 0 until 9) for (col in 0 until 9) {
        val v = r.board[row * 9 + col]
        if (v == 0) continue
        val blossom = v >= 11
        val color = ((v - 1) % 10).coerceIn(0, tl.size - 1)
        var s = cs
        var ox = bx + col * cs
        var oy = by + row * cs
        val pt = pops[row * 9 + col]
        if (pt > 0L && t - pt < 220L) {
            val k = (t - pt) / 220f
            val sc = 0.55f + 0.45f * easeOutBack(k)
            s = cs * sc
            ox += (cs - s) / 2f
            oy += (cs - s) / 2f
        }
        drawTile(c, ox, oy, s, tl[color], 1f, blossom)
    }
}

fun GameView.drawHintOutline(c: Canvas, r: RunV) {
    val hint = r.hint ?: return
    if (hint[0] >= r.tray.size) return
    val p = r.tray[hint[0]]
    val pulse = 0.5f + 0.5f * sin(t / 220.0).toFloat()
    val cr = RectF()
    for (cell in p.cells) {
        cellRect(hint[1] + cell[0], hint[2] + cell[1], cr)
        cr.inset(2f * u, 2f * u)
        strokeRR(c, cr, 6f * u, al(theme.hint, 0.5f + 0.5f * pulse), 3f * u)
    }
}

fun GameView.drawGhosts(c: Canvas, r: RunV) {
    val th = theme
    val cr = RectF()
    val pulse = 0.55f + 0.45f * sin(t / 160.0).toFloat()
    if (dragIdx in 0 until r.tray.size) {
        val p = r.tray[dragIdx]
        for (cell in dragClear) {
            cellRect(cell[0], cell[1], cr)
            fillRR(c, cr, 5f * u, al(th.clearGlow, pulse))
        }
        for (cell in p.cells) {
            val rr = dragRow + cell[0]
            val cc = dragCol + cell[1]
            if (rr < 0 || rr > 8 || cc < 0 || cc > 8) continue
            cellRect(rr, cc, cr)
            cr.inset(1.5f * u, 1.5f * u)
            if (dragValid) {
                fillRR(c, cr, 6f * u, th.ghostValidFill)
                strokeRR(c, cr, 6f * u, th.ghostValidStroke, 2f * u)
            } else {
                fillRR(c, cr, 6f * u, th.ghostInvalidFill)
            }
        }
    }
    for (cell in hoverCells) {
        cellRect(cell[0], cell[1], cr)
        cr.inset(1.5f * u, 1.5f * u)
        fillRR(c, cr, 6f * u, al(th.hint, 0.35f + 0.3f * pulse))
        strokeRR(c, cr, 6f * u, th.hint, 2f * u)
    }
}

fun GameView.drawBursts(c: Canvas) {
    val it = bursts.iterator()
    val cr = RectF()
    while (it.hasNext()) {
        val b = it.next()
        val dt = (t - b.start).toFloat()
        if (dt > 1300f) { it.remove(); continue }
        // flash on cleared cells
        if (dt < 420f) {
            val k = 1f - dt / 420f
            for (cell in b.cells) {
                cellRect(cell[0], cell[1], cr)
                val grow = (1f - k) * cs * 0.25f
                cr.inset(-grow, -grow)
                fillRR(c, cr, 8f * u, al(b.color, 0.75f * k))
            }
            for (row in b.rows) {
                rect.set(bx, by + row * cs, bx + 9f * cs, by + (row + 1) * cs)
                fillRR(c, rect, 6f * u, al(Color.WHITE, 0.55f * k))
            }
            for (col in b.cols) {
                rect.set(bx + col * cs, by, bx + (col + 1) * cs, by + 9f * cs)
                fillRR(c, rect, 6f * u, al(Color.WHITE, 0.55f * k))
            }
        }
        // particles
        if (dt < 900f) {
            val k = 1f - dt / 900f
            for (i in 0 until b.n) {
                val x = bx + (b.px[i] + b.vx[i] * dt) * cs
                val y = by + (b.py[i] + b.vy[i] * dt + 0.0000028f * dt * dt) * cs
                circle(c, x, y, b.sz[i] * cs * (0.4f + 0.6f * k), al(b.color, k))
            }
        }
        // label
        if (dt < 1200f && theme.let { prof.getJSONObject("settings").optBoolean("textCalloutsEnabled", true) }) {
            val k = dt / 1200f
            val a = if (k < 0.12f) k / 0.12f else if (k > 0.7f) (1f - k) / 0.3f else 1f
            val size = (if (b.prio >= 3) 30f else if (b.prio == 2) 24f else 19f) * u
            val cy = by + 4.5f * cs - k * 28f * u - (if (b.prio >= 3) 8f * u else 0f)
            val label = b.label
            val sz = fit(label, size, 9f * cs - 10f * u, true)
            textC(c, label, w / 2f + 1.5f * u, cy + 2f * u, sz, al(Color.BLACK, 0.35f * a), true)
            textC(c, label, w / 2f, cy, sz, al(if (b.prio >= 3) b.color else Color.WHITE, a), true)
            if (b.sub.isNotEmpty()) textC(c, b.sub, w / 2f, cy + sz * 0.95f, fit(b.sub, 14f * u, 9f * cs, true), al(Color.WHITE, a * 0.95f), true)
        }
    }
}
