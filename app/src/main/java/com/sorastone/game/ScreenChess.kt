package com.sorastone.game

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ============================================================================ UI state

val CH_TC = listOf(
    Triple("Unlimited", 0, 0), Triple("Bullet 1+0", 1, 0), Triple("Bullet 2+1", 2, 1),
    Triple("Blitz 3+0", 3, 0), Triple("Blitz 3+2", 3, 2), Triple("Blitz 5+0", 5, 0),
    Triple("Rapid 10+0", 10, 0), Triple("Rapid 10+5", 10, 5), Triple("Rapid 15+10", 15, 10), Triple("Custom", -1, -1)
)
val CH_LEVELS = listOf("Beginner", "Casual", "Club", "Strong", "Master")

class ChessUi {
    var screen = "menu" // menu | lan | match
    // setup
    var mode = 0
    var color = 2
    var level = 1
    var tc = 3
    var cMin = 10
    var cInc = 0
    var casualUndo = false
    var hideBoard = false
    var autoFlip = true
    // match interaction
    var sel = -1
    var dragFrom = -1
    var dragging = false
    var wasSel = false
    var tapStart = -1
    var dragX = 0f
    var dragY = 0f
    var promo: IntArray? = null
    var manualFlip = false
    var cover = false
    var settings = false
    var confirm = 0 // 1 leave (LAN) · 2 resign
    var showMoves = false
    var hideResult = false
    var seenFinishedAt = 0L
    var animFrom = -1
    var animTo = -1
    var animAt = 0L
    var viewAt = 0L
    var botBusy = false
    var lastTickPost = 0L
    var anim = false
    // geometry
    var bx = 0f
    var by = 0f
    var bcs = 0f
    var flipped = false
    // LAN
    var net: ChessLink? = null
    var roomMid = 0
    var roomWhiteId = -1
    var roomBlackId = -1
    var roomReported = false
    var lastSnapAt = 0L
    var lan = "idle" // idle | wait | entry | joining | connected
    var role = 0 // 1 host, 2 guest
    var token = ""
    var entry = ""
    var lanMsg = ""
    var lanIp = ""
    var lost = false
}

private fun sqName(s: Int): String = "" + ('a' + s % 8) + ('1' + s / 8)
private fun sqOf(u: String): Int = (u[0] - 'a') + 8 * (u[1] - '1')

private fun GameView.chSt(): JSONObject = game.state.getJSONObject("chess")
private fun JSONObject.ints(k: String): IntArray { val a = getJSONArray(k); return IntArray(a.length()) { a.getInt(it) } }
private fun JSONObject.strs(k: String): List<String> { val a = getJSONArray(k); return (0 until a.length()).map { a.getString(it) } }

private fun myTurnAllowed(st: JSONObject): Boolean {
    if (!st.getBoolean("active") || st.getBoolean("finished")) return false
    return if (st.getInt("mode") == 1) true else st.getBoolean("whiteToMove") == st.getBoolean("humanWhite")
}

// ============================================================================ navigation / commands

fun GameView.chessOpen() {
    val s = chs
    cmd("chess_open")
    ui = "chess"
    var st = chSt()
    if (st.getBoolean("active") && st.getInt("mode") == 2 && !st.getBoolean("finished") && s.net == null) {
        cmd("chess_menu", args("end" to true)) // a Wi-Fi match cannot be resumed after the app was closed
        st = chSt()
    }
    s.screen = if (st.getBoolean("active")) "match" else "menu"
    s.cover = st.getBoolean("active") && st.getInt("mode") == 1 && st.getBoolean("hideBoard") && !st.getBoolean("finished")
    s.sel = -1; s.promo = null; s.hideResult = false; s.seenFinishedAt = 0L; s.settings = false; s.confirm = 0
}

fun GameView.chessToTitle() {
    chs.net?.close(); chs.net = null; chs.lan = "idle"
    cmd("chess_leave")
    goHome()
}

private fun GameView.chessToMenu() {
    cmd("chess_menu")
    if (chs.roomMid > 0) { chs.roomMid = 0; chs.net = null; chs.screen = "menu"; chessBackToBracket(); return }
    chs.screen = "menu"
    chs.sel = -1; chs.promo = null; chs.cover = false
}

private fun GameView.startMatch(mode: Int, color: Int, baseMin: Int, incSec: Int, extra: JSONObject = JSONObject()) {
    val s = chs
    val a = JSONObject()
        .put("mode", mode).put("color", color).put("level", s.level)
        .put("baseMin", baseMin).put("incSec", incSec)
        .put("casualUndo", s.casualUndo).put("hideBoard", s.hideBoard && mode == 1).put("autoFlip", s.autoFlip)
    if (mode == 2) a.put("nameW", "Host").put("nameB", "Guest") else if (mode == 1) a.put("nameW", "White").put("nameB", "Black")
    for (k in extra.keys()) a.put(k, extra.get(k))
    cmd("chess_setup", a)
    s.screen = "match"; s.sel = -1; s.promo = null; s.manualFlip = false; s.hideResult = false; s.seenFinishedAt = 0L
    s.cover = false; s.confirm = 0; s.lost = false
}

private fun GameView.tcValues(): Pair<Int, Int> {
    val s = chs
    val t = CH_TC[s.tc]
    return if (t.second < 0) s.cMin to s.cInc else t.second to t.third
}

/** Called after every chess_* command: refresh the clock anchor and let the bot think when it is its turn. */
fun GameView.chessAfterCmd() {
    val s = chs
    s.viewAt = SystemClock.uptimeMillis()
    val st = chSt()
    if (s.roomMid > 0) chessRoomSync(st)
    if (ui != "chess" || !st.getBoolean("active") || st.getBoolean("finished") || st.getInt("mode") != 0) return
    if (st.getBoolean("whiteToMove") == st.getBoolean("humanWhite") || s.botBusy) return
    val fen = st.getString("fen")
    val level = st.getInt("level")
    val seed = System.nanoTime() xor (st.getInt("ply") * 7919L)
    s.botBusy = true
    val t0 = SystemClock.uptimeMillis()
    Thread {
        val uci = try { NativeCore.nativeChessBot(fen, level, seed) } catch (e: Throwable) { "" }
        val wait = 550L - (SystemClock.uptimeMillis() - t0)
        if (wait > 0) try { Thread.sleep(wait) } catch (e: InterruptedException) {}
        post {
            s.botBusy = false
            if (ui == "chess" && uci.length >= 4 && chSt().getString("fen") == fen) cmd("chess_play", args("uci" to uci))
            else if (ui == "chess") chessAfterCmd()
            invalidate()
        }
    }.start()
}

fun GameView.chessOnMove(e: JSONObject, now: Long) {
    val uci = e.getString("uci")
    chs.animFrom = sqOf(uci.substring(0, 2)); chs.animTo = sqOf(uci.substring(2, 4)); chs.animAt = now
    chs.sel = -1
    val st = chSt()
    if (st.getInt("mode") == 1 && st.getBoolean("hideBoard") && !st.getBoolean("finished")) chs.cover = true
}

private fun GameView.chessPlayMine(uci: String) {
    val before = chSt().getInt("ply")
    cmd("chess_play", args("uci" to uci))
    val st = chSt()
    if (st.getInt("mode") == 2 && st.getInt("ply") > before) chs.net?.send(JSONObject().put("t", "move").put("uci", uci))
}

private fun GameView.chessTryMove(from: Int, to: Int) {
    val legal = chSt().strs("legal")
    val base = sqName(from) + sqName(to)
    chs.sel = -1
    if (legal.contains(base)) chessPlayMine(base)
    else if (legal.contains(base + "q")) chs.promo = intArrayOf(from, to)
    else sfx.play("soft")
}

private fun GameView.iResign() {
    val st = chSt()
    val white = if (st.getInt("mode") == 1) st.getBoolean("whiteToMove") else st.getBoolean("humanWhite")
    cmd("chess_resign", args("white" to white))
    if (st.getInt("mode") == 2) chs.net?.send(JSONObject().put("t", "resign"))
}

