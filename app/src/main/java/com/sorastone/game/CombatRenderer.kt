package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws a Combat Arena match. Everything is vector geometry made in code: no images.
 * Decoration comes from the map seed and never affects collision.
 */

private class CTheme(val top: Int, val bottom: Int, val far: Int, val ground: Int, val edge: Int, val deco: Int)

private val THEMES = arrayOf(
    CTheme(0xFF0B1030.toInt(), 0xFF1B2A55.toInt(), 0xFF243562.toInt(), 0xFF1E2747.toInt(), 0xFF63E6FF.toInt(), 0), // grid
    CTheme(0xFF2B1B45.toInt(), 0xFFE08A52.toInt(), 0xFF7A4B5E.toInt(), 0xFF4A3440.toInt(), 0xFFFFB86B.toInt(), 1), // harbor
    CTheme(0xFF070720.toInt(), 0xFF2A1056.toInt(), 0xFF1D1650.toInt(), 0xFF17143A.toInt(), 0xFFFF4FD8.toInt(), 2), // neon
    CTheme(0xFF0D2A2A.toInt(), 0xFF5C9C6B.toInt(), 0xFF1F5440.toInt(), 0xFF3B3A2A.toInt(), 0xFF9BE15D.toInt(), 3), // jungle
    CTheme(0xFF16294A.toInt(), 0xFFBFE3F5.toInt(), 0xFF7FA6C9.toInt(), 0xFF4B6584.toInt(), 0xFFE8FBFF.toInt(), 4), // frost
    CTheme(0xFF1E4FA3.toInt(), 0xFFFFD9A0.toInt(), 0xFF8FB4E8.toInt(), 0xFF5B4A68.toInt(), 0xFF7CF5B5.toInt(), 5), // sky
    CTheme(0xFF23324F.toInt(), 0xFFD9A86C.toInt(), 0xFF6B6A78.toInt(), 0xFF4A4038.toInt(), 0xFFE7C27D.toInt(), 6), // wild
    CTheme(0xFF3A2A55.toInt(), 0xFFF2A65A.toInt(), 0xFF9C5B45.toInt(), 0xFF7A4A32.toInt(), 0xFFFFD08A.toInt(), 6), // canyon
    CTheme(0xFF120E12.toInt(), 0xFF5A2A22.toInt(), 0xFF3A2A30.toInt(), 0xFF2E2A33.toInt(), 0xFFFF8A3D.toInt(), 2), // factory
    CTheme(0xFF050D18.toInt(), 0xFF16324A.toInt(), 0xFF12283C.toInt(), 0xFF22303F.toInt(), 0xFF39FFD1.toInt(), 2), // metro
    CTheme(0xFF14233F.toInt(), 0xFF7FB3D5.toInt(), 0xFF4F6E8C.toInt(), 0xFF4C5560.toInt(), 0xFFF4E4B0.toInt(), 1), // fort
    CTheme(0xFF0A0705.toInt(), 0xFF241A12.toInt(), 0xFF2F2318.toInt(), 0xFF4A3826.toInt(), 0xFFFFC14D.toInt(), 6), // mine
)

private val SKIN_BODY = intArrayOf(0xFF4E6E58.toInt(), 0xFFB08D57.toInt(), 0xFF6D4AFF.toInt(), 0xFF8FC6E8.toInt(), 0xFFE08A00.toInt())
private val SKIN_TRIM = intArrayOf(0xFFB9D8A0.toInt(), 0xFF5A4326.toInt(), 0xFF39FFD1.toInt(), 0xFFEFFBFF.toInt(), 0xFFFFE27A.toInt())
private val GUN_SKIN = intArrayOf(0xFF9AA4B8.toInt(), 0xFF3CCB8F.toInt(), 0xFFFF6B35.toInt(), 0xFFFFD166.toInt())
private val TEAM_A = 0xFF3DA9FF.toInt() // you and your team: blue (yourself: white)
private val TEAM_B = 0xFFFF3B47.toInt() // enemies: red

private val path = Path()
private val oval = RectF()

private fun hash(a: Int, b: Int): Float {
    var x = a * 374761393 + b * 668265263
    x = (x xor (x ushr 13)) * 1274126177
    return ((x xor (x ushr 16)) and 0xffff) / 65535f
}

private fun GameView.line(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float) {
    strokeP.color = color
    strokeP.strokeWidth = width
    strokeP.strokeCap = Paint.Cap.ROUND
    c.drawLine(x1, y1, x2, y2, strokeP)
    strokeP.strokeCap = Paint.Cap.BUTT // the paint is shared with every other screen
}

private fun GameView.box(c: Canvas, l: Float, tp: Float, r: Float, b: Float, color: Int) {
    fillP.shader = null
    fillP.color = color
    c.drawRect(l, tp, r, b, fillP)
}

private fun GameView.poly(c: Canvas, color: Int, vararg p: Float) {
    path.reset()
    path.moveTo(p[0], p[1])
    var i = 2
    while (i < p.size) { path.lineTo(p[i], p[i + 1]); i += 2 }
    path.close()
    fillP.shader = null
    fillP.color = color
    c.drawPath(path, fillP)
}

// ============================================================================ match

