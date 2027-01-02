package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

// =====================================================================================================
// Table games UI (Ludo, ISTO, Snakes & Ladders, UNO) + the "More games" hub.
// Rules live in Rust (tb_* commands); this file only renders views and forwards actions.
// Files: ScreenTable.kt (state, flow, menu, cosmetics, hub) · ScreenTablePlay.kt (play screen, boards)
//        ScreenTableUno.kt (UNO table)
// =====================================================================================================

val TB_NAMES = mapOf("ludo" to "Ludo", "isto" to "ISTO", "snl" to "Snakes & Ladders", "uno" to "Color Cards", "gomoku" to "Five in a Row", "dots" to "Dots & Boxes", "memory" to "Memory Match", "checkers" to "Checkers", "mancala" to "Mancala", "sudoku" to "Sudoku", "wordsearch" to "Word Search", "carrom" to "Carrom", "hockey" to "Air Hockey", "pool" to "Pool & Snooker", "sumo" to "Sumo Arena", "sumocarrom" to "Sumo Carrom", "golf" to "Orbit Golf")
val TB_ICONS = mapOf("ludo" to "🎲", "isto" to "🐚", "snl" to "🐍", "uno" to "🃏", "gomoku" to "⭕", "dots" to "🔲", "memory" to "🧠", "checkers" to "⚫", "mancala" to "🟤", "sudoku" to "🔢", "wordsearch" to "🔤", "carrom" to "🎯", "hockey" to "🏒", "pool" to "🎱", "sumo" to "🤼", "sumocarrom" to "🔴", "golf" to "⛳")
val TB_DESC = mapOf(
    "ludo" to "Race your tokens home · classic, quick or power",
    "isto" to "Cowrie race on a 5×5 board (local rules vary)",
    "snl" to "Climb ladders, dodge snakes to square 100",
    "uno" to "Match colours and numbers · last card!",
    "gomoku" to "Gomoku · line up five stones",
    "dots" to "Draw lines, claim the most boxes",
    "memory" to "Find the pairs · solo or with friends",
    "checkers" to "Draughts · jump and crown kings",
    "mancala" to "Kalah and Pallanguzhi seed sowing",
    "sudoku" to "Number puzzle · solo, daily or race",
    "wordsearch" to "Gujarati or English · solo or race",
    "carrom" to "Flick and pot · singles, doubles, practice",
    "hockey" to "Drag and smash · bot or two players",
    "pool" to "8-Ball · 9-Ball · Snooker · spin and frames",
    "sumo" to "Push them off the ring · 2 to 8 wrestlers",
    "sumocarrom" to "Flick rivals off a shrinking board",
    "golf" to "Gravity golf · daily course and friend race"
)
val TB_CORNER = intArrayOf(0xFFE53935.toInt(), 0xFF43A047.toInt(), 0xFFFBC02D.toInt(), 0xFF1E88E5.toInt())
val TB_SEAT6 = intArrayOf(0xFFE53935.toInt(), 0xFF1E88E5.toInt(), 0xFF43A047.toInt(), 0xFFFB8C00.toInt(), 0xFF8E24AA.toInt(), 0xFF00ACC1.toInt())

class TCfg(game: String) {
    var mode = tbDefaultMode(game)
    var seats = if (game == "golf") 1 else tableSeatMax(game).coerceAtMost(4)
    var size = tbDefaultSize(game)
    var timer = 0
    var undo = false
    var handicap = 0
    var peek = 3
    var forced = true
    var flying = false
    var seeds = 4
    var perSeat = 6
    var shrinkStep = 2
    var chain = 2
    var holes = 9
    var strokeLimit = 8
    var pull = 2
    var limit = 3
    var check = true
    var daily = false
    var minutes = 0
    var theme = 0
    var lang = "gu"
    var queen = true
    var boards = 1
    var points = 0
    var lives = 3
    var shrink = true
    var power = true
    var guide = true
    var level = 2
    var pass = false
    var finish = "exact"
    var sixExtra = false
    var stack = true
    var sevenZero = true
    var tokens = 4
    var needsKill = true
    var enterOn = "four_eight"
    var extraKill = true
    var extraHome = true
}

class TAnim(var start: Long) {
    val pts = ArrayList<FloatArray>()
    val durs = ArrayList<Float>()
    fun total(): Float {
        var s = 0f
        for (d in durs) s += d
        return s
    }
    fun endAt(): Long = start + total().toLong()
    fun last(): FloatArray = pts[pts.size - 1]
    fun pos(now: Long): FloatArray {
        if (pts.isEmpty()) return floatArrayOf(0f, 0f)
        if (now <= start || durs.isEmpty()) return pts[0]
        var el = (now - start).toFloat()
        for (i in durs.indices) {
            val d = durs[i]
            if (el <= d) {
                val f = if (d <= 0f) 1f else el / d
                val e = f * f * (3f - 2f * f)
                val a = pts[i]
                val b = pts[i + 1]
                return floatArrayOf(a[0] + (b[0] - a[0]) * e, a[1] + (b[1] - a[1]) * e)
            }
            el -= d
        }
        return last()
    }
}

/** Parsed static geometry of the board games (cached once per game). */
class TGeo {
    var ring: List<FloatArray> = emptyList() // ludo ring (x,y) cell centres in grid units
    var lanes: List<List<FloatArray>> = emptyList()
    var base: List<List<FloatArray>> = emptyList()
    var safeIdx: Set<Int> = emptySet()
    var stars: List<Int> = emptyList()
    var starts: List<Int> = emptyList()
    var outer: List<FloatArray> = emptyList() // isto
    var inner: List<FloatArray> = emptyList()
    var isoSafe: List<FloatArray> = emptyList()
    var paths: List<List<FloatArray>> = emptyList()
    var corners: List<FloatArray> = emptyList()
    var sqXY: List<FloatArray> = emptyList() // snl: (col,row) per square 1..100
    var snakes: List<IntArray> = emptyList()
    var ladders: List<IntArray> = emptyList()
}

class TableUi {
    var game = "ludo"
    var fromTitle = false
    var screen = "menu" // menu | cos | play
    val cfgs = HashMap<String, TCfg>()
    val geo = HashMap<String, TGeo>()
    val ruleCache = HashMap<String, List<String>>()
    var rules: List<String> = emptyList()
    var items: HashMap<String, JSONObject>? = null
    var cosCat = 0
    var menuH = 900f

    // match state
    var slot = "local"
    var room = false
    var host = false
    var spectator = false
    var mySeat = 0
    var pass = false
    var level = 2
    var view: JSONObject? = null
    var turn = -1
    var winner = -1
    var over = false
    var overAt = 0L
    var doneCalled = false
    var doneRes: JSONObject? = null
    var aiAt = 0L
    var confirm = false
    var lastEnd = 0L
    var lastT = 0L
    var turnAt = 0L
    var turnSeat = -1
    var sowStart: List<Int>? = null
    var sowOps: JSONArray? = null
    var sowAt = 0L
    var startAt = 0L
    var noteMode = false
    val fx = ArrayList<TFx>()
    val carrom = CarromUi()
    val golf = GolfUi()
    val sumoC = CarromUi()
    /** half side of the Sumo Carrom board as drawn: eases to the new size after a shrink */
    var scHalf = 0f
    val pool = PoolUi()
    val sumo = SumoUi()
    val hockey = HockeyUi()
    /** free hints left in the local match (the engine counts them) */
    var hints = 0
    var hint: JSONObject? = null
    var hinted = false
    var dt = 16L
    var rollAt = 0L
    var shieldMode = false
    var coverOk = -2
    var pickIdx = -1
    var pickStage = 0 // 0 none · 1 colour · 2 swap
    var pickColor = ""
    var lastCfg = JSONObject()
    val anims = HashMap<Int, TAnim>()
    val disp = HashMap<Int, FloatArray>()
}