// ---------------------------------------------------------------- LAN
private fun GameView.lanStartHost() {
    val s = chs
    val ip = ChessNet.localIp()
    if (ip == null) { s.lanMsg = "Not on a local network. Join Wi-Fi or switch on a hotspot first."; s.screen = "lan"; s.lan = "idle"; return }
    s.lanIp = ip
    s.token = String.format("%04d", (System.nanoTime() % 10000L).toInt().let { if (it < 0) -it else it })
    s.role = 1; s.lan = "wait"; s.lanMsg = ""; s.screen = "lan"
    s.net?.close()
    val hn = newNet()
    s.net = hn
    hn.host(s.token)
}

private fun GameView.newNet(): ChessNet = ChessNet(
    { m -> post { lanOnMsg(m) } },
    { st -> post { lanOnState(st) } }
)

private fun GameView.lanOnState(state: String) {
    val s = chs
    when (state) {
        "connected" -> {
            s.lan = "connected"
            if (s.role == 1) {
                val (bm, inc) = tcValues()
                val hostWhite = when (s.color) { 0 -> true; 1 -> false; else -> (System.nanoTime() / 1000L) % 2L == 0L }
                startMatch(2, if (hostWhite) 0 else 1, bm, inc)
                s.net?.send(JSONObject().put("t", "start").put("hostWhite", hostWhite).put("baseMin", bm).put("incSec", inc))
            }
        }
        "failed" -> { s.lan = "idle"; s.lanMsg = if (s.role == 2) "Could not connect. Check the code and that both phones are on the same Wi-Fi." else "Could not host on this network."; if (s.screen != "lan") s.lost = true }
        "lost" -> if (s.screen == "match") s.lost = !chSt().getBoolean("finished") else { s.lan = "idle"; s.lanMsg = "Connection lost." }
    }
    invalidate()
}

private fun GameView.lanOnMsg(m: JSONObject) {
    val s = chs
    val st = chSt()
    val peerWhite = !st.getBoolean("humanWhite")
    when (m.optString("t")) {
        "start" -> if (s.role == 2 && s.screen == "lan") {
            val hostWhite = m.optBoolean("hostWhite", true)
            startMatch(2, if (hostWhite) 1 else 0, m.optInt("baseMin", 0), m.optInt("incSec", 0))
        }
        "move" -> if (s.screen == "match" && st.getBoolean("whiteToMove") == peerWhite) cmd("chess_play", args("uci" to m.optString("uci")))
        "resign" -> cmd("chess_resign", args("white" to peerWhite))
        "draw_offer" -> cmd("chess_draw_offer", args("white" to peerWhite))
        "draw_accept" -> cmd("chess_draw_accept", args("white" to peerWhite))
        "draw_reject" -> cmd("chess_draw_reject")
        "bye" -> if (!st.getBoolean("finished")) s.lost = true
    }
    invalidate()
}

// ============================================================================ drawing