internal fun GameView.drawCombatMatch(c: Canvas) {
    val g = cbt
    val v = g.v ?: return
    val map = g.map ?: return
    val th = THEMES[map.optInt("theme").coerceIn(0, THEMES.size - 1)]
    val seed = map.optLong("seed").toInt()
    val mw = map.optDouble("w").toFloat()
    val mh = map.optDouble("h").toFloat()
    val fighters = v.getJSONArray("f")
    val me = v.getJSONObject("me")
    val you = v.optInt("you")
    val myTeam = fighters.getJSONArray(you).getInt(1)
    val focus = fighters.getJSONArray(v.optInt("focus"))

    // ------------------------------------------------ camera
    val s = h / 390f
    val vw = w / s
    val vh = h / s
    // The player is always in the middle of the screen. While waiting to respawn the
    // camera travels to the spot where the player will come back.
    val alive = me.optBoolean("alive")
    if (alive && !g.wasAlive) { g.camSet = false; g.releaseAim() }
    g.wasAlive = alive
    val spot = if (alive) null else me.optJSONArray("spawn")
    val aimLook = if (alive && abs(g.aimX) + abs(g.aimY) > 0.3f) 1f else 0f
    val px = (spot?.optDouble(0) ?: focus.getDouble(2)).toFloat()
    val py = (spot?.optDouble(1) ?: focus.getDouble(3)).toFloat()
    val tx = px - vw / 2f + g.aimX * 70f * aimLook
    val ty = py - 24f - vh / 2f + g.aimY * 40f * aimLook
    if (!g.camSet) { g.camX = tx; g.camY = ty; g.camSet = true }
    val follow = if (spot != null) 0.09f else 0.2f
    g.camX += (tx - g.camX) * follow
    g.camY += (ty - g.camY) * follow
    g.shake *= 0.86f
    val sx = if (g.shake > 0.2f) sin(t * 0.09f) * g.shake else 0f
    val sy = if (g.shake > 0.2f) cos(t * 0.13f) * g.shake else 0f

    drawBack(c, th, seed, g.camX, g.camY, s, mh)

    c.save()
    c.clipRect(0f, 0f, w, h)
    c.scale(s, s)
    c.translate(-g.camX + sx, -g.camY + sy)
    val left = g.camX - 40f
    val right = g.camX + vw + 40f

    drawBounds(c, th, mw, mh, left, right, g.camY - 40f, g.camY + vh + 40f)
    drawRects(c, th, map.getJSONArray("rects"), v.optJSONArray("mv"), left, right, seed, mh, g.camY + vh + 40f)
    if (spot != null) drawSpawnSpot(c, px, py)
    drawLoot(c, v.getJSONArray("l"), left, right)

    // fighters and pets
    for (i in 0 until fighters.length()) {
        val f = fighters.getJSONArray(i)
        val x = f.getDouble(2).toFloat()
        val flags = f.getInt(6)
        if (flags and 1 == 0 || x < left || x > right) continue
        if (flags and 512 != 0) continue // hidden inside smoke
        drawFighter(c, f, i == you, f.getInt(1) == myTeam, g.names.getOrElse(i) { "" })
    }

    // lock-on brackets: who the FIRE button will shoot
    val target = if (alive) me.optJSONArray("target") else null
    if (target != null) {
        val x = target.getDouble(0).toFloat()
        val y = target.getDouble(1).toFloat()
        val r = 17f + sin(t / 140f) * 2f
        for (a in intArrayOf(-1, 1)) for (b in intArrayOf(-1, 1)) {
            line(c, x + a * r, y + b * r, x + a * (r - 7f), y + b * r, TEAM_B, 2f)
            line(c, x + a * r, y + b * r, x + a * r, y + b * (r - 7f), TEAM_B, 2f)
        }
    }

    // bullets
    val bullets = v.getJSONArray("b")
    for (i in 0 until bullets.length()) {
        val b = bullets.getJSONArray(i)
        val x = b.getDouble(0).toFloat()
        val y = b.getDouble(1).toFloat()
        val dx = b.getDouble(2).toFloat()
        val dy = b.getDouble(3).toFloat()
        val col = GUN_SKIN[b.getInt(5).coerceIn(0, 3)].let { if (b.getInt(5) == 0) 0xFFFFE8A3.toInt() else it }
        when (b.getInt(4)) {
            6 -> {
                line(c, x - dx * 1.4f, y - dy * 1.4f, x, y, al(0xFFFF9F43.toInt(), 0.6f), 5f)
                circle(c, x, y, 4.5f, col)
            }
            8 -> { // Agni Plasma bolt
                circle(c, x, y, 6.2f, al(0xFF56DCFF.toInt(), 0.35f))
                line(c, x - dx * 1.1f, y - dy * 1.1f, x, y, al(0xFF56DCFF.toInt(), 0.75f), 4.2f)
                circle(c, x, y, 3.2f, Color.WHITE)
            }
            10 -> { // Indra Railgun beam
                line(c, x - dx * 3.0f, y - dy * 3.0f, x, y, al(0xFFAE7BFF.toInt(), 0.55f), 7f)
                line(c, x - dx * 2.4f, y - dy * 2.4f, x, y, Color.WHITE, 2.4f)
            }
            7 -> { // Pulse Carbine crisp cyan tracer
                line(c, x - dx * 1.5f, y - dy * 1.5f, x, y, al(0xFF39E09B.toInt(), 0.42f), 4f)
                line(c, x - dx * 0.8f, y - dy * 0.8f, x, y, 0xFFCBFFE8.toInt(), 2f)
            }
            else -> {
                line(c, x - dx * 1.3f, y - dy * 1.3f, x, y, al(col, 0.35f), 4f)
                line(c, x - dx * 0.7f, y - dy * 0.7f, x, y, col, 1.8f)
            }
        }
    }

    val nades = v.getJSONArray("g")
    for (i in 0 until nades.length()) {
        val n = nades.getJSONArray(i)
        val x = n.getDouble(0).toFloat()
        val y = n.getDouble(1).toFloat()
        circle(c, x, y, 4.5f, intArrayOf(0xFF6BCB3A.toInt(), 0xFFB8C0CC.toInt(), 0xFFF5F5F5.toInt())[n.getInt(2).coerceIn(0, 2)])
        if ((t / 120) % 2 == 0L) circle(c, x, y - 4f, 1.6f, 0xFFFF4D4D.toInt())
    }

    drawFx(c)

    val smoke = v.getJSONArray("sm")
    for (i in 0 until smoke.length()) {
        val m = smoke.getJSONArray(i)
        val x = m.getDouble(0).toFloat()
        val y = m.getDouble(1).toFloat()
        val a = min(1f, m.getDouble(2).toFloat()) * 0.55f
        for (k in 0 until 9) {
            val ang = k * 0.7f + t / 1400f
            circle(c, x + cos(ang) * 42f * hash(k, 3), y + sin(ang * 1.3f) * 30f * hash(k, 5), 36f + 16f * hash(k, 7), al(0xFFB9C0CE.toInt(), a))
        }
    }

    // Battle Royale danger zone
    if (!v.isNull("z")) {
        val z = v.getJSONArray("z")
        val x0 = z.getDouble(0).toFloat()
        val x1 = z.getDouble(1).toFloat()
        val red = al(0xFFFF2E55.toInt(), 0.22f)
        if (x0 > left) box(c, left, g.camY - 20f, x0, g.camY + vh + 20f, red)
        if (x1 < right) box(c, x1, g.camY - 20f, right, g.camY + vh + 20f, red)
        for (edge in floatArrayOf(x0, x1)) line(c, edge, g.camY - 20f, edge, g.camY + vh + 20f, 0xFFFF5A76.toInt(), 3f)
    }
    c.restore()

    // screen effects
    val blind = me.optDouble("blind").toFloat()
    if (blind > 0f) box(c, 0f, 0f, w, h, al(if (reduced) 0xFF8890A0.toInt() else Color.WHITE, min(0.92f, blind)))
    if (t - g.hurtAt < 260L && !reduced) {
        strokeP.color = al(0xFFFF2E55.toInt(), 0.55f * (1f - (t - g.hurtAt) / 260f))
        strokeP.strokeWidth = 26f * cu
        c.drawRect(0f, 0f, w, h, strokeP)
    }
    drawHud(c, v, me, fighters, mw, mh)
}

private fun GameView.drawBack(c: Canvas, th: CTheme, seed: Int, camX: Float, camY: Float, s: Float, mh: Float) {
    fillP.color = Color.WHITE; fillP.colorFilter = null
    fillP.shader = LinearGradient(0f, 0f, 0f, h, th.top, th.bottom, Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, w, h, fillP)
    fillP.shader = null
    // sun or moon
    circle(c, w * (0.2f + 0.6f * hash(seed, 1)), h * 0.18f, h * 0.075f, al(th.edge, 0.55f))
    circle(c, w * (0.2f + 0.6f * hash(seed, 1)), h * 0.18f, h * 0.12f, al(th.edge, 0.12f))
    if (th.deco == 0 || th.deco == 2) for (i in 0 until 50) circle(c, hash(seed, i) * w, hash(seed, i + 99) * h * 0.6f, 1.6f, al(Color.WHITE, 0.25f + 0.5f * hash(i, seed)))
    // two parallax layers
    for (layer in 0 until 2) {
        val par = if (layer == 0) 0.18f else 0.42f
        val step = (if (layer == 0) 150f else 110f) * s
        val base = h * (if (layer == 0) 0.8f else 0.95f) + (mh * 0.5f - camY) * par * 0.25f * s
        val color = al(th.far, if (layer == 0) 0.55f else 0.85f)
        val off = -(camX * par * s) % step
        val first = (camX * par * s / step).toInt()
        var i = -1
        while (i * step < w + step) {
            val x = off + i * step
            val n = first + i
            val hh = h * (0.14f + 0.3f * hash(seed + layer, n))
            when (th.deco) {
                1 -> { // containers and cranes
                    box(c, x, base - hh * 0.55f, x + step * 0.8f, h, color)
                    if (n % 3 == 0) { line(c, x + step * 0.4f, base - hh * 1.4f, x + step * 0.4f, base, color, 6f * s); line(c, x + step * 0.4f, base - hh * 1.4f, x + step * 1.1f, base - hh * 1.4f, color, 5f * s) }
                }
                2, 0 -> { // towers with lit windows
                    box(c, x, base - hh, x + step * 0.72f, h, color)
                    if (layer == 1) for (k in 0 until 9) if (hash(n, k) > 0.55f) box(c, x + (8f + (k % 3) * 24f) * s, base - hh + (12f + (k / 3) * 22f) * s, x + (16f + (k % 3) * 24f) * s, base - hh + (20f + (k / 3) * 22f) * s, al(th.edge, 0.55f))
                }
                3 -> { // trees
                    box(c, x + step * 0.45f, base - hh * 0.7f, x + step * 0.55f, h, color)
                    circle(c, x + step * 0.5f, base - hh * 0.8f, step * 0.42f, color)
                    circle(c, x + step * 0.2f, base - hh * 0.55f, step * 0.3f, color)
                }
                5 -> { // clouds
                    val yy = h * (0.3f + 0.4f * hash(seed + layer, n)) + sin(t / 2600f + n) * 6f * s
                    for (k in 0 until 4) circle(c, x + k * 22f * s, yy + sin(k * 2f) * 7f * s, (18f + 9f * hash(n, k)) * s, al(Color.WHITE, 0.28f + layer * 0.14f))
                }
                else -> { // mountains
                    poly(c, color, x - step * 0.35f, h, x + step * 0.5f, base - hh, x + step * 1.35f, h)
                    if (th.deco == 4) poly(c, al(Color.WHITE, 0.55f), x + step * 0.32f, base - hh * 0.78f, x + step * 0.5f, base - hh, x + step * 0.68f, base - hh * 0.78f)
                }
            }
            i++
        }
    }
    // falling snow / drifting leaves
    if (!reduced && (th.deco == 4 || th.deco == 3)) for (i in 0 until 34) {
        val x = (hash(i, 11) * w + t * (0.01f + 0.02f * hash(i, 12))) % w
        val y = (hash(i, 13) * h + t * (0.03f + 0.03f * hash(i, 14))) % h
        circle(c, x, y, 1.2f + 2f * hash(i, 15), al(if (th.deco == 4) Color.WHITE else th.edge, 0.55f))
    }
}

