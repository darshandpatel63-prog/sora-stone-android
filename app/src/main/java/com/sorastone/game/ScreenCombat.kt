package com.sorastone.game

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Combat Arena menus, controls and match flow. All rules run in Rust
 * (`core/.../games/combat_arena`); Kotlin only sends intentions and draws the result.
 */
class CombatUi {
    var screen = "menu" // menu | play | layout
    var dragId: String? = null
    var dragX = 0f
    var dragY = 0f
    var dragDx = 0f
    var dragDy = 0f
    var tab = 0 // 0 play, 1 loadout, 2 style, 3 help
    var landscape = false
    var map: JSONObject? = null
    var names: List<String> = emptyList()
    var v: JSONObject? = null
    var last: JSONObject? = null
    var done = false
    var overAt = 0L
    var paused = false
    var lastT = 0L
    var startAt = 0L

    // multi-touch: pointer id -> control name
    val pointers = HashMap<Int, String>()
    var swallow = false
    var moveX = 0f
    var moveY = 0f
    var moveOx = 0f
    var moveOy = 0f
    var aimX = 0f
    var aimY = 0f
    var aimOx = 0f
    var aimOy = 0f
    val acts = ArrayList<String>()
    var wasAlive = true

    // friends match: 0 = against bots, 1 = I host, 2 = I joined, 3 = I only watch
    var net = 0
    var watchSeat = 0

    // replay of the last seconds (kept only in memory, never saved or sent)
    val rec = ArrayDeque<ReplayFrame>()
    val recEv = ArrayList<Any>()
    var recAt = 0L
    var replaying = false
    var replayPos = 0f
    var replayNext = 0
    var replayEnd: JSONObject? = null
    var seatIds: List<Int> = emptyList()
    var hostView: JSONObject? = null
    var target: FloatArray? = null
    var lastSent = 0L
    var sentOver = false

    // camera and effects
    var camX = 0f
    var camY = 0f
    var camSet = false
    var shake = 0f
    var hurtAt = 0L
    var hitMarkAt = 0L
    var headMark = false
    val fx = ArrayList<CombatFx>()
    val feed = ArrayList<Pair<String, Long>>()
    var banner = ""
    var bannerAt = 0L
    var shotSndAt = 0L
    var hitSndAt = 0L

    /** Drop the aiming fingers (used when the player comes back to life). */
    fun releaseAim() {
        pointers.entries.removeAll { it.value == "aim" }
        aimX = 0f; aimY = 0f
    }

    fun releaseAll() {
        pointers.clear()
        moveX = 0f; moveY = 0f; aimX = 0f; aimY = 0f
        acts.clear()
    }
}

/** kind: 0 shard, 1 ring, 2 number, 3 muzzle flash, 4 smoke puff. */
class CombatFx(val kind: Int, var x: Float, var y: Float, val vx: Float, val vy: Float, val born: Long, val life: Long, val color: Int, val size: Float, val text: String = "")

internal fun GameView.csave(): JSONObject? = game.state.optJSONObject("x")?.optJSONObject("csave")
internal fun GameView.ccat(): JSONObject? = game.xcat.optJSONObject("combat")
private fun JSONArray?.list(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }

fun GameView.combatOpen() {
    ui = "combat"
    cbt.screen = "menu"
    cbt.tab = 0
    cbt.paused = false
    cbt.releaseAll()
}

/** Matches are played in landscape, every menu stays portrait. */
fun GameView.combatOrientation() {
    val want = ui == "combat" && (cbt.screen == "play" || cbt.screen == "layout")
    if (want == cbt.landscape) return
    cbt.landscape = want
    post {
        (context as? Activity)?.requestedOrientation =
            if (want) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }
}

private fun GameView.combatStart() {
    val out = xcmd("cb_new").optJSONObject("cb")
    val view = out?.optJSONObject("view")
    if (view == null) { notice = "Could not start"; noticeAt = t; return }
    val g = cbt
    g.net = 0
    g.map = out.getJSONObject("map")
    val n = out.getJSONArray("names")
    g.names = (0 until n.length()).map { n.getString(it) }
    g.v = view
    g.last = null
    g.done = false; g.overAt = 0L; g.paused = false
    g.releaseAll()
    g.replayClear()
    g.wasAlive = true
    g.fx.clear(); g.feed.clear()
    g.camSet = false; g.shake = 0f; g.hurtAt = 0L; g.hitMarkAt = 0L
    g.lastT = t
    g.startAt = t
    g.banner = when (view.optString("mode")) {
        "br" -> "BATTLE ROYALE · last one standing"
        "ffa" -> "FREE FOR ALL · first to ${view.optInt("target")}"
        "training" -> "TRAINING · practise freely"
        else -> "TEAM DEATHMATCH · first to ${view.optInt("target")}"
    }
    g.bannerAt = t
    g.screen = "play"
    sfx.play("start")
}

internal fun GameView.combatShowResults() = combatFinish()
internal fun GameView.combatQuit() = combatToMenu()
internal fun GameView.combatAgain() {
    xcmd("cb_break")
    combatStart()
}

