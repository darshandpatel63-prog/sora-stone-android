package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** AeroFlock Arena UI state. All rules/physics run in Rust (`core/.../aeroflock`); this file only draws and forwards input. */
class AeroUi {
    var screen = "menu" // menu | loadout | play
    var stage = 0 // 0 flying, 1 crashed (revive offer), 2 results
    var paused = false
    var hold = true // waiting for the first tap (also after a revive)
    var v: JSONObject? = null
    var lastT = 0L
    var flap = false
    var active = false
    var target = 50f
    var overAt = 0L
    var pick = -1 // loadout: 0..2 skill slot, 3 chirplet slot
    var lastCoinSnd = 0L
    var lastWorld = -1
    var worldAt = 0L
    val skillRect = RectF()
    val parts = ArrayList<FloatArray>() // x, y, vx, vy, life, seed
    var top = 0f
    var s = 1f
    val ghosts = HashMap<Int, Ghost>()
    var lastAp = 0L
    var shakeAt = 0L
    var flashAt = 0L
    var lastFlapSnd = 0L
    var flashCol = 0
    var runStartT = 0L
}

/** Another player's bird in a Wi-Fi room (same seed = same obstacles, so only distance + height are needed). */
class Ghost(var d: Double, var y: Double, var over: Boolean, var at: Long, var vd: Double)

private val PIPE_BODY = intArrayOf(0xFF3FA34D.toInt(), 0xFF6B4A2B.toInt(), 0xFFE0705A.toInt(), 0xFF6A5ACD.toInt(), 0xFFFF2BD6.toInt())
private val PIPE_CAP = intArrayOf(0xFF2E7D37.toInt(), 0xFF4E3720.toInt(), 0xFFB5483A.toInt(), 0xFF3F338F.toInt(), 0xFF9A1B86.toInt())
private const val PIPE_W = 8f
private const val BIRD_X = 24f