// ----------------------------------------------------------------------------------------- tiny helpers

private fun tbJo(vararg p: Pair<String, Any?>): JSONObject {
    val o = JSONObject()
    for ((k, v) in p) o.put(k, v)
    return o
}

fun tbAi(a: JSONArray?, i: Int, d: Int): Int = if (a == null || i < 0 || i >= a.length()) d else a.optInt(i)

fun tbAb(a: JSONArray?, i: Int): Boolean = a != null && i >= 0 && i < a.length() && a.opt(i) == true

fun tbInts(a: JSONArray?): List<Int> {
    if (a == null) return emptyList()
    val l = ArrayList<Int>()
    for (i in 0 until a.length()) l.add(a.optInt(i))
    return l
}

fun tbCell(a: JSONArray?, ox: Float = 0f, oy: Float = 0f): FloatArray {
    if (a == null) return floatArrayOf(0f, 0f)
    return floatArrayOf(a.optDouble(1).toFloat() + 0.5f + ox, a.optDouble(0).toFloat() + 0.5f + oy)
}

fun tbColor(s: String, def: Int = 0xFF888888.toInt()): Int = try { Color.parseColor(s) } catch (e: Exception) { def }

fun tbLum(col: Int): Float = (0.299f * Color.red(col) + 0.587f * Color.green(col) + 0.114f * Color.blue(col)) / 255f

fun GameView.tbCall(cmd: String, vararg p: Pair<String, Any?>): JSONObject {
    val a = JSONObject()
    for ((k, v) in p) a.put(k, v)
    return try {
        val out = xcmd(cmd, a).optJSONObject("tb") ?: JSONObject().put("ok", false)
        if (a.optString("slot") == "local" && out.has("hints")) tbl.hints = out.optInt("hints")
        out
    } catch (e: Exception) {
        JSONObject().put("ok", false)
    }
}

fun GameView.tbToast(s: String) {
    notice = s
    noticeAt = t
}

fun GameView.tbCfg(g: String): TCfg = tbl.cfgs.getOrPut(g) { TCfg(g) }

fun GameView.tbMaxSeats(g: String): Int = tableSeatMax(g)

fun GameView.tbViewSeat(): Int {
    val tb = tbl
    if (tb.room) return if (tb.spectator) -1 else tb.mySeat
    if (tb.pass) return if (tb.turn >= 0) tb.turn else if (tb.winner >= 0) tb.winner else 0
    return 0
}

fun GameView.tbName(seat: Int): String {
    val tb = tbl
    // Sumo Arena fills the spare places with bots, also in rooms and on a shared phone
    val people = if (tb.game == "sumo") tb.view?.optInt("humans", 8) ?: 8 else 8
    if (seat >= people) return "Bot ${seat + 1}"
    return if (tb.room) {
        if (!tb.spectator && seat == tb.mySeat) "You" else "P${seat + 1}"
    } else if (tb.pass) "Player ${seat + 1}"
    else if (seat == 0) "You" else "Bot ${seat + 1}"
}

fun GameView.tbSeatColor(seat: Int): Int {
    val v = tbl.view
    return when (tbl.game) {
        "ludo", "isto" -> {
            val k = tbAi(v?.optJSONArray("corner"), seat, seat)
            TB_CORNER[k.coerceIn(0, 3)]
        }
        "snl" -> TB_SEAT6[seat.coerceIn(0, 5)]
        in TB_GRID -> tbGridSeatColor(seat)
        else -> TB_SEAT6[seat.coerceIn(0, 5)]
    }
}

fun GameView.tbItems(): HashMap<String, JSONObject> {
    val tb = tbl
    tb.items?.let { return it }
    val m = HashMap<String, JSONObject>()
    try {
        val arr = game.xcat.getJSONObject("table").getJSONArray("items")
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            m[o.getString("id")] = o
        }
    } catch (e: Exception) {
    }
    tb.items = m
    return m
}

fun GameView.tbEquipped(g: String, cat: Int): Int = try {
    game.state.getJSONObject("x").getJSONObject("tsave").getJSONObject("equipped").optInt("$g.$cat", 0)
} catch (e: Exception) { 0 }

fun GameView.tbOwns(id: String): Boolean = try {
    if (id.endsWith(".0")) true else {
        val a = game.state.getJSONObject("x").getJSONObject("tsave").getJSONArray("owned")
        var f = false
        for (i in 0 until a.length()) if (a.optString(i) == id) f = true
        f
    }
} catch (e: Exception) { id.endsWith(".0") }

/** Colours (c1, c2) of the equipped cosmetic of a category for the current game. */
fun GameView.tbCos(cat: Int): IntArray {
    val g = tbl.game
    val it = tbItems()["$g.$cat.${tbEquipped(g, cat)}"]
    val def = if (cat == 0) intArrayOf(0xFFE8B04A.toInt(), 0xFFB8801E.toInt()) else if (cat == 1) intArrayOf(0xFFF1E6CC.toInt(), 0xFFD7C59A.toInt()) else intArrayOf(0xFFF4ECD8.toInt(), 0xFFCDBF9B.toInt())
    if (it == null) return def
    return intArrayOf(tbColor(it.optString("c1"), def[0]), tbColor(it.optString("c2"), def[1]))
}

fun GameView.tbStats(g: String): IntArray = try {
    val a = game.state.getJSONObject("x").getJSONObject("tsave").getJSONObject("stats").optJSONArray(g)
    intArrayOf(a?.optInt(0) ?: 0, a?.optInt(1) ?: 0)
} catch (e: Exception) { intArrayOf(0, 0) }

// ----------------------------------------------------------------------------------------- geometry

fun GameView.tbEnsureGeo(g: String) {
    val tb = tbl
    if (tb.geo.containsKey(g)) return
    val r = tbCall("tb_geom", "game" to g)
    val j = r.optJSONObject("geom") ?: return
    val ge = TGeo()
    try {
        when (g) {
            "ludo" -> {
                val ring = j.getJSONArray("ring")
                ge.ring = (0 until ring.length()).map { tbCell(ring.getJSONArray(it)) }
                val ln = j.getJSONArray("lanes")
                ge.lanes = (0 until ln.length()).map { k -> val a = ln.getJSONArray(k); (0 until a.length()).map { tbCell(a.getJSONArray(it)) } }
                val bs = j.getJSONArray("base")
                ge.base = (0 until bs.length()).map { k -> val a = bs.getJSONArray(k); (0 until a.length()).map { tbCell(a.getJSONArray(it)) } }
                ge.safeIdx = tbInts(j.optJSONArray("safe")).toSet()
                ge.stars = tbInts(j.optJSONArray("stars"))
                ge.starts = tbInts(j.optJSONArray("starts"))
            }
            "isto" -> {
                fun cells(a: JSONArray?): List<FloatArray> = if (a == null) emptyList() else (0 until a.length()).map { tbCell(a.getJSONArray(it)) }
                ge.outer = cells(j.optJSONArray("outer"))
                ge.inner = cells(j.optJSONArray("inner"))
                ge.isoSafe = cells(j.optJSONArray("safe"))
                ge.corners = cells(j.optJSONArray("corners"))
                val ps = j.getJSONArray("paths")
                ge.paths = (0 until ps.length()).map { cells(ps.getJSONArray(it)) }
            }
            "snl" -> {
                val xy = j.getJSONArray("xy")
                ge.sqXY = (0 until xy.length()).map { val p = xy.getJSONArray(it); floatArrayOf(p.optDouble(0).toFloat() + 0.5f, 9f - p.optDouble(1).toFloat() + 0.5f) }
                fun pairs(a: JSONArray?): List<IntArray> = if (a == null) emptyList() else (0 until a.length()).map { val p = a.getJSONArray(it); intArrayOf(p.optInt(0), p.optInt(1)) }
                ge.snakes = pairs(j.optJSONArray("snakes"))
                ge.ladders = pairs(j.optJSONArray("ladders"))
            }
        }
    } catch (e: Exception) {
    }
    tb.geo[g] = ge
}