private fun GameView.combatFinish() {
    val g = cbt
    if (g.done) return
    g.done = true
    g.releaseAll()
    if (g.net == 0) g.last = xcmd("cb_finish").optJSONObject("cb")?.optJSONObject("last")
    else {
        g.last = g.v?.optJSONObject("result")
        combatRoomFinished()
    }
    if (g.net != 3 && g.last?.optBoolean("win") == true) sfx.play("celebrate")
}

private fun GameView.combatToMenu() {
    if (!cbt.done) xcmd("cb_finish")
    cbt.screen = "menu"
    cbt.paused = false
    cbt.releaseAll()
    xcmd("cb_break")
}

fun GameView.combatBack(): Boolean {
    val g = cbt
    if (g.screen == "play") {
        if (g.replaying) combatReplayStop()
        else if (g.done) { if (g.net != 0) combatRoomBack() else combatToMenu() } else { g.paused = !g.paused; g.releaseAll() }
        return true
    }
    if (g.screen == "layout") { g.screen = "menu"; g.dragId = null; return true }
    goHome()
    return true
}

fun GameView.combatPause() {
    if (ui == "combat" && cbt.screen == "play" && !cbt.done) cbt.paused = true
    cbt.releaseAll()
}

// ============================================================================ control layout

internal class Pad(val id: String, val x: Float, val y: Float, val r: Float, val label: String)

/** Size unit of the match screen: the play area is about 360 units tall. */
internal val GameView.cu: Float get() = max(1f, min(h / 340f, w / 640f))

/** Unit of the touch controls: the match unit times the chosen button size. */
internal val GameView.ck: Float get() = cu * floatArrayOf(0.86f, 1f, 1.16f)[(csave()?.optInt("buttons", 1) ?: 1).coerceIn(0, 2)]

internal fun GameView.combatPads(): List<Pad> {
    val k = ck
    val left = csave()?.optBoolean("left_hand") == true
    fun p(id: String, x: Float, y: Float, r: Float, label: String) = Pad(id, if (left) w - x * k else x * k, y, r * k, label)
    fun pr(id: String, fromRight: Float, fromBottom: Float, r: Float, label: String) =
        Pad(id, if (left) fromRight * k else w - fromRight * k, h - fromBottom * k, r * k, label)
    // the editor shows every button, also the ones that only appear sometimes
    val editing = cbt.screen == "layout"
    val me = if (editing) null else cbt.v?.optJSONObject("me")
    val out = arrayListOf(
        pr("fire", 150f, 92f, 42f, "FIRE"),
        pr("jump", 46f, 66f, 34f, "⤒"),
        pr("nade", 44f, 140f, 23f, "💣"),
        pr("dodge", 44f, 196f, 23f, "»"),
        pr("reload", 100f, 160f, 22f, "⟳"),
        pr("swap", 154f, 180f, 22f, "⇄"),
        pr("punch", 250f, 44f, 27f, "👊"),
        pr("kick", 310f, 44f, 27f, "🦵"),
        pr("block", 280f, 104f, 24f, "🛡"),
        p("skill", 40f, h - 178f * k, 23f, "✦"),
    )
    if (editing || (me?.optInt("pet", -1) ?: -1) >= 0) out.add(p("pet", 96f, h - 190f * k, 23f, "🐾"))
    if (editing || (me != null && !me.isNull("pick"))) out.add(Pad("pick", w / 2f, h - 80f * k, 28f * k, "⬇"))
    // buttons the player has moved (saved for the right hand, mirrored for the left)
    val moved = csave()?.optJSONObject("layout")
    return out.map { pad ->
        val at = moved?.optJSONArray(pad.id)
        val drag = if (editing && cbt.dragId == pad.id) cbt else null
        if (drag != null) Pad(pad.id, drag.dragX, drag.dragY, pad.r, pad.label)
        else if (at == null) pad
        else {
            val x = w * (at.optInt(0) / 1000f)
            Pad(pad.id, (if (left) w - x else x).coerceIn(pad.r, w - pad.r), (h * (at.optInt(1) / 1000f)).coerceIn(pad.r, h - pad.r), pad.r, pad.label)
        }
    }
}

// ============================================================================ button editor

private fun GameView.layoutDone(): RectF = RectF(w / 2f + 8f * cu, 10f * cu, w / 2f + 130f * cu, 48f * cu)
private fun GameView.layoutReset(): RectF = RectF(w / 2f - 130f * cu, 10f * cu, w / 2f - 8f * cu, 48f * cu)

internal fun GameView.drawLayoutEditor(c: Canvas) {
    fillP.color = 0xFF0A0F22.toInt()
    c.drawRect(0f, 0f, w, h, fillP)
    for (p in combatPads()) {
        val held = cbt.dragId == p.id
        circle(c, p.x, p.y, p.r + 2.5f * cu, al(Color.WHITE, if (held) 1f else 0.55f))
        circle(c, p.x, p.y, p.r, if (p.id == "fire") 0xFFE5142A.toInt() else 0xFF24305C.toInt())
        textC(c, p.label, p.x, p.y, p.r * (if (p.id == "fire") 0.4f else 0.8f), Color.WHITE, true)
    }
    textC(c, "Drag a button to where your thumb likes it", w / 2f, 68f * cu, 13f * cu, Color.WHITE, true)
    for ((r, label) in listOf(layoutReset() to "↺ Reset", layoutDone() to "✓ Done")) {
        fillRR(c, r, 12f * cu, if (label.startsWith("✓")) 0xFF63E6FF.toInt() else 0x40FFFFFF)
        textC(c, label, r.centerX(), r.centerY(), 15f * cu, if (label.startsWith("✓")) 0xFF06101F.toInt() else Color.WHITE, true)
    }
}