/** Walls outside the arena, so the camera can stay centred on the player at the edges. */
private fun GameView.drawBounds(c: Canvas, th: CTheme, mw: Float, mh: Float, left: Float, right: Float, top: Float, bottom: Float) {
    val wall = al(Color.BLACK, 0.72f)
    if (left < 0f) { box(c, left, top, 0f, bottom, wall); box(c, -4f, top, 0f, bottom, th.edge) }
    if (right > mw) { box(c, mw, top, right, bottom, wall); box(c, mw, top, mw + 4f, bottom, th.edge) }
    if (bottom > mh) box(c, max(left, 0f), mh, min(right, mw), bottom, wall)
}

private fun GameView.drawSpawnSpot(c: Canvas, x: Float, y: Float) {
    val pulse = (t % 900L) / 900f
    box(c, x - 11f, y - 130f, x + 11f, y, al(Color.WHITE, 0.14f))
    box(c, x - 4f, y - 130f, x + 4f, y, al(TEAM_A, 0.5f))
    strokeP.strokeWidth = 2.5f
    strokeP.color = al(Color.WHITE, 1f - pulse)
    oval.set(x - 14f - 24f * pulse, y - 5f - 8f * pulse, x + 14f + 24f * pulse, y + 5f + 8f * pulse)
    c.drawOval(oval, strokeP)
    circle(c, x, y - 42f, 7f, al(Color.WHITE, 0.55f))
    line(c, x, y - 34f, x, y - 16f, al(Color.WHITE, 0.55f), 12f)
    textC(c, "YOU SPAWN HERE", x, y - 62f, 10f, Color.WHITE, true)
}

private fun GameView.drawRects(c: Canvas, th: CTheme, rects: JSONArray, movers: JSONArray?, left: Float, right: Float, seed: Int, mh: Float, bottom: Float) {
    for (i in 0 until rects.length()) {
        val r = rects.getJSONArray(i)
        var x = r.getDouble(0).toFloat()
        var y = r.getDouble(1).toFloat()
        val rw = r.getDouble(2).toFloat()
        var rh = r.getDouble(3).toFloat()
        var moving = false
        if (movers != null) for (m in 0 until movers.length()) {
            val p = movers.getJSONArray(m)
            if (p.getInt(0) == i) { x = p.getDouble(1).toFloat(); y = p.getDouble(2).toFloat(); moving = true }
        }
        if (x > right || x + rw < left) continue
        // ground that reaches the bottom of the arena continues to the bottom of the screen
        if (r.getInt(4) == 0 && y + rh >= mh - 45f) rh = max(rh, bottom - y)
        when (r.getInt(4)) {
            1 -> {
                oval.set(x, y, x + rw, y + 8f)
                fillRR(c, oval, 4f, th.ground)
                line(c, x + 3f, y + 1f, x + rw - 3f, y + 1f, if (moving) C_MINE else th.edge, if (moving) 3.4f else 2.2f)
                var k = x + 12f
                while (k < x + rw - 6f) { line(c, k, y + 8f, k + 5f, y + 13f, al(th.edge, 0.35f), 1.4f); k += 22f }
            }
            2 -> {
                box(c, x, y + 4f, x + rw, max(y + rh, mh + 40f), al(0xFFFF3D6E.toInt(), 0.55f))
                var k = x
                while (k < x + rw) {
                    circle(c, k + 6f, y + 5f + sin(t / 220f + k * 0.09f) * 3f, 6f, al(0xFFFF7A93.toInt(), 0.8f))
                    k += 12f
                }
            }
            else -> {
                box(c, x, y, x + rw, y + rh, th.ground)
                box(c, x, y, x + rw, y + 4f, th.edge)
                box(c, x, y + 4f, x + rw, y + 9f, al(th.edge, 0.22f))
                box(c, x, y + 4f, x + 3f, y + rh, al(Color.WHITE, 0.08f))
                box(c, x + rw - 3f, y + 4f, x + rw, y + rh, al(Color.BLACK, 0.25f))
                // panel seams and rivets
                var k = max(x + 34f, left - (left - x) % 34f)
                while (k < min(x + rw - 8f, right)) {
                    line(c, k, y + 12f, k, y + rh - 4f, al(Color.BLACK, 0.18f), 1.5f)
                    if (hash(seed + i, k.toInt()) > 0.6f) circle(c, k + 8f, y + 18f, 1.8f, al(th.edge, 0.5f))
                    k += 34f
                }
            }
        }
    }
}

private fun GameView.drawLoot(c: Canvas, loot: JSONArray, left: Float, right: Float) {
    for (i in 0 until loot.length()) {
        val l = loot.getJSONArray(i)
        val x = l.getDouble(0).toFloat()
        if (x < left || x > right) continue
        val y = l.getDouble(1).toFloat() - 10f + sin(t / 300f + x) * 2f
        val kind = l.getInt(2)
        val col = intArrayOf(0xFFFFD166.toInt(), 0xFFB8C0CC.toInt(), 0xFF5CF29A.toInt(), 0xFF63A8FF.toInt(), 0xFFB58CFF.toInt(), 0xFF9BE15D.toInt())[kind.coerceIn(0, 5)]
        circle(c, x, y, 11f, al(col, 0.22f))
        when (kind) {
            0 -> drawGun(c, x - 9f, y, 0f, l.getInt(3), col, 1f)
            2 -> { box(c, x - 6f, y - 2f, x + 6f, y + 2f, col); box(c, x - 2f, y - 6f, x + 2f, y + 6f, col) }
            3 -> poly(c, col, x - 7f, y - 6f, x + 7f, y - 6f, x + 5f, y + 7f, x - 5f, y + 7f)
            4 -> { oval.set(x - 7f, y - 7f, x + 7f, y + 7f); fillP.color = col; c.drawArc(oval, 180f, 180f, true, fillP) }
            5 -> circle(c, x, y, 5f, col)
            else -> for (k in -1..1) box(c, x + k * 4f - 1.4f, y - 5f, x + k * 4f + 1.4f, y + 5f, col)
        }
    }
}