private fun fmtClock(ms: Long): String {
    val m = max(0L, ms)
    if (m < 10_000L) return String.format("0:%02d.%d", m / 1000, (m % 1000) / 100)
    val sec = (m + 999) / 1000
    return if (sec >= 3600) String.format("%d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60) else String.format("%d:%02d", sec / 60, sec % 60)
}

private fun GameView.clockOf(st: JSONObject, white: Boolean): Long {
    val base = st.getLong(if (white) "whiteMs" else "blackMs")
    val running = st.getBoolean("timed") && st.getBoolean("active") && !st.getBoolean("finished") && st.getBoolean("whiteToMove") == white
    return if (running) base - (SystemClock.uptimeMillis() - chs.viewAt) else base
}

fun GameView.drawChess(c: Canvas) {
    val s = chs
    val st = chSt()
    val set = st.getJSONObject("settings")
    val th = CHESS_THEMES[set.getInt("theme").coerceIn(0, CHESS_THEMES.size - 1)]
    s.anim = false
    fillP.color = Color.WHITE; fillP.colorFilter = null
    fillP.shader = android.graphics.LinearGradient(0f, 0f, 0f, h, th.bg, th.panel, android.graphics.Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, w, h, fillP)
    fillP.shader = null
    when (s.screen) {
        "menu" -> chMenu(c, th, st)
        "lan" -> chLan(c, th, st)
        else -> chMatch(c, th, st, set)
    }
    if (s.settings) chSettings(c, th, set)
}

fun GameView.chessAnimating(): Boolean = chs.anim

private fun GameView.chHeader(c: Canvas, th: ChessTheme, title: String, onBack: () -> Unit, gear: Boolean): Unit {
    val back = RectF(10f * u, 8f * u, 52f * u, 50f * u)
    fillRR(c, back, 14f * u, th.panel)
    textC(c, "‹", back.centerX(), back.centerY() - 2f * u, 28f * u, th.text, true)
    addHit(back) { onBack() }
    textL(c, title, 62f * u, 29f * u, fit(title, 20f * u, w - 140f * u, true), th.text, true)
    if (gear) {
        val g = RectF(w - 52f * u, 8f * u, w - 10f * u, 50f * u)
        fillRR(c, g, 14f * u, th.panel)
        textC(c, "⚙", g.centerX(), g.centerY(), 20f * u, th.text, true)
        addHit(g) { chs.settings = true }
    }
}

private fun GameView.chip(c: Canvas, th: ChessTheme, r: RectF, label: String, on: Boolean, tap: () -> Unit) {
    fillRR(c, r, r.height() / 2.6f, if (on) th.accent else th.panel)
    if (!on) strokeRR(c, r, r.height() / 2.6f, al(th.muted, 0.35f), 1.2f * u)
    textC(c, label, r.centerX(), r.centerY(), fit(label, 12.5f * u, r.width() - 8f * u, true), if (on) th.bg else th.text, true)
    addHit(r, tap)
}

private fun GameView.toggle(c: Canvas, th: ChessTheme, y: Float, label: String, on: Boolean, tap: () -> Unit) {
    val r = RectF(16f * u, y, w - 16f * u, y + 40f * u)
    fillRR(c, r, 12f * u, th.panel)
    textL(c, label, r.left + 14f * u, r.centerY(), fit(label, 13.5f * u, r.width() - 90f * u, true), th.text, true)
    val p = RectF(r.right - 56f * u, r.centerY() - 12f * u, r.right - 12f * u, r.centerY() + 12f * u)
    fillRR(c, p, 12f * u, if (on) th.accent else al(th.muted, 0.35f))
    circle(c, if (on) p.right - 12f * u else p.left + 12f * u, p.centerY(), 9f * u, if (on) th.bg else th.text)
    addHit(r, tap)
}

private fun GameView.chLabel(c: Canvas, th: ChessTheme, y: Float, text: String) {
    textL(c, text.uppercase(), 18f * u, y + 9f * u, 11.5f * u, th.muted, true)
}

// ---------------------------------------------------------------- menu
private fun GameView.chMenu(c: Canvas, th: ChessTheme, st: JSONObject) {
    val s = chs
    hits.clear()
    chHeader(c, th, "♟  Chess", { chessToTitle() }, true)
    val vp = RectF(0f, 56f * u, w, h)
    var y = 6f * u
    val contentH = 600f * u + (if (s.mode == 1) 140f * u else 0f) + (if (s.tc == 9) 56f * u else 0f)
    beginScroll(c, "chmenu", vp, vp.top + contentH)
    y += vp.top
    val colW = w - 32f * u
    if (st.getBoolean("active") && !st.getBoolean("finished")) {
        val r = RectF(16f * u, y, 16f * u + colW, y + 52f * u)
        val modeName = arrayOf("vs Bot", "Same phone", "Wi-Fi")[st.getInt("mode").coerceIn(0, 2)]
        button(c, r, "▶  Resume match · $modeName · move ${st.getInt("ply") / 2 + 1}", th.accent, th.bg, true, 15f * u) { s.screen = "match"; s.cover = st.getInt("mode") == 1 && st.getBoolean("hideBoard"); chessAfterCmd() }
        y += 62f * u
    }
    chLabel(c, th, y, "Mode"); y += 20f * u
    val modes = listOf(Triple("🤖", "Play vs Bot", "5 levels · works offline"), Triple("📱", "Two players · one phone", "Pass the phone"))
    for ((i, m) in modes.withIndex()) {
        val r = RectF(16f * u, y, 16f * u + colW, y + 50f * u)
        fillRR(c, r, 14f * u, if (s.mode == i) al(th.accent, 0.22f) else th.panel)
        strokeRR(c, r, 14f * u, if (s.mode == i) th.accent else al(th.muted, 0.3f), if (s.mode == i) 2f * u else 1f * u)
        textC(c, m.first, r.left + 26f * u, r.centerY(), 22f * u, th.text)
        textL(c, m.second, r.left + 50f * u, r.centerY() - 8f * u, fit(m.second, 14.5f * u, colW - 64f * u, true), th.text, true)
        textL(c, m.third, r.left + 50f * u, r.centerY() + 10f * u, fit(m.third, 11f * u, colW - 64f * u), th.muted)
        addHit(r) { s.mode = i }
        y += 58f * u
    }
    run {
        val fr = RectF(16f * u, y, 16f * u + colW, y + 50f * u)
        fillRR(c, fr, 14f * u, al(th.accent, 0.12f))
        strokeRR(c, fr, 14f * u, al(th.accent, 0.6f), 1.4f * u)
        textC(c, "👥", fr.left + 26f * u, fr.centerY(), 22f * u, th.text)
        textL(c, "Play with friends (Wi-Fi)", fr.left + 50f * u, fr.centerY() - 8f * u, fit("Play with friends (Wi-Fi)", 14.5f * u, colW - 64f * u, true), th.text, true)
        textL(c, "Friends → Create room → Chess bracket", fr.left + 50f * u, fr.centerY() + 10f * u, fit("Friends → Create room → Chess bracket", 11f * u, colW - 64f * u), th.muted)
        addHit(fr) { chessToTitle(); roomOpen() }
        y += 58f * u
    }
    y += 4f * u
    if (s.mode != 1) {
        chLabel(c, th, y, "Your colour"); y += 20f * u
        val cw = (colW - 16f * u) / 3f
        for ((i, n) in listOf("⚪ White", "⚫ Black", "🎲 Random").withIndex()) chip(c, th, RectF(16f * u + i * (cw + 8f * u), y, 16f * u + i * (cw + 8f * u) + cw, y + 38f * u), n, s.color == i) { s.color = i }
        y += 50f * u
    }
    if (s.mode == 0) {
        chLabel(c, th, y, "Bot level"); y += 20f * u
        val cw = (colW - 16f * u) / 3f
        for (i in 0 until 5) {
            val cx = 16f * u + (i % 3) * (cw + 8f * u)
            val cy = y + (i / 3) * 46f * u
            chip(c, th, RectF(cx, cy, cx + cw, cy + 38f * u), "${i + 1} · ${CH_LEVELS[i]}", s.level == i) { s.level = i }
        }
        y += 96f * u
    }
    chLabel(c, th, y, "Time control"); y += 20f * u
    val cw = (colW - 16f * u) / 3f
    for (i in CH_TC.indices) {
        val cx = 16f * u + (i % 3) * (cw + 8f * u)
        val cy = y + (i / 3) * 44f * u
        chip(c, th, RectF(cx, cy, cx + cw, cy + 36f * u), CH_TC[i].first, s.tc == i) { s.tc = i }
    }
    y += 4 * 44f * u + 4f * u
    if (s.tc == 9) {
        for (k in 0 until 2) {
            val r = RectF(16f * u, y, 16f * u + colW, y + 44f * u)
            fillRR(c, r, 12f * u, th.panel)
            val v = if (k == 0) s.cMin else s.cInc
            textL(c, if (k == 0) "Minutes per side" else "Increment (seconds)", r.left + 14f * u, r.centerY(), 13f * u, th.text, true)
            val minus = RectF(r.right - 140f * u, r.top + 6f * u, r.right - 104f * u, r.bottom - 6f * u)
            val plus = RectF(r.right - 48f * u, r.top + 6f * u, r.right - 12f * u, r.bottom - 6f * u)
            button(c, minus, "−", th.bg, th.text, true, 18f * u) { if (k == 0) s.cMin = max(1, s.cMin - 1) else s.cInc = max(0, s.cInc - 1) }
            button(c, plus, "+", th.bg, th.text, true, 18f * u) { if (k == 0) s.cMin = min(60, s.cMin + 1) else s.cInc = min(30, s.cInc + 1) }
            textC(c, v.toString(), (minus.right + plus.left) / 2f, r.centerY(), 16f * u, th.accent, true)
            y += 50f * u
        }
    }
    if (s.mode == 1) {
        chLabel(c, th, y, "Two-player options"); y += 20f * u
        toggle(c, th, y, "Hide board between moves", s.hideBoard) { s.hideBoard = !s.hideBoard }; y += 46f * u
        toggle(c, th, y, "Auto-flip to the side to move", s.autoFlip) { s.autoFlip = !s.autoFlip }; y += 46f * u
        toggle(c, th, y, "Allow casual undo (take-backs)", s.casualUndo) { s.casualUndo = !s.casualUndo }; y += 46f * u
    }
    y += 6f * u
    if (s.mode == 2) {
        val hw = (colW - 10f * u) / 2f
        button(c, RectF(16f * u, y, 16f * u + hw, y + 54f * u), "📡  Host game", th.accent, th.bg, true, 15f * u) { lanStartHost() }
        button(c, RectF(26f * u + hw, y, 16f * u + colW, y + 54f * u), "🔑  Join game", th.panel, th.text, true, 15f * u) {
            s.role = 2; s.lan = "entry"; s.entry = ""; s.lanMsg = ""; s.screen = "lan"
        }
    } else {
        button(c, RectF(16f * u, y, 16f * u + colW, y + 56f * u), "▶  START MATCH", th.accent, th.bg, true, 17f * u) {
            val (bm, inc) = tcValues()
            startMatch(s.mode, s.color, bm, inc)
            if (s.mode == 1 && s.hideBoard) s.cover = true
            chessAfterCmd()
        }
    }
    y += 70f * u
    val note = if (s.mode == 2) "Wi-Fi play talks directly to the other phone on your local network. No account, no server, no data sent online."
    else "No ads during a match. A short ad may appear only when you leave a finished game."
    textC(c, ellipsize(note, 10.5f * u, colW), w / 2f, y, 10.5f * u, th.muted)
    endScroll(c)
}

// ---------------------------------------------------------------- LAN screen
private fun GameView.chLan(c: Canvas, th: ChessTheme, st: JSONObject) {
    val s = chs
    hits.clear()
    chHeader(c, th, "📶  Local Wi-Fi", { s.net?.send(JSONObject().put("t", "bye")); s.net?.close(); s.net = null; s.lan = "idle"; s.screen = "menu" }, false)
    val cx = w / 2f
    var y = 80f * u
    when (s.lan) {
        "wait" -> {
            textC(c, "Waiting for your friend…", cx, y, 18f * u, th.text, true); y += 38f * u
            textC(c, "On the other phone: Chess → Wi-Fi → Join, then type", cx, y, 12f * u, th.muted); y += 40f * u
            val octet = s.lanIp.substringAfterLast('.').toIntOrNull() ?: 0
            val code = String.format("%03d", octet) + " " + s.token
            val r = RectF(cx - 130f * u, y, cx + 130f * u, y + 74f * u)
            fillRR(c, r, 18f * u, th.panel); strokeRR(c, r, 18f * u, th.accent, 2f * u)
            textC(c, code, r.centerX(), r.centerY(), 36f * u, th.accent, true)
            y += 100f * u
            textC(c, "Your address: ${s.lanIp}", cx, y, 12f * u, th.muted); y += 22f * u
            textC(c, "Both phones must be on the same Wi-Fi or hotspot.", cx, y, 12f * u, th.muted); y += 22f * u
            val dots = ((t / 400L) % 4).toInt()
            textC(c, ".".repeat(dots + 1), cx, y + 16f * u, 28f * u, th.accent, true)
            s.anim = true
            y += 60f * u
            val tcv = tcValues()
            textC(c, "Match: ${if (tcv.first == 0) "Unlimited" else "${tcv.first} min + ${tcv.second} s"}", cx, y, 13f * u, th.text, true)
        }
        "entry", "joining" -> {
            textC(c, if (s.lan == "joining") "Connecting…" else "Enter the host's code", cx, y, 18f * u, th.text, true); y += 28f * u
            val shown = s.entry.padEnd(7, '·')
            val code = shown.substring(0, 3) + "  " + shown.substring(3)
            val r = RectF(cx - 130f * u, y, cx + 130f * u, y + 64f * u)
            fillRR(c, r, 16f * u, th.panel); strokeRR(c, r, 16f * u, th.accent, 2f * u)
            textC(c, code, r.centerX(), r.centerY(), 32f * u, th.accent, true)
            y += 80f * u
            if (s.lan == "joining") { s.anim = true; textC(c, "Please wait…", cx, y, 13f * u, th.muted) }
            else {
                val kw = 72f * u; val kh = 50f * u; val gap = 10f * u
                val x0 = cx - (3 * kw + 2 * gap) / 2f
                val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "OK")
                for ((i, k) in keys.withIndex()) {
                    val kr = RectF(x0 + (i % 3) * (kw + gap), y + (i / 3) * (kh + gap), x0 + (i % 3) * (kw + gap) + kw, y + (i / 3) * (kh + gap) + kh)
                    val ok = k == "OK"
                    button(c, kr, k, if (ok) th.accent else th.panel, if (ok) th.bg else th.text, !ok || s.entry.length == 7, 20f * u) {
                        when (k) {
                            "⌫" -> if (s.entry.isNotEmpty()) s.entry = s.entry.dropLast(1)
                            "OK" -> lanJoin()
                            else -> if (s.entry.length < 7) s.entry += k
                        }
                    }
                }
            }
        }
        else -> {
            textC(c, "Local Wi-Fi", cx, y, 18f * u, th.text, true)
        }
    }
    if (s.lanMsg.isNotEmpty()) {
        val ty = h - 70f * u
        textC(c, ellipsize(s.lanMsg, 12f * u, w - 30f * u), cx, ty, 12f * u, Color.rgb(255, 120, 120), true)
    }
}