// ----------------------------------------------------------------------------------------- open / config

fun GameView.tableOpen(game: String) {
    val tb = tbl
    tb.fromTitle = ui == "title"
    tb.game = game
    tb.screen = "menu"
    tb.room = false
    tb.spectator = false
    tb.host = false
    tb.over = false
    tb.confirm = false
    tb.view = null
    tb.menuH = 900f * u
    scrolls["tbmenu"]?.offset = 0f
    scrolls["tbcos"]?.offset = 0f
    ui = "table"
    tbEnsureGeo(game)
}

fun GameView.tbCfgJson(g: String, cf: TCfg): JSONObject {
    val seed = (System.nanoTime() and 0x7fffffffL).toInt()
    val o = JSONObject()
    o.put("seats", cf.seats.coerceIn(1, tbMaxSeats(g)))
    o.put("mode", cf.mode)
    o.put("seed", seed)
    val op = JSONObject()
    when (g) {
        "isto" -> if (cf.mode == "custom") {
            op.put("tokens", cf.tokens)
            op.put("needs_kill", cf.needsKill)
            op.put("enter_on", cf.enterOn)
            op.put("extra_on_kill", cf.extraKill)
            op.put("extra_on_home", cf.extraHome)
        }
        "snl" -> {
            op.put("finish", cf.finish)
            op.put("six_extra", cf.sixExtra)
        }
        "uno" -> if (cf.mode == "house") {
            op.put("stack", cf.stack)
            op.put("seven_zero", cf.sevenZero)
        }
    }
    tbGridOptions(g, cf, op)
    o.put("opts", op)
    return o
}

fun GameView.tbPreviewRules(g: String, cf: TCfg): List<String> {
    val cfg = tbCfgJson(g, cf)
    cfg.put("seed", 1)
    val key = g + cfg.toString()
    val tb = tbl
    tb.ruleCache[key]?.let { return it }
    val r = tbCall("tb_new", "slot" to "prev", "game" to g, "cfg" to cfg, "vseat" to 0)
    val a = r.optJSONArray("rules")
    val l = ArrayList<String>()
    if (a != null) for (i in 0 until a.length()) l.add(a.optString(i))
    tbCall("tb_drop", "slot" to "prev")
    if (l.isEmpty()) l.add(r.optString("err", "Rules unavailable"))
    tb.ruleCache[key] = l
    return l
}

// ----------------------------------------------------------------------------------------- match flow

fun GameView.tbReset() {
    val tb = tbl
    tb.anims.clear()
    tb.disp.clear()
    tb.view = null
    tb.turn = -1
    tb.winner = -1
    tb.over = false
    tb.overAt = 0L
    tb.doneCalled = false
    tb.doneRes = null
    tb.confirm = false
    tb.lastEnd = 0L
    tb.rollAt = 0L
    tb.shieldMode = false
    tb.coverOk = -2
    tb.pickIdx = -1
    tb.pickStage = 0
    tb.turnSeat = -1
    tb.sowStart = null
    tb.sowOps = null
    tb.fx.clear()
    tb.hint = null
    tb.hinted = false
    tb.startAt = t
    tb.noteMode = false
    tb.carrom.reset()
    tb.golf.reset()
    tb.sumoC.reset()
    tb.scHalf = 0f
    tb.pool.reset()
    tb.sumo.reset()
    tb.hockey.reset()
}

fun GameView.tbStart() {
    val tb = tbl
    val cf = tbCfg(tb.game)
    tbReset()
    tb.room = false
    tb.host = false
    tb.spectator = false
    tb.mySeat = 0
    tb.pass = cf.pass
    tb.level = cf.level
    tb.slot = "local"
    val cfg = tbCfgJson(tb.game, cf)
    tb.lastCfg = cfg
    tbEnsureGeo(tb.game)
    val r = tbCall("tb_new", "slot" to tb.slot, "game" to tb.game, "cfg" to cfg, "vseat" to 0)
    if (!r.optBoolean("ok")) {
        tbToast(r.optString("err", "Could not start"))
        return
    }
    tb.view = r.optJSONObject("view")
    tb.turn = if (r.isNull("turn")) -1 else r.optInt("turn", -1)
    tb.winner = -1
    tb.screen = "play"
    tb.aiAt = t + 900L
    tb.turnAt = t
    tb.pass = cf.pass
    if (tb.pass) tb.coverOk = -2
}

fun GameView.tbLeave() {
    val tb = tbl
    if (tb.room) {
        if (tb.host) tbCall("tb_drop", "slot" to "room")
        val g = tb.game
        tbReset()
        tb.room = false
        tb.host = false
        tb.spectator = false
        tb.screen = "menu"
        tb.game = g
        roomLeaveFromGame()
        return
    }
    tbCall("tb_drop", "slot" to tb.slot)
    tbReset()
    tb.screen = "menu"
}

fun GameView.tableBack(): Boolean {
    val tb = tbl
    when (tb.screen) {
        "play" -> {
            if (tb.pickStage != 0) { tb.pickStage = 0; tb.pickIdx = -1; return true }
            if (tb.shieldMode) { tb.shieldMode = false; return true }
            if (tb.confirm) { tb.confirm = false; return true }
            if (tb.over) { tbLeave(); return true }
            tb.confirm = true
            return true
        }
        "cos" -> { tb.screen = "menu"; return true }
        else -> {
            goHome()
            return true
        }
    }
}

/** Applies a tb_* result (act / ai / new / view). Returns ok. */
fun GameView.tbApply(r: JSONObject): Boolean {
    val tb = tbl
    if (!r.optBoolean("ok")) {
        val e = r.optString("err")
        if (e.isNotEmpty()) tbToast(e)
        return false
    }
    val v = r.optJSONObject("view")
    if (v != null) {
        tbFxDiff(tb.view, v)
        tb.view = v
    }
    tb.hint = null
    tb.turnAt = t
    tb.turn = if (r.isNull("turn")) -1 else r.optInt("turn", -1)
    tb.winner = if (r.isNull("winner")) -1 else r.optInt("winner", -1)
    tbEvents(r.optJSONArray("ev"))
    if (tb.winner >= 0 || v?.optBoolean("over") == true) tbFinish()
    tb.aiAt = max(t + 700L, tb.lastEnd + 250L)
    return true
}