/** Weapon built from simple shapes, pointing along `ang` from the hand. */
private fun GameView.drawGun(c: Canvas, x: Float, y: Float, ang: Float, w: Int, color: Int, flip: Float, attach: Int = 0) {
    c.save()
    c.translate(x, y)
    c.rotate(ang * 180f / PI.toFloat())
    if (flip < 0f) c.scale(1f, -1f)
    val wi = w.coerceIn(0, 10)
    // 0 pistol, 1 smg, 2 rifle, 3 shotgun, 4 sniper, 5 lmg, 6 rocket, 7 burst, 8 plasma, 9 minigun, 10 railgun
    val len = floatArrayOf(10f, 14f, 21f, 18f, 28f, 23f, 22f, 22f, 20f, 25f, 30f)[wi]
    val thick = floatArrayOf(3.6f, 4.4f, 4.4f, 5.2f, 3.6f, 6f, 8f, 4.6f, 5.6f, 7.6f, 5.0f)[wi]
    val body = 0xFF232838.toInt()
    val dark = 0xFF141824.toInt()
    // stock for long guns
    if (wi >= 2 && wi != 9) box(c, -8f, -thick * 0.45f, -2f, thick * 0.4f, dark)
    // main receiver
    box(c, -3f, -thick / 2f, len, thick / 2f, body)
    box(c, -1f, -thick / 2f, len * 0.65f, -thick / 2f + 1.9f, color)
    // pistol grip
    box(c, -0.5f, thick / 2f, 3f, thick / 2f + 5.2f, dark)
    when (wi) {
        1, 2, 5, 7 -> { // mags
            val mh = if (attach == 2) 8.2f else if (attach == 4) 4.6f else 6.2f
            box(c, 6f, thick / 2f, 9.2f, thick / 2f + mh, color)
        }
        3 -> { // pump shotgun forend
            box(c, 7f, thick * 0.35f, 13f, thick * 0.85f, color)
            box(c, len - 2f, -thick * 0.42f, len + 2.5f, thick * 0.42f, dark)
        }
        4 -> { // sniper scope + long barrel
            box(c, 4f, -thick / 2f - 3.6f, 13f, -thick / 2f, color)
            box(c, len, -1.2f, len + 5f, 1.2f, dark)
        }
        6 -> { // rocket tube bell
            circle(c, len, 0f, 4.8f, color)
            box(c, len - 4f, -thick * 0.55f, len + 1f, thick * 0.55f, dark)
        }
        8 -> { // Agni Plasma glowing core + prongs
            box(c, 5f, -1.4f, len - 2f, 1.4f, 0xFF56DCFF.toInt())
            box(c, len - 3f, -thick * 0.65f, len + 2f, -thick * 0.25f, color)
            box(c, len - 3f, thick * 0.25f, len + 2f, thick * 0.65f, color)
        }
        9 -> { // Chakra Minigun multi-barrels + ammo drum
            for (dy in floatArrayOf(-2.4f, 0f, 2.4f)) box(c, 6f, dy - 0.9f, len + 4f, dy + 0.9f, dark)
            box(c, 2f, thick / 2f, 10f, thick / 2f + 7f, color)
            box(c, -2f, -thick / 2f - 3.2f, 6f, -thick / 2f, dark)
        }
        10 -> { // Indra Railgun dual energized rails
            box(c, 3f, -thick * 0.68f, len + 4f, -thick * 0.22f, color)
            box(c, 3f, thick * 0.22f, len + 4f, thick * 0.68f, color)
            box(c, 5f, -1.0f, len + 1f, 1.0f, 0xFFAE7BFF.toInt())
            box(c, 3f, -thick / 2f - 3.2f, 10f, -thick / 2f - 0.4f, 0xFF56DCFF.toInt())
        }
    }
    // Pulse Carbine glowing burst chevron
    if (wi == 7) box(c, 10f, -1.0f, len - 1f, 1.0f, 0xFF39E09B.toInt())
    // Attachments: 1 scope, 2 big mag, 3 grip, 4 fast loader
    if (attach == 1 && wi != 4) box(c, 4f, -thick / 2f - 3.2f, 11.5f, -thick / 2f - 0.4f, 0xFF56DCFF.toInt())
    if (attach == 3) box(c, 10f, thick / 2f, 12.6f, thick / 2f + 4.8f, 0xFFFFCA4B.toInt())
    c.restore()
}

/** Live oversized preview card for the Combat Arena Loadout tab. */
fun GameView.drawGunPreview(c: Canvas, rect: RectF, weaponIdx: Int, wskinIdx: Int, attachIdx: Int, name: String) {
    fillRR(c, rect, 16f * u, 0xEE0D152C.toInt())
    strokeRR(c, rect, 16f * u, 0x8856DCFF.toInt(), 1.4f * u)
    val skinCol = intArrayOf(0xFF9EB4D8.toInt(), 0xFF39E09B.toInt(), 0xFFFF6B3D.toInt(), 0xFFFFCA4B.toInt())[wskinIdx.coerceIn(0, 3)]
    // subtle blueprint grid behind weapon
    strokeP.color = al(0xFF56DCFF.toInt(), 0.1f)
    strokeP.strokeWidth = 1f
    var gx = rect.left + 16f * u
    while (gx < rect.right - 8f * u) { c.drawLine(gx, rect.top + 8f * u, gx, rect.bottom - 8f * u, strokeP); gx += 22f * u }
    var gy = rect.top + 14f * u
    while (gy < rect.bottom - 8f * u) { c.drawLine(rect.left + 8f * u, gy, rect.right - 8f * u, gy, strokeP); gy += 22f * u }
    // soft glow
    circle(c, rect.centerX() + 10f * u, rect.centerY() - 2f * u, 34f * u, al(skinCol, 0.16f))
    // scaled procedural gun
    c.save()
    c.translate(rect.centerX() - 28f * u, rect.centerY() + 2f * u)
    val sc = min(rect.width() / 66f, rect.height() / 30f) * 0.72f
    c.scale(sc, sc)
    drawGun(c, 0f, 0f, -0.05f, weaponIdx, skinCol, 1f, attachIdx)
    c.restore()
    textL(c, name.uppercase(), rect.left + 12f * u, rect.top + 16f * u, 11.5f * u, 0xFFF3F7FF.toInt(), true)
    val skNames = arrayOf("Steel", "Jade", "Lava", "Suvarna")
    textR(c, skNames[wskinIdx.coerceIn(0, 3)], rect.right - 12f * u, rect.top + 16f * u, 10.5f * u, skinCol, true)
}

private val OUTLINE_MINE = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
private val OUTLINE_ALLY = PorterDuffColorFilter(TEAM_A, PorterDuff.Mode.SRC_IN)
private val OUTLINE_ENEMY = PorterDuffColorFilter(TEAM_B, PorterDuff.Mode.SRC_IN)

/** A fighter with a coloured border: white = you, blue = team mate, red = enemy. */
private fun GameView.drawFighter(c: Canvas, f: JSONArray, mine: Boolean, ally: Boolean, name: String) {
    val x = f.getDouble(2).toFloat()
    val y = f.getDouble(3).toFloat()
    val face = f.getDouble(4).toFloat()
    val downed = f.getInt(6) and 2048 != 0
    c.save()
    if (downed) c.rotate(-face * 68f, x, y - 6f)
    // the border is the same figure stamped four times in one flat colour behind it
    val filter = if (mine) OUTLINE_MINE else if (ally) OUTLINE_ALLY else OUTLINE_ENEMY
    fillP.colorFilter = filter
    strokeP.colorFilter = filter
    for (dx in floatArrayOf(-1.7f, 1.7f)) for (dy in floatArrayOf(-1.7f, 1.7f)) {
        c.save()
        c.translate(dx, dy)
        drawBody(c, f, ally, false)
        c.restore()
    }
    fillP.colorFilter = null
    strokeP.colorFilter = null // shared paints: always put them back
    drawBody(c, f, ally, true)
    c.restore()
    drawTags(c, f, mine, ally, name)
}