private fun GameView.lanJoin() {
    val s = chs
    val ip = ChessNet.localIp()
    val octet = s.entry.substring(0, 3).toIntOrNull() ?: -1
    if (ip == null || octet !in 0..255) { s.lanMsg = if (ip == null) "Not on a local network. Join the same Wi-Fi first." else "Invalid code."; return }
    val target = ip.substringBeforeLast('.') + "." + octet
    s.lanMsg = ""; s.lan = "joining"
    s.net?.close()
    val jn = newNet()
    s.net = jn
    jn.join(target, s.entry.substring(3), "Guest")
}

// ---------------------------------------------------------------- match
private fun GameView.chMatch(c: Canvas, th: ChessTheme, st: JSONObject, set: JSONObject) {
    val s = chs
    hits.clear()
    val mode = st.getInt("mode")
    val humanWhite = st.getBoolean("humanWhite")
    val whiteToMove = st.getBoolean("whiteToMove")
    val finished = st.getBoolean("finished")
    val timed = st.getBoolean("timed")
    val flipped = when (mode) { 1 -> if (st.getBoolean("autoFlip")) !whiteToMove else s.manualFlip; else -> !humanWhite }
    s.flipped = flipped
    val title = when (mode) { 0 -> "vs Bot · ${CH_LEVELS[st.getInt("level").coerceIn(0, 4)]}"; 1 -> "Same phone"; else -> "Wi-Fi match" }
    chHeader(c, th, title, { chessBack() }, true)

    val names = st.strs("names")
    val bs = min(w - 14f * u, h - 236f * u)
    val bx = (w - bs) / 2f
    val topY = 54f * u
    val by = topY + 46f * u
    s.bx = bx; s.by = by; s.bcs = bs / 8f
    val topWhite = flipped // top bar shows white when board is flipped
    chBar(c, th, st, set, RectF(bx, topY, bx + bs, topY + 42f * u), topWhite, names)
    chBoard(c, th, st, set, bs, bx, by)
    chBar(c, th, st, set, RectF(bx, by + bs + 4f * u, bx + bs, by + bs + 46f * u), !topWhite, names)

    // moves strip
    val moves = st.strs("moves")
    val my = by + bs + 54f * u
    val strip = RectF(bx, my, bx + bs, my + 26f * u)
    fillRR(c, strip, 8f * u, al(th.panel, 0.9f))
    val sb = StringBuilder()
    val from = max(0, moves.size - 6)
    for (i in from until moves.size) { if (i % 2 == 0) sb.append("${i / 2 + 1}. "); sb.append(moves[i]).append(' ') }
    val tail = if (sb.isEmpty()) "Moves will appear here" else (if (from > 0) "… " else "") + sb.toString().trim()
    val tw = strip.width() - 70f * u
    var shownText = tail
    while (measure(shownText, 11.5f * u) > tw && shownText.length > 4) shownText = shownText.substring(2)
    textL(c, shownText, strip.left + 10f * u, strip.centerY(), 11.5f * u, th.text)
    textR(c, "All ›", strip.right - 10f * u, strip.centerY(), 11.5f * u, th.accent, true)
    addHit(strip) { s.showMoves = true }

    // action buttons
    val by2 = my + 32f * u
    data class Act(val label: String, val on: Boolean, val tap: () -> Unit)
    val acts = ArrayList<Act>()
    acts.add(Act("🏠 Menu", true) { chessBack() })
    if (!finished) {
        if (mode != 0) acts.add(Act("🤝 Draw", st.getInt("drawOffer") == 0) {
            val white = if (mode == 1) whiteToMove else humanWhite
            cmd("chess_draw_offer", args("white" to white))
            if (mode == 2) s.net?.send(JSONObject().put("t", "draw_offer"))
        })
        if (st.getBoolean("canClaim")) acts.add(Act("½ Claim", true) { cmd("chess_claim") })
        if (mode == 1) acts.add(Act("↕ Flip", !st.getBoolean("autoFlip")) { s.manualFlip = !s.manualFlip })
        if (st.getBoolean("casualUndo") && st.getInt("ply") > 0) acts.add(Act("↶ Undo", true) { cmd("chess_undo") })
        acts.add(Act("🏳 Resign", true) { s.confirm = 2 })
    } else acts.add(Act("🔁 Rematch", true) { if (mode == 2) { s.lanMsg = "" } else { cmd("chess_rematch"); chessAfterCmd() } })
    val gap = 6f * u
    val bw2 = (bs - gap * (acts.size - 1)) / acts.size
    for ((i, a) in acts.withIndex()) {
        val r = RectF(bx + i * (bw2 + gap), by2, bx + i * (bw2 + gap) + bw2, by2 + 42f * u)
        button(c, r, a.label, if (i == acts.size - 1 && !finished) al(Color.rgb(200, 60, 60), 0.9f) else th.panel, th.text, a.on, 12f * u, a.tap)
    }

    // transient overlays (one at a time)
    if (s.cover && !finished) chCover(c, th, names, whiteToMove)
    when {
        s.promo != null -> chPromo(c, th, set, whiteToMove)
        s.confirm != 0 -> chConfirm(c, th, mode)
        s.lost && !finished -> chLost(c, th, humanWhite)
        st.getInt("drawOffer") != 0 && !finished && drawOfferForMe(st) -> chDrawOffer(c, th, st, names)
        finished -> chResult(c, th, st, names)
        s.showMoves -> chMoves(c, th, moves)
    }
    if (s.showMoves && finished) { /* result takes precedence; moves list reachable after hiding it */ }
    // clock polling
    val now = SystemClock.uptimeMillis()
    if (timed && !finished && now - s.lastTickPost > 500L) { s.lastTickPost = now; post { if (ui == "chess") cmd("chess_tick") } }
    if ((timed && !finished) || s.botBusy || now - s.animAt < 300L || s.dragging || finished) s.anim = true
}