fun GameView.tbFinish() {
    val tb = tbl
    if (tb.over) return
    tb.over = true
    tb.overAt = t
    val v = tb.view
    if (tb.winner < 0 && v != null && !v.isNull("winner")) tb.winner = v.optInt("winner", -1)
    val team = v?.optBoolean("teams") == true && tbViewSeat() >= 0 && tbViewSeat() % 2 == tb.winner
    val mine = if (tb.pass) true else (tb.winner == tbViewSeat() || team) && !tb.spectator
    sfx.play(if (mine) "celebrate" else "g_over", 0, 0)
    val clientOnly = tb.room && !tb.host
    if (!clientOnly && !tb.doneCalled) {
        tb.doneCalled = true
        val solo = (tb.view?.optInt("seats", 2) ?: 2) == 1
        val kind = if (tb.room) "room" else if (tb.pass) "pass" else if (solo) "solo" else "ai"
        val seat = if (tb.room) max(0, tb.mySeat) else 0
        tb.doneRes = tbCall("tb_done", "slot" to tb.slot, "seat" to seat, "kind" to kind, "level" to tb.level)
    }
}

fun GameView.tbAct(a: JSONObject) {
    val tb = tbl
    if (tb.over || tb.spectator) return
    tb.shieldMode = false
    if (tb.room && !tb.host) {
        roomTableSendAct(a)
        return
    }
    val seat = tbViewSeat()
    if (seat < 0) return
    val r = tbCall("tb_act", "slot" to tb.slot, "seat" to seat, "a" to a, "vseat" to seat)
    val ok = tbApply(r)
    if (ok && tb.room) roomTableChanged(r.optJSONArray("ev"))
    if (ok && tb.pass && tb.turn >= 0 && tb.turn != seat) {
        val rv = tbCall("tb_view", "slot" to tb.slot, "vseat" to tb.turn)
        rv.optJSONObject("view")?.let { tb.view = it }
    }
}

fun GameView.tableTick() {
    val tb = tbl
    tb.dt = if (tb.lastT == 0L) 16L else (t - tb.lastT).coerceIn(1L, 64L)
    // an ad on screen or the app in the background must not eat the turn or puzzle time
    val gap = if (tb.lastT == 0L) 0L else t - tb.lastT
    tb.lastT = t
    if (tb.screen != "play" || tb.over || tb.room) return
    if (adPurpose != null || gap > 1500L) {
        tb.startAt = min(t, tb.startAt + gap)
        tb.turnAt = min(t, tb.turnAt + gap)
        tb.aiAt += gap
    }
    if (adPurpose != null) return
    if (tb.turn != tb.turnSeat || tb.confirm) { tb.turnSeat = tb.turn; tb.turnAt = t }
    if (tb.confirm) return
    val limit = tbTimerLimit()
    if (limit > 0 && tb.turn >= 0 && (tb.pass || tb.turn == 0) && t - tb.turnAt > limit * 1000L) {
        // time is up: the easy bot plays this turn for the player
        tb.turnAt = t
        val r = tbCall("tb_ai", "slot" to tb.slot, "level" to 1, "vseat" to tbViewSeat())
        tbToast("Time up — moved for you")
        tbApply(r)
        if (tb.pass && tb.turn >= 0) tbCall("tb_view", "slot" to tb.slot, "vseat" to tb.turn).optJSONObject("view")?.let { tb.view = it }
        return
    }
    if (tb.pass) return
    val cur = tb.turn
    if (cur <= 0) return
    if (t < tb.aiAt || t < tb.lastEnd) return
    val r = tbCall("tb_ai", "slot" to tb.slot, "level" to tb.level, "vseat" to 0)
    if (!tbApply(r)) tb.aiAt = t + 1500L
}

// ----------------------------------------------------------------------------------------- animation

fun GameView.tbAddAnim(key: Int, pts: List<FloatArray>, segMs: Float, delayMs: Long = 0L): Long {
    val tb = tbl
    if (pts.isEmpty()) return t
    if (reduced) {
        tb.disp[key] = pts[pts.size - 1].copyOf()
        return t
    }
    var an = tb.anims[key]
    if (an != null && t >= an.endAt()) {
        tb.disp[key] = an.last().copyOf()
        tb.anims.remove(key)
        an = null
    }
    if (an == null) {
        val first = if (delayMs > 0L) pts[0] else (tb.disp[key] ?: pts[0])
        an = TAnim(t + delayMs)
        an.pts.add(first.copyOf())
        for (p in pts) {
            an.pts.add(p.copyOf())
            an.durs.add(segMs)
        }
        // drop a zero-length first segment
        val a0 = an.pts[0]
        val a1 = an.pts[1]
        if (kotlin.math.abs(a0[0] - a1[0]) + kotlin.math.abs(a0[1] - a1[1]) < 0.01f) {
            an.pts.removeAt(0)
            an.durs.removeAt(0)
        }
        if (an.durs.isEmpty()) return t
        tb.anims[key] = an
    } else {
        for (p in pts) {
            val l = an.last()
            if (kotlin.math.abs(l[0] - p[0]) + kotlin.math.abs(l[1] - p[1]) < 0.01f) continue
            an.pts.add(p.copyOf())
            an.durs.add(segMs)
        }
    }
    val e = an.endAt()
    if (e > tb.lastEnd) tb.lastEnd = e
    return e
}

/** Displayed position of a token (grid units) with tween / smoothing toward its target. */
fun GameView.tbPos(key: Int, tx: Float, ty: Float): FloatArray {
    val tb = tbl
    val an = tb.anims[key]
    if (an != null) {
        if (t >= an.endAt()) {
            tb.disp[key] = an.last().copyOf()
            tb.anims.remove(key)
        } else return an.pos(t)
    }
    var d = tb.disp[key]
    if (d == null) {
        d = floatArrayOf(tx, ty)
        tb.disp[key] = d
        return d
    }
    if (reduced) {
        d[0] = tx; d[1] = ty
    } else {
        val k = 1f - exp(-tb.dt * 0.014f)
        d[0] += (tx - d[0]) * k
        d[1] += (ty - d[1]) * k
        if (kotlin.math.abs(tx - d[0]) < 0.003f) d[0] = tx
        if (kotlin.math.abs(ty - d[1]) < 0.003f) d[1] = ty
    }
    return d
}