internal fun GameView.layoutTouch(e: MotionEvent): Boolean {
    val g = cbt
    val x = e.x
    val y = e.y
    when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            if (layoutDone().contains(x, y)) { g.screen = "menu"; g.dragId = null }
            else if (layoutReset().contains(x, y)) xcmd("cb_settings", args("layout_reset" to true))
            else {
                val pad = combatPads().filter { hypot(x - it.x, y - it.y) <= it.r * 1.3f }.minByOrNull { hypot(x - it.x, y - it.y) }
                if (pad != null) { g.dragId = pad.id; g.dragX = pad.x; g.dragY = pad.y; g.dragDx = pad.x - x; g.dragDy = pad.y - y }
            }
        }
        MotionEvent.ACTION_MOVE -> if (g.dragId != null) {
            // keep clear of the bars and buttons at the top
            g.dragX = (x + g.dragDx).coerceIn(24f * cu, w - 24f * cu)
            g.dragY = (y + g.dragDy).coerceIn(min(90f * cu, h - 24f * cu), h - 24f * cu)
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            val id = g.dragId
            if (id != null) {
                val left = csave()?.optBoolean("left_hand") == true
                val px = if (left) w - g.dragX else g.dragX
                xcmd("cb_settings", args("pad" to id, "x" to (px / w * 1000f).toInt(), "y" to (g.dragY / h * 1000f).toInt()))
                g.dragId = null
            }
        }
    }
    invalidate()
    return true
}

internal fun GameView.combatOverlay(): Boolean {
    val g = cbt
    return g.paused || g.done || overlayBlocking()
}

fun GameView.combatTouch(e: MotionEvent): Boolean {
    val g = cbt
    val left = csave()?.optBoolean("left_hand") == true
    val reach = 46f * ck
    if (e.actionMasked == MotionEvent.ACTION_DOWN) g.swallow = true
    if (combatOverlay()) {
        // a finger that was down when a pause / result screen opened must not press its buttons
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) g.swallow = false
        return true
    }
    when (e.actionMasked) {
        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
            val i = e.actionIndex
            val id = e.getPointerId(i)
            val x = e.getX(i)
            val y = e.getY(i)
            if (e.actionMasked == MotionEvent.ACTION_DOWN) g.releaseAll()
            if (y > h) return true // banner strip
            hits.lastOrNull { it.r.contains(x, y) }?.let { sfx.play("tap"); it.tap(); invalidate(); return true }
            if (g.net == 3) return true // a spectator has no controls
            val pad = combatPads().firstOrNull { hypot(x - it.x, y - it.y) <= it.r * 1.15f }
            if (pad != null && pad.id == "fire") {
                // the fire finger owns the aim; a floating aim finger gives way
                g.releaseAim()
                g.pointers[id] = pad.id
                g.aimOx = pad.x; g.aimOy = pad.y
                if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            } else if (pad != null) {
                g.pointers[id] = pad.id
                if (pad.id != "jump" && pad.id != "block") g.acts.add(pad.id)
                if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            } else {
                val moveSide = if (left) x > w * 0.55f else x < w * 0.45f
                if (moveSide) {
                    if (!g.pointers.containsValue("move")) { g.pointers[id] = "move"; g.moveOx = x; g.moveOy = y }
                } else if (!g.pointers.containsValue("aim") && !g.pointers.containsValue("fire")) {
                    g.pointers[id] = "aim"; g.aimOx = x; g.aimOy = y
                }
            }
        }
        MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
            when (g.pointers[e.getPointerId(i)]) {
                "move" -> {
                    g.moveX = ((e.getX(i) - g.moveOx) / reach).coerceIn(-1f, 1f)
                    g.moveY = ((e.getY(i) - g.moveOy) / reach).coerceIn(-1f, 1f)
                }
                "aim", "fire" -> {
                    g.aimX = ((e.getX(i) - g.aimOx) / reach).coerceIn(-1f, 1f)
                    g.aimY = ((e.getY(i) - g.aimOy) / reach).coerceIn(-1f, 1f)
                }
            }
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
            when (g.pointers.remove(e.getPointerId(e.actionIndex))) {
                "move" -> { g.moveX = 0f; g.moveY = 0f }
                "aim", "fire" -> { g.aimX = 0f; g.aimY = 0f }
            }
        }
        MotionEvent.ACTION_CANCEL -> g.releaseAll()
    }
    invalidate()
    return true
}

// ============================================================================ frame step