private fun drawOfferForMe(st: JSONObject): Boolean {
    val offer = st.getInt("drawOffer") // 1 = white offered, 2 = black offered
    return when (st.getInt("mode")) {
        2 -> offer == (if (st.getBoolean("humanWhite")) 2 else 1)
        else -> true
    }
}

fun GameView.chessBack(): Boolean {
    val s = chs
    val st = chSt()
    if (s.settings) { s.settings = false; return true }
    if (s.promo != null) { s.promo = null; return true }
    if (s.confirm != 0) { s.confirm = 0; return true }
    if (s.showMoves) { s.showMoves = false; return true }
    when (s.screen) {
        "match" -> {
            if (st.getBoolean("finished")) { s.net?.close(); s.net = null; chessToMenu() }
            else if (st.getInt("mode") == 2) s.confirm = 1
            else chessToMenu()
        }
        "lan" -> { s.net?.send(JSONObject().put("t", "bye")); s.net?.close(); s.net = null; s.lan = "idle"; s.screen = "menu" }
        else -> chessToTitle()
    }
    return true
}

fun GameView.chessOnPause() { chs.sel = -1; chs.dragging = false; chs.dragFrom = -1 }

private fun GameView.chBar(c: Canvas, th: ChessTheme, st: JSONObject, set: JSONObject, r: RectF, white: Boolean, names: List<String>) {
    val s = chs
    val toMove = st.getBoolean("whiteToMove") == white && !st.getBoolean("finished")
    fillRR(c, r, 12f * u, if (toMove) al(th.accent, 0.22f) else th.panel)
    if (toMove) strokeRR(c, r, 12f * u, th.accent, 1.8f * u)
    val stick = CHESS_STICKERS[set.getInt(if (white) "stickerWhite" else "stickerBlack").coerceIn(0, CHESS_STICKERS.size - 1)]
    circle(c, r.left + 24f * u, r.centerY(), 17f * u, al(th.bg, 0.6f))
    textC(c, stick, r.left + 24f * u, r.centerY(), 20f * u, th.text)
    val mode = st.getInt("mode")
    val nm = names[if (white) 0 else 1]
    val botSide = mode == 0 && st.getBoolean("humanWhite") != white
    textL(c, (if (white) "⚪ " else "⚫ ") + nm, r.left + 50f * u, r.centerY() - (if (botSide || toMove) 6f * u else 0f), fit(nm, 14f * u, r.width() - 190f * u, true), th.text, true)
    if (botSide && s.botBusy) textL(c, "thinking" + ".".repeat(((t / 350L) % 3).toInt() + 1), r.left + 50f * u, r.centerY() + 10f * u, 10.5f * u, th.accent)
    else if (toMove) textL(c, if (st.getBoolean("check")) "in check!" else "to move", r.left + 50f * u, r.centerY() + 10f * u, 10.5f * u, if (st.getBoolean("check")) Color.rgb(255, 110, 110) else th.accent, true)
    if (st.getBoolean("timed")) {
        val ms = clockOf(st, white)
        val low = ms < 10_000L
        val cr = RectF(r.right - 100f * u, r.top + 5f * u, r.right - 8f * u, r.bottom - 5f * u)
        fillRR(c, cr, 10f * u, if (toMove) (if (low) Color.rgb(200, 50, 50) else th.accent) else al(th.bg, 0.7f))
        textC(c, fmtClock(ms), cr.centerX(), cr.centerY(), 18f * u, if (toMove) (if (low) Color.WHITE else th.bg) else th.text, true)
    } else textR(c, "∞", r.right - 14f * u, r.centerY(), 20f * u, th.muted, true)
}

private fun GameView.sqRect(s: Int): RectF {
    val file = s % 8; val rank = s / 8
    val col = if (chs.flipped) 7 - file else file
    val row = if (chs.flipped) rank else 7 - rank
    return RectF(chs.bx + col * chs.bcs, chs.by + row * chs.bcs, chs.bx + (col + 1) * chs.bcs, chs.by + (row + 1) * chs.bcs)
}

private fun GameView.sqAt(x: Float, y: Float): Int {
    val s = chs
    if (x < s.bx || y < s.by || x >= s.bx + s.bcs * 8f || y >= s.by + s.bcs * 8f) return -1
    val col = ((x - s.bx) / s.bcs).toInt(); val row = ((y - s.by) / s.bcs).toInt()
    val file = if (s.flipped) 7 - col else col
    val rank = if (s.flipped) row else 7 - row
    return file + 8 * rank
}

private fun GameView.chBoard(c: Canvas, th: ChessTheme, st: JSONObject, set: JSONObject, bs: Float, bx: Float, by: Float) {
    val s = chs
    val cs = s.bcs
    val board = st.ints("board")
    val legal = st.strs("legal")
    val last = st.getString("last")
    val lastFrom = if (last.length >= 4) sqOf(last.substring(0, 2)) else -1
    val lastTo = if (last.length >= 4) sqOf(last.substring(2, 4)) else -1
    val check = st.getBoolean("check")
    val wtm = st.getBoolean("whiteToMove")
    val showHints = set.getBoolean("showHints")
    val pieces = set.getInt("pieces")
    val reduced = set.getBoolean("reducedMotion")
    val frame = RectF(bx - 5f * u, by - 5f * u, bx + bs + 5f * u, by + bs + 5f * u)
    fillRR(c, frame, 10f * u, al(Color.BLACK, 0.45f))
    for (sq in 0 until 64) {
        val r = sqRect(sq)
        val light = (sq % 8 + sq / 8) % 2 == 1
        fillP.shader = null
        fillP.color = if (light) th.light else th.dark
        c.drawRect(r, fillP)
        if (sq == lastFrom || sq == lastTo) { fillP.color = al(th.accent, 0.38f); c.drawRect(r, fillP) }
        if (sq == s.sel) { fillP.color = al(th.accent, 0.6f); c.drawRect(r, fillP) }
        if (check && board[sq] == (if (wtm) 6 else -6)) {
            val pulse = if (reduced) 0.6f else 0.45f + 0.2f * sin(t / 220.0).toFloat()
            circle(c, r.centerX(), r.centerY(), cs * 0.5f, Color.argb((255 * pulse).toInt(), 255, 40, 40))
            s.anim = true
        }
        if (th.grid) { strokeP.color = al(th.accent, 0.18f); strokeP.strokeWidth = 1f * u; c.drawRect(r, strokeP) }
    }
    // coordinates (file letters on the bottom row, rank digits on the left column)
    for (i in 0 until 8) {
        val file = if (s.flipped) 7 - i else i
        val rankBottom = if (s.flipped) 7 else 0
        val lightB = (file + rankBottom) % 2 == 1
        textR(c, "" + ('a' + file), bx + (i + 1) * cs - 2.5f * u, by + bs - 7f * u, 8.5f * u, if (lightB) th.dark else th.light, true)
        val rank = if (s.flipped) i else 7 - i
        val fileLeft = if (s.flipped) 7 else 0
        val lightL = (fileLeft + rank) % 2 == 1
        textL(c, "" + ('1' + rank), bx + 2.5f * u, by + i * cs + 8f * u, 8.5f * u, if (lightL) th.dark else th.light, true)
    }
    // legal-move hints
    val from = if (s.dragFrom >= 0) s.dragFrom else s.sel
    var dragTarget = -1
    if (s.dragging) dragTarget = sqAt(s.dragX, s.dragY)
    if (from >= 0 && showHints) {
        val seen = HashSet<Int>()
        for (m in legal) if (sqOf(m) == from) {
            val to = sqOf(m.substring(2, 4))
            if (!seen.add(to)) continue
            val r = sqRect(to)
            val capture = board[to] != 0 || (abs(board[from]) == 1 && to % 8 != from % 8)
            if (capture) { strokeP.color = al(th.accent, 0.85f); strokeP.strokeWidth = 3.2f * u; c.drawCircle(r.centerX(), r.centerY(), cs * 0.44f, strokeP) }
            else circle(c, r.centerX(), r.centerY(), cs * 0.15f, al(th.accent, 0.8f))
            if (to == dragTarget) { fillP.color = al(th.accent, 0.35f); c.drawRect(r, fillP) }
        }
    }
    // pieces
    val now = SystemClock.uptimeMillis()
    val animT = if (reduced) 1f else ((now - s.animAt) / 200f).coerceIn(0f, 1f)
    for (sq in 0 until 64) {
        val v = board[sq]
        if (v == 0 || (s.dragging && sq == s.dragFrom)) continue
        val r = sqRect(sq)
        var cx = r.centerX(); var cy = r.centerY()
        if (sq == s.animTo && animT < 1f && s.animFrom >= 0) {
            val fr = sqRect(s.animFrom)
            val e = 1f - (1f - animT) * (1f - animT)
            cx = fr.centerX() + (cx - fr.centerX()) * e; cy = fr.centerY() + (cy - fr.centerY()) * e
            s.anim = true
        }
        drawChessPiece(c, abs(v), v > 0, cx, cy, cs * 0.92f, pieces)
    }
    if (s.dragging && s.dragFrom >= 0) {
        val v = board[s.dragFrom]
        drawChessPiece(c, abs(v), v > 0, s.dragX, s.dragY - cs * 0.55f, cs * 1.2f, pieces)
    }
}