fun GameView.tbEvents(ev: JSONArray?) {
    if (ev == null) return
    val tb = tbl
    val v = tb.view
    val g = tb.game
    val geo = tb.geo[g]
    for (i in 0 until ev.length()) {
        val e = ev.optJSONObject(i) ?: continue
        val name = e.optString("e")
        val seat = e.optInt("seat", -1)
        try {
            when (name) {
                "hk_hit" -> sfx.play("hk_hit", 0, 0)
                "hk_wall" -> sfx.play("hk_wall", 0, 0)
                "hk_goal" -> {
                    tb.hockey.goalAt = t
                    tb.hockey.goalSeat = seat.coerceIn(0, 1)
                    sfx.play("hk_goal", 0, 0)
                }
                "hk_foul" -> tbToast("7 seconds — puck goes over")
                "su_bump" -> sfx.play("su_bump", 0, 0)
                "su_pow" -> sfx.play("su_pow", 0, 0)
                // your own dash already sounded when you pressed
                "su_dash" -> Unit
                "su_out" -> {
                    tb.sumo.outAt = t
                    tb.sumo.outSeat = seat.coerceIn(0, 7)
                    sfx.play("su_out", 0, 0)
                }
                "roll", "throw" -> {
                    tb.rollAt = t
                    sfx.play("tb_dice", 0, 0)
                    tb.lastEnd = max(tb.lastEnd, t + 600L)
                }
                "putt" -> {
                    // in a race only my own ball is shown flying
                    if (tb.view?.optBoolean("race") != true || seat == tbViewSeat()) {
                        val dur = golfPutt(e)
                        tb.lastEnd = max(tb.lastEnd, t + dur + 250L)
                        tb.turnAt = t + dur
                        tb.turnSeat = tb.turn
                    }
                }
                "shot" -> {
                    val frames = e.optJSONArray("frames") ?: JSONArray()
                    val dur = if (g == "pool") poolShot(frames) else if (g == "sumocarrom") sumoCShot(frames, e.optDouble("half").toFloat()) else carromShot(frames)
                    sfx.play("tb_move", 3, 0)
                    // bots, the turn timer and the result card wait for the coins to rest
                    tb.lastEnd = max(tb.lastEnd, t + dur + 250L)
                    tb.turnAt = t + dur
                    tb.turnSeat = tb.turn
                }
                "move" -> {
                    if (g == "ludo" && geo != null && v != null) {
                        val k = tbAi(v.optJSONArray("corner"), seat, seat)
                        val from = e.optInt("from"); val to = e.optInt("to"); val tok = e.optInt("tok")
                        val pts = ArrayList<FloatArray>()
                        if (from < 0) pts.add(tbLudoCell(geo, k, 0, tok)) else for (p in from + 1..to) pts.add(tbLudoCell(geo, k, p, tok))
                        if (from < 0) {
                            tb.disp[seat * 8 + tok] = tbLudoCell(geo, k, -1, tok)
                        }
                        tbAddAnim(seat * 8 + tok, pts, 150f)
                        sfx.play("tb_move", min(8, max(1, to - from)), 0)
                    } else if (g == "isto" && geo != null && v != null) {
                        val k = tbAi(v.optJSONArray("corner"), seat, seat)
                        val from = e.optInt("from"); val to = e.optInt("to"); val tok = e.optInt("tok")
                        val path = geo.paths.getOrNull(k)
                        if (path != null) {
                            val pts = ArrayList<FloatArray>()
                            if (from < 0) {
                                tb.disp[seat * 8 + tok] = tbIstoBase(geo, k, tok, 0f)
                                pts.add(path[0])
                            } else for (p in from + 1..min(to, path.size - 1)) pts.add(path[p])
                            tbAddAnim(seat * 8 + tok, pts, 170f)
                        }
                        sfx.play("tb_move", min(8, max(1, to - from)), 0)
                    } else if (g == "snl" && geo != null) {
                        val from = e.optInt("from"); val to = e.optInt("to")
                        val pts = ArrayList<FloatArray>()
                        if (to >= from) for (p in from + 1..to) pts.add(tbSnlCell(geo, p)) else pts.add(tbSnlCell(geo, to))
                        tbAddAnim(seat, pts, 120f)
                        sfx.play("tb_move", min(8, max(1, to - from)), 0)
                    }
                }
                "bounce" -> if (geo != null) {
                    val from = e.optInt("from"); val to = e.optInt("to")
                    val pts = ArrayList<FloatArray>()
                    for (p in from + 1..100) pts.add(tbSnlCell(geo, p))
                    for (p in 99 downTo to) pts.add(tbSnlCell(geo, p))
                    tbAddAnim(seat, pts, 110f)
                }
                "ladder", "snake" -> if (geo != null) {
                    val to = e.optInt("to")
                    tbAddAnim(seat, listOf(tbSnlCell(geo, to)), 480f)
                    sfx.play(if (name == "snake") "tb_capture" else "tb_move", 3, 0)
                }
                "capture" -> {
                    if (geo != null && v != null) {
                        val s = e.optInt("seat"); val tok = e.optInt("tok")
                        val k = tbAi(v.optJSONArray("corner"), s, s)
                        val at = e.optInt("at")
                        val from = geo.ring.getOrNull(at)
                        if (from != null) {
                            val delay = max(0L, tb.lastEnd - t)
                            tbAddAnim(s * 8 + tok, listOf(from, tbLudoCell(geo, k, -1, tok)), 320f, delay)
                        }
                    }
                    sfx.play("tb_capture", 0, 0)
                }
                "kill" -> {
                    if (geo != null && v != null) {
                        val s = e.optInt("seat"); val tok = e.optInt("tok")
                        val k = tbAi(v.optJSONArray("corner"), s, s)
                        val at = e.optJSONArray("at")
                        if (at != null) {
                            val delay = max(0L, tb.lastEnd - t)
                            tbAddAnim(s * 8 + tok, listOf(tbCell(at), tbIstoBase(geo, k, tok, 0f)), 320f, delay)
                        }
                    }
                    sfx.play("tb_capture", 0, 0)
                }
                "play", "draw", "uno", "catch", "challenge", "accept", "swap", "rotate", "reshuffle", "skip", "reverse" -> sfx.play("tb_card", 0, 0)
                "home" -> sfx.play("tb_move", 8, 0)
                "place" -> sfx.play("tb_move", 3, 0)
                "sow" -> {
                    tb.sowStart = tbInts(e.optJSONArray("start"))
                    tb.sowOps = e.optJSONArray("ops")
                    tb.sowAt = t
                    if (reduced) tb.sowOps = null
                    tb.sowOps?.let { tbFxSow(it) }
                    tb.lastEnd = max(tb.lastEnd, t + (tb.sowOps?.length() ?: 0) * SOW_STEP_MS)
                    sfx.play("tb_move", 5, 0)
                }
                "undo" -> sfx.play("tb_card", 0, 0)
                "shield_block" -> sfx.play("tb_capture", 0, 0)
            }
        } catch (ex: Exception) {
        }
    }
}

fun tbLudoCell(geo: TGeo, k: Int, p: Int, tok: Int): FloatArray {
    val kk = k.coerceIn(0, 3)
    return when {
        p < 0 -> geo.base.getOrNull(kk)?.getOrNull(tok) ?: floatArrayOf(7.5f, 7.5f)
        p <= 50 -> geo.ring.getOrNull((kk * 13 + p) % 52) ?: floatArrayOf(7.5f, 7.5f)
        p <= 55 -> geo.lanes.getOrNull(kk)?.getOrNull(p - 51) ?: floatArrayOf(7.5f, 7.5f)
        else -> floatArrayOf(7.5f, 7.5f)
    }
}

/** ISTO base slot, in the board grid (the 5x5 board sits inside a 1-cell margin, see tbDrawIsto). */
fun tbIstoBase(geo: TGeo, k: Int, tok: Int, dummy: Float): FloatArray {
    val s = geo.corners.getOrNull(k.coerceIn(0, 3)) ?: return floatArrayOf(2.5f, 2.5f)
    var dx = s[0] - 2.5f
    var dy = s[1] - 2.5f
    val l = kotlin.math.sqrt(dx * dx + dy * dy)
    if (l > 0f) { dx /= l; dy /= l }
    val a = ((tok % 2) - 0.5f) * 0.5f
    val b = 0.95f + ((tok / 2) - 0.5f) * 0.45f
    // perpendicular of (dx,dy) is (dy,dx) up to sign
    return floatArrayOf(s[0] + dx * b + dy * a, s[1] + dy * b + dx * a)
}