internal fun GameView.combatStep() {
    val g = cbt
    val dt = (t - g.lastT).coerceIn(0L, 50L)
    g.lastT = t
    if (g.replaying) { combatReplayStep(dt); return }
    if (g.done) return
    if (g.net == 3) {
        combatSmooth(dt)
        combatRecord()
        combatOver()
        return
    }
    // wait for the rotation to finish before the match starts moving
    // (a friends match never stops: the others are still playing)
    if (g.net == 0 && (g.paused || overlayBlocking() || (w < fullH && t - g.startAt < 1500L))) return
    val mag = hypot(g.aimX, g.aimY)
    // FIRE button: a plain hold auto-aims, a drag aims by hand
    val button = g.pointers.containsValue("fire")
    val manual = mag > if (button) 0.35f else 0.15f
    val inp = JSONObject()
        .put("mx", g.moveX.toDouble()).put("my", g.moveY.toDouble())
        .put("ax", if (manual) g.aimX.toDouble() else 0.0).put("ay", if (manual) g.aimY.toDouble() else 0.0)
        .put("fire", if (button) manual else mag > 0.5f)
        .put("auto", button && !manual)
        .put("jump", g.pointers.containsValue("jump"))
        .put("block", g.pointers.containsValue("block"))
        .put("a", JSONArray(g.acts))
    g.acts.clear()
    if (g.net == 0) {
        val nv = game.sim("combat", dt.toInt(), inp.toString())
        if (!nv.has("f")) return
        g.v = nv
        combatEvents(nv.optJSONArray("ev"))
    } else combatRoomStep(dt, inp)
    combatRecord()
    combatOver()
}

/** A finished match stays on screen for a moment before the result. */
private fun GameView.combatOver() {
    val g = cbt
    if (g.v?.optBoolean("over") == true) {
        if (g.overAt == 0L) g.overAt = t
        if (t - g.overAt > 1400L) combatFinish()
    }
}

private fun GameView.burst(x: Float, y: Float, color: Int, n: Int, speed: Float, size: Float) {
    val count = if (reduced) n / 3 else n
    for (i in 0 until count) {
        val a = (i * 2.399f) + (t % 7)
        val s = speed * (0.4f + (i % 5) / 6f)
        cbt.fx.add(CombatFx(0, x, y, kotlin.math.cos(a) * s, kotlin.math.sin(a) * s, t, 320L, color, size))
    }
}