/** Procedural rig: legs, torso, head, arms and backpack driven by the fighter's state. */
private fun GameView.drawBody(c: Canvas, f: JSONArray, ally: Boolean, effects: Boolean) {
    val x = f.getDouble(2).toFloat()
    val y = f.getDouble(3).toFloat()
    val face = f.getDouble(4).toFloat()
    val aim = f.getDouble(5).toFloat()
    val flags = f.getInt(6)
    val crouch = flags and 2 != 0
    val ground = flags and 4 != 0
    val block = flags and 8 != 0
    val jet = flags and 16 != 0
    val stun = flags and 32 != 0
    val mv = f.getInt(11)
    val prog = f.getDouble(12).toFloat()
    val vx = f.getDouble(13).toFloat()
    val skin = f.getInt(14).coerceIn(0, SKIN_BODY.size - 1)
    val body = SKIN_BODY[skin]
    val trim = SKIN_TRIM[skin]
    val dark = 0xFF171B2C.toInt()
    val k = if (crouch) 0.7f else 1f
    val team = if (ally) TEAM_A else TEAM_B

    if (effects) circle(c, x, y - 1f, 9f, al(Color.BLACK, if (ground) 0.28f else 0.1f))
    if (effects && flags and 1024 != 0) for (i in 1..3) circle(c, x - face * i * 10f, y - 24f, 8f - i, al(team, 0.25f - i * 0.05f))

    val hipY = y - 18f * k
    val shY = y - 34f * k
    val headY = y - 42f * k
    val lean = (vx / 215f).coerceIn(-1.2f, 1.2f) * 3f
    val kick = if (mv >= 4) sin(prog * PI.toFloat()) else 0f
    val punch = if (mv in 0..3) sin(prog * PI.toFloat()) else 0f

    // backpack + jet flame
    oval.set(x - face * 12f - 4f, shY, x - face * 12f + 4f, shY + 14f * k)
    fillRR(c, oval, 3f, dark)
    if (jet) {
        val fl = 10f + 6f * hash((t / 40).toInt(), skin)
        poly(c, 0xFFFF9F43.toInt(), x - face * 16f, shY + 14f, x - face * 8f, shY + 14f, x - face * 12f, shY + 14f + fl)
        poly(c, 0xFFFFF3B0.toInt(), x - face * 14f, shY + 14f, x - face * 10f, shY + 14f, x - face * 12f, shY + 14f + fl * 0.6f)
    }

    // legs
    val phase = x * 0.11f
    val running = ground && abs(vx) > 20f
    for (side in intArrayOf(-1, 1)) {
        val swing = if (running) sin(phase + side * PI.toFloat() / 2f) else if (!ground) side * 0.45f else side * 0.3f
        var footX = x + swing * 9f
        var footY = y - if (running) max(0f, cos(phase + side * PI.toFloat() / 2f)) * 6f else if (!ground) 4f else 0f
        var kneeX = (x + footX) / 2f + face * 3f
        var kneeY = (hipY + footY) / 2f + if (crouch) 2f else 0f
        if (kick > 0f && side == 1) {
            val kh = if (mv == 5) y - 7f else if (mv == 6) y - 26f else y - 19f
            footX = x + face * (8f + 30f * kick)
            footY = y + (kh - y) * kick
            kneeX = x + face * (4f + 14f * kick)
            kneeY = (hipY + footY) / 2f
        }
        val col = if (side < 0) dark else 0xFF2C3350.toInt()
        line(c, x, hipY, kneeX, kneeY, col, 6f)
        line(c, kneeX, kneeY, footX, footY - 2f, col, 5f)
        line(c, footX, footY - 2f, footX + face * 4f, footY - 2f, trim, 3.6f)
    }

    // torso and vest
    line(c, x, hipY - 1f, x + lean, shY + 2f, body, 13f)
    if (f.getInt(8) > 0) line(c, x + lean * 0.4f, hipY - 5f, x + lean, shY + 4f, al(trim, 0.75f), 8f)
    line(c, x - 6f, hipY, x + 6f, hipY, dark, 3f)

    // head, visor, helmet
    val hx = x + lean * 1.2f
    circle(c, hx, headY, 7.2f, 0xFFE8B48C.toInt())
    box(c, hx + face * 1f - 3f, headY - 2.5f, hx + face * 4f + 3f, headY + 0.8f, dark)
    box(c, hx + face * 3f - 2f, headY - 2f, hx + face * 3f + 2.5f, headY, trim)
    oval.set(hx - 8.4f, headY - 9f, hx + 8.4f, headY + 6f)
    fillP.shader = null
    fillP.color = if (f.getInt(9) > 0) body else dark
    c.drawArc(oval, 180f, 180f, true, fillP)
    line(c, hx - 8f, headY - 2.6f, hx + 8f, headY - 2.6f, trim, 1.6f)

    // arms and weapon
    val ax = x + lean
    val ay = shY + 4f
    val gunColor = GUN_SKIN[f.getInt(15).coerceIn(0, 3)]
    if (block) {
        line(c, ax, ay, ax + face * 9f, ay + 6f, body, 4.6f)
        line(c, ax + face * 9f, ay + 6f, ax + face * 10f, ay - 7f, 0xFFE8B48C.toInt(), 4.6f)
        oval.set(x - 20f, y - 48f * k, x + 20f, y + 2f)
        strokeP.color = al(0xFF63E6FF.toInt(), 0.75f)
        strokeP.strokeWidth = 2.6f
        c.drawArc(oval, if (face > 0) -60f else 120f, 120f, false, strokeP)
    } else if (punch > 0f) {
        val up = if (mv == 3) -16f * punch else if (mv == 2) -5f * punch else 0f
        val fistX = ax + face * (6f + 22f * punch)
        line(c, ax, ay, ax + face * 8f, ay + 7f, body, 4.6f)
        line(c, ax + face * 8f, ay + 7f, fistX, ay + up, 0xFFE8B48C.toInt(), 4.6f)
        circle(c, fistX, ay + up, 3.8f, trim)
    } else {
        val handX = ax + cos(aim) * 10f
        val handY = ay + sin(aim) * 10f
        line(c, ax, ay, (ax + handX) / 2f, (ay + handY) / 2f + 5f, body, 4.8f)
        line(c, (ax + handX) / 2f, (ay + handY) / 2f + 5f, handX, handY, 0xFFE8B48C.toInt(), 4.2f)
        drawGun(c, handX, handY, aim, f.getInt(10), gunColor, if (cos(aim) < 0f) -1f else 1f)
        circle(c, handX, handY, 2.8f, trim)
    }

    if (!effects) return
    // status
    if (flags and 64 != 0 && (t / 90) % 2 == 0L) circle(c, x, y - 23f * k, 27f, al(Color.WHITE, 0.16f))
    if (f.getInt(17) > 0) {
        circle(c, x, y - 23f * k, 29f, al(0xFF9B8CFF.toInt(), 0.18f))
        strokeP.color = al(0xFFB9ADFF.toInt(), 0.8f); strokeP.strokeWidth = 1.6f
        c.drawCircle(x, y - 23f * k, 29f, strokeP)
    }
    if (stun) for (i in 0 until 3) { val a = t / 160f + i * 2.1f; circle(c, hx + cos(a) * 11f, headY - 13f + sin(a) * 3f, 2f, 0xFFFFD166.toInt()) }
    if (flags and 256 != 0) { strokeP.color = 0xFFFFD166.toInt(); strokeP.strokeWidth = 1.4f; c.drawRect(x - 13f, y - 52f * k, x + 13f, y + 2f, strokeP) }
}

private fun GameView.drawTags(c: Canvas, f: JSONArray, mine: Boolean, ally: Boolean, name: String) {
    val x = f.getDouble(2).toFloat()
    val y = f.getDouble(3).toFloat()
    val face = f.getDouble(4).toFloat()
    val flags = f.getInt(6)
    val k = if (flags and 2 != 0) 0.7f else 1f
    val team = if (ally) TEAM_A else TEAM_B
    val headY = y - 42f * k

    // team marker: shape as well as colour (circle = ally, diamond = enemy)
    val my = headY - 17f
    if (mine) poly(c, C_MINE, x - 5f, my - 5f, x + 5f, my - 5f, x, my + 2f)
    else {
        if (ally) circle(c, x, my - 8f, 3f, team) else poly(c, team, x, my - 12f, x + 4f, my - 8f, x, my - 4f, x - 4f, my - 8f)
        box(c, x - 13f, my - 1f, x + 13f, my + 2.4f, al(Color.BLACK, 0.55f))
        box(c, x - 13f, my - 1f, x - 13f + 26f * (f.getInt(7) / 100f), my + 2.4f, team)
        if (ally) textC(c, name, x, my - 17f, 8f, al(Color.WHITE, 0.85f), true)
    }
    if (flags and 2048 != 0 && !mine) textC(c, if (ally) "✚ STAND CLOSE" else "DOWN", x, my - 28f, 9f, if (ally) 0xFF5CF29A.toInt() else TEAM_B, true)

    val pet = f.getInt(16)
    if (pet >= 0) drawPet(c, pet, x - face * 24f, y - 44f * k + sin(t / 260f + x * 0.02f) * 3f, face, y)
}