private fun GameView.chCover(c: Canvas, th: ChessTheme, names: List<String>, whiteToMove: Boolean) {
    val s = chs
    val r = RectF(s.bx, s.by, s.bx + s.bcs * 8f, s.by + s.bcs * 8f)
    fillRR(c, r, 8f * u, th.bg)
    textC(c, "📱", r.centerX(), r.centerY() - 60f * u, 44f * u, th.text)
    textC(c, "Pass the phone to", r.centerX(), r.centerY() - 8f * u, 14f * u, th.muted)
    textC(c, names[if (whiteToMove) 0 else 1], r.centerX(), r.centerY() + 22f * u, 24f * u, th.accent, true)
    textC(c, "Tap to reveal the board", r.centerX(), r.centerY() + 58f * u, 13f * u, th.text)
    addHit(r) { s.cover = false }
}

private fun GameView.chDim(c: Canvas) { fillRR(c, RectF(0f, 0f, w, h), 0f, Color.argb(165, 0, 0, 0)); hits.clear() }

private fun GameView.chPromo(c: Canvas, th: ChessTheme, set: JSONObject, white: Boolean) {
    val s = chs
    chDim(c)
    val card = RectF(20f * u, h * 0.34f, w - 20f * u, h * 0.34f + 170f * u)
    fillRR(c, card, 22f * u, th.panel); strokeRR(c, card, 22f * u, th.accent, 2f * u)
    textC(c, "Promote to", card.centerX(), card.top + 28f * u, 17f * u, th.text, true)
    val kinds = listOf(5 to "q", 4 to "r", 3 to "b", 2 to "n")
    val cw = (card.width() - 24f * u) / 4f
    for ((i, k) in kinds.withIndex()) {
        val r = RectF(card.left + 12f * u + i * cw, card.top + 50f * u, card.left + 12f * u + (i + 1) * cw - 6f * u, card.top + 140f * u)
        fillRR(c, r, 14f * u, al(th.bg, 0.7f))
        drawChessPiece(c, k.first, white, r.centerX(), r.centerY(), r.width() * 0.85f, set.getInt("pieces"))
        addHit(r) { val p = s.promo; s.promo = null; if (p != null) chessPlayMine(sqName(p[0]) + sqName(p[1]) + k.second) }
    }
    textC(c, "Tap outside the card to cancel", card.centerX(), card.bottom - 16f * u, 11f * u, th.muted)
    addHit(RectF(0f, 0f, w, card.top)) { s.promo = null }
    addHit(RectF(0f, card.bottom, w, h)) { s.promo = null }
}

private fun GameView.chConfirm(c: Canvas, th: ChessTheme, mode: Int) {
    val s = chs
    chDim(c)
    val card = RectF(24f * u, h * 0.3f, w - 24f * u, h * 0.3f + 190f * u)
    fillRR(c, card, 22f * u, th.panel); strokeRR(c, card, 22f * u, th.accent, 2f * u)
    val leave = s.confirm == 1
    textC(c, if (leave) "Leave this match?" else "Resign this game?", card.centerX(), card.top + 34f * u, 20f * u, th.text, true)
    textC(c, if (leave) "Leaving counts as a resignation." else "The other side wins.", card.centerX(), card.top + 66f * u, 13f * u, th.muted)
    val hw = (card.width() - 48f * u) / 2f
    button(c, RectF(card.left + 16f * u, card.top + 100f * u, card.left + 16f * u + hw, card.top + 150f * u), "Keep playing", th.bg, th.text, true, 14f * u) { s.confirm = 0 }
    button(c, RectF(card.right - 16f * u - hw, card.top + 100f * u, card.right - 16f * u, card.top + 150f * u), if (leave) "Leave" else "Resign", Color.rgb(200, 60, 60), Color.WHITE, true, 14f * u) {
        s.confirm = 0
        iResign()
        if (leave) { s.net?.send(JSONObject().put("t", "bye")); chessToMenu(); s.net?.close(); s.net = null }
    }
}

private fun GameView.chLost(c: Canvas, th: ChessTheme, humanWhite: Boolean) {
    val s = chs
    chDim(c)
    val card = RectF(24f * u, h * 0.3f, w - 24f * u, h * 0.3f + 200f * u)
    fillRR(c, card, 22f * u, th.panel); strokeRR(c, card, 22f * u, Color.rgb(255, 120, 120), 2f * u)
    textC(c, "Connection lost", card.centerX(), card.top + 36f * u, 21f * u, th.text, true)
    textC(c, "The other phone is no longer connected.", card.centerX(), card.top + 66f * u, 12.5f * u, th.muted)
    val hw = (card.width() - 48f * u) / 2f
    button(c, RectF(card.left + 16f * u, card.top + 104f * u, card.left + 16f * u + hw, card.top + 152f * u), "Claim win", th.accent, th.bg, true, 14f * u) {
        s.lost = false; cmd("chess_abandon", args("white" to !humanWhite)); s.net?.close(); s.net = null
    }
    button(c, RectF(card.right - 16f * u - hw, card.top + 104f * u, card.right - 16f * u, card.top + 152f * u), "Leave", th.bg, th.text, true, 14f * u) {
        s.lost = false; s.net?.close(); s.net = null; cmd("chess_menu", args("end" to true)); s.screen = "menu"
    }
}

private fun GameView.chDrawOffer(c: Canvas, th: ChessTheme, st: JSONObject, names: List<String>) {
    val s = chs
    chDim(c)
    val mode = st.getInt("mode")
    val offerer = names[if (st.getInt("drawOffer") == 1) 0 else 1]
    val accepterWhite = st.getInt("drawOffer") == 2
    val card = RectF(24f * u, h * 0.3f, w - 24f * u, h * 0.3f + 180f * u)
    fillRR(c, card, 22f * u, th.panel); strokeRR(c, card, 22f * u, th.accent, 2f * u)
    textC(c, "🤝  Draw offered", card.centerX(), card.top + 34f * u, 20f * u, th.text, true)
    textC(c, ellipsize("$offerer offers a draw", 13f * u, card.width() - 20f * u), card.centerX(), card.top + 64f * u, 13f * u, th.muted)
    val hw = (card.width() - 48f * u) / 2f
    button(c, RectF(card.left + 16f * u, card.top + 100f * u, card.left + 16f * u + hw, card.top + 148f * u), "Accept", th.accent, th.bg, true, 14f * u) {
        cmd("chess_draw_accept", args("white" to if (mode == 2) st.getBoolean("humanWhite") else accepterWhite))
        if (mode == 2) s.net?.send(JSONObject().put("t", "draw_accept"))
    }
    button(c, RectF(card.right - 16f * u - hw, card.top + 100f * u, card.right - 16f * u, card.top + 148f * u), "Decline", th.bg, th.text, true, 14f * u) {
        cmd("chess_draw_reject")
        if (mode == 2) s.net?.send(JSONObject().put("t", "draw_reject"))
    }
}