fun tbSnlCell(geo: TGeo, sq: Int): FloatArray {
    if (sq <= 0) return floatArrayOf(0.5f, 10.5f)
    return geo.sqXY.getOrNull(min(100, sq) - 1) ?: floatArrayOf(0.5f, 9.5f)
}

// ----------------------------------------------------------------------------------------- Friends-room hooks

fun GameView.tableRoomStartHost(game: String, cfg: JSONObject, mySeat: Int) {
    val tb = tbl
    tbReset()
    tb.game = game
    tb.room = true
    tb.host = true
    tb.spectator = false
    tb.mySeat = mySeat
    tb.pass = false
    tb.slot = "room"
    tb.level = 1
    tbEnsureGeo(game)
    val r = tbCall("tb_new", "slot" to "room", "game" to game, "cfg" to cfg, "vseat" to mySeat)
    if (r.optBoolean("ok")) {
        tb.view = r.optJSONObject("view")
        tb.turn = if (r.isNull("turn")) -1 else r.optInt("turn", -1)
        val a = r.optJSONArray("rules")
        val l = ArrayList<String>()
        if (a != null) for (i in 0 until a.length()) l.add(a.optString(i))
        tb.rules = l
        tb.turnAt = t
    } else tbToast(r.optString("err", "Could not start"))
    tb.screen = "play"
    ui = "table"
}

fun GameView.tableRoomStartClient(game: String, mySeat: Int, firstView: JSONObject, rules: JSONArray?) {
    val tb = tbl
    tbReset()
    tb.game = game
    tb.room = true
    tb.host = false
    tb.spectator = mySeat < 0
    tb.mySeat = mySeat
    tb.pass = false
    tb.slot = "room"
    tbEnsureGeo(game)
    tb.view = firstView
    tb.turn = if (firstView.isNull("turn")) -1 else firstView.optInt("turn", -1)
    val l = ArrayList<String>()
    if (rules != null) for (i in 0 until rules.length()) l.add(rules.optString(i))
    tb.rules = l
    tb.screen = "play"
    tb.turnAt = t
    ui = "table"
    if (firstView.optBoolean("over")) tbFinish()
}

fun GameView.tableRoomApplyView(view: JSONObject, events: JSONArray?) {
    val tb = tbl
    tbFxDiff(tb.view, view)
    tb.view = view
    tb.turnAt = t
    tb.turn = if (view.isNull("turn")) -1 else view.optInt("turn", -1)
    tb.winner = if (view.isNull("winner")) -1 else view.optInt("winner", -1)
    tbEvents(events)
    if (view.optBoolean("over")) tbFinish()
}

fun GameView.tableHostApply(seat: Int, a: JSONObject): Boolean {
    val tb = tbl
    if (!tb.room || !tb.host || tb.over) return false
    val r = tbCall("tb_act", "slot" to "room", "seat" to seat, "a" to a, "vseat" to tb.mySeat)
    val ok = tbApply(r)
    if (ok) roomTableChanged(r.optJSONArray("ev"))
    return ok
}

fun GameView.tableRoomView(seat: Int): JSONObject? {
    val r = tbCall("tb_view", "slot" to "room", "vseat" to seat)
    return if (r.optBoolean("ok")) r.optJSONObject("view") else null
}

fun GameView.tableRoomEnded(): Boolean = tbl.over

// ----------------------------------------------------------------------------------------- shared UI bits

fun GameView.tbHeader(c: Canvas, title: String): Float {
    val th = theme
    drawBackdrop(c)
    val back = RectF(10f * u, 10f * u, 54f * u, 54f * u)
    fillRR(c, back, 14f * u, th.surfaceBg)
    strokeRR(c, back, 14f * u, th.surfaceBorder, 1.2f * u)
    textC(c, "‹", back.centerX(), back.centerY() - 2f * u, 30f * u, th.text, true)
    addHit(back) { tableBack() }
    textL(c, ellipsize(title, 22f * u, w - 80f * u), 66f * u, 32f * u, 22f * u, th.text, true)
    drawWalletAt(c, w - 12f * u, 74f * u)
    return 96f * u
}

fun GameView.tbChip(c: Canvas, r: RectF, label: String, sel: Boolean, enabled: Boolean = true, onTap: () -> Unit) {
    val th = theme
    fillRR(c, r, r.height() / 2.6f, if (sel) th.accent else th.surfaceBg)
    strokeRR(c, r, r.height() / 2.6f, if (sel) th.accent else th.surfaceBorder, 1.2f * u)
    val fg = if (sel) th.accentText else th.text
    textC(c, label, r.centerX(), r.centerY(), fit(label, 13f * u, r.width() - 8f * u, true), if (enabled) fg else al(fg, 0.5f), true)
    if (enabled) addHit(r, onTap)
}

/** Row of equal-width chips; returns the y below the row. */
fun GameView.tbChips(c: Canvas, y: Float, labels: List<String>, sel: Int, enabled: Boolean = true, onSel: (Int) -> Unit): Float {
    val x0 = 16f * u
    val gap = 6f * u
    val cw = (w - 32f * u - gap * (labels.size - 1)) / labels.size
    val rr = RectF()
    for (i in labels.indices) {
        rr.set(x0 + i * (cw + gap), y, x0 + i * (cw + gap) + cw, y + 40f * u)
        tbChip(c, RectF(rr), labels[i], i == sel, enabled) { onSel(i) }
    }
    return y + 40f * u + 10f * u
}

fun GameView.tbSection(c: Canvas, y: Float, s: String): Float {
    textL(c, s.uppercase(), 18f * u, y + 10f * u, 11.5f * u, theme.muted, true)
    return y + 22f * u
}

fun GameView.tbToggle(c: Canvas, y: Float, label: String, value: Boolean, onTap: () -> Unit): Float {
    val th = theme
    val r = RectF(16f * u, y, w - 16f * u, y + 44f * u)
    fillRR(c, r, 12f * u, th.surfaceBg)
    strokeRR(c, r, 12f * u, th.surfaceBorder, 1.2f * u)
    textL(c, ellipsize(label, 13.5f * u, r.width() - 80f * u), r.left + 14f * u, r.centerY(), 13.5f * u, th.text, false)
    val sw = RectF(r.right - 58f * u, r.centerY() - 12f * u, r.right - 14f * u, r.centerY() + 12f * u)
    fillRR(c, sw, 12f * u, if (value) th.accent else al(th.divider, 0.5f))
    circle(c, if (value) sw.right - 12f * u else sw.left + 12f * u, sw.centerY(), 9f * u, if (value) th.accentText else th.surfaceBg)
    addHit(r, onTap)
    return y + 44f * u + 8f * u
}

// ----------------------------------------------------------------------------------------- the menu

fun GameView.drawTable(c: Canvas) {
    tableTick()
    when (tbl.screen) {
        "menu" -> drawTableMenu(c)
        "cos" -> drawTableCos(c)
        else -> drawTablePlay(c)
    }
}