private const val C_MINE = -0x2e9a // gold

private fun GameView.drawPet(c: Canvas, pet: Int, x: Float, y: Float, face: Float, ground: Float) {
    when (pet) {
        0 -> { // drone
            oval.set(x - 6f, y - 3f, x + 6f, y + 4f); fillRR(c, oval, 3f, 0xFF2C3350.toInt())
            val r = 5f * abs(sin(t / 30f)) + 2f
            line(c, x - 7f - r, y - 6f, x - 7f + r, y - 6f, 0xFFBDF3FF.toInt(), 1.2f)
            line(c, x + 7f - r, y - 6f, x + 7f + r, y - 6f, 0xFFBDF3FF.toInt(), 1.2f)
            circle(c, x + face * 2f, y, 1.8f, 0xFF63E6FF.toInt())
        }
        1 -> { // beetle
            val gy = ground - 5f
            circle(c, x, gy, 6f, 0xFF2FA37A.toInt()); circle(c, x + face * 6f, gy + 1f, 3f, 0xFF171B2C.toInt())
            line(c, x, gy - 6f, x, gy + 5f, 0xFFB9F5D8.toInt(), 1f)
            for (i in -1..1) line(c, x + i * 3f, gy + 4f, x + i * 4f + sin(t / 80f + i) * 1.5f, gy + 7f, 0xFF171B2C.toInt(), 1.2f)
        }
        2 -> { // fox
            val gy = ground - 7f
            oval.set(x - 8f, gy - 4f, x + 6f, gy + 4f); fillRR(c, oval, 4f, 0xFFE8743B.toInt())
            poly(c, 0xFFE8743B.toInt(), x + face * 4f, gy - 3f, x + face * 14f, gy, x + face * 7f, gy - 10f)
            line(c, x - face * 7f, gy, x - face * 15f, gy - 7f + sin(t / 140f) * 2f, 0xFFFFB27A.toInt(), 4f)
            for (i in intArrayOf(-5, 4)) line(c, x + i, gy + 3f, x + i + sin(t / 90f + i) * 2f, gy + 7f, 0xFF7A3A1C.toInt(), 1.8f)
        }
        else -> { // mynah
            val flap = sin(t / 90f) * 6f
            circle(c, x, y, 4.6f, 0xFFFFD166.toInt()); circle(c, x + face * 4f, y - 3f, 3f, 0xFF2C3350.toInt())
            poly(c, 0xFFE8A200.toInt(), x, y, x - face * 9f, y - flap, x - face * 2f, y + 3f)
        }
    }
}

private fun GameView.drawFx(c: Canvas) {
    val it = cbt.fx.iterator()
    while (it.hasNext()) {
        val p = it.next()
        val age = t - p.born
        if (age >= p.life) { it.remove(); continue }
        val k = age / p.life.toFloat()
        val s = age / 1000f
        val x = p.x + p.vx * s
        val y = p.y + p.vy * s + if (p.kind == 0) 160f * s * s else 0f
        when (p.kind) {
            0 -> line(c, x, y, x - p.vx * 0.025f, y - p.vy * 0.025f, al(p.color, 1f - k), p.size)
            1 -> {
                strokeP.color = al(p.color, 1f - k); strokeP.strokeWidth = 8f * (1f - k) + 1f
                c.drawCircle(x, y, p.size * (0.25f + 0.75f * k), strokeP)
                circle(c, x, y, p.size * 0.5f * (1f - k), al(p.color, 0.5f * (1f - k)))
            }
            2 -> textC(c, p.text, x, y, p.size, al(p.color, 1f - k * k), true)
            3 -> {
                circle(c, x, y, p.size, al(p.color, 0.85f * (1f - k)))
                circle(c, x, y, p.size * 2.2f, al(p.color, 0.2f * (1f - k)))
            }
        }
    }
}

// ============================================================================ HUD

private fun GameView.bar(c: Canvas, x: Float, y: Float, wd: Float, ht: Float, frac: Float, color: Int) {
    oval.set(x, y, x + wd, y + ht)
    fillRR(c, oval, ht / 2f, 0x99050814.toInt())
    if (frac > 0.01f) { oval.set(x, y, x + max(ht, wd * min(1f, frac)), y + ht); fillRR(c, oval, ht / 2f, color) }
}