private fun resultTitle(st: JSONObject): String {
    val res = st.getString("result")
    val mode = st.getInt("mode")
    val names = st.getJSONArray("names")
    if (res == "1/2-1/2") return "Draw"
    val whiteWon = res == "1-0"
    return if (mode == 0) (if (whiteWon == st.getBoolean("humanWhite")) "You win! 🎉" else "Bot wins")
    else "${names.getString(if (whiteWon) 0 else 1)} wins"
}

fun chessPgn(st: JSONObject): String {
    val names = st.getJSONArray("names")
    val res = st.getString("result").ifEmpty { "*" }
    val sb = StringBuilder()
    sb.append("[Event \"Sora Stone Chess\"]\n[White \"${names.getString(0)}\"]\n[Black \"${names.getString(1)}\"]\n[Result \"$res\"]\n\n")
    val mv = st.getJSONArray("moves")
    for (i in 0 until mv.length()) { if (i % 2 == 0) sb.append("${i / 2 + 1}. "); sb.append(mv.getString(i)).append(' ') }
    sb.append(res)
    return sb.toString()
}

private fun GameView.chResult(c: Canvas, th: ChessTheme, st: JSONObject, names: List<String>) {
    val s = chs
    val now = SystemClock.uptimeMillis()
    if (s.seenFinishedAt == 0L) s.seenFinishedAt = now
    if (s.hideResult || now - s.seenFinishedAt < 700L) { if (!s.hideResult) s.anim = true; if (s.showMoves) chMoves(c, th, st.strs("moves")); return }
    val mode = st.getInt("mode")
    chDim(c)
    val card = RectF(20f * u, h * 0.2f, w - 20f * u, h * 0.2f + 340f * u)
    fillRR(c, card, 24f * u, th.panel); strokeRR(c, card, 24f * u, th.accent, 2.2f * u)
    textC(c, resultTitle(st), card.centerX(), card.top + 44f * u, fit(resultTitle(st), 28f * u, card.width() - 30f * u, true), th.accent, true)
    val reason = st.getString("reason").replace('_', ' ').replaceFirstChar { it.uppercase() }
    textC(c, "$reason  ·  ${st.getString("result")}", card.centerX(), card.top + 78f * u, 14f * u, th.text)
    val mins = st.getLong("elapsedMs") / 60000L
    textC(c, "${st.getInt("ply") / 2 + st.getInt("ply") % 2} moves  ·  ${mins} min", card.centerX(), card.top + 102f * u, 12f * u, th.muted)
    val bw = card.width() - 40f * u
    var y = card.top + 128f * u
    if (s.roomMid > 0) {
        button(c, RectF(card.left + 20f * u, y, card.left + 20f * u + bw, y + 50f * u), "🏆  Back to the bracket", th.accent, th.bg, true, 15f * u) { chessToMenu() }
        return
    }
    if (mode != 2) {
        button(c, RectF(card.left + 20f * u, y, card.left + 20f * u + bw, y + 46f * u), "🔁  Rematch (swap colours)", th.accent, th.bg, true, 14f * u) { cmd("chess_rematch"); s.hideResult = false; s.seenFinishedAt = 0L; s.cover = mode == 1 && st.getBoolean("hideBoard"); chessAfterCmd() }
        y += 54f * u
    }
    button(c, RectF(card.left + 20f * u, y, card.left + 20f * u + bw, y + 42f * u), "📤  Share PGN", th.bg, th.text, true, 13.5f * u) {
        try {
            val it = Intent(Intent.ACTION_SEND)
            it.type = "text/plain"
            it.putExtra(Intent.EXTRA_TEXT, chessPgn(st))
            context.startActivity(Intent.createChooser(it, "Share game (PGN)"))
        } catch (e: Exception) { notice = "Could not open share sheet"; noticeAt = t }
    }
    y += 50f * u
    val hw = (bw - 10f * u) / 2f
    button(c, RectF(card.left + 20f * u, y, card.left + 20f * u + hw, y + 42f * u), "👁 View board", th.bg, th.text, true, 13f * u) { s.hideResult = true }
    button(c, RectF(card.left + 30f * u + hw, y, card.left + 20f * u + bw, y + 42f * u), "🏠 Menu", th.bg, th.text, true, 13f * u) { s.net?.send(JSONObject().put("t", "bye")); s.net?.close(); s.net = null; chessToMenu() }
}

private fun GameView.chMoves(c: Canvas, th: ChessTheme, moves: List<String>) {
    val s = chs
    chDim(c)
    val card = RectF(16f * u, 70f * u, w - 16f * u, h - 24f * u)
    fillRR(c, card, 22f * u, th.panel); strokeRR(c, card, 22f * u, th.accent, 2f * u)
    textC(c, "Move list", card.centerX(), card.top + 28f * u, 18f * u, th.text, true)
    val close = RectF(card.right - 46f * u, card.top + 8f * u, card.right - 10f * u, card.top + 44f * u)
    textC(c, "✕", close.centerX(), close.centerY(), 20f * u, th.text, true)
    addHit(close) { s.showMoves = false }
    val vp = RectF(card.left + 8f * u, card.top + 54f * u, card.right - 8f * u, card.bottom - 10f * u)
    val rows = (moves.size + 1) / 2
    beginScroll(c, "chmoves", vp, vp.top + max(rows * 30f * u + 10f * u, vp.height()))
    for (i in 0 until rows) {
        val y = vp.top + 18f * u + i * 30f * u
        textL(c, "${i + 1}.", vp.left + 10f * u, y, 14f * u, th.muted, true)
        textL(c, moves[2 * i], vp.left + 56f * u, y, 15f * u, th.text, true)
        if (2 * i + 1 < moves.size) textL(c, moves[2 * i + 1], vp.left + 56f * u + (vp.width() - 70f * u) / 2f, y, 15f * u, th.text, true)
    }
    if (moves.isEmpty()) textC(c, "No moves yet", vp.centerX(), vp.top + 40f * u, 14f * u, th.muted)
    endScroll(c)
}