fun GameView.drawTableMenu(c: Canvas) {
    val th = theme
    val tb = tbl
    val g = tb.game
    val cf = tbCfg(g)
    val top = tbHeader(c, TB_NAMES[g] ?: g)
    val barH = 70f * u
    val vp = RectF(0f, top, w, h - barH)
    beginScroll(c, "tbmenu", vp, tb.menuH)
    var y = top + 4f * u

    // title card
    val st = tbStats(g)
    val card = RectF(16f * u, y, w - 16f * u, y + 76f * u)
    fillRR(c, card, 16f * u, th.surfaceBg)
    strokeRR(c, card, 16f * u, th.surfaceBorder, 1.2f * u)
    textC(c, TB_ICONS[g] ?: "🎮", card.left + 40f * u, card.centerY(), 34f * u, th.text)
    textL(c, ellipsize(TB_DESC[g] ?: "", 12.5f * u, card.width() - 92f * u), card.left + 74f * u, card.top + 26f * u, 12.5f * u, th.muted)
    textL(c, "Played ${st[0]}  ·  Won ${st[1]}", card.left + 74f * u, card.top + 52f * u, 14f * u, th.text, true)
    y = card.bottom + 14f * u

    // mode
    y = tbSection(c, y, "Mode")
    val modes: List<String>
    val labels: List<String>
    when (g) {
        "ludo" -> { modes = listOf("classic", "quick", "power"); labels = listOf("Classic", "Quick", "Power") }
        "isto" -> { modes = listOf("ashta", "custom"); labels = listOf("Ashta Chamma", "Custom") }
        "snl" -> { modes = listOf("classic", "power"); labels = listOf("Classic", "Power") }
        in TB_GRID -> { modes = tbGridModes(g).map { it.first }; labels = tbGridModes(g).map { it.second } }
        else -> { modes = listOf("classic", "house"); labels = listOf("Classic", "House rules") }
    }
    y = tbChips(c, y, labels, max(0, modes.indexOf(cf.mode))) { cf.mode = modes[it] }

    // mode options
    if (g == "isto" && cf.mode == "custom") {
        y = tbSection(c, y, "Tokens each")
        y = tbChips(c, y, listOf("1", "2", "3", "4"), cf.tokens - 1) { cf.tokens = it + 1 }
        y = tbToggle(c, y, "Need a kill before the inner ring", cf.needsKill) { cf.needsKill = !cf.needsKill }
        y = tbToggle(c, y, "Any throw brings a token in (off = 4 / 8 only)", cf.enterOn == "any") { cf.enterOn = if (cf.enterOn == "any") "four_eight" else "any" }
        y = tbToggle(c, y, "Extra throw after a kill", cf.extraKill) { cf.extraKill = !cf.extraKill }
        y = tbToggle(c, y, "Extra throw when a token gets home", cf.extraHome) { cf.extraHome = !cf.extraHome }
    }
    if (g == "snl") {
        y = tbSection(c, y, "Finish")
        y = tbChips(c, y, listOf("Exact roll to 100", "Bounce back"), if (cf.finish == "bounce") 1 else 0) { cf.finish = if (it == 1) "bounce" else "exact" }
        y = tbToggle(c, y, "A six gives an extra roll", cf.sixExtra) { cf.sixExtra = !cf.sixExtra }
    }
    if (g == "uno" && cf.mode == "house") {
        y = tbToggle(c, y, "Stack +2 / +4 penalties", cf.stack) { cf.stack = !cf.stack }
        y = tbToggle(c, y, "7 swaps hands · 0 rotates hands", cf.sevenZero) { cf.sevenZero = !cf.sevenZero }
    }

    if (g in TB_GRID) y = tbGridMenu(c, y, g, cf)

    // seats
    val ms = if (g == "golf") 4 else tbMaxSeats(g)
    val low = if (g == "memory" || g == "golf") 1 else 2
    cf.seats = cf.seats.coerceIn(low, ms)
    if (g == "carrom" && cf.mode == "practice") {
        cf.seats = 1
        cf.pass = false
        textL(c, "Practice pays no coins (missions count).", 18f * u, y + 2f * u, 12f * u, th.muted)
        y += 20f * u
    } else if (g == "sudoku" || g == "wordsearch") {
        // alone at home; friends race through a Friends room
        cf.seats = 1
        cf.pass = false
        textL(c, "Solo pays no coins (missions count). Race friends in a room.", 18f * u, y + 2f * u, fit("Solo pays no coins (missions count). Race friends in a room.", 12f * u, w - 36f * u), th.muted)
        y += 20f * u
    } else {
        y = tbSection(c, y, "Players")
        if (g == "carrom" || g == "pool") {
        // singles or doubles only
        if (cf.seats != 4) cf.seats = 2
        y = tbChips(c, y, listOf("2 players", "4 players"), if (cf.seats == 4) 1 else 0) { cf.seats = if (it == 1) 4 else 2 }
    } else y = tbChips(c, y, (low..ms).map { if (it == 1) "Solo" else "$it" }, cf.seats - low) { cf.seats = it + low }
    
        // AI level
        y = tbSection(c, y, "Opponents")
        y = tbChips(c, y, listOf("Easy", "Normal", "Expert"), cf.level - 1, !cf.pass) { cf.level = it + 1 }
        val left = try { game.state.getJSONObject("x").optInt("tPaidLeft", 0) } catch (e: Exception) { 0 }
        val hint = if ((g == "memory" || g == "golf") && cf.seats == 1) "Solo pays no coins (missions count)" else if (cf.pass) "Pass & play pays no coins" else "Win pays ${cf.level * 4} 🎲 · loss 1 🎲 · $left 🎲 left today"
        textL(c, ellipsize(hint, 12f * u, w - 36f * u), 18f * u, y + 2f * u, 12f * u, th.muted)
        y += 20f * u
        y = tbToggle(c, y, if (g == "hockey" || g == "sumo") "2 players on this phone (no reward)" else "Pass & play (one phone, no reward)", cf.pass) { cf.pass = !cf.pass }
    }

    // rules
    y = tbSection(c, y, "Rules")
    val rules = tbPreviewRules(g, cf)
    val rh = 16f * u + rules.size * 20f * u
    val rc = RectF(16f * u, y, w - 16f * u, y + rh)
    fillRR(c, rc, 14f * u, th.surfaceBg)
    strokeRR(c, rc, 14f * u, th.surfaceBorder, 1.2f * u)
    var ry = rc.top + 18f * u
    for ((i, line) in rules.withIndex()) {
        val warn = g == "isto" && i == 0
        val s = if (warn) "⚠ $line" else "• $line"
        textL(c, s, rc.left + 12f * u, ry, fit(s, 12f * u, rc.width() - 24f * u), if (warn) th.accent else th.text, warn)
        ry += 20f * u
    }
    y = rc.bottom + 14f * u

    // cosmetics
    val cb = RectF(16f * u, y, w - 16f * u, y + 48f * u)
    button(c, cb, "🎨  Cosmetics · ${tbCatNames(g)}", th.surfaceBg, th.text, true, 13.5f * u) { tb.screen = "cos"; tb.cosCat = 0; scrolls["tbcos"]?.offset = 0f }
    strokeRR(c, cb, cb.height() / 2.6f, th.surfaceBorder, 1.2f * u)
    y = cb.bottom + 20f * u
    endScroll(c)
    tb.menuH = y - top + 10f * u

    // fixed start button
    val sb = RectF(16f * u, h - barH + 10f * u, w - 16f * u, h - 12f * u)
    button(c, sb, "▶  Start match", th.accent, th.accentText, true, 17f * u) { tbStart() }
}