private fun GameView.drawHud(c: Canvas, v: JSONObject, me: JSONObject, fighters: JSONArray, mw: Float, mh: Float) {
    val g = cbt
    val k = cu
    val hp = me.optInt("hp")
    // vitals
    bar(c, 10f * k, 10f * k, 150f * k, 13f * k, hp / 100f, if (hp > 35) 0xFF5CF29A.toInt() else 0xFFFF4D6D.toInt())
    textC(c, "❤ $hp", 85f * k, 16.5f * k, 10f * k, Color.WHITE, true)
    bar(c, 10f * k, 27f * k, 74f * k, 7f * k, me.optInt("vest") / 60f, 0xFF63A8FF.toInt())
    bar(c, 88f * k, 27f * k, 72f * k, 7f * k, me.optInt("helm") / 40f, 0xFFB58CFF.toInt())
    bar(c, 10f * k, 38f * k, 150f * k, 6f * k, me.optDouble("fuel").toFloat(), 0xFFFF9F43.toInt())
    bar(c, 10f * k, 48f * k, 150f * k, 5f * k, me.optDouble("stam").toFloat(), 0xFFFFE27A.toInt())

    // score line
    val mode = v.optString("mode")
    val left = v.optInt("left", -1)
    val clock = if (left < 0) "" else "  ${left / 60}:${(left % 60).toString().padStart(2, '0')}  "
    val head = when (mode) {
        "tdm" -> v.getJSONArray("sc").let {
            val mine = fighters.getJSONArray(v.optInt("you")).getInt(1).coerceIn(0, 1)
            "🔵 ${it.getInt(mine)}$clock${it.getInt(1 - mine)} 🔴"
        }
        "ffa" -> "You ${me.optInt("kills")}$clock Best ${v.optInt("leader")}"
        "br" -> "Alive ${v.optInt("alive")}" + (if (v.optInt("teams") < v.optInt("alive")) " · Squads ${v.optInt("teams")}" else "") + "   Kills ${me.optInt("kills")}"
        else -> "Training · Kills ${me.optInt("kills")}"
    }
    val hw = measure(head, 13f * k, true) + 26f * k
    oval.set(w / 2f - hw / 2f, 6f * k, w / 2f + hw / 2f, 30f * k)
    fillRR(c, oval, 12f * k, 0xB30A0F22.toInt())
    textC(c, head, w / 2f, 18f * k, 13f * k, Color.WHITE, true)
    if (!v.isNull("z")) {
        val z = v.getJSONArray("z")
        val msg = if (z.getBoolean(2)) "Zone shrinking ${z.getInt(3)}s" else "Next shrink ${max(0, z.getInt(3))}s"
        textC(c, msg, w / 2f, 40f * k, 10f * k, 0xFFFF8FA3.toInt(), true)
    }

    // minimap: allies, pulse reveals and pet ping only
    val mmW = 130f * k
    val mmH = min(46f * k, mmW * mh / mw)
    val mmx = w - mmW - 52f * k
    val mmy = 8f * k
    box(c, mmx, mmy, mmx + mmW, mmy + mmH, 0x8005080F.toInt())
    for (i in 0 until fighters.length()) {
        val f = fighters.getJSONArray(i)
        val flags = f.getInt(6)
        val you = v.optInt("you")
        val ally = f.getInt(1) == fighters.getJSONArray(you).getInt(1)
        if (flags and 1 == 0 || (!ally && flags and 256 == 0)) continue
        circle(c, mmx + f.getDouble(2).toFloat() / mw * mmW, mmy + (f.getDouble(3).toFloat() / mh * mmH).coerceIn(0f, mmH), if (i == you) 3f * k else 2.2f * k, if (i == you) C_MINE else if (ally) TEAM_A else TEAM_B)
    }
    if (!me.isNull("ping")) {
        val p = me.getJSONArray("ping")
        circle(c, mmx + p.getDouble(0).toFloat() / mw * mmW, mmy + (p.getDouble(1).toFloat() / mh * mmH).coerceIn(0f, mmH), 3f * k, 0xFFFF4D6D.toInt())
    }
    if (!v.isNull("z")) {
        val z = v.getJSONArray("z")
        box(c, mmx, mmy, mmx + z.getDouble(0).toFloat() / mw * mmW, mmy + mmH, 0x66FF2E55)
        box(c, mmx + z.getDouble(1).toFloat() / mw * mmW, mmy, mmx + mmW, mmy + mmH, 0x66FF2E55)
    }

    // kill feed
    g.feed.removeAll { t - it.second > 4200L }
    for ((i, line) in g.feed.withIndex()) textR(c, line.first, w - 12f * k, mmy + mmH + (12f + i * 15f) * k, 10f * k, al(Color.WHITE, 0.92f), true)

    // weapon and ammo
    val weapons = ccat()?.optJSONArray("weapons")
    val wid = me.optInt("w")
    val wname = weapons?.optJSONObject(wid)?.optString("name").orEmpty()
    val res = me.optInt("res")
    val reload = me.optDouble("reload").toFloat()
    oval.set(w / 2f - 78f * k, h - 34f * k, w / 2f + 78f * k, h - 6f * k)
    fillRR(c, oval, 14f * k, 0xB30A0F22.toInt())
    textC(c, "$wname  ${me.optInt("ammo")} / ${if (res < 0) "∞" else res.toString()}", w / 2f, h - 20f * k, 12f * k, Color.WHITE, true)
    if (reload > 0f) bar(c, w / 2f - 70f * k, h - 10f * k, 140f * k, 3f * k, reload, C_MINE)

    // hit marker
    if (t - g.hitMarkAt < 160L) {
        val cx = w / 2f
        val cy = h * 0.24f
        val col = if (g.headMark) 0xFFFFD166.toInt() else Color.WHITE
        for (a in intArrayOf(-1, 1)) for (b in intArrayOf(-1, 1)) line(c, cx + a * 5f * k, cy + b * 5f * k, cx + a * 11f * k, cy + b * 11f * k, col, 2.4f * k)
    }
    if (t - g.bannerAt < 1900L) {
        val a = 1f - max(0f, (t - g.bannerAt - 1400L) / 500f)
        val pop = 1f + max(0f, (180L - (t - g.bannerAt)) / 360f)
        textC(c, g.banner, w / 2f, h * if (me.optBoolean("alive")) 0.17f else 0.68f, fit(g.banner, 17f * k * pop, w * 0.7f, true), al(C_MINE, a), true)
    }

    if (!g.done && !g.paused) { if (g.net == 3) drawWatchBar(c, v) else drawControls(c, me) }

    // pause button (top, beside the minimap)
    val pr = RectF(w - 40f * k, 8f * k, w - 8f * k, 40f * k)
    fillRR(c, pr, 10f * k, 0xB30A0F22.toInt())
    textC(c, "❚❚", pr.centerX(), pr.centerY(), 12f * k, Color.WHITE, true)
    if (!g.done && !g.paused) addHit(pr) { g.paused = true; g.releaseAll() }

    val alive = me.optBoolean("alive")
    val downed = me.optDouble("downed").toFloat()
    if (alive && downed > 0f && !g.done && g.net != 3) {
        textC(c, "KNOCKED DOWN · crawl to a team mate (${kotlin.math.ceil(downed.toDouble()).toInt()}s)", w / 2f, h * 0.28f, 14f * k, TEAM_B, true)
        val rv = me.optDouble("revive").toFloat()
        if (rv > 0f) bar(c, w / 2f - 80f * k, h * 0.32f, 160f * k, 8f * k, rv, 0xFF5CF29A.toInt())
    }
    if (!alive && !g.done && !v.optBoolean("over")) {
        val team = fighters.getJSONArray(v.optInt("you")).getInt(1)
        val mates = (0 until fighters.length()).any { fighters.getJSONArray(it).let { f -> f.getInt(1) == team && f.getInt(6) and 1 != 0 } }
        if (mode == "br" && g.net == 3) {
            textC(c, "${g.names.getOrElse(v.optInt("you")) { "" }} is out · tap Next", w / 2f, h * 0.28f, 14f * k, Color.WHITE, true)
        } else if (mode == "br" && mates) {
            textC(c, "You are out · your squad is still fighting", w / 2f, h * 0.28f, 14f * k, Color.WHITE, true)
        } else if (mode == "br") {
            val watch = g.names.getOrElse(v.optInt("focus")) { "" }
            textC(c, "You placed #${me.optInt("place")} · watching $watch", w / 2f, h * 0.28f, 14f * k, Color.WHITE, true)
            val r = RectF(w / 2f - 80f * k, h * 0.33f, w / 2f + 80f * k, h * 0.33f + 36f * k)
            button(c, r, "See results", C_MINE, 0xFF1A1200.toInt(), true, 14f * k) { combatShowResults() }
        } else drawCountdown(c, me.optDouble("respawn").toFloat(), if (mode == "training") 1.5f else 3f)
    }
    if (g.paused && !g.done) drawPause(c)
    if (g.done) { if (g.replaying) drawReplayBar(c) else drawResult(c) }
}

/** Spectator: whose screen this is, and buttons to follow someone else. */
private fun GameView.drawWatchBar(c: Canvas, v: JSONObject) {
    val k = cu
    val name = "👀 " + cbt.names.getOrElse(v.optInt("you")) { "" }
    textC(c, name, w / 2f, h - 48f * k, 13f * k, C_MINE, true)
    button(c, RectF(14f * k, h - 52f * k, 124f * k, h - 12f * k), "◀ Prev", 0x66141B36, Color.WHITE, true, 14f * k) { combatWatchStep(-1) }
    button(c, RectF(w - 124f * k, h - 52f * k, w - 14f * k, h - 12f * k), "Next ▶", 0x66141B36, Color.WHITE, true, 14f * k) { combatWatchStep(1) }
}

/** Big ring above the spawn spot with the seconds left. */
private fun GameView.drawCountdown(c: Canvas, left: Float, total: Float) {
    val k = cu
    val cx = w / 2f
    val cy = h * 0.2f + 14f * k
    val r = 34f * k
    circle(c, cx, cy, r + 6f * k, 0xD90A0F22.toInt())
    oval.set(cx - r, cy - r, cx + r, cy + r)
    strokeP.color = TEAM_A
    strokeP.strokeWidth = 7f * k
    c.drawArc(oval, -90f, 360f * (left / total).coerceIn(0f, 1f), false, strokeP)
    textC(c, max(1, kotlin.math.ceil(left.toDouble()).toInt()).toString(), cx, cy, 34f * k, Color.WHITE, true)
    textC(c, "RESPAWNING IN", cx, cy - r - 14f * k, 12f * k, Color.WHITE, true)
}