private fun JSONObject.arr(k: String): JSONArray = getJSONArray(k)
private fun lerpC(a: Int, b: Int, f: Float): Int {
    val g = f.coerceIn(0f, 1f)
    fun ch(s: Int) = ((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * g).toInt()
    return Color.argb(255, ch(16), ch(8), ch(0))
}

private val GameView.ad: JSONObject get() = game.state.getJSONObject("aero")
private val GameView.asave: JSONObject get() = ad.getJSONObject("save")
private fun JSONArray.list(): List<String> = (0 until length()).map { getString(it) }
private fun JSONArray.objs(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

fun GameView.aeroOpen() {
    cmd("af_open")
    ui = "aero"
    aero.screen = "menu"
    aero.paused = false
}

private fun GameView.aeroStart() {
    cmd("af_start")
    val a = aero
    a.screen = "play"; a.stage = 0; a.paused = false; a.hold = true; a.flap = false; a.active = false
    a.parts.clear(); a.lastWorld = -1; a.target = 50f
    a.v = game.aeroStep(0, false, false, 50f)
    a.lastT = t
}

/** Room race: same seed for everybody, 1.5 s start protection, no wallet payout, no solo end panel. */
fun GameView.aeroStartRoom(seed: Int) {
    cmd("af_start", args("seed" to seed, "grace" to 1.5))
    val a = aero
    a.screen = "play"; a.stage = 0; a.paused = false; a.hold = false; a.flap = false; a.active = false
    a.parts.clear(); a.lastWorld = -1; a.target = 50f; a.ghosts.clear(); a.lastAp = 0L; a.runStartT = t
    a.v = game.aeroStep(0, false, false, 50f)
    a.lastT = t
}

fun GameView.aeroRoomLocal(): Pair<Long, Boolean> {
    val v = aero.v ?: return 0L to false
    val running = game.state.getJSONObject("aero").getBoolean("running")
    // The reported number depends on the room mode (host-chosen); the hub ranks by it.
    val metric = when (room.aeroMode) {
        "distance" -> v.optLong("dist")
        "coins" -> v.optLong("coins")
        "survival" -> ((if (aero.stage >= 1) aero.overAt else t) - aero.runStartT) / 100L
        else -> v.optLong("score")
    }
    return metric to (aero.stage >= 1 && !running)
}

fun GameView.aeroGhosts(m: JSONObject) {
    val arr = m.optJSONArray("p") ?: return
    val now = android.os.SystemClock.uptimeMillis()
    for (i in 0 until arr.length()) {
        val e = arr.getJSONArray(i)
        val id = e.getInt(0)
        if (id == room.myId) continue
        val d = e.getDouble(1); val y = e.getDouble(2); val o = e.getDouble(3) > 0.5
        val g = aero.ghosts[id]
        if (g == null) aero.ghosts[id] = Ghost(d, y, o, now, 35.0)
        else {
            val dt = (now - g.at) / 1000.0
            if (dt > 0.05 && d >= g.d) g.vd = ((d - g.d) / dt).coerceIn(0.0, 80.0)
            g.d = d; g.y = y; g.over = o; g.at = now
        }
    }
}

/** Spectator thumbnail of someone's AeroFlock run. */
fun GameView.aeroSnapDraw(c: Canvas, sn: JSONObject, box: RectF) {
    fillP.color = Color.WHITE; fillP.colorFilter = null
    fillP.shader = LinearGradient(0f, box.top, 0f, box.bottom, Color.parseColor("#6cc7ff"), Color.parseColor("#d8f1ff"), Shader.TileMode.CLAMP)
    c.drawRect(box, fillP); fillP.shader = null
    val y = sn.optDouble("y", 50.0).toFloat()
    aeroBird(c, box.left + box.width() * 0.3f, box.top + (100f - y) / 100f * box.height(), min(box.width(), box.height()) * 0.07f, Color.parseColor("#c98b4a"), t / 80f)
    textC(c, "${sn.optInt("d")} m", box.centerX(), box.bottom - 10f * u, 12f * u, Color.WHITE, true)
}

private fun GameView.drawGhosts(c: Canvas, s: Float, top: Float, myDist: Double) {
    val now = android.os.SystemClock.uptimeMillis()
    val list = aero.ghosts.entries.sortedBy { Math.abs(it.value.d - myDist) }.take(14)
    for ((id, g) in list) {
        val age = ((now - g.at) / 1000.0).coerceAtMost(0.6)
        val d = g.d + (if (g.over) 0.0 else g.vd * age)
        val x = ((BIRD_X + (d - myDist)) * s).toFloat()
        val y = top + (100f - g.y.toFloat()) * s
        val col = Color.HSVToColor(floatArrayOf(((id * 47) % 360).toFloat(), 0.35f, 0.95f))
        val name = room.players.firstOrNull { it.id == id }?.name ?: "?"
        val al0 = if (g.over) 0.18f else 0.38f
        if (x > -16f * u && x < w + 16f * u) {
            aeroBird(c, x, y, 2.3f * s, col, now / 70f, al0)
            textC(c, name.take(7), x, y - 4.6f * s, 10f * u, al(Color.WHITE, al0 + 0.25f), true)
        } else {
            val ex = if (x < 0f) 12f * u else w - 12f * u
            val ey = y.coerceIn(top + 12f * u, h - 12f * u)
            circle(c, ex, ey, 9f * u, al(col, 0.45f))
            textC(c, name.take(1).uppercase(), ex, ey, 10f * u, al(Color.WHITE, 0.8f), true)
        }
    }
}

private fun GameView.toWorldY(y: Float): Float = (100f - (y - aero.top) / aero.s).coerceIn(0f, 100f)

fun GameView.aeroDown(x: Float, y: Float): Boolean {
    val a = aero
    if (ui != "aero" || a.screen != "play" || a.stage != 0 || a.paused || overlayBlocking()) return false
    if (hits.any { it.r.contains(x, y) }) return false
    if (a.skillRect.contains(x, y)) { a.active = true; return true }
    if (a.hold) { a.hold = false; a.lastT = t }
    a.flap = true
    a.target = toWorldY(y)
    return true
}

fun GameView.aeroMove(y: Float) { aero.target = toWorldY(y) }

fun GameView.aeroPause() { if (!(room.playing && !room.spectator) && ui == "aero" && aero.screen == "play" && aero.stage == 0) aero.paused = true }

fun GameView.aeroBack(): Boolean {
    val a = aero
    if (room.playing && !room.spectator && ui == "aero") { room.confirmLeave = true; return true }
    when (a.screen) {
        "play" -> when (a.stage) {
            0 -> if (room.playing && !room.spectator) room.confirmLeave = true else a.paused = !a.paused
            1 -> { cmd("af_finish"); a.stage = 2 }
            else -> { cmd("af_break"); cmd("af_quit"); a.screen = "menu" }
        }
        "loadout" -> if (a.pick != -1) a.pick = -1 else a.screen = "menu"
        else -> { cmd("goto_title"); goHome() }
    }
    return true
}

// ============================================================================ bird art

private fun GameView.aeroBird(c: Canvas, cx: Float, cy: Float, r: Float, body: Int, flapPhase: Float, alpha: Float = 1f) {
    val bc = al(body, alpha)
    // wing behind
    val wing = sin(flapPhase) * r * 0.55f
    circle(c, cx - r * 0.25f, cy + wing * 0.4f, r * 0.62f, al(lerpC(body, Color.BLACK, 0.25f), alpha))
    // body (slightly oval)
    c.save(); c.scale(1.18f, 1f, cx, cy)
    circle(c, cx, cy, r, bc)
    c.restore()
    // belly + eye + beak
    circle(c, cx + r * 0.05f, cy + r * 0.35f, r * 0.55f, al(lerpC(body, Color.WHITE, 0.55f), alpha))
    circle(c, cx + r * 0.55f, cy - r * 0.25f, r * 0.30f, al(Color.WHITE, alpha))
    circle(c, cx + r * 0.65f, cy - r * 0.25f, r * 0.14f, al(Color.BLACK, alpha))
    val beak = android.graphics.Path()
    beak.moveTo(cx + r * 1.05f, cy - r * 0.1f); beak.lineTo(cx + r * 1.65f, cy + r * 0.1f); beak.lineTo(cx + r * 1.05f, cy + r * 0.3f); beak.close()
    fillP.shader = null; fillP.color = al(Color.parseColor("#FFB020"), alpha)
    c.drawPath(beak, fillP)
    circle(c, cx - r * 0.95f, cy + wing * 0.15f, r * 0.28f, al(lerpC(body, Color.BLACK, 0.15f), alpha)) // tail tuft
}

private fun skinOf(cat: JSONObject, id: String): JSONObject? = cat.arr("skins").objs().firstOrNull { it.getString("id") == id }
private fun birdOf(cat: JSONObject, id: String): JSONObject? = cat.arr("birds").objs().firstOrNull { it.getString("id") == id }

private fun GameView.spawnTrail(x: Float, y: Float, dt: Float) {
    val a = aero
    if (reduced && a.parts.size > 20) return
    val rnd = Math.random().toFloat()
    a.parts.add(floatArrayOf(x - 6f * u, y + (rnd - 0.5f) * 8f * u, -40f * u - rnd * 30f * u, (Math.random().toFloat() - 0.5f) * 30f * u, 1f, rnd))
    if (a.parts.size > 90) a.parts.removeAt(0)
}

private fun GameView.drawTrail(c: Canvas, skin: JSONObject, dt: Float, speed: Float) {
    val a = aero
    val c1 = parseColor(skin.getString("c1")); val c2 = parseColor(skin.getString("c2"))
    val kind = skin.getInt("trail")
    val it = a.parts.iterator()
    while (it.hasNext()) {
        val p = it.next()
        p[4] -= dt * 1.4f
        if (p[4] <= 0f) { it.remove(); continue }
        p[0] += (p[2] * speed) * dt; p[1] += p[3] * dt
        val l = p[4]
        when (kind) {
            3 -> { p[3] += 30f * u * dt; circle(c, p[0], p[1], (2f + p[5] * 3f) * u * l, al(c1, l)) }
            2 -> circle(c, p[0], p[1], (1.5f + p[5] * 2f) * u * l, al(if (p[5] > 0.5f) c1 else c2, l))
            4 -> { strokeP.color = al(if (p[5] > 0.5f) c1 else c2, l); strokeP.strokeWidth = 2f * u; c.drawLine(p[0], p[1], p[0] + 7f * u, p[1] + (p[5] - 0.5f) * 30f * u, strokeP) }
            5 -> { val s = (2f + p[5] * 3f) * u * l; circle(c, p[0], p[1], s, al(c1, l)); circle(c, p[0], p[1], s * 0.4f, al(Color.WHITE, l)) }
            6 -> { p[3] -= 40f * u * dt; circle(c, p[0], p[1], (3f + p[5] * 4f) * u * l, al(lerpC(c2, c1, 1f - l), l)) }
            7 -> circle(c, p[0], p[1], 3.5f * u * l, al(Color.HSVToColor(floatArrayOf(((p[5] * 360f) + t / 5f) % 360f, 0.6f, 1f)), l))
            8 -> circle(c, p[0], p[1], (3f + p[5] * 4f) * u * l, al(if (p[5] > 0.6f) c1 else c2, l * 0.8f))
            else -> circle(c, p[0], p[1], (3f + p[5] * 2f) * u * l, al(c1, l * 0.6f))
        }
    }
}

// ============================================================================ menu

fun GameView.drawAero(c: Canvas) {
    when (aero.screen) {
        "play" -> drawAeroPlay(c)
        "loadout" -> drawAeroLoadout(c)
        else -> drawAeroMenu(c)
    }
}

private fun GameView.aeroSky(c: Canvas, cat: JSONObject, wi: Int, frac: Float, top: Float) {
    val ws = cat.arr("worlds").objs()
    val cur = ws[wi % ws.size]; val nxt = ws[(wi + 1) % ws.size]
    val f = ((frac - 0.9f) / 0.1f).coerceIn(0f, 1f) // blend into the next world over the last 10%
    val s1 = lerpC(parseColor(cur.getString("sky1")), parseColor(nxt.getString("sky1")), f)
    val s2 = lerpC(parseColor(cur.getString("sky2")), parseColor(nxt.getString("sky2")), f)
    fillP.color = Color.WHITE; fillP.colorFilter = null
    fillP.shader = LinearGradient(0f, top, 0f, h, s1, s2, Shader.TileMode.CLAMP)
    c.drawRect(0f, top, w, h, fillP)
    fillP.shader = null
}

private fun GameView.aeroDeco(c: Canvas, wi: Int, dist: Float, top: Float) {
    val s = aero.s
    val off = dist * s * 0.35f
    when (wi) {
        0 -> for (i in 0 until 5) { val x = ((i * 97f * u - off * (0.5f + i * 0.1f)) % (w + 120f * u) + w + 120f * u) % (w + 120f * u) - 60f * u; val y = top + (14f + (i * 23) % 40) * s; circle(c, x, y, 16f * u, al(Color.WHITE, 0.55f)); circle(c, x + 16f * u, y + 4f * u, 12f * u, al(Color.WHITE, 0.55f)); circle(c, x - 15f * u, y + 5f * u, 11f * u, al(Color.WHITE, 0.55f)) }
        1 -> for (i in 0 until 7) { val x = ((i * 61f * u - off * 0.7f) % (w + 80f * u) + w + 80f * u) % (w + 80f * u) - 40f * u; val th = (22f + (i * 7) % 20) * s * 0.5f; fillRR(c, RectF(x - 3f * u, h - th, x + 3f * u, h), 2f * u, al(Color.parseColor("#1B5E34"), 0.8f)); circle(c, x, h - th, 15f * u, al(Color.parseColor("#1F7A44"), 0.8f)) }
        2 -> for (i in 0 until 9) { val x = ((i * 53f * u - off * 0.6f) % (w + 40f * u) + w + 40f * u) % (w + 40f * u); val y = top + ((i * 37 + (t / 40).toInt()) % 90) / 100f * (h - top); strokeP.color = al(Color.WHITE, 0.5f); strokeP.strokeWidth = 1.5f * u; c.drawCircle(x, h - ((y - top + t / 30f * (0.3f + i * 0.05f)) % (h - top)), (3f + i % 3) * u, strokeP) }
        3 -> for (i in 0 until 40) { val x = ((i * 37f * u - off * (0.2f + (i % 3) * 0.2f)) % w + w) % w; val y = top + ((i * 53) % 100) / 100f * (h - top); circle(c, x, y, (0.8f + (i % 3) * 0.6f) * u, al(Color.WHITE, 0.4f + 0.4f * abs(sin((t / 700f + i)).toFloat()))) }
        else -> { strokeP.color = al(Color.parseColor("#FF2BD6"), 0.35f); strokeP.strokeWidth = 1.5f * u
            for (i in 0 until 8) { val x = ((i * 48f * u - off) % w + w) % w; c.drawLine(x, h - 90f * u, x, h, strokeP) }
            for (i in 0 until 5) { val y = h - 90f * u + i * i * 4.5f * u; c.drawLine(0f, y, w, y, strokeP) } }
    }
}

private fun GameView.drawAeroMenu(c: Canvas) {
    val th = theme
    val a = aero
    val d = ad; val sv = asave; val cat = d.getJSONObject("cat")
    val top = drawHeader(c, "AeroFlock Arena")
    a.top = top; a.s = (h - top) / 100f
    // sky preview card with the equipped bird flying
    val card = RectF(14f * u, top, w - 14f * u, top + 190f * u)
    c.save(); c.clipRect(card)
    val wi = ((t / 6000L) % 5).toInt()
    val ws = cat.arr("worlds").objs()
    fillP.color = Color.WHITE; fillP.colorFilter = null
    fillP.shader = LinearGradient(0f, card.top, 0f, card.bottom, parseColor(ws[wi].getString("sky1")), parseColor(ws[wi].getString("sky2")), Shader.TileMode.CLAMP)
    c.drawRect(card, fillP); fillP.shader = null
    val bd = birdOf(cat, sv.getString("bird"))!!
    val sk = skinOf(cat, sv.getString("skin"))!!
    val bx0 = card.centerX(); val by0 = card.centerY() + sin(t / 420.0).toFloat() * 10f * u
    if (t % 2L == 0L) spawnTrail(bx0, by0, 0.016f)
    drawTrail(c, sk, 0.016f, 1f)
    aeroBird(c, bx0, by0, 22f * u, parseColor(bd.getString("color")), (t / 90f), 1f)
    c.restore()
    strokeRR(c, card, 18f * u, th.surfaceBorder, 1.5f * u)
    textL(c, bd.getString("name") + " · " + sk.getString("name"), card.left + 12f * u, card.bottom - 14f * u, 13f * u, Color.WHITE, true)

    var y = card.bottom + 14f * u
    val bw = w - 28f * u
    textC(c, "BEST ${fmt(sv.getLong("best_score"))}   ·   ${sv.getLong("best_dist")} m   ·   ${sv.getInt("runs")} runs", w / 2f, y + 6f * u, 13f * u, th.muted, true)
    y += 24f * u
    val play = RectF(14f * u, y, 14f * u + bw, y + 52f * u)
    button(c, play, "▶  FLY", th.accent, th.accentText, true, 20f * u) { aeroStart() }
    y += 62f * u
    val half = (bw - 8f * u) / 2f
    button(c, RectF(14f * u, y, 14f * u + half, y + 46f * u), "🎒 Loadout", th.surfaceBg, th.text, true, 15f * u) { aero.screen = "loadout"; aero.pick = -1 }
    button(c, RectF(14f * u + half + 8f * u, y, 14f * u + bw, y + 46f * u), "🛍 Shop", th.surfaceBg, th.text, true, 15f * u) { shopTab = 3; ui = "shop" }
    y += 56f * u
    // loadout summary
    val sl = sv.arr("slots").list()
    val names = cat.arr("skills").objs().associate { it.getString("id") to it.getString("name") }
    val txt = sl.filter { it.isNotEmpty() }.joinToString(" · ") { names[it] ?: it }.ifEmpty { "no skills equipped" }
    textC(c, "Skills: " + ellipsize(txt, 12f * u, bw - 60f * u), w / 2f, y + 6f * u, 12f * u, th.muted)
    y += 20f * u
    textC(c, tr("Every coin you collect is added as AeroFlock coins", "ભેગા કરેલા બધા સિક્કા AeroFlock wallet માં જમા થાય છે"), w / 2f, y + 6f * u, 11.5f * u, th.muted)
    y += 22f * u
    textC(c, "Tap to flap · hold & drag in Coin Rush", w / 2f, y + 6f * u, 11.5f * u, th.muted)
}

// ============================================================================ loadout

private fun GameView.drawAeroLoadout(c: Canvas) {
    val th = theme
    val a = aero
    val d = ad; val sv = asave; val cat = d.getJSONObject("cat")
    val top = drawHeader(c, "Loadout")
    val viewport = RectF(0f, top - 8f * u, w, h)
    val slots = sv.arr("slots").list().toMutableList()
    while (slots.size < 3) slots.add("")
    val chirp = sv.getString("chirp")
    val skills = cat.arr("skills").objs()
    val birds = cat.arr("birds").objs()
    val ownedBirds = sv.arr("birds").list()
    val ownedSkillIds = birds.filter { ownedBirds.contains(it.getString("id")) }.map { it.getString("skill") }
    val ownedChirps = sv.arr("chirps").list()
    val chirps = cat.arr("chirps").objs()
    val rows = skills.size + chirps.size
    beginScroll(c, "aeroLoad", viewport, 120f * u + 180f * u + rows * 54f * u + 40f * u)
    var y = viewport.top
    fun section(s: String) { textL(c, s, 16f * u, y + 10f * u, 13f * u, th.accent, true); y += 24f * u }

    section("BIRD (look only)")
    var x = 14f * u
    for (b in birds) {
        val own = ownedBirds.contains(b.getString("id"))
        val r = RectF(x, y, x + 50f * u, y + 50f * u)
        fillRR(c, r, 14f * u, th.surfaceBg)
        strokeRR(c, r, 14f * u, if (sv.getString("bird") == b.getString("id")) th.accent else th.surfaceBorder, if (sv.getString("bird") == b.getString("id")) 2.5f * u else 1f * u)
        circle(c, r.centerX(), r.centerY(), 14f * u, al(parseColor(b.getString("color")), if (own) 1f else 0.25f))
        if (!own) textC(c, "🔒", r.centerX(), r.centerY(), 12f * u, th.text)
        val id = b.getString("id")
        addHit(r) { if (own) cmd("af_equip", args("kind" to "bird", "id" to id)) else { shopTab = 3; ui = "shop" } }
        x += 56f * u
        if (x + 50f * u > w - 8f * u) { x = 14f * u; y += 56f * u }
    }
    y += 62f * u
    section("FLIGHT SKIN (effects)")
    x = 14f * u
    for (s in cat.arr("skins").objs()) {
        val id = s.getString("id"); val own = sv.arr("skins").list().contains(id)
        val r = RectF(x, y, x + 50f * u, y + 50f * u)
        fillRR(c, r, 14f * u, th.surfaceBg)
        strokeRR(c, r, 14f * u, if (sv.getString("skin") == id) th.accent else th.surfaceBorder, if (sv.getString("skin") == id) 2.5f * u else 1f * u)
        circle(c, r.centerX() - 5f * u, r.centerY(), 11f * u, al(parseColor(s.getString("c1")), if (own) 1f else 0.25f))
        circle(c, r.centerX() + 6f * u, r.centerY() + 3f * u, 9f * u, al(parseColor(s.getString("c2")), if (own) 1f else 0.25f))
        if (!own) textC(c, "🔒", r.centerX(), r.centerY(), 12f * u, th.text)
        addHit(r) { if (own) cmd("af_equip", args("kind" to "skin", "id" to id)) else { shopTab = 4; ui = "shop" } }
        x += 56f * u
        if (x + 50f * u > w - 8f * u) { x = 14f * u; y += 56f * u }
    }
    y += 62f * u

    section("BIRD SKILL COLLECTION — 3 slots, one Active max")
    for (i in 0 until 3) {
        val r = RectF(14f * u, y, w - 14f * u, y + 44f * u)
        val sel = a.pick == i
        fillRR(c, r, 14f * u, if (sel) al(th.accent, 0.2f) else th.surfaceBg)
        strokeRR(c, r, 14f * u, if (sel) th.accent else th.surfaceBorder, if (sel) 2.5f * u else 1f * u)
        val sk = skills.firstOrNull { it.getString("id") == slots[i] }
        textL(c, "Slot ${i + 1}", r.left + 12f * u, r.centerY(), 12f * u, th.muted, true)
        textL(c, if (sk == null) "— tap, then pick a skill —" else sk.getString("name") + "  ·  " + sk.getString("kind"), r.left + 70f * u, r.centerY(), fit("xxxxxxxxxxxxxxxxxxxxxxxx", 13f * u, r.width() - 130f * u, true), th.text, sk != null)
        if (sk != null) {
            val xr = RectF(r.right - 40f * u, r.top, r.right, r.bottom)
            textC(c, "✕", xr.centerX(), xr.centerY(), 15f * u, th.muted, true)
            addHit(xr) { val n = slots.toMutableList(); n[i] = ""; aeroSetLoadout(n, chirp) }
        }
        addHit(r) { a.pick = if (a.pick == i) -1 else i }
        y += 50f * u
    }
    val cr = RectF(14f * u, y, w - 14f * u, y + 44f * u)
    val csel = a.pick == 3
    fillRR(c, cr, 14f * u, if (csel) al(th.accent, 0.2f) else th.surfaceBg)
    strokeRR(c, cr, 14f * u, if (csel) th.accent else th.surfaceBorder, if (csel) 2.5f * u else 1f * u)
    val ch = chirps.firstOrNull { it.getString("id") == chirp }
    textL(c, "🐣 Chirplet", cr.left + 12f * u, cr.centerY(), 12f * u, th.muted, true)
    textL(c, if (ch == null) "— none —" else ch.getString("name") + " · " + ch.getString("desc"), cr.left + 96f * u, cr.centerY(), fit("xxxxxxxxxxxxxxxxxxxxxxx", 12f * u, cr.width() - 110f * u), th.text)
    addHit(cr) { a.pick = if (a.pick == 3) -1 else 3 }
    y += 56f * u

    if (a.pick in 0..2) {
        section("PICK A SKILL FOR SLOT ${a.pick + 1}")
        for (s in skills) {
            val id = s.getString("id")
            val own = ownedSkillIds.contains(id)
            val r = RectF(14f * u, y, w - 14f * u, y + 48f * u)
            fillRR(c, r, 12f * u, th.surfaceBg); strokeRR(c, r, 12f * u, th.surfaceBorder, 1f * u)
            val ownerBird = birds.first { it.getString("skill") == id }.getString("name")
            val col = if (own) th.text else th.muted
            textL(c, s.getString("name") + "  · " + s.getString("kind"), r.left + 12f * u, r.top + 16f * u, 13f * u, col, true)
            textL(c, ellipsize(if (own) s.getString("desc") else "🔒 Unlock $ownerBird in Shop", 11f * u, r.width() - 24f * u), r.left + 12f * u, r.top + 35f * u, 11f * u, th.muted)
            val pi = a.pick
            addHit(r) {
                if (!own) { shopTab = 3; ui = "shop" } else {
                    val n = slots.toMutableList()
                    for (k in 0 until 3) if (n[k] == id) n[k] = ""
                    n[pi] = id
                    aeroSetLoadout(n, chirp)
                }
            }
            y += 54f * u
        }
    } else if (a.pick == 3) {
        section("PICK YOUR CHIRPLET (passive only)")
        for (s in chirps) {
            val id = s.getString("id"); val own = ownedChirps.contains(id)
            val r = RectF(14f * u, y, w - 14f * u, y + 48f * u)
            fillRR(c, r, 12f * u, th.surfaceBg); strokeRR(c, r, 12f * u, if (chirp == id) th.accent else th.surfaceBorder, if (chirp == id) 2.5f * u else 1f * u)
            textL(c, s.getString("name"), r.left + 12f * u, r.top + 16f * u, 13f * u, if (own) th.text else th.muted, true)
            textL(c, ellipsize(if (own) s.getString("desc") else "🔒 Buy in Shop · " + s.getString("desc"), 11f * u, r.width() - 24f * u), r.left + 12f * u, r.top + 35f * u, 11f * u, th.muted)
            addHit(r) { if (!own) { shopTab = 5; ui = "shop" } else aeroSetLoadout(slots, if (chirp == id) "" else id) }
            y += 54f * u
        }
    } else {
        textC(c, "Tap a slot to change it. Skills come from birds you own.", w / 2f, y + 10f * u, 12f * u, th.muted)
    }
    endScroll(c)
}

private fun GameView.aeroSetLoadout(slots: List<String>, chirp: String) {
    val arr = JSONArray(); slots.forEach { arr.put(it) }
    cmd("af_loadout", args("slots" to arr, "chirp" to chirp))
}

// ============================================================================ play

private fun GameView.aeroBirdIndex(): Int {
    val id = asave.getString("bird")
    return ad.getJSONObject("cat").arr("birds").objs().indexOfFirst { it.getString("id") == id }.coerceAtLeast(0)
}

/** Cosmetic world transformations: fish in the ocean, astronaut in space, glow in neon, leaf cap in the forest. */
private fun GameView.aeroForm(c: Canvas, wi: Int, cx: Float, cy: Float, r: Float, alpha: Float) {
    when (wi) {
        2 -> { // fish tail + fin + bubbles
            val tail = android.graphics.Path()
            tail.moveTo(cx - r * 1.0f, cy); tail.lineTo(cx - r * 1.9f, cy - r * 0.8f + sin(t / 90f) * r * 0.2f); tail.lineTo(cx - r * 1.9f, cy + r * 0.8f + sin(t / 90f) * r * 0.2f); tail.close()
            fillP.shader = null; fillP.color = al(Color.parseColor("#FF8A65"), alpha); c.drawPath(tail, fillP)
            circle(c, cx + r * 0.1f, cy - r * 1.0f, r * 0.35f, al(Color.parseColor("#FF8A65"), alpha))
            circle(c, cx + r * 1.6f, cy - r * 1.4f - (t / 25 % 20) * 0.3f, r * 0.18f, al(Color.WHITE, 0.5f))
        }
        3 -> { // astronaut helmet + jet flame
            strokeP.color = al(Color.WHITE, 0.75f * alpha); strokeP.strokeWidth = 2f * u
            c.drawCircle(cx + r * 0.2f, cy - r * 0.1f, r * 1.45f, strokeP)
            circle(c, cx + r * 0.0f, cy - r * 0.7f, r * 0.35f, al(Color.WHITE, 0.35f * alpha))
            circle(c, cx - r * 1.5f, cy + r * 0.2f, r * (0.35f + 0.1f * sin(t / 50f)), al(Color.parseColor("#FF9800"), 0.8f * alpha))
        }
        4 -> { // neon glow
            strokeP.color = al(Color.parseColor("#FF2BD6"), 0.55f * alpha); strokeP.strokeWidth = 3f * u
            c.drawCircle(cx, cy, r * (1.5f + 0.1f * sin(t / 120f)), strokeP)
        }
        1 -> { // leaf cap
            circle(c, cx + r * 0.1f, cy - r * 1.05f, r * 0.42f, al(Color.parseColor("#43A047"), alpha))
        }
    }
}

private fun GameView.aeroHandleEvents(v: JSONObject) {
    val ev = v.optJSONArray("ev") ?: return
    for (i in 0 until ev.length()) {
        when (ev.getString(i)) {
            "coin" -> if (t - aero.lastCoinSnd > 110L) { aero.lastCoinSnd = t; sfx.play("coins") }
            "flap" -> if (t - aero.lastFlapSnd > 120L) { aero.lastFlapSnd = t; sfx.play("af_flap") }
            "near" -> { sfx.play("hint"); sfx.play("af_call", aeroBirdIndex()) }
            "dash", "glide" -> sfx.play("refresh")
            "shield_break", "phoenix" -> { sfx.play("bomb"); aero.shakeAt = t }
            "rush_in" -> { sfx.play("af_rush"); aero.flashAt = t; aero.flashCol = Color.parseColor("#FFC107") }
            "rush_start", "revive" -> { sfx.play("celebrate"); sfx.play("af_call", aeroBirdIndex()) }
            "rush_end" -> sfx.play("af_world")
            "die" -> { sfx.play("ch_end"); aero.shakeAt = t }
        }
    }
}

private fun GameView.drawAeroPlay(c: Canvas) {
    val th = theme
    val a = aero
    val d = ad; val sv = asave; val cat = d.getJSONObject("cat")
    val top = 48f * u
    a.top = top; a.s = (h - top) / 100f
    val s = a.s

    // ---- step the Rust simulation
    var v = a.v
    val dtMs = (t - a.lastT).coerceIn(0L, 50L).toInt()
    a.lastT = t
    val inRoom = room.playing && !room.spectator
    if (a.stage == 0 && !a.paused && !a.hold && !overlayBlocking() && !(inRoom && room.state != "playing")) {
        v = game.aeroStep(dtMs, a.flap, a.active, a.target)
        a.flap = false; a.active = false
        a.v = v
        aeroHandleEvents(v)
        if (v.optBoolean("over")) {
            a.stage = 1; a.overAt = t
            cmd("af_sync") // refresh the cached state NOW so "running" is false (a stale true looked like a revive)
            if (inRoom) roomReport(true)
        }
        if (inRoom) {
            roomReport(false)
            if (t - a.lastAp > 200L) {
                a.lastAp = t
                val m = JSONObject().put("t", "ap").put("d", v.optDouble("dist")).put("y", v.optDouble("y")).put("o", v.optBoolean("over"))
                room.hub?.handle(0, m) ?: room.client?.send(m)
            }
        }
    } else if (a.stage == 1 && t - a.overAt > 150L && d.getBoolean("running")) {
        // revived by rewarded ad: freeze until the player taps
        a.stage = 0; a.hold = true; v?.put("over", false)
    }
    if (v == null) return
    val wi = v.getInt("world")
    val dist = v.getDouble("dist").toFloat()
    val frac = (dist % 700f) / 700f
    if (wi != a.lastWorld) { if (a.lastWorld >= 0) sfx.play("af_world"); a.lastWorld = wi; a.worldAt = t }

    val shk = if (t - a.shakeAt < 350L && !reduced) (1f - (t - a.shakeAt) / 350f) * 6f * u else 0f
    c.save()
    if (shk > 0f) c.translate(((Math.random() - 0.5) * 2 * shk).toFloat(), ((Math.random() - 0.5) * 2 * shk).toFloat())
    aeroSky(c, cat, wi, frac, top)
    drawBackdropHud(c, top)
    aeroDeco(c, wi, dist, top)

    // ---- obstacles
    val obs = v.arr("obs")
    for (i in 0 until obs.length()) {
        val o = obs.getJSONArray(i)
        val ox = o.getDouble(0).toFloat() * s; val gy = o.getDouble(1).toFloat(); val gh = o.getDouble(2).toFloat(); val kind = o.getInt(3)
        val pw = PIPE_W * s
        val yTop = top + (100f - (gy + gh / 2f)) * s
        val yBot = top + (100f - (gy - gh / 2f)) * s
        val body = PIPE_BODY[wi % 5]; val cap = if (kind == 1) Color.parseColor("#F59E0B") else if (kind == 2) Color.parseColor("#22D3EE") else PIPE_CAP[wi % 5]
        fillRR(c, RectF(ox, top - 20f * u, ox + pw, yTop), 4f * u, body)
        fillRR(c, RectF(ox, yBot, ox + pw, h + 20f * u), 4f * u, body)
        fillRR(c, RectF(ox - 3f * u, yTop - 12f * u, ox + pw + 3f * u, yTop), 5f * u, cap)
        fillRR(c, RectF(ox - 3f * u, yBot, ox + pw + 3f * u, yBot + 12f * u), 5f * u, cap)
    }
    // ---- coins
    val rush = v.getString("phase") != "normal"
    val pk = v.arr("pick")
    for (i in 0 until pk.length()) {
        val p = pk.getJSONArray(i)
        val cx = p.getDouble(0).toFloat() * s; val cy = top + (100f - p.getDouble(1).toFloat()) * s
        val pulse = 1f + 0.08f * sin(t / 120f + i).toFloat()
        if (rush) circle(c, cx, cy, 2.9f * s * pulse, al(Color.parseColor("#FFD54A"), 0.25f))
        circle(c, cx, cy, 2.0f * s * pulse, Color.parseColor("#FFC107"))
        circle(c, cx, cy, 1.3f * s * pulse, Color.parseColor("#FFE082"))
    }

    if (inRoom) drawGhosts(c, s, top, v.optDouble("dist"))
    // ---- bird + trail
    val bx = BIRD_X * s
    val by = top + (100f - v.getDouble("y").toFloat()) * s
    val sk = skinOf(cat, sv.getString("skin"))!!
    val bd = birdOf(cat, sv.getString("bird"))!!
    if (a.stage == 0 && !a.paused && !a.hold) spawnTrail(bx, by, 0.016f)
    drawTrail(c, sk, if (a.paused || a.hold) 0f else dtMs / 1000f, (1f + (if (v.optBoolean("dash")) 1.5f else 0f)))
    val alpha = if (v.optBoolean("inv")) 0.55f + 0.35f * sin(t / 60f).toFloat() else 1f
    if (v.optBoolean("shield")) circle(c, bx, by, 2.6f * s * 1.55f, al(Color.parseColor("#7DD3FC"), 0.35f))
    if (v.optBoolean("glide")) circle(c, bx, by, 2.6f * s * 1.8f, al(Color.WHITE, 0.2f))
    val tilt = (v.getDouble("vy").toFloat() * -0.35f).coerceIn(-25f, 30f)
    c.save(); c.rotate(if (rush) 0f else tilt, bx, by)
    aeroBird(c, bx, by, 2.6f * s, parseColor(bd.getString("color")), t / 70f, alpha)
    aeroForm(c, wi, bx, by, 2.6f * s, alpha)
    c.restore()

    c.restore()
    if (t - a.flashAt < 450L) { fillP.shader = null; fillP.color = al(a.flashCol, 0.35f * (1f - (t - a.flashAt) / 450f)); c.drawRect(0f, 0f, w, h, fillP) }
    // ---- HUD
    drawHud(c, v, top)
    drawSkillButton(c, v)

    // ---- Coin Rush overlay
    val phase = v.getString("phase")
    if (phase != "normal") {
        fillP.shader = null; fillP.color = al(Color.parseColor("#FFB300"), 0.10f); c.drawRect(0f, top, w, h, fillP)
        val left = v.getDouble("left").toFloat(); val len = v.getDouble("rushLen").toFloat()
        val bar = RectF(w - 14f * u, top + 8f * u, w - 6f * u, h - 8f * u)
        fillRR(c, bar, 4f * u, al(Color.BLACK, 0.25f))
        if (phase == "rush") { val f = (left / len).coerceIn(0f, 1f); fillRR(c, RectF(bar.left, bar.bottom - bar.height() * f, bar.right, bar.bottom), 4f * u, Color.parseColor("#FFC107")) }
        val msg = when (phase) { "rush_in" -> "🪙 COIN RUSH!"; "rush" -> "🪙 ${"%.1f".format(left)}s"; else -> "Get ready…" }
        textC(c, msg, w / 2f, top + 40f * u, 24f * u, Color.WHITE, true)
        if (phase != "rush_out") textC(c, "Drag your finger up / down", w / 2f, top + 66f * u, 12.5f * u, al(Color.WHITE, 0.85f), true)
    }
    if (t - a.worldAt < 1800L && wi != 0) {
        val ws = cat.arr("worlds").objs()
        textC(c, ws[wi].getString("name"), w / 2f, top + 100f * u, 20f * u, al(Color.WHITE, (1f - (t - a.worldAt) / 1800f)), true)
    }

    // ---- overlays
    if (a.hold && a.stage == 0) { dimBox(c, 0.25f); textC(c, "TAP TO FLY", w / 2f, h * 0.45f, 26f * u, Color.WHITE, true) }
    if (a.paused) drawAeroPause(c)
    if (a.stage >= 1 && t - a.overAt > 450L && !inRoom) drawAeroEnd(c, v)
}

private fun GameView.dimBox(c: Canvas, alpha: Float) { fillP.shader = null; fillP.color = al(Color.BLACK, alpha); c.drawRect(0f, 0f, w, h, fillP) }

private fun GameView.drawBackdropHud(c: Canvas, top: Float) {
    fillP.shader = null; fillP.color = al(Color.BLACK, 0.35f); c.drawRect(0f, 0f, w, top, fillP)
}

private fun GameView.drawHud(c: Canvas, v: JSONObject, top: Float) {
    val inR = room.playing && !room.spectator
    val big = if (inR) aeroRoomLocal().first else v.getLong("score")
    textC(c, if (inR && room.aeroMode == "survival") "${big / 10}s" else fmt(big), w / 2f, top / 2f - (if (inR) 5f * u else 0f), if (inR) 24f * u else 28f * u, Color.WHITE, true)
    if (inR) {
        val cap = if (room.aeroMode == "team") { val ta = room.players.filter { it.id % 2 == 0 }.sumOf { it.score }; val tb = room.players.filter { it.id % 2 == 1 }.sumOf { it.score }; "A $ta · B $tb · you ${if (room.myId % 2 == 0) "A" else "B"}" } else aeroModeLabel(room.aeroMode) + (if (room.tourRounds > 1) " · R${room.tourRound}/${room.tourRounds}" else "")
        textC(c, cap, w / 2f, top - 8f * u, 10f * u, al(Color.WHITE, 0.85f), true)
    }
    textL(c, "🐦 ${v.getInt("coins")}", 12f * u, top / 2f, 15f * u, Color.WHITE, true)
    val pb = RectF(w - 46f * u, 6f * u, w - 8f * u, top - 6f * u)
    if (!(room.playing && !room.spectator)) { fillRR(c, pb, 10f * u, al(Color.WHITE, 0.18f)); textC(c, "❚❚", pb.centerX(), pb.centerY(), 14f * u, Color.WHITE, true) }
    if (!(room.playing && !room.spectator)) addHit(pb) { aero.paused = true }
    textR(c, "${v.getInt("dist")} m", w - 54f * u, top / 2f, 12f * u, al(Color.WHITE, 0.85f), true)
    if (v.optBoolean("phoenix")) textL(c, "🔥", 12f * u, top + 14f * u, 15f * u, Color.WHITE)
}

private fun GameView.drawSkillButton(c: Canvas, v: JSONObject) {
    val sv = asave; val cat = ad.getJSONObject("cat")
    val skills = cat.arr("skills").objs()
    val act = sv.arr("slots").list().mapNotNull { id -> skills.firstOrNull { it.getString("id") == id } }.firstOrNull { it.getString("kind") == "active" }
    if (act == null) { aero.skillRect.setEmpty(); return }
    val cx = w - 46f * u; val cy = h - 50f * u; val r = 32f * u
    aero.skillRect.set(cx - r, cy - r, cx + r, cy + r)
    val cd = v.getDouble("actCd").toFloat()
    circle(c, cx, cy, r, al(Color.BLACK, 0.4f))
    circle(c, cx, cy, r - 4f * u, if (cd <= 0f) Color.parseColor("#22C55E") else al(Color.WHITE, 0.2f))
    if (cd > 0f) { fillP.shader = null; fillP.color = al(Color.BLACK, 0.45f); c.drawArc(RectF(cx - r + 4f * u, cy - r + 4f * u, cx + r - 4f * u, cy + r - 4f * u), -90f, 360f * cd, true, fillP) }
    textC(c, if (act.getString("id") == "dash") "💨" else "🪂", cx, cy - 4f * u, 22f * u, Color.WHITE)
    textC(c, act.getString("name"), cx, cy + r + 10f * u, 10f * u, Color.WHITE, true)
}

private fun GameView.drawAeroPause(c: Canvas) {
    val th = theme
    dimBox(c, 0.6f)
    val card = RectF(40f * u, h * 0.3f, w - 40f * u, h * 0.3f + 200f * u)
    fillRR(c, card, 22f * u, th.surfaceBg); strokeRR(c, card, 22f * u, th.surfaceBorder, 1.5f * u)
    textC(c, "PAUSED", card.centerX(), card.top + 36f * u, 22f * u, th.text, true)
    button(c, RectF(card.left + 20f * u, card.top + 66f * u, card.right - 20f * u, card.top + 114f * u), "▶ Resume", th.accent, th.accentText, true, 16f * u) { aero.paused = false; aero.hold = true; aero.lastT = t }
    button(c, RectF(card.left + 20f * u, card.top + 128f * u, card.right - 20f * u, card.top + 172f * u), "Quit run (no reward)", al(th.divider, 0.3f), th.text, true, 14f * u) { cmd("af_quit"); aero.screen = "menu"; aero.paused = false }
}

private fun GameView.drawAeroEnd(c: Canvas, v: JSONObject) {
    val th = theme
    val a = aero
    hits.removeAll { true }
    dimBox(c, 0.62f)
    val card = RectF(20f * u, h * 0.14f, w - 20f * u, h * 0.14f + 420f * u)
    fillRR(c, card, 26f * u, th.surfaceBg); strokeRR(c, card, 26f * u, th.accent, 2f * u)
    if (a.stage == 1) {
        textC(c, "CRASHED!", card.centerX(), card.top + 36f * u, 26f * u, th.text, true)
        textC(c, fmt(v.getLong("score")), card.centerX(), card.top + 90f * u, 46f * u, th.accent, true)
        textC(c, "${v.getInt("dist")} m  ·  🐦 ${v.getInt("coins")}", card.centerX(), card.top + 128f * u, 14f * u, th.muted, true)
        var by = card.top + 160f * u
        if (!v.optBoolean("revived")) {
            button(c, RectF(card.left + 20f * u, by, card.right - 20f * u, by + 56f * u), "▶ Revive — watch ad", th.accent, th.accentText, true, 16f * u) { cmd("af_revive") }
            textC(c, "Keep your run going from here · once per run", card.centerX(), by + 72f * u, 11.5f * u, th.muted)
            by += 92f * u
        } else {
            textC(c, "Revive already used this run", card.centerX(), by + 14f * u, 12.5f * u, th.muted)
            by += 40f * u
        }
        button(c, RectF(card.left + 20f * u, by, card.right - 20f * u, by + 50f * u), "Continue", al(th.divider, 0.3f), th.text, true, 15f * u) { cmd("af_finish"); a.stage = 2 }
    } else {
        val l = ad.optJSONObject("last")
        if (l == null) { cmd("af_finish"); return }
        textC(c, if (l.getBoolean("newBest")) "★ NEW BEST ★" else "RESULTS", card.centerX(), card.top + 34f * u, 22f * u, th.text, true)
        textC(c, fmt(l.getLong("score")), card.centerX(), card.top + 88f * u, 46f * u, th.accent, true)
        val rows = listOf("Distance" to "${l.getLong("dist")} m", "Coins collected" to "🐦 ${l.getLong("coins")}", "Near misses" to l.getInt("near").toString(), "Coin Rushes" to l.getInt("rushes").toString(), "Best score" to fmt(l.getLong("best")))
        var y = card.top + 128f * u
        for ((k, vv) in rows) { textL(c, k, card.left + 28f * u, y, 13.5f * u, th.muted); textR(c, vv, card.right - 28f * u, y, 14.5f * u, th.text, true); y += 25f * u }
        val rw = l.getInt("reward")
        textC(c, "Wallet reward  +🐦 $rw" + if (l.getBoolean("doubled")) "  (2×)" else "", card.centerX(), y + 10f * u, 15f * u, th.accent, true)
        y += 30f * u
        if (ad.getBoolean("doubleOk")) { button(c, RectF(card.left + 20f * u, y, card.right - 20f * u, y + 42f * u), "2× reward ▶ ad", al(th.accent, 0.2f), th.text, true, 14f * u) { cmd("af_double") }; y += 50f * u }
        button(c, RectF(card.left + 20f * u, y, card.right - 20f * u, y + 48f * u), "Fly again", th.accent, th.accentText, true, 16f * u) { cmd("af_break"); aeroStart() }
        y += 56f * u
        button(c, RectF(card.left + 20f * u, y, card.right - 20f * u, y + 42f * u), "Menu", al(th.divider, 0.3f), th.text, true, 14f * u) { cmd("af_break"); cmd("af_quit"); a.screen = "menu" }
    }
}

// ============================================================================ shop tabs (3 = birds, 4 = skins, 5 = chirplets)

fun GameView.drawAeroShop(c: Canvas, y0: Float) {
    val d = ad; val sv = asave; val cat = d.getJSONObject("cat")
    val kind = when (shopTab) { 3 -> "bird"; 4 -> "skin"; else -> "chirp" }
    val items = cat.arr(when (shopTab) { 3 -> "birds"; 4 -> "skins"; else -> "chirps" }).objs()
    val owned = sv.arr(when (shopTab) { 3 -> "birds"; 4 -> "skins"; else -> "chirps" }).list()
    val equipped = when (shopTab) { 3 -> sv.getString("bird"); 4 -> sv.getString("skin"); else -> "" }
    val skills = cat.arr("skills").objs().associate { it.getString("id") to it }
    val rowH = 78f * u
    val viewport = RectF(0f, y0, w, h)
    beginScroll(c, "aeroShop$shopTab", viewport, items.size * rowH + 40f * u)
    var y = viewport.top
    textC(c, tr("Legendary items cost 💎 only — higher tiers cost more", "લેજેન્ડરી આઈટમ ફક્ત 💎 થી — ઊંચા ટાયર વધુ કિંમતના"), w / 2f, y + 8f * u, 11.5f * u, SpaceColors.MUTED, true)
    y += 22f * u
    val rcol = arrayOf("#9AA8C4", "#56DCFF", "#C08CFF", "#FFCA4B"); val rname = arrayOf("COMMON", "RARE", "EPIC", "LEGENDARY")
    for (it in items) {
        val id = it.getString("id"); val rar = it.getInt("rarity").coerceIn(0, 3)
        val r = RectF(12f * u, y, w - 12f * u, y + rowH - 8f * u)
        fillRR(c, r, 16f * u, SpaceColors.CARD)
        strokeRR(c, r, 16f * u, if (id == equipped) SpaceColors.CYAN else SpaceColors.BORDER_SOFT, if (id == equipped) 2.2f * u else 1.2f * u)
        val sw = RectF(r.left + 10f * u, r.top + 10f * u, r.left + 58f * u, r.top + 58f * u)
        fillRR(c, sw, 12f * u, SpaceColors.BTN_IDLE)
        strokeRR(c, sw, 12f * u, SpaceColors.BORDER_SOFT, 1f * u)
        when (kind) {
            "bird" -> circle(c, sw.centerX(), sw.centerY(), 15f * u, parseColor(it.getString("color")))
            "skin" -> { circle(c, sw.centerX() - 6f * u, sw.centerY(), 12f * u, parseColor(it.getString("c1"))); circle(c, sw.centerX() + 7f * u, sw.centerY() + 3f * u, 10f * u, parseColor(it.getString("c2"))) }
            else -> textC(c, "🐣", sw.centerX(), sw.centerY(), 26f * u, SpaceColors.TEXT)
        }
        val tx = r.left + 68f * u; val tw = r.width() - 80f * u - 92f * u
        textL(c, it.getString("name"), tx, r.top + 17f * u, fit(it.getString("name"), 14.5f * u, tw, true), SpaceColors.TEXT, true)
        textL(c, rname[rar], tx, r.top + 35f * u, 10f * u, Color.parseColor(rcol[rar]), true)
        val sub = when (kind) { "bird" -> skills[it.getString("skill")]?.let { s -> s.getString("name") + " · " + s.getString("kind") } ?: ""; "skin" -> tr("Flight trail effect", "ફ્લાઇટ ટ્રેઇલ ઇફેક્ટ"); else -> it.getString("desc") }
        textL(c, ellipsize(sub, 11f * u, tw), tx, r.top + 52f * u, 11f * u, SpaceColors.MUTED)
        val br = RectF(r.right - 92f * u, r.centerY() - 20f * u, r.right - 10f * u, r.centerY() + 20f * u)
        if (owned.contains(id)) {
            if (kind == "chirp") button(c, br, tr("Owned ✓", "ખરીદેલ ✓"), SpaceColors.BTN_IDLE, SpaceColors.MUTED, false, 12f * u) {}
            else if (id == equipped) button(c, br, tr("Equipped", "પહેરેલ"), al(SpaceColors.CYAN, 0.2f), SpaceColors.CYAN, false, 12f * u) {}
            else button(c, br, tr("Equip", "પહેરો"), SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 13f * u) { cmd("af_equip", args("kind" to kind, "id" to id)) }
        } else {
            val dia = it.getInt("diamonds"); val co = it.getInt("coins")
            val coinPrice = gamePrice("aero", co)
            val label = if (dia > 0) "💎 $dia" else coinPrice.first
            val can = if (dia > 0) prof.getLong("diamonds") >= dia else coinPrice.second
            button(c, br, label, if (can) SpaceColors.GOLD else SpaceColors.BTN_IDLE, if (can) SpaceColors.GOLD_DARK else SpaceColors.MUTED, true, 13f * u) { cmd("af_buy", args("kind" to kind, "id" to id)) }
        }
        y += rowH
    }
    endScroll(c)
}