// ---------------------------------------------------------------- settings
private fun GameView.chSettings(c: Canvas, th: ChessTheme, set: JSONObject) {
    val s = chs
    chDim(c)
    val card = RectF(12f * u, 50f * u, w - 12f * u, h - 16f * u)
    fillRR(c, card, 22f * u, th.panel); strokeRR(c, card, 22f * u, th.accent, 2f * u)
    textL(c, "Chess settings", card.left + 18f * u, card.top + 28f * u, 18f * u, th.text, true)
    val close = RectF(card.right - 48f * u, card.top + 8f * u, card.right - 10f * u, card.top + 46f * u)
    textC(c, "✕", close.centerX(), close.centerY(), 20f * u, th.text, true)
    addHit(close) { s.settings = false }
    val vp = RectF(card.left, card.top + 54f * u, card.right, card.bottom - 8f * u)
    beginScroll(c, "chset", vp, vp.top + 600f * u)
    var y = vp.top + 4f * u
    fun patch(k: String, v: Any) = cmd("chess_settings", args("patch" to JSONObject().put(k, v)))
    val cw = (vp.width() - 36f * u - 16f * u) / 3f
    textL(c, "BOARD THEME", vp.left + 18f * u, y + 8f * u, 11f * u, th.muted, true); y += 20f * u
    for (i in CHESS_THEMES.indices) {
        val r = RectF(vp.left + 18f * u + (i % 3) * (cw + 8f * u), y + (i / 3) * 44f * u, vp.left + 18f * u + (i % 3) * (cw + 8f * u) + cw, y + (i / 3) * 44f * u + 36f * u)
        chip(c, th, r, CHESS_THEMES[i].name, set.getInt("theme") == i) { patch("theme", i) }
        // tiny preview squares
        fillP.color = CHESS_THEMES[i].light; c.drawRect(r.left + 4f * u, r.bottom - 7f * u, r.left + 14f * u, r.bottom - 1.5f * u, fillP)
        fillP.color = CHESS_THEMES[i].dark; c.drawRect(r.left + 14f * u, r.bottom - 7f * u, r.left + 24f * u, r.bottom - 1.5f * u, fillP)
    }
    y += 96f * u
    textL(c, "PIECE STYLE", vp.left + 18f * u, y + 8f * u, 11f * u, th.muted, true); y += 20f * u
    for (i in CHESS_PIECE_SETS.indices) {
        val r = RectF(vp.left + 18f * u + (i % 3) * (cw + 8f * u), y + (i / 3) * 44f * u, vp.left + 18f * u + (i % 3) * (cw + 8f * u) + cw, y + (i / 3) * 44f * u + 36f * u)
        chip(c, th, r, CHESS_PIECE_SETS[i], set.getInt("pieces") == i) { patch("pieces", i) }
    }
    y += 96f * u
    // live preview of both colours
    val pr = RectF(vp.left + 18f * u, y, vp.right - 18f * u, y + 64f * u)
    fillRR(c, pr, 12f * u, al(th.bg, 0.6f))
    for (k in 0 until 6) drawChessPiece(c, k + 1, true, pr.left + 24f * u + k * (pr.width() - 40f * u) / 6f, pr.top + 20f * u, 34f * u, set.getInt("pieces"))
    for (k in 0 until 6) drawChessPiece(c, k + 1, false, pr.left + 24f * u + k * (pr.width() - 40f * u) / 6f, pr.top + 46f * u, 34f * u, set.getInt("pieces"))
    y += 76f * u
    for (side in 0 until 2) {
        val key = if (side == 0) "stickerWhite" else "stickerBlack"
        textL(c, if (side == 0) "WHITE AVATAR" else "BLACK AVATAR", vp.left + 18f * u, y + 8f * u, 11f * u, th.muted, true); y += 20f * u
        val sw = (vp.width() - 36f * u - 4f * 6f * u) / 5f
        for (i in CHESS_STICKERS.indices) {
            val r = RectF(vp.left + 18f * u + (i % 5) * (sw + 6f * u), y + (i / 5) * (sw + 6f * u), vp.left + 18f * u + (i % 5) * (sw + 6f * u) + sw, y + (i / 5) * (sw + 6f * u) + sw)
            val on = set.getInt(key) == i
            fillRR(c, r, 12f * u, if (on) al(th.accent, 0.35f) else al(th.bg, 0.5f))
            if (on) strokeRR(c, r, 12f * u, th.accent, 2f * u)
            textC(c, CHESS_STICKERS[i], r.centerX(), r.centerY(), 22f * u, th.text)
            addHit(r) { patch(key, i) }
        }
        y += 2 * (sw + 6f * u) + 6f * u
    }
    fun tg(label: String, key: String) {
        val r = RectF(vp.left + 18f * u, y, vp.right - 18f * u, y + 38f * u)
        val on = set.getBoolean(key)
        fillRR(c, r, 12f * u, al(th.bg, 0.5f))
        textL(c, label, r.left + 12f * u, r.centerY(), 13f * u, th.text, true)
        val p = RectF(r.right - 52f * u, r.centerY() - 11f * u, r.right - 10f * u, r.centerY() + 11f * u)
        fillRR(c, p, 11f * u, if (on) th.accent else al(th.muted, 0.4f))
        circle(c, if (on) p.right - 11f * u else p.left + 11f * u, p.centerY(), 8f * u, if (on) th.bg else th.text)
        addHit(r) { patch(key, !on) }
        y += 44f * u
    }
    tg("Show legal-move hints", "showHints"); tg("Sound", "sound"); tg("Haptics", "haptics"); tg("Reduced motion", "reducedMotion")
    endScroll(c)
}

// ============================================================================ touch (called from GameView)

fun GameView.chessBlocking(): Boolean {
    val s = chs
    return s.screen != "match" || s.settings || s.promo != null || s.confirm != 0 || s.showMoves || s.cover || s.lost || chSt().let { it.getBoolean("finished") && s.seenFinishedAt != 0L && !s.hideResult } || chSt().getInt("drawOffer") != 0 && drawOfferForMe(chSt())
}

fun GameView.chessDown(x: Float, y: Float): Boolean {
    val s = chs
    if (chessBlocking()) return false
    val st = chSt()
    val sq = sqAt(x, y)
    if (sq < 0) return false
    if (!myTurnAllowed(st)) return true
    val board = st.ints("board")
    val own = board[sq] != 0 && (board[sq] > 0) == st.getBoolean("whiteToMove")
    s.wasSel = s.sel == sq
    s.tapStart = sq
    if (own && st.strs("legal").any { sqOf(it) == sq }) {
        s.sel = sq; s.dragFrom = sq; s.dragging = false; s.dragX = x; s.dragY = y
    } else s.dragFrom = -1
    return true
}

fun GameView.chessMove(x: Float, y: Float) {
    val s = chs
    if (s.dragFrom >= 0) { s.dragging = true; s.dragX = x; s.dragY = y }
}

fun GameView.chessUp(x: Float, y: Float) {
    val s = chs
    val sq = sqAt(x, y)
    val st = chSt()
    if (s.dragging && s.dragFrom >= 0) {
        val from = s.dragFrom
        s.dragging = false; s.dragFrom = -1
        if (sq >= 0 && sq != from) chessTryMove(from, sq)
        return
    }
    s.dragging = false
    val from = s.dragFrom
    s.dragFrom = -1
    if (!myTurnAllowed(st) || sq < 0) return
    val board = st.ints("board")
    val own = board[sq] != 0 && (board[sq] > 0) == st.getBoolean("whiteToMove")
    if (s.sel >= 0 && sq != s.sel && !(from == s.sel && false)) {
        val sel = s.sel
        val base = sqName(sel) + sqName(sq)
        val legal = st.strs("legal")
        if (legal.contains(base) || legal.contains(base + "q")) { chessTryMove(sel, sq); return }
    }
    if (own && st.strs("legal").any { sqOf(it) == sq }) s.sel = if (s.wasSel) -1 else sq
    else { if (s.sel >= 0) sfx.play("soft"); s.sel = -1 }
}

fun GameView.chessCancel() { chs.dragging = false; chs.dragFrom = -1 }


// ============================================================================ room bracket hooks

/** Starts one bracket match: the room hub relays moves, each phone still validates through its own engine. */
fun GameView.chessStartRoomMatch(mid: Int, whiteId: Int, blackId: Int, myWhite: Boolean, base: Int, inc: Int, nameW: String, nameB: String, link: ChessLink) {
    val s = chs
    s.net = link
    s.roomMid = mid; s.roomWhiteId = whiteId; s.roomBlackId = blackId; s.roomReported = false; s.lastSnapAt = 0L
    startMatch(2, if (myWhite) 0 else 1, base, inc, JSONObject().put("nameW", nameW).put("nameB", nameB))
    s.screen = "match"
    ui = "chess"
}

fun GameView.chessRemoteMsg(m: JSONObject) { if (ui == "chess" || chs.roomMid > 0) { try { lanOnMsg(m) } catch (e: Exception) {} } }

private fun GameView.chessRoomSync(st: JSONObject) {
    val s = chs
    if (!st.getBoolean("active")) return
    val now = SystemClock.uptimeMillis()
    if (st.getBoolean("finished") && !s.roomReported) {
        s.roomReported = true
        val res = st.getString("result")
        val w = when (res) { "1-0" -> s.roomWhiteId; "0-1" -> s.roomBlackId; else -> BMatch.DRAW }
        roomSend(JSONObject().put("t", "cres").put("mid", s.roomMid).put("w", w))
    }
    if (now - s.lastSnapAt > 600L || st.getBoolean("finished")) {
        s.lastSnapAt = now
        val arr = org.json.JSONArray(); val bd = st.getJSONArray("board"); for (i in 0 until bd.length()) arr.put(bd.getInt(i))
        val names = st.getJSONArray("names")
        val b = JSONObject().put("g", "chess").put("c", arr).put("w", 8).put("last", st.getString("last")).put("n", names.getString(0) + " vs " + names.getString(1))
            .put("score", st.getInt("ply") / 2 + 1)
        roomSend(JSONObject().put("t", "snap").put("b", b))
    }
}