fun GameView.tbCatNames(g: String): String = when (g) {
    in TB_GRID -> tbCatList(g).joinToString()
    "uno" -> "Card backs, Tables, Avatars"
    "isto" -> "Tokens, Boards, Cowries"
    else -> "Tokens, Boards, Dice"
}

fun GameView.tbCatList(g: String): List<String> = when (g) {
    "golf" -> listOf("Balls", "Courses", "Trails")
    "sumocarrom" -> listOf("Strikers", "Boards", "Coins")
    "sumo" -> listOf("Wrestlers", "Rings", "Dash glow")
    "pool" -> listOf("Cues", "Tables", "Cue balls")
    "hockey" -> listOf("Mallets", "Tables", "Pucks")
    "carrom" -> listOf("Strikers", "Boards", "Coins")
    "wordsearch" -> listOf("Letters", "Boards", "Highlights")
    "sudoku" -> listOf("Digits", "Boards", "Highlights")
    "mancala" -> listOf("Seeds", "Boards", "Highlights")
    "checkers" -> listOf("Pieces", "Boards", "Highlights")
    "memory" -> listOf("Card backs", "Tables", "Highlights")
    "dots" -> listOf("Markers", "Boards", "Highlights")
    "gomoku" -> listOf("Stones", "Boards", "Highlights")
    "uno" -> listOf("Card backs", "Tables", "Avatars")
    "isto" -> listOf("Tokens", "Boards", "Cowries")
    else -> listOf("Tokens", "Boards", "Dice")
}

fun GameView.drawTableCos(c: Canvas) {
    val th = theme
    val tb = tbl
    val g = tb.game
    val top = tbHeader(c, "Cosmetics")
    var y = top
    y = tbChips(c, y, tbCatList(g), tb.cosCat) { tb.cosCat = it }
    val vp = RectF(0f, y, w, h)
    val rowH = 72f * u
    beginScroll(c, "tbcos", vp, 5 * rowH + 20f * u)
    val eq = tbEquipped(g, tb.cosCat)
    val items = tbItems()
    for (idx in 0 until 5) {
        val id = "$g.${tb.cosCat}.$idx"
        val it = items[id]
        val r = RectF(16f * u, y + idx * rowH, w - 16f * u, y + idx * rowH + rowH - 8f * u)
        fillRR(c, r, 14f * u, th.surfaceBg)
        strokeRR(c, r, 14f * u, if (idx == eq) th.accent else th.surfaceBorder, if (idx == eq) 2.2f * u else 1.2f * u)
        val c1 = tbColor(it?.optString("c1") ?: "#888888")
        val c2 = tbColor(it?.optString("c2") ?: "#444444")
        circle(c, r.left + 30f * u, r.centerY(), 20f * u, c2)
        circle(c, r.left + 30f * u, r.centerY(), 15f * u, c1)
        val name = it?.optString("name") ?: id
        val rar = it?.optInt("rarity", 0) ?: 0
        textL(c, ellipsize(name, 14f * u, r.width() - 190f * u), r.left + 62f * u, r.centerY() - 9f * u, 14f * u, th.text, true)
        textL(c, listOf("Common", "Common", "Rare", "Epic", "Legendary")[idx.coerceIn(0, 4)] + (if (rar >= 3) " · 💎 only" else ""), r.left + 62f * u, r.centerY() + 10f * u, 11.5f * u, th.muted)
        val br = RectF(r.right - 112f * u, r.centerY() - 18f * u, r.right - 10f * u, r.centerY() + 18f * u)
        val owned = tbOwns(id)
        val coins = it?.optInt("coins", 0) ?: 0
        val dia = it?.optInt("diamonds", 0) ?: 0
        if (idx == eq) {
            textC(c, "✓ Equipped", br.centerX(), br.centerY(), 12.5f * u, th.accent, true)
        } else if (owned) {
            button(c, br, "Equip", th.accent, th.accentText, true, 13f * u) { xcmd("tb_equip", JSONObject().put("id", id)) }
        } else {
            val label = if (dia > 0) "💎 $dia" else gamePrice("table", coins).first
            button(c, br, label, th.surfaceBg, th.text, true, 13f * u) {
                val r2 = tbCall("tb_buy", "id" to id)
                if (r2.optBoolean("ok")) tbCall("tb_equip", "id" to id)
            }
            strokeRR(c, br, br.height() / 2.6f, th.surfaceBorder, 1.2f * u)
        }
    }
    endScroll(c)
}

// ----------------------------------------------------------------------------------------- the hub

fun GameView.drawHub(c: Canvas) {
    val th = theme
    val top = drawHeader(c, "More games")
    // drawHeader's back goes to the title; register a later hit (same target) to be explicit
    val vp = RectF(0f, top, w, h)
    val rowH = 104f * u
    val ids = TABLE_IDS + listOf("bottle", "gravity")
    beginScroll(c, "hub", vp, ids.size * rowH + 16f * u)
    var x: JSONObject? = null
    try { x = game.state.getJSONObject("x") } catch (e: Exception) { }
    for ((i, id) in ids.withIndex()) {
        val r = RectF(16f * u, top + i * rowH, w - 16f * u, top + i * rowH + rowH - 10f * u)
        fillRR(c, r, 18f * u, th.surfaceBg)
        strokeRR(c, r, 18f * u, th.surfaceBorder, 1.2f * u)
        val icon: String
        val name: String
        val desc: String
        var line = ""
        when (id) {
            "bottle" -> {
                icon = "🍾"; name = "Bottle Flip"; desc = "Flick, spin and land it upright"
                val b = x?.optJSONObject("bsave")
                line = "Best ${fmt(b?.optLong("best_score", 0L) ?: 0L)} · Runs ${b?.optInt("runs", 0) ?: 0}"
            }
            "gravity" -> {
                icon = "🌀"; name = "Gravity Flip"; desc = "Flip gravity, dodge, run further"
                val gs = x?.optJSONObject("gsave")
                line = "Best ${fmt(gs?.optLong("best_dist", 0L) ?: 0L)} m · Runs ${gs?.optInt("runs", 0) ?: 0}"
            }
            else -> {
                icon = TB_ICONS[id] ?: "🎮"; name = TB_NAMES[id] ?: id; desc = TB_DESC[id] ?: ""
                val s = tbStats(id)
                line = "Played ${s[0]} · Won ${s[1]}"
            }
        }
        textC(c, icon, r.left + 44f * u, r.centerY(), 36f * u, th.text)
        textL(c, ellipsize(name, 17f * u, r.width() - 150f * u), r.left + 84f * u, r.top + 28f * u, 17f * u, th.text, true)
        textL(c, ellipsize(desc, 12f * u, r.width() - 100f * u), r.left + 84f * u, r.top + 52f * u, 12f * u, th.muted)
        textL(c, ellipsize(line, 12f * u, r.width() - 100f * u), r.left + 84f * u, r.top + 74f * u, 12f * u, th.accent, true)
        textC(c, "›", r.right - 22f * u, r.centerY(), 28f * u, th.muted, true)
        addHit(r) {
            when (id) {
                "bottle" -> bottleOpen()
                "gravity" -> gravOpen()
                else -> tableOpen(id)
            }
        }
    }
    endScroll(c)
}