internal fun GameView.combatEvents(ev: JSONArray?) {
    if (ev == null) return
    val g = cbt
    if (!g.replaying) for (i in 0 until ev.length()) if (g.recEv.size < 80) g.recEv.add(ev.get(i))
    // "you" messages are wrong for someone who only watches
    val spec = g.net == 3
    val focus = g.v?.optJSONArray("f")?.optJSONArray(g.v?.optInt("focus") ?: 0)
    val fx = focus?.optDouble(2)?.toFloat() ?: 0f
    val shakeOn = !reduced && csave()?.optBoolean("shake", true) != false
    for (i in 0 until ev.length()) {
        val e = ev.getJSONArray(i)
        when (e.getString(0)) {
            "shot" -> {
                val w = e.getInt(1)
                val x = e.getDouble(2).toFloat()
                val y = e.getDouble(3).toFloat()
                val mine = e.getBoolean(4)
                g.fx.add(CombatFx(3, x, y, 0f, 0f, t, 60L, 0xFFFFD166.toInt(), if (w == 3 || w == 4 || w == 6) 9f else 5f))
                if ((mine || kotlin.math.abs(x - fx) < 450f) && t - g.shotSndAt > 70L) { g.shotSndAt = t; sfx.play("cb_shot", w, if (mine) 1 else 0) }
                if (mine && shakeOn) g.shake = max(g.shake, if (w == 4 || w == 6 || w == 3) 5f else 1.6f)
            }
            "spark" -> burst(e.getDouble(1).toFloat(), e.getDouble(2).toFloat(), 0xFFFFE8A3.toInt(), 5, 90f, 1.6f)
            "hit" -> {
                val x = e.getDouble(1).toFloat()
                val y = e.getDouble(2).toFloat()
                val dmg = e.getInt(3)
                val head = e.getInt(4) == 0
                val mine = e.getBoolean(5)
                val onMe = e.getBoolean(6)
                burst(x, y + 16f, if (head) 0xFFFFD166.toInt() else 0xFFBDF3FF.toInt(), 6, 110f, 2f)
                if (mine && !onMe && dmg > 0) {
                    g.fx.add(CombatFx(2, x + (t % 13) - 6, y - 6f, 0f, -38f, t, 700L, if (head) 0xFFFFD166.toInt() else Color.WHITE, if (head) 13f else 10f, dmg.toString()))
                    g.hitMarkAt = t; g.headMark = head
                    if (t - g.hitSndAt > 70L) { g.hitSndAt = t; sfx.play(if (head) "cb_head" else "cb_hit") }
                }
                if (onMe) { g.hurtAt = t; if (shakeOn) g.shake = max(g.shake, 4f) }
            }
            "boom" -> {
                val x = e.getDouble(1).toFloat()
                val y = e.getDouble(2).toFloat()
                val r = e.getDouble(3).toFloat()
                g.fx.add(CombatFx(1, x, y, 0f, 0f, t, 380L, 0xFFFF9F43.toInt(), r))
                burst(x, y, 0xFFFF6B35.toInt(), 22, 240f, 3.5f)
                burst(x, y, 0xFFFFD166.toInt(), 14, 150f, 2.5f)
                if (kotlin.math.abs(x - fx) < 600f) { sfx.play("cb_boom"); if (shakeOn) g.shake = max(g.shake, 9f) }
            }
            "down" -> { if (!spec && e.getBoolean(3)) { g.banner = "You are knocked down!"; g.bannerAt = t }; sfx.play("cb_thud") }
            "revive" -> { sfx.play("rn_power"); if (!spec && e.getBoolean(3)) { g.banner = "Revived!"; g.bannerAt = t } }
            "flash" -> { g.fx.add(CombatFx(1, e.getDouble(1).toFloat(), e.getDouble(2).toFloat(), 0f, 0f, t, 300L, Color.WHITE, 190f)); sfx.play("cb_boom") }
            "smoke" -> sfx.play("rn_slide")
            "thud" -> { burst(e.getDouble(1).toFloat(), e.getDouble(2).toFloat() - 30f, Color.WHITE, 8, 140f, 2.4f); sfx.play("cb_thud") }
            "block" -> { burst(e.getDouble(1).toFloat(), e.getDouble(2).toFloat() - 28f, 0xFF63E6FF.toInt(), 7, 90f, 2f); sfx.play("cb_block") }
            "parry" -> { burst(e.getDouble(1).toFloat(), e.getDouble(2).toFloat() - 30f, 0xFFFFD166.toInt(), 14, 160f, 2.6f); sfx.play("cb_block"); g.banner = "PARRY!"; g.bannerAt = t }
            "swing" -> sfx.play("cb_swing")
            "dodge" -> burst(e.getDouble(1).toFloat(), e.getDouble(2).toFloat() - 20f, 0x99BDF3FF.toInt(), 8, 60f, 3f)
            "reload" -> sfx.play("cb_reload")
            "jump" -> sfx.play("rn_jump")
            "pickup" -> { sfx.play("coins"); g.banner = "Picked up: ${e.getString(1)}"; g.bannerAt = t }
            "skill", "pet" -> {
                burst(e.getDouble(2).toFloat(), e.getDouble(3).toFloat() - 24f, 0xFF9B8CFF.toInt(), 14, 100f, 2.4f)
                if (e.getBoolean(4)) sfx.play("rn_power")
            }
            "kill" -> {
                val who = e.getString(1)
                val victim = e.getString(2)
                val what = e.getString(3)
                val head = e.getBoolean(4)
                g.feed.add((if (who.isEmpty()) "$victim · $what" else "$who ▸ $what ${if (head) "🎯" else ""} ▸ $victim") to t)
                while (g.feed.size > 4) g.feed.removeAt(0)
                burst(e.getDouble(7).toFloat(), e.getDouble(8).toFloat() - 24f, 0xFFE8ECFF.toInt(), 16, 130f, 3f)
                if (e.getBoolean(5)) { g.banner = if (head) "HEADSHOT ELIMINATION" else "ELIMINATED $victim"; g.bannerAt = t; sfx.play("cb_kill") }
                if (!spec && e.getBoolean(6)) { g.banner = if (who.isEmpty()) "You fell" else "Eliminated by $who"; g.bannerAt = t }
            }
            "zone" -> { g.banner = "⚠ Safe zone is shrinking"; g.bannerAt = t; sfx.play("cb_zone") }
        }
    }
    while (g.fx.size > 260) g.fx.removeAt(0)
}

// ============================================================================ drawing: entry

fun GameView.drawCombat(c: Canvas) {
    if (cbt.screen == "play") {
        combatStep()
        drawCombatMatch(c)
    } else if (cbt.screen == "layout") drawLayoutEditor(c)
    else combatMenu(c)
}

private const val C_BG = 0xFF0A0F22.toInt()
private const val C_CARD = 0xE0161E3A.toInt()
private const val C_CYAN = 0xFF63E6FF.toInt()
private const val C_GOLD = 0xFFFFD166.toInt()
private const val C_DIM = 0xFF93A0C8.toInt()

private fun GameView.cchip(c: Canvas, r: RectF, label: String, on: Boolean, size: Float = 13f * u, tap: () -> Unit) {
    fillRR(c, r, r.height() / 2.8f, if (on) C_CYAN else 0x2EFFFFFF)
    textC(c, label, r.centerX(), r.centerY(), fit(label, size, r.width() - 8f * u, true), if (on) 0xFF06101F.toInt() else Color.WHITE, true)
    addHit(r, tap)
}

private fun GameView.setting(key: String, value: Any) { xcmd("cb_settings", args(key to value)) }
private fun GameView.equipC(kind: String, id: String) { xcmd("cb_equip", args("kind" to kind, "id" to id)) }