private fun GameView.drawControls(c: Canvas, me: JSONObject) {
    val g = cbt
    val k = ck
    val lefty = csave()?.optBoolean("left_hand") == true
    fun stick(ox: Float, oy: Float, ix: Float, iy: Float, held: Boolean, color: Int) {
        circle(c, ox, oy, 46f * k, al(color, if (held) 0.14f else 0.08f))
        strokeP.color = al(color, if (held) 0.6f else 0.28f); strokeP.strokeWidth = 2f * k
        c.drawCircle(ox, oy, 46f * k, strokeP)
        circle(c, ox + ix * 34f * k, oy + iy * 34f * k, 19f * k, al(color, if (held) 0.6f else 0.3f))
    }
    val moving = g.pointers.containsValue("move")
    val aiming = g.pointers.containsValue("aim")
    val lx = 110f * k
    stick(if (moving) g.moveOx else if (lefty) w - lx else lx, if (moving) g.moveOy else h - 76f * k, g.moveX, g.moveY, moving, Color.WHITE)
    if (aiming) stick(g.aimOx, g.aimOy, g.aimX, g.aimY, true, 0xFFFF7A93.toInt())

    for (p in combatPads()) {
        if (p.id == "fire") { drawFireButton(c, p); continue }
        val held = g.pointers.containsValue(p.id)
        var cool = 0f
        var label = p.label
        if (p.id == "skill") cool = me.optDouble("skillCd").toFloat()
        if (p.id == "pet") cool = me.optDouble("petCd").toFloat()
        if (p.id == "nade") label = "💣${me.optInt("nades")}"
        circle(c, p.x, p.y, p.r * if (held) 1.1f else 1f, if (held) 0xCC63E6FF.toInt() else 0x66141B36)
        strokeP.color = al(if (p.id == "pick") C_MINE else 0xFF63E6FF.toInt(), 0.65f); strokeP.strokeWidth = 1.6f * k
        c.drawCircle(p.x, p.y, p.r, strokeP)
        if (cool > 0f) textC(c, kotlin.math.ceil(cool.toDouble()).toInt().toString(), p.x, p.y, p.r * 0.7f, 0xFF93A0C8.toInt(), true)
        else textC(c, label, p.x, p.y, p.r * 0.72f, Color.WHITE, true)
    }
    if (!me.isNull("pick")) textC(c, me.optString("pick"), w / 2f, h - 118f * k, 11f * k, C_MINE, true)
}

/** The solid red round button: hold = shoot the nearest enemy, drag = aim yourself. */
private fun GameView.drawFireButton(c: Canvas, p: Pad) {
    val g = cbt
    val held = g.pointers.containsValue("fire")
    val r = p.r * if (held) 1.08f else 1f
    circle(c, p.x, p.y, r + 7f * cu, al(0xFFFF2233.toInt(), if (held) 0.45f else 0.25f))
    circle(c, p.x, p.y, r + 2.5f * cu, Color.WHITE)
    circle(c, p.x, p.y, r, if (held) 0xFFFF5560.toInt() else 0xFFE5142A.toInt())
    strokeP.color = al(Color.WHITE, 0.95f)
    strokeP.strokeWidth = 2.6f * cu
    c.drawCircle(p.x, p.y, r * 0.45f, strokeP)
    for ((dx, dy) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)) line(c, p.x + dx * r * 0.3f, p.y + dy * r * 0.3f, p.x + dx * r * 0.65f, p.y + dy * r * 0.65f, Color.WHITE, 2.6f * cu)
    textC(c, "FIRE", p.x, p.y + r * 0.74f, r * 0.24f, Color.WHITE, true)
    if (held && hypot(g.aimX, g.aimY) > 0.35f) circle(c, p.x + g.aimX * r * 0.8f, p.y + g.aimY * r * 0.8f, 11f * cu, al(Color.WHITE, 0.9f))
}

private fun GameView.drawPause(c: Canvas) {
    val k = cu
    box(c, 0f, 0f, w, h, 0xC0050814.toInt())
    textC(c, if (cbt.net != 0) "MENU · match goes on" else "PAUSED", w / 2f, h * 0.28f, 30f * k, Color.WHITE, true)
    val a = RectF(w / 2f - 110f * k, h * 0.42f, w / 2f + 110f * k, h * 0.42f + 44f * k)
    button(c, a, "▶ Resume", 0xFF63E6FF.toInt(), 0xFF06101F.toInt(), true, 17f * k) { cbt.paused = false; cbt.lastT = t }
    val b = RectF(a.left, a.bottom + 12f * k, a.right, a.bottom + 56f * k)
    val net = cbt.net
    val quit = when (net) { 1 -> "End match for everyone"; 2 -> "Leave match"; 3 -> "Stop watching"; else -> "Quit match (no reward)" }
    button(c, b, quit, 0x40FFFFFF, Color.WHITE, true, 14f * k) { if (net == 3) { combatRoomClose(); roomLeave() } else if (net != 0) combatRoomBack() else combatQuit() }
}

private fun GameView.drawResult(c: Canvas) {
    val g = cbt
    val k = cu
    box(c, 0f, 0f, w, h, 0xE0070B1A.toInt())
    val r = g.last
    val title = when {
        g.net == 3 -> "MATCH OVER · ${g.names.getOrElse(g.v?.optInt("you") ?: 0) { "" }}"
        r == null -> "MATCH ENDED"
        r.optString("mode") == "br" -> if (r.optBoolean("win")) "🏆 LAST ONE STANDING" else "PLACE #${r.optInt("place")} / ${r.optInt("players")}"
        r.optBoolean("draw") -> "DRAW"
        r.optBoolean("win") -> "🏆 VICTORY"
        else -> "DEFEAT"
    }
    textC(c, title, w * 0.28f, h * 0.14f, fit(title, 26f * k, w * 0.48f, true), C_MINE, true)
    if (r != null) {
        val rows = listOf(
            "Kills / Deaths" to "${r.optInt("kills")} / ${r.optInt("deaths")}",
            "Headshots" to r.optInt("headshots").toString(),
            "Damage" to r.optInt("damage").toString(),
            "Best streak" to r.optInt("streak").toString(),
            "MVP" to r.optString("mvp"),
            "Coins" to if (g.net == 3) "—" else "+${r.optInt("coins")} 🎯",
        )
        for ((i, row) in rows.withIndex()) {
            val y = h * 0.26f + i * 24f * k
            textL(c, row.first, w * 0.08f, y, 12f * k, 0xFF93A0C8.toInt(), true)
            textR(c, row.second, w * 0.46f, y, 13f * k, Color.WHITE, true)
        }
        val board = r.optJSONArray("board")
        if (board != null) {
            textL(c, "Fighter", w * 0.55f, h * 0.1f, 11f * k, 0xFF93A0C8.toInt(), true)
            textR(c, "K   D   Dmg", w * 0.94f, h * 0.1f, 11f * k, 0xFF93A0C8.toInt(), true)
            val step = min(19f * k, h * 0.62f / max(1, board.length()))
            for (i in 0 until board.length()) {
                val b = board.getJSONArray(i)
                val y = h * 0.16f + i * step
                val mine = b.optBoolean(5)
                val col = if (mine) C_MINE else if (r.optString("mode") == "tdm") (if (b.getInt(1) == r.optInt("team")) TEAM_A else TEAM_B) else Color.WHITE
                textL(c, "${i + 1}. ${b.getString(0)}", w * 0.55f, y, min(11.5f * k, step * 0.75f), col, mine)
                textR(c, "${b.getInt(2)}   ${b.getInt(3)}   ${b.getInt(4)}", w * 0.94f, y, min(11.5f * k, step * 0.75f), col, mine)
            }
        }
    }
    if (g.rec.size >= 20) button(c, RectF(w * 0.55f, h - 56f * k, w * 0.94f, h - 14f * k), "⏪ Replay last moments", 0x40FFFFFF, Color.WHITE, true, 14f * k) { combatReplayStart() }
    val again = RectF(w * 0.08f, h - 56f * k, w * 0.27f, h - 14f * k)
    val menu = RectF(w * 0.29f, h - 56f * k, w * 0.46f, h - 14f * k)
    if (g.net != 0) button(c, RectF(again.left, again.top, menu.right, menu.bottom), "Back to room", 0xFF63E6FF.toInt(), 0xFF06101F.toInt(), true, 15f * k) { combatRoomBack() }
    else {
        button(c, again, "▶ Again", 0xFF63E6FF.toInt(), 0xFF06101F.toInt(), true, 15f * k) { combatAgain() }
        button(c, menu, "Menu", 0x40FFFFFF, Color.WHITE, true, 15f * k) { combatBack() }
    }
}