private fun GameView.combatMenu(c: Canvas) {
    val g = cbt
    val s = csave() ?: return
    val cat = ccat() ?: return
    fillP.color = Color.WHITE; fillP.colorFilter = null
    fillP.shader = LinearGradient(0f, 0f, 0f, h, 0xFF141B45.toInt(), C_BG, Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, w, h, fillP)
    fillP.shader = null
    // drifting light streaks
    if (!reduced) for (i in 0 until 14) {
        val x = ((i * 137f + t * (0.02f + (i % 4) * 0.012f)) % (w + 160f)) - 80f
        val y = (i * 83f) % h
        fillP.color = al(if (i % 3 == 0) C_GOLD else C_CYAN, 0.16f)
        c.drawRect(x, y, x + 46f * u, y + 1.6f * u, fillP)
    }
    val back = RectF(10f * u, 10f * u, 54f * u, 54f * u)
    fillRR(c, back, 14f * u, C_CARD)
    textC(c, "‹", back.centerX(), back.centerY() - 2f * u, 30f * u, Color.WHITE, true)
    addHit(back) { goHome() }
    drawWalletAt(c, w - 12f * u, 32f * u)
    textC(c, "COMBAT ARENA", w / 2f, 78f * u, fit("COMBAT ARENA", 32f * u, w - 36f * u, true), Color.WHITE, true)
    textC(c, "S O R A   S T O N E", w / 2f, 102f * u, 11f * u, C_CYAN, true)

    val tabs = arrayOf("Play", "Loadout", "Style", "Help")
    val tw = (w - 24f * u) / 4f
    for (i in 0 until 4) cchip(c, RectF(12f * u + i * tw + 2f * u, 116f * u, 12f * u + (i + 1) * tw - 2f * u, 150f * u), tabs[i], g.tab == i) { g.tab = i }

    val top = 158f * u
    val view = RectF(0f, top, w, if (g.tab == 0) h - 78f * u else h - 6f * u)
    val pad = 14f * u
    var y = top + 4f * u

    fun title(text: String) {
        textL(c, text, pad, y + 10f * u, 13f * u, C_CYAN, true)
        y += 24f * u
    }

    /** A wrapping grid of choices; returns nothing, advances y. */
    fun grid(items: List<Pair<String, Boolean>>, per: Int, rowH: Float = 36f * u, tap: (Int) -> Unit) {
        val gap = 6f * u
        val cw = (w - 2f * pad - gap * (per - 1)) / per
        for ((i, it) in items.withIndex()) {
            val x = pad + (i % per) * (cw + gap)
            val yy = y + (i / per) * (rowH + gap)
            cchip(c, RectF(x, yy, x + cw, yy + rowH), it.first, it.second, 12.5f * u) { tap(i) }
        }
        y += ((items.size + per - 1) / per) * (rowH + gap) + 4f * u
    }

    fun note(text: String) {
        textL(c, text, pad, y + 6f * u, fit(text, 12f * u, w - 2f * pad), C_DIM)
        y += 18f * u
    }

    val content = scrolls["cb${g.tab}"]?.max ?: 0f
    beginScroll(c, "cb${g.tab}", view, view.height() + content) // refined after drawing
    when (g.tab) {
        0 -> {
            title("MODE")
            val modes = listOf("tdm" to "⚔ Team Deathmatch", "ffa" to "🔥 Free For All", "br" to "🪂 Battle Royale", "training" to "🎯 Training")
            grid(modes.map { it.second to (s.optString("mode") == it.first) }, 2, 44f * u) { setting("mode", modes[it].first) }
            val mode = s.optString("mode")
            if (mode == "tdm" || mode == "ffa") {
                title("ARENA")
                val maps = cat.getJSONArray("maps").list()
                grid(maps.map { it.getString("name") to (s.optString("map") == it.getString("id")) }, 2) { setting("map", maps[it].getString("id")) }
                maps.firstOrNull { it.getString("id") == s.optString("map") }?.let { note(it.getString("desc")) }
            }
            if (mode == "tdm") {
                title("TEAM SIZE")
                grid((2..5).map { "$it v $it" to (s.optInt("team_size") == it) }, 4) { setting("team_size", it + 2) }
            }
            if (mode == "br") {
                title("SQUAD (bot team mates)")
                val sizes = listOf(1 to "Solo", 2 to "Duo", 4 to "Squad")
                grid(sizes.map { it.second to (s.optInt("br_squad") == it.first) }, 3) { setting("br_squad", sizes[it].first) }
            }
            if (mode != "training") {
                title("BOT LEVEL")
                grid(listOf("Easy", "Normal", "Hard").mapIndexed { i, n -> n to (s.optInt("difficulty") == i) }, 3) { setting("difficulty", it) }
            }
            if (mode == "tdm" || mode == "ffa") {
                title("MATCH TIME LIMIT")
                val tOpts = listOf(60 to "1m", 120 to "2m", 180 to "3m", 300 to "5m", 600 to "10m", 0 to "None")
                val curT = s.optInt("match_time", 180)
                grid(tOpts.map { it.second to (curT == it.first) }, 6) { setting("match_time", tOpts[it].first) }
                title("KILL LIMIT (OPTIONAL)")
                val kOpts = listOf(0 to "Auto", 5 to "5", 10 to "10", 15 to "15", 20 to "20", 30 to "30")
                val curK = s.optInt("kill_limit", 0)
                grid(kOpts.map { it.second to (curK == it.first) }, 6) { setting("kill_limit", kOpts[it].first) }
            }
            title("YOUR RECORD")
            note("Matches ${s.optInt("matches")}  ·  Wins ${s.optInt("wins")}  ·  Kills ${s.optLong("kills")}")
            note("Headshots ${s.optLong("headshots")}  ·  Best streak ${s.optInt("best_streak")}")
            note("Offline vs bots. Coins: max 40 a match, 150 a day.")
            note("Defeated enemies drop guns, ammo, medkits & grenades.")
        }
        1 -> {
            val allWeapons = cat.getJSONArray("weapons").list()
            val curId = s.optString("primary")
            val curIdx = allWeapons.indexOfFirst { it.getString("id") == curId }.coerceAtLeast(1)
            val curW = allWeapons.getOrNull(curIdx)
            val wskinIdx = cat.getJSONArray("wskins").list().indexOfFirst { it.getString("id") == s.optString("wskin") }.coerceAtLeast(0)
            val attachIdx = cat.getJSONArray("attachments").list().indexOfFirst { it.getString("id") == s.optString("attach") }.coerceAtLeast(0)
            if (curW != null) {
                val pRect = RectF(pad, y, w - pad, y + 104f * u)
                drawGunPreview(c, pRect, curIdx, wskinIdx, attachIdx, curW.getString("name"))
                y += 112f * u
                val bars = listOf(
                    Triple("DMG", (curW.optDouble("dmg") / 100.0).toFloat(), curW.optInt("dmg").toString()),
                    Triple("ROF", (curW.optDouble("rate") / 16.0).toFloat(), "${curW.optDouble("rate")}/s"),
                    Triple("MAG", (curW.optInt("mag") / 100.0).toFloat(), curW.optInt("mag").toString()),
                    Triple("RNG", (curW.optDouble("range") / 1300.0).toFloat(), curW.optInt("range").toString())
                )
                val bw4 = (w - 2f * pad - 18f * u) / 4f
                for ((i, b) in bars.withIndex()) {
                    val bx = pad + i * (bw4 + 6f * u)
                    textL(c, b.first, bx, y + 7f * u, 9.5f * u, C_DIM, true)
                    textR(c, b.third, bx + bw4, y + 7f * u, 9.5f * u, Color.WHITE, true)
                    fillRR(c, RectF(bx, y + 14f * u, bx + bw4, y + 20f * u), 3f * u, 0xFF1E294A.toInt())
                    fillRR(c, RectF(bx, y + 14f * u, bx + bw4 * b.second.coerceIn(0.08f, 1f), y + 20f * u), 3f * u, C_CYAN)
                }
                y += 28f * u
                val kills = s.optJSONObject("mastery")?.optLong(curW.getString("id")) ?: 0L
                val extra = if (curW.optDouble("blast") > 0.0) " · Splash ${curW.optInt("blast")}" else ""
                note("Reload ${curW.optDouble("reload")}s$extra · Mastery Lv ${masteryLevel(kills)} ($kills kills)")
            }
            title("MAIN WEAPON (sidearm: Kite Pistol)")
            val weapons = allWeapons.filter { it.getString("id") != "pistol" }
            grid(weapons.map { it.getString("name") to (s.optString("primary") == it.getString("id")) }, 2, 40f * u) { equipC("primary", weapons[it].getString("id")) }
            title("ATTACHMENT (main weapon)")
            val atts = cat.getJSONArray("attachments").list()
            grid(atts.map { it.getString("name") to (s.optString("attach") == it.getString("id")) }, 2) { equipC("attach", atts[it].getString("id")) }
            atts.firstOrNull { it.getString("id") == s.optString("attach") }?.let { note(it.getString("desc")) }
            title("GRENADE")
            val nades = cat.getJSONArray("nades").list()
            grid(nades.map { it.getString("name") to (s.optString("nade") == it.getString("id")) }, 3) { equipC("nade", nades[it].getString("id")) }
            title("ACTIVE SKILL  ✦")
            val skills = cat.getJSONArray("skills").list()
            grid(skills.map { it.getString("name") to (s.optString("skill") == it.getString("id")) }, 2) { equipC("skill", skills[it].getString("id")) }
            skills.firstOrNull { it.getString("id") == s.optString("skill") }?.let { note("${it.getString("desc")} · ${it.optInt("cd")} s cooldown") }
            title("TWO PASSIVE TRAITS")
            val passives = cat.getJSONArray("passives").list()
            val have = s.optJSONArray("passives")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
            grid(passives.map { it.getString("name") to (it.getString("id") in have) }, 2) { equipC("passive", passives[it].getString("id")) }
            for (p in passives) if (p.getString("id") in have) note("${p.getString("name")}: ${p.getString("desc")}")
        }
        2 -> {
            val owned = s.optJSONArray("owned")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()
            fun shop(head: String, kind: String, key: String) {
                title(head)
                val items = cat.getJSONArray(key).list()
                val labels = items.map {
                    val id = it.getString("id")
                    val free = it.optInt("coins") == 0 && it.optInt("dia") == 0
                    val price = if (free || id in owned) "" else if (it.optInt("dia") > 0) "  💎${it.optInt("dia")}" else "  " + gamePrice("combat", it.optInt("coins")).first
                    (it.getString("name") + price) to (s.optString(kind) == id)
                }
                grid(labels, 2, 40f * u) {
                    val it2 = items[it]
                    val id = it2.getString("id")
                    val free = it2.optInt("coins") == 0 && it2.optInt("dia") == 0
                    if (free || id in owned) equipC(kind, id)
                    else {
                        val ok = xcmd("cb_buy", args("kind" to kind, "id" to id)).optJSONObject("cb")?.optBoolean("ok") == true
                        if (ok) equipC(kind, id) else { notice = "Not enough coins or diamonds"; noticeAt = t }
                    }
                }
            }
            shop("FIGHTER LOOK (looks only)", "skin", "skins")
            shop("WEAPON COLOUR (looks only)", "wskin", "wskins")
            shop("PET COMPANION", "pet", "pets")
            cat.getJSONArray("pets").list().firstOrNull { it.getString("id") == s.optString("pet") }?.let { note(it.getString("desc")) }
            title("CONTROLS")
            grid(
                listOf(
                    "Aim assist: ${if (s.optBoolean("assist")) "ON" else "OFF"}" to s.optBoolean("assist"),
                    "Left handed: ${if (s.optBoolean("left_hand")) "ON" else "OFF"}" to s.optBoolean("left_hand"),
                    "Screen shake: ${if (s.optBoolean("shake")) "ON" else "OFF"}" to s.optBoolean("shake"),
                ), 2,
            ) {
                when (it) {
                    0 -> setting("assist", !s.optBoolean("assist"))
                    1 -> setting("left", !s.optBoolean("left_hand"))
                    else -> setting("shake", !s.optBoolean("shake"))
                }
            }
            title("BUTTON SIZE")
            grid(listOf("Small", "Normal", "Large").mapIndexed { i, n -> n to (s.optInt("buttons", 1) == i) }, 3) { setting("buttons", it) }
            grid(listOf("✥ Move buttons" to false), 1, 42f * u) { g.screen = "layout"; g.dragId = null }
        }
        else -> {
            val help = if (uiPrefs.isGujarati) listOf(
                "કેવી રીતે રમવું" to listOf(
                    "ડાબો અંગૂઠો: ખસો. ઉપર ખેંચો = કૂદકો, પકડી રાખો = jetpack.",
                    "નીચે ખેંચો = ઝૂકો. થોડી વાર રાખો = પાતળા platform પરથી ઊતરો.",
                    "લાલ FIRE બટન પકડો = નજીકના દુશ્મન પર આપોઆપ ગોળીબાર.",
                    "FIRE ને ખેંચો = જાતે નિશાન. જમણી ખાલી જગ્યા પણ ચાલે.",
                ),
                "નજીકની લડાઈ" to listOf(
                    "👊 વારંવાર દબાવો: jab → cross → hook → uppercut.",
                    "🦵 લાત. ઝૂકીને = low kick, હવામાં = side kick.",
                    "🛡 પકડી રાખો = બચાવ. બરાબર સમયે દબાવો = parry.",
                ),
                "જીતવાની ટીપ" to listOf(
                    "માથાનો ઘા બમણું નુકસાન કરે છે. ઝૂકો તો નિશાન નાનું બને.",
                    "Battle Royale માં લાલ વિસ્તારની બહાર રહો.",
                    "Duo/Squad: પડેલા સાથી પાસે 3 સેકન્ડ ઊભા રહો = revive.",
                    "4 સેકન્ડ માર ન પડે તો health પાછી આવે (BR સિવાય).",
                    "⬇ બટન દેખાય ત્યારે નવું હથિયાર ઉપાડો.",
                ),
            ) else listOf(
                "How to play" to listOf(
                    "Left thumb: move. Drag up = jump, hold = jetpack.",
                    "Drag down = crouch. Hold briefly = drop through thin platforms.",
                    "Hold the red FIRE button = auto-aim fire at the nearest enemy.",
                    "Drag FIRE = manual aim. Empty space on the right side also aims.",
                ),
                "Close combat" to listOf(
                    "👊 Tap repeatedly: jab → cross → hook → uppercut.",
                    "🦵 Kick. While crouching = low kick, in air = side kick.",
                    "🛡 Hold = block. Tap at the right instant = parry.",
                ),
                "Winning tips" to listOf(
                    "Headshots deal double damage. Crouch to make a smaller target.",
                    "In Battle Royale, stay out of the shrinking red zone.",
                    "Duo/Squad: stand near a downed teammate for 3 s to revive.",
                    "Health regenerates after 4 s without taking hits (except BR).",
                    "Tap ⬇ whenever it appears to pick up a new weapon.",
                ),
            )
            for ((head, lines) in help) {
                title(head)
                for (line in lines) note(line)
                y += 8f * u
            }
        }
    }
    endScroll(c)
    scrolls["cb${g.tab}"]?.let { it.max = max(0f, y + 8f * u - view.bottom) }

    if (g.tab == 0) {
        val start = RectF(pad, h - 68f * u, w - pad, h - 14f * u)
        val glow = if (reduced) 0f else (kotlin.math.sin(t / 260.0).toFloat() + 1f) * 2f * u
        fillRR(c, RectF(start.left - glow, start.top - glow, start.right + glow, start.bottom + glow), 20f * u, al(C_GOLD, 0.28f))
        button(c, start, "▶  START MATCH", C_GOLD, 0xFF1A1200.toInt(), true, 20f * u) { combatStart() }
    }
}

private fun masteryLevel(kills: Long): Int = intArrayOf(10, 30, 75, 150, 300, 600).count { kills >= it }
