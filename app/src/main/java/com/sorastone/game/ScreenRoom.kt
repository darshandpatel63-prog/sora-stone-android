package com.sorastone.game

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.os.SystemClock
import android.text.InputFilter
import android.widget.EditText
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

// ============================================================================ state

val AERO_MODES = listOf("score" to "🏆 Score race", "distance" to "📏 Distance race", "coins" to "🪙 Coin race", "survival" to "💀 Friend survival (last alive)", "team" to "🤝 Team: A vs B (by join order)")
fun aeroModeLabel(m: String): String = AERO_MODES.firstOrNull { it.first == m }?.second?.drop(2)?.trim()?.substringBefore(" (") ?: "Score race"

val RUNNER_MODES = listOf("score" to "🏆 Score race", "distance" to "📏 Distance race", "sprint" to "⚡ Sprint 1000 m", "survival" to "💀 Survival (longest alive)", "team" to "🤝 Team: A vs B (by join order)")
private fun runnerModeName(m: String): String = RUNNER_MODES.firstOrNull { it.first == m }?.second?.substringAfter(' ')?.substringBefore(" (") ?: "Score race"
private fun GameView.scoreText(score: Long): String = if (room.game == "runner") RoomLogic.runnerValue(room.aeroMode, score) else score.toString()

val ROOM_GAMES = listOf("block" to "🧱 Block puzzle", "2048" to "🔢 2048", "nm" to "🧩 Number Merge", "chess" to "♟ Chess bracket", "aero" to "🐦 AeroFlock race",
    "ludo" to "🎲 Ludo", "isto" to "🐚 ISTO", "snl" to "🐍 Snakes & Ladders", "uno" to "🃏 Color Cards", "bottle" to "🍼 Bottle Flip race", "gravity" to "🌀 Gravity Flip race",
    "runner" to "🏃 Runner 3D race", "combat" to "⚔ Combat Arena", "gomoku" to "⭕ Five in a Row", "dots" to "🔲 Dots & Boxes", "memory" to "🧠 Memory Match", "checkers" to "⚫ Checkers", "mancala" to "🟤 Mancala", "sudoku" to "🔢 Sudoku race", "wordsearch" to "🔤 Word Search race", "carrom" to "🎯 Carrom", "hockey" to "🏒 Air Hockey", "pool" to "🎱 Pool / Snooker", "sumo" to "🤼 Sumo Arena", "sumocarrom" to "🔴 Sumo Carrom", "golf" to "⛳ Orbit Golf race")
/** Table-game modes offered in the room host screen (first = default). */
val TABLE_MODES = mapOf(
    "ludo" to listOf("classic" to "Classic", "quick" to "Quick", "power" to "Power"),
    "isto" to listOf("ashta" to "Ashta-style"),
    "snl" to listOf("classic" to "Classic", "power" to "Power"),
    "uno" to listOf("classic" to "Classic", "house" to "House rules"),
    "gomoku" to tbGridModes("gomoku"),
    "dots" to tbGridModes("dots"),
    "memory" to tbGridModes("memory"),
    "checkers" to tbGridModes("checkers"),
    "mancala" to tbGridModes("mancala"),
    "sudoku" to tbGridModes("sudoku"),
    "wordsearch" to tbGridModes("wordsearch"),
    "carrom" to tbGridModes("carrom").filter { it.first != "practice" },
    "hockey" to tbGridModes("hockey"),
    "pool" to tbGridModes("pool"),
    "sumo" to tbGridModes("sumo"),
    "sumocarrom" to tbGridModes("sumocarrom"),
    "golf" to tbGridModes("golf")
)
val ROOM_STAKE_C = listOf(0, 50, 100, 250, 500)
val ROOM_STAKE_D = listOf(0, 1, 2, 5, 10)
val ROOM_CHESS_TC = listOf(1, 3, 4, 5, 6, 7) // indexes into CH_TC (Bullet 1+0 … Rapid 10+5)

class BRow(val mid: Int, val a: Int, val b: Int, val w: Int, val started: Boolean)
val ROOM_DURS = listOf(3, 5, 10, 15)

class ChatMsg(val from: Int, val name: String, val text: String, val toAll: Boolean)

class FleetShip(val id: Int, var name: String, var x: Float, var y: Float, var z: Float, var yaw: Float, var pitch: Float, var planetId: String)

class RoomUi {
    var screen = "menu" // menu | host | join | lobby
    var role = 0 // 1 host, 2 guest
    var game = "block"
    var durMin = 5
    var name = ""
    var token = ""
    var entry = ""
    var ip = ""
    var msg = ""
    var votes: Map<String, Int> = emptyMap() // Combat Arena arena votes
    var myVote = ""
    var combatBots = false // default OFF for friends-only matches
    var combatLimitSec = 180 // 0 = no time limit
    var combatKillTarget = 0 // 0 = auto (or no kill limit when time > 0)
    val fleet = HashMap<Int, FleetShip>()
    var fleetTargetGame = ""
    var fleetBoarded = false
    var lastFleetSend = 0L
    var hub: RoomHub? = null
    var client: RoomClient? = null
    var joining = false
    var myId = 0
    var state = "idle" // lobby | playing | ended
    var players: List<RPlayer> = emptyList()
    var remMs = 0L
    var remAt = 0L
    var playing = false
    var myOver = false
    var leaving = false
    var lastScore = -1L
    var lastOver = false
    var lastReport = 0L
    var dash = false
    var tab = 0 // 0 score · 1 speed · 2 chat
    var confirmLeave = false
    val chat = ArrayList<ChatMsg>()
    var unread = 0
    val targets = HashSet<Int>()
    var allowSpec = true
    var setC = 0
    var setD = 0
    var stakeC = 0
    var stakeD = 0
    var stakeActive = false
    var preview: JSONObject? = null
    var peeking = false
    var rounds: List<List<BRow>> = emptyList()
    var champ = -1
    var roundDone = false
    var swapSel = -1
    var chTc = 1
    var chBase = 3
    var chInc = 0
    fun chessActive() = game == "chess" && active() && (state == "playing" || state == "ended")
    var joinWatch = false
    var offerWatch = false
    var startEp = 0
    var seatIds: List<Int> = emptyList()
    var tableUp = false
    var bgScore = 0L
    var bgOver = false
    var lastTableTick = 0L
    var tbTimer = 0 // host choice: seconds per turn in board games (0 = off)
    var liveTimer = 0 // timer of the running room match, same on every phone
    val tbSize = HashMap<String, Int>() // host choice: board size (mancala: seeds)
    var wordTheme = 0
    var wordLang = "gu"
    var spectator = false
    var watch = false
    var watchId = -1
    var picker = false
    var deadPrompt = false
    var life = 0 // 0 none · 1 asking · 2 allowed (watch ad) · 3 denied
    var lifeMsg = ""
    var lifeOk = false
    var seed = 1
    var aeroMode = "score" // score | distance | coins | survival | team
    var aeroRounds = 1
    var tourRound = 0
    var tourRounds = 1
    val tourPts = HashMap<Int, Int>()
    var lifeAd = false
    val asks = ArrayList<Pair<Int, String>>()
    var lastSnapAt = 0L
    var lastBreakPoll = 0L
    val snaps = HashMap<Int, JSONObject>()
    fun active() = hub != null || client != null
}

private fun GameView.rm(): RoomUi = room

fun GameView.roomGameUi(): String = when (room.game) { "2048" -> "g2048"; "nm" -> "nm"; "aero" -> "aero"; in TABLE_IDS -> "table"; "bottle" -> "bottle"; "gravity" -> "gravity"; "runner" -> "runner"; "combat" -> "combat"; else -> "play" }

/** Height of the live-ranking strip (drawn above every game screen while a room game is running). */
fun GameView.roomInset(): Float = if (room.playing && !room.watch && room.state != "idle" && (ui == "play" || ui == "g2048" || ui == "nm" || ui == "aero" || ui == "bottle" || ui == "gravity" || ui == "runner")) 34f * u else 0f

fun GameView.roomBlocking(): Boolean = (room.playing || room.spectator || room.chessActive()) && (room.asks.isNotEmpty() || room.dash || room.confirmLeave || room.picker || room.deadPrompt || (room.state == "ended" && room.game != "chess" && room.game != "combat" && !isTableGame(room.game)))

private fun GameView.wallet(): Pair<Long, Long> = game.state.getJSONObject("profile").let { it.getLong("coins") to it.getLong("diamonds") }

/** Takes the room stake out of the wallet (Rust re-checks). True when it is safely in escrow. */
private fun GameView.roomLockStake(): Boolean {
    val r = room
    if (r.stakeC == 0 && r.stakeD == 0) return true
    cmd("room_stake_lock", args("coins" to r.stakeC, "diamonds" to r.stakeD))
    val e = game.state.getJSONArray("roomEscrow")
    val ok = e.getLong(0) == r.stakeC.toLong() && e.getLong(1) == r.stakeD.toLong()
    r.stakeActive = ok
    if (ok) roomSend(JSONObject().put("t", "staked"))
    return ok
}

private fun GameView.roomEndStake(refund: Boolean) {
    val r = room
    if (!r.stakeActive) return
    r.stakeActive = false
    cmd(if (refund) "room_stake_refund" else "room_stake_forfeit")
}

fun stakeText(c: Int, d: Int): String = if (c == 0 && d == 0) "Free play" else listOfNotNull(if (c > 0) "$c 🪙" else null, if (d > 0) "$d 💎" else null).joinToString(" + ")

fun GameView.roomSend(m: JSONObject) { room.hub?.handle(0, m) ?: room.client?.send(m) }

fun GameView.chessBackToBracket() { ui = "room"; room.screen = "bracket"; room.watch = false }

// ============================================================================ commands

fun GameView.roomOpen() {
    val r = room
    if (r.name.isEmpty()) {
        r.name = try { context.getSharedPreferences("sora_stone_room_v1", Context.MODE_PRIVATE).getString("name", "") ?: "" } catch (e: Exception) { "" }
        if (r.name.isEmpty()) r.name = "Player" + (10 + (System.nanoTime() % 90).toInt().let { if (it < 0) -it else it })
    }
    ui = "room"
    if (!r.active()) { r.screen = "menu"; r.msg = "" }
}

private fun GameView.askText(title: String, initial: String, max: Int, cb: (String) -> Unit) {
    try {
        val et = EditText(context)
        et.setText(initial)
        et.setSingleLine(true)
        et.filters = arrayOf(InputFilter.LengthFilter(max))
        AlertDialog.Builder(context).setTitle(title).setView(et)
            .setPositiveButton("OK") { _, _ -> cb(et.text.toString()) }
            .setNegativeButton("Cancel", null).show()
    } catch (e: Exception) { notice = "Could not open the keyboard"; noticeAt = t }
}

private fun GameView.setName(n: String) {
    val clean = RoomLogic.cleanName(n)
    room.name = clean
    try { context.getSharedPreferences("sora_stone_room_v1", Context.MODE_PRIVATE).edit().putString("name", clean).apply() } catch (e: Exception) {}
    invalidate()
}

private fun GameView.startHost() {
    val r = room
    val ip = ChessNet.localIp()
    if (ip == null) { r.msg = "Not on a local network. Join a Wi-Fi or switch on a hotspot first."; return }
    r.ip = ip
    r.token = String.format("%04d", (System.nanoTime() % 10000L).toInt().let { if (it < 0) -it else it })
    // Combat Arena rooms: no bet (teams have no single winner)
    val combat = r.game == "combat"
    r.stakeC = if (combat) 0 else ROOM_STAKE_C[r.setC]; r.stakeD = if (combat) 0 else ROOM_STAKE_D[r.setD]
    val (wc, wd) = wallet()
    if (wc < r.stakeC || wd < r.stakeD) { r.msg = "You need ${stakeText(r.stakeC, r.stakeD)} for this stake (you have $wc 🪙 $wd 💎)."; return }
    val tbl0 = isTableGame(r.game)
    val hub = RoomHub(
        r.token,
        RoomSettings(
            r.game,
            if (r.game == "chess") 0 else if (tbl0) 120 else r.durMin,
            r.allowSpec,
            CH_TC[ROOM_CHESS_TC[r.chTc]].second,
            CH_TC[ROOM_CHESS_TC[r.chTc]].third,
            r.stakeC,
            r.stakeD,
            if (tbl0) tableSeatMax(r.game) else if (combat) 8 else 100,
            r.aeroMode,
            r.aeroRounds,
            r.combatBots,
            r.combatLimitSec,
            r.combatKillTarget
        ),
        r.name
    ) { m -> post { roomOnMsg(m) } }
    if (!hub.open()) { r.msg = "Could not open a room on this network (port busy). Wait a second and try again."; return }
    r.chBase = CH_TC[ROOM_CHESS_TC[r.chTc]].second; r.chInc = CH_TC[ROOM_CHESS_TC[r.chTc]].third; r.rounds = emptyList(); r.champ = -1; r.swapSel = -1
    r.startEp = 0; r.fleet.clear(); r.fleetTargetGame = ""; r.fleetBoarded = false
    r.hub = hub; r.role = 1; r.spectator = false; r.myId = 0; r.state = "lobby"; r.players = listOf(RPlayer(0, r.name)); r.screen = "lobby"; r.msg = ""
    r.chat.clear(); r.targets.clear(); r.unread = 0
    if (!roomLockStake()) { r.hub?.close(); r.hub = null; r.screen = "host"; r.msg = "Could not lock the stake." }
}

private fun GameView.joinRoom(peek: Boolean = true) {
    val r = room
    val ip = ChessNet.localIp()
    val octet = r.entry.take(3).toIntOrNull() ?: -1
    if (ip == null) { r.msg = "Not on a local network. Join the same Wi-Fi first."; return }
    if (octet !in 0..255 || r.entry.length != 7) { r.msg = "Invalid code."; return }
    r.msg = ""; r.joining = true
    val doPeek = peek && !r.joinWatch
    r.peeking = doPeek
    // Each client only talks to the UI while it is THE current client (stale callbacks of a closed peek are ignored).
    val ref = arrayOfNulls<RoomClient>(1)
    val cl = RoomClient({ m -> post { if (room.client === ref[0]) roomOnMsg(m) } }, { st -> post { if (room.client === ref[0]) roomOnState(st) } })
    ref[0] = cl
    r.client = cl; r.role = 2; r.offerWatch = false
    cl.join(ip.substringBeforeLast('.') + "." + octet, r.entry.substring(3), r.name, r.joinWatch, doPeek)
}

private fun GameView.roomOnState(st: String) {
    val r = room
    if (r.client == null) return
    r.joining = false
    if (st == "failed") { r.msg = "Could not connect. Check the code and that both phones share the same Wi-Fi."; roomCleanup(false) }
    else if (st == "lost") { r.msg = "Connection to the room was lost."; roomExitToMenu() }
    invalidate()
}

private fun GameView.roomOnMsg(m: JSONObject) {
    val r = room
    when (m.optString("t")) {
        "welcome" -> {
            r.myId = m.optInt("id"); r.game = m.optString("game", "block"); r.durMin = m.optInt("durMin", 5)
            r.joining = false; r.spectator = m.optBoolean("spec"); r.allowSpec = m.optBoolean("allowSpec", true)
            r.stakeC = m.optInt("sc"); r.stakeD = m.optInt("sd")
            r.chBase = m.optInt("cBase", 3); r.chInc = m.optInt("cInc", 0)
            r.aeroMode = m.optString("mode", "score"); r.aeroRounds = m.optInt("rounds", 1)
            r.combatBots = m.optBoolean("bots", false); r.combatLimitSec = m.optInt("cLimit", 180); r.combatKillTarget = m.optInt("cKill", 0)
            r.startEp = m.optInt("ep", 0)
            r.rounds = emptyList(); r.champ = -1; r.fleet.clear(); r.fleetTargetGame = ""; r.fleetBoarded = false
            r.screen = if (r.spectator) (if (r.game == "chess") "bracket" else "spectate") else "lobby"
            r.state = "lobby"; r.snaps.clear(); r.watchId = -1; r.watch = r.spectator; r.chat.clear(); r.targets.clear(); r.unread = 0
            if (!r.spectator && !roomLockStake()) { r.msg = "Not enough for the stake: " + stakeText(r.stakeC, r.stakeD); roomExitToMenu() }
            else if (!r.spectator && r.game == "combat") combatRoomHello()
        }
        "cfg" -> {
            val ng = m.optString("game", r.game)
            val changed = ng != r.game
            r.game = ng
            r.durMin = m.optInt("durMin", r.durMin)
            r.aeroMode = m.optString("mode", r.aeroMode)
            r.aeroRounds = m.optInt("rounds", r.aeroRounds)
            r.combatBots = m.optBoolean("bots", r.combatBots)
            r.combatLimitSec = m.optInt("cLimit", r.combatLimitSec)
            r.combatKillTarget = m.optInt("cKill", r.combatKillTarget)
            r.stakeC = m.optInt("sc", r.stakeC)
            r.stakeD = m.optInt("sd", r.stakeD)
            if (r.stakeC == 0 && r.stakeD == 0 && r.stakeActive) {
                roomEndStake(true)
                notice = tr("No bets in this game — stake refunded", "આ ગેમમાં શરત નથી — તમારી stake પાછી આવી")
                noticeAt = SystemClock.uptimeMillis()
            }
            r.fleetTargetGame = ""
            if (changed) {
                r.votes = emptyMap(); r.myVote = ""
                if (!r.spectator && r.game == "combat") combatRoomHello()
                val gn = ROOM_GAMES.firstOrNull { it.first == r.game }?.second ?: r.game
                notice = tr("Host switched game to ", "હોસ્ટે ગેમ બદલીને ") + gn
                noticeAt = SystemClock.uptimeMillis()
            }
        }
        "fps" -> {
            val arr = m.optJSONArray("p") ?: return
            for (i in 0 until arr.length()) {
                val e = arr.optJSONArray(i) ?: continue
                val id = e.optInt(0, -1)
                if (id < 0 || id == r.myId) continue
                val x = e.optDouble(1, 0.0).toFloat()
                val y = e.optDouble(2, 0.0).toFloat()
                val z = e.optDouble(3, 0.0).toFloat()
                val yaw = e.optDouble(4, 0.0).toFloat()
                val pitch = e.optDouble(5, 0.0).toFloat()
                val pl = e.optString(6, "")
                val nm = e.optString(7, "P$id")
                val old = r.fleet[id]
                if (old == null) r.fleet[id] = FleetShip(id, nm, x, y, z, yaw, pitch, pl)
                else { old.name = nm; old.x = x; old.y = y; old.z = z; old.yaw = yaw; old.pitch = pitch; old.planetId = pl }
            }
        }
        "fleet_go" -> {
            val tg = m.optString("game", r.game)
            r.game = tg
            r.fleetTargetGame = m.optString("pl", tg)
            if (ui == "space") {
                spaceFleetLaunchTo(r.fleetTargetGame)
            }
        }
        "info" -> {
            r.client?.close(); r.client = null; r.joining = false; r.peeking = false
            if (m.optInt("sc") == 0 && m.optInt("sd") == 0) { joinRoom(false) } else r.preview = m
        }
        "payout" -> if (r.stakeActive && m.optInt("winner", -1) == STAKE_DRAW) {
            roomEndStake(true)
            notice = "Draw — your stake is back"; noticeAt = SystemClock.uptimeMillis()
        } else if (r.stakeActive) {
            r.stakeActive = false
            if (m.optInt("winner", -1) == r.myId) cmd("room_stake_settle", args("coins" to m.optLong("c"), "diamonds" to m.optLong("d")))
            else { cmd("room_stake_forfeit"); notice = "You lost your stake"; noticeAt = SystemClock.uptimeMillis() }
        }
        "reject" -> { r.msg = m.optString("reason", "Rejected"); r.joining = false; r.offerWatch = r.msg.contains("already started") && !r.joinWatch; roomCleanup(false) }
        "closed" -> { if (r.role == 2) { roomEndStake(true); r.msg = "The host closed the room."; roomExitToMenu() } }
        "cv" -> combatRoomView(m)
        "votes" -> { val o = m.optJSONObject("v"); if (o != null) r.votes = o.keys().asSequence().map { it.toString() }.associateWith { o.optInt(it) } }
        "start" -> {
            val sg = m.optString("game", r.game).ifEmpty { r.game }
            r.game = sg
            r.aeroMode = m.optString("mode", r.aeroMode)
            r.combatBots = m.optBoolean("bots", r.combatBots)
            r.combatLimitSec = m.optInt("cLimit", r.combatLimitSec)
            r.combatKillTarget = m.optInt("cKill", r.combatKillTarget)
            r.startEp = m.optInt("ep", r.startEp)
            r.fleetTargetGame = ""
            space.fleetLaunching = false; space.autopilot = false
            exchangeOpen = false
            when {
                isTableGame(sg) -> runFade(sg.uppercase(), priority = true) { roomTableOnStart(m) }
                sg == "combat" -> { r.state = "playing"; runFade("COMBAT ARENA", priority = true) { combatRoomBegin(m) } }
                sg == "chess" -> { r.state = "playing"; r.remMs = m.optLong("remMs"); r.remAt = SystemClock.uptimeMillis(); r.seed = m.optInt("seed", 1); r.screen = "bracket"; ui = "room"; r.dash = false }
                else -> { r.state = "playing"; r.remMs = m.optLong("remMs"); r.remAt = SystemClock.uptimeMillis(); r.seed = m.optInt("seed", 1); if (!r.spectator) runFade(ROOM_GAMES.firstOrNull { it.first == sg }?.second ?: sg.uppercase(), priority = true) { roomBeginGame() } }
            }
        }
        "tact" -> if (r.hub != null && isTableGame(r.game)) {
            val from = m.optInt("from"); val seat = r.seatIds.indexOf(from)
            val a = m.optJSONObject("a")
            if (r.game == "sumo") {
                // a stick position, kept for the next frame
                if (seat in 1..7 && a != null) {
                    tbl.sumo.stick[seat * 2] = a.optDouble("x", 0.0).toFloat()
                    tbl.sumo.stick[seat * 2 + 1] = a.optDouble("y", 0.0).toFloat()
                    tbl.sumo.dashes[seat] = a.optInt("d")
                }
            } else if (r.game == "hockey") {
                // a finger position: kept for the next frame, no reply needed
                if (seat == 1 && a != null) {
                    tbl.hockey.aim[2] = a.optDouble("x").toFloat()
                    tbl.hockey.aim[3] = a.optDouble("y").toFloat()
                }
            } else if (seat < 0 || !tableHostApply(seat, m.optJSONObject("a") ?: JSONObject())) roomTableSendTo(from, null)
        }
        "need_view" -> if (r.hub != null && r.tableUp) roomTableSendTo(m.optInt("id"), null)
        "tview" -> if (isTableGame(r.game) && r.hub == null) {
            val v = m.optJSONObject("view")
            if (v != null) {
                if (!r.tableUp) { r.tableUp = true; r.playing = !r.spectator; val seat = r.seatIds.indexOf(r.myId); tableRoomStartClient(r.game, if (r.spectator) -1 else seat, v, null) }
                else tableRoomApplyView(v, m.optJSONArray("ev"))
            }
        }
        "bracket" -> {
            val a = m.getJSONArray("rounds"); val rs = ArrayList<List<BRow>>()
            for (i in 0 until a.length()) { val ra = a.getJSONArray(i); val row = ArrayList<BRow>(); for (k in 0 until ra.length()) { val o = ra.getJSONObject(k); row.add(BRow(o.getInt("m"), o.getInt("a"), o.getInt("b"), o.getInt("w"), o.getBoolean("s"))) }; rs.add(row) }
            r.rounds = rs; r.champ = m.optInt("champ", -1); r.roundDone = m.optBoolean("done")
            if (rs.isEmpty() && r.screen == "bracket" && r.state == "lobby") r.screen = if (r.spectator) "bracket" else "lobby"
        }
        "cmatch" -> if (r.game == "chess") {
            val opp = m.getInt("opp"); val white = m.getBoolean("white")
            r.watch = false; r.picker = false; r.dash = false; r.confirmLeave = false
            val link = object : ChessLink { override fun send(o: JSONObject) { roomSend(JSONObject().put("t", "cx").put("m", o)) }; override fun close() {} }
            val mn = m.getString("mn"); val on = m.getString("on")
            chessStartRoomMatch(m.getInt("mid"), if (white) r.myId else opp, if (white) opp else r.myId, white, m.getInt("base"), m.getInt("inc"), if (white) mn else on, if (white) on else mn, link)
        }
        "cx" -> { val inner = m.optJSONObject("m"); if (inner != null) chessRemoteMsg(inner) }
        "life_wait" -> { r.life = 1; r.lifeMsg = "Waiting for your friends (${m.optInt("n")})…" }
        "life_ok" -> { r.life = 2; r.lifeOk = true; r.deadPrompt = true; notice = "✅ A friend gave you a life!"; noticeAt = SystemClock.uptimeMillis() }
        "life_no" -> { r.life = 3; r.lifeMsg = "Not this time: " + m.optString("why"); r.deadPrompt = true }
        "life_ask" -> if (r.playing && !r.spectator && r.asks.none { it.first == m.optInt("rid") }) r.asks.add(m.optInt("rid") to m.optString("n"))
        "life_done" -> r.asks.removeAll { it.first == m.optInt("rid") }
        "aps" -> if (r.game == "runner") runnerGhosts(m) else aeroGhosts(m)
        "snap" -> { val b = m.optJSONObject("b"); if (b != null) r.snaps[m.optInt("id")] = b }
        "roster" -> if (m.optInt("ep") >= r.startEp) {
            val a = m.getJSONArray("players")
            val list = ArrayList<RPlayer>()
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val p = RPlayer(o.getInt("i"), o.getString("n"))
                p.score = o.getLong("s"); p.staked = o.optBoolean("k"); p.over = o.getBoolean("o"); p.playMs = o.getLong("ms"); p.connected = o.optBoolean("c", true)
                list.add(p)
            }
            r.players = list
            if (m.has("game")) r.game = m.optString("game", r.game)
            if (m.has("mode")) r.aeroMode = m.optString("mode", r.aeroMode)
            if (m.has("durMin")) r.durMin = m.optInt("durMin", r.durMin)
            if (m.has("bots")) r.combatBots = m.optBoolean("bots", r.combatBots)
            if (m.has("cLimit")) r.combatLimitSec = m.optInt("cLimit", r.combatLimitSec)
            if (m.has("cKill")) r.combatKillTarget = m.optInt("cKill", r.combatKillTarget)
            val st = m.getString("state")
            r.tourRound = m.optInt("tr"); r.tourRounds = m.optInt("trs", 1)
            r.tourPts.clear(); m.optJSONArray("tp")?.let { ta -> for (k in 0 until ta.length()) { val e = ta.getJSONArray(k); r.tourPts[e.getInt(0)] = e.getInt(1) } }
            r.remMs = m.getLong("remMs"); r.remAt = SystemClock.uptimeMillis()
            if (st == "lobby" && isTableGame(r.game) && r.tableUp) { r.tableUp = false; if (r.hub != null) xcmd("tb_drop", args("slot" to "room")) }
            if (st == "lobby" && r.spectator && ui == "table") { ui = "room"; r.screen = "spectate"; r.tableUp = false }
            if (st == "lobby" && r.spectator && ui == "combat") { combatRoomClose(); ui = "room"; r.screen = "spectate" }
            if (st == "lobby" && r.playing) { combatRoomClose(); r.playing = false; r.dash = false; r.myOver = false; r.deadPrompt = false; r.watch = false; r.picker = false; r.state = "lobby"; r.screen = "lobby"; leaveGameUi(); ui = "room"; r.snaps.clear() }
            if (st == "lobby" && !r.spectator && !r.stakeActive && (r.stakeC > 0 || r.stakeD > 0) && r.state != "idle") { if (!roomLockStake()) { r.msg = "Not enough to stake again."; roomExitToMenu() } }
            if (r.game == "chess" && st == "lobby" && r.screen == "bracket" && !r.spectator) { r.screen = "lobby"; r.rounds = emptyList(); r.champ = -1 }
            if (r.watch && r.state != "idle" && r.game != "chess" && r.game != "combat") roomAutoWatch()
            r.state = st
            if (r.playing && st == "playing") roomReport(false)
        }
        "chat" -> {
            val to = m.optJSONArray("to")
            r.chat.add(ChatMsg(m.optInt("from"), m.optString("n"), m.optString("text"), to == null || to.length() == 0))
            if (r.chat.size > 200) r.chat.removeAt(0)
            if (!(r.playing && r.dash && r.tab == 2) && !(ui == "room" && r.screen == "lobby")) r.unread++
        }
    }
    invalidate()
}

private fun GameView.leaveGameUi() {
    r_leaving { cmd("goto_title") }
}

private fun GameView.r_leaving(block: () -> Unit) { room.leaving = true; try { block() } finally { room.leaving = false } }

private fun GameView.roomBeginGame() {
    val r = room
    r.playing = true; r.myOver = false; r.watch = false; r.deadPrompt = false; r.picker = false; r.snaps.clear(); r.dash = false; r.confirmLeave = false; r.lastScore = -1L; r.lastOver = false; r.lastReport = 0L
    when (r.game) {
        "block" -> { r_leaving { cmd("new_run", args("mode" to "zen")) }; ui = "play" }
        "2048" -> { g2048.reset(); r_leaving { cmd("2048_open"); cmd("2048_new") }; ui = "g2048" }
        "nm" -> { nm.reset(); r_leaving { cmd("nm_open"); cmd("nm_new") }; ui = "nm" }
        "aero" -> { r_leaving { aeroStartRoom(r.seed) }; ui = "aero" }
        "bottle" -> { r.bgScore = 0L; r.bgOver = false; r_leaving { bottleRoomStart(r.seed.toLong()) }; ui = "bottle" }
        "gravity" -> { r.bgScore = 0L; r.bgOver = false; r_leaving { gravRoomStart(r.seed.toLong()) }; ui = "gravity" }
        "runner" -> { r.bgScore = 0L; r.bgOver = false; r_leaving { runnerRoomStart(r.seed.toLong()) }; ui = "runner" }
        else -> {
            r.playing = false; r.screen = "lobby"; ui = "room"
            notice = "Unknown room game: ${r.game}"; noticeAt = SystemClock.uptimeMillis()
            return
        }
    }
    roomReport(true)
}

private fun GameView.roomLocal(): Pair<Long, Boolean> = when (room.game) {
    "2048" -> game.state.getJSONObject("g2048").let { it.getLong("score") to it.getBoolean("over") }
    "nm" -> game.state.getJSONObject("nm").let { it.getLong("score") to it.getBoolean("over") }
    "aero" -> aeroRoomLocal()
    "bottle", "gravity", "runner" -> room.bgScore to room.bgOver
    else -> (run?.score ?: 0L) to (uiScreen == "gameover" || run?.reviveOffer == true)
}

/** Sends my score to the host (throttled). Called after every game command and on each roster tick. */
fun GameView.roomReport(force: Boolean) {
    val r = room
    if (!r.playing || r.state != "playing" || r.myOver || r.game == "combat" || isTableGame(r.game)) return
    val (score, over) = roomLocal()
    val now = SystemClock.uptimeMillis()
    if (!force && score == r.lastScore && over == r.lastOver && now - r.lastReport < 1500L) return
    if (!force && r.game == "aero" && !over && now - r.lastReport < 700L) return
    r.lastScore = score; r.lastOver = over; r.lastReport = now
    val m = JSONObject().put("t", "score").put("score", score).put("over", over)
    r.hub?.handle(0, m) ?: r.client?.send(m)
    if (over) { r.myOver = true; r.deadPrompt = r.game != "bottle" && r.game != "gravity" && r.game != "runner" }
    if (over || now - r.lastSnapAt > 700L) { r.lastSnapAt = now; val sn = JSONObject().put("t", "snap").put("b", roomSnap()); r.hub?.handle(0, sn) ?: r.client?.send(sn) }
}

/** Compact picture of my board for spectators. */
private fun GameView.roomSnap(): JSONObject {
    val r = room
    val o = JSONObject().put("g", r.game)
    when (r.game) {
        "2048" -> game.state.getJSONObject("g2048").let { st ->
            val a = st.getJSONArray("board"); val arr = org.json.JSONArray(); for (i in 0 until a.length()) arr.put(a.getInt(i))
            o.put("c", arr).put("score", st.getLong("score")).put("w", Math.round(Math.sqrt(a.length().toDouble())).toInt())
        }
        "nm" -> game.state.getJSONObject("nm").let { st ->
            val a = st.getJSONArray("board"); val l = st.getJSONArray("labels"); val arr = org.json.JSONArray(); val lab = org.json.JSONArray()
            for (i in 0 until a.length()) { arr.put(a.getLong(i)); lab.put(l.getString(i)) }
            o.put("c", arr).put("l", lab).put("score", st.getString("scoreLabel")).put("w", st.getInt("cols"))
        }
        "runner" -> { o.put("c", org.json.JSONArray()).put("score", r.bgScore).put("d", rn.v?.optInt("d") ?: 0) }
        "aero" -> { o.put("c", org.json.JSONArray()).put("score", aeroRoomLocal().first).put("y", aero.v?.optDouble("y") ?: 50.0).put("d", aero.v?.optInt("dist") ?: 0) }
        else -> {
            val arr = org.json.JSONArray(); val b = run?.board; if (b != null) for (v in b) arr.put(v)
            o.put("c", arr).put("score", run?.score ?: 0L).put("w", 9)
        }
    }
    return o
}

private fun GameView.roomLifeUsed() {
    val r = room
    r.life = 0; r.lifeOk = false; r.lifeAd = false; r.myOver = false; r.deadPrompt = false; r.watch = false; r.picker = false
    r.lastOver = false; r.lastScore = -1L
    val m = JSONObject().put("t", "life_used")
    r.hub?.handle(0, m) ?: r.client?.send(m)
    ui = roomGameUi()
    roomReport(true)
}

private fun GameView.roomAskLife() {
    val r = room
    if (r.game == "aero" && aero.v?.optBoolean("revived") == true) { notice = "One revive per player per match"; noticeAt = SystemClock.uptimeMillis(); return }
    r.life = 1; r.lifeMsg = "Asking your friends…"
    val m = JSONObject().put("t", "life_req")
    r.hub?.handle(0, m) ?: r.client?.send(m)
}

private fun GameView.roomStartLifeAd() {
    val r = room
    r.lifeAd = true; r.deadPrompt = false
    when (r.game) {
        "2048" -> cmd("2048_revive")
        "nm" -> cmd("nm_life")
        "aero" -> cmd("af_revive")
        else -> cmd("request_ad", args("purpose" to "revive"))
    }
}

private fun GameView.roomAutoWatch() {
    val r = room
    val ranked = RoomLogic.byScore(r.players.filter { it.id != r.myId || r.spectator.not() })
    if (ranked.isEmpty()) return
    if (r.watchId < 0 || r.players.none { it.id == r.watchId && it.connected }) roomWatch(ranked.first().id)
}

private fun GameView.roomWatch(id: Int) {
    val r = room
    r.watchId = id
    val m = JSONObject().put("t", "watch").put("id", id)
    r.hub?.handle(0, m) ?: r.client?.send(m)
}

fun GameView.roomAfterCmd() {
    val r = room
    if (!r.playing) return
    if (r.life == 2 && r.lifeAd && !roomLocal().second) roomLifeUsed()
    roomReport(false)
}

private fun GameView.roomCleanup(toMenu: Boolean) {
    val r = room
    combatRoomClose()
    roomEndStake(r.state == "lobby" || r.state == "idle")
    try { r.hub?.close() } catch (e: Exception) {}
    try { r.client?.close() } catch (e: Exception) {}
    r.hub = null; r.client = null; r.playing = false; r.state = "idle"; r.dash = false; r.confirmLeave = false; r.joining = false; r.myOver = false
    r.votes = emptyMap(); r.myVote = ""
    r.players = emptyList(); r.role = 0; r.spectator = false; r.watch = false; r.watchId = -1; r.picker = false; r.deadPrompt = false; r.snaps.clear(); r.life = 0; r.lifeOk = false; r.lifeAd = false; r.asks.clear(); r.rounds = emptyList(); r.champ = -1
    r.startEp = 0; r.peeking = false; r.offerWatch = false; r.joinWatch = false; r.preview = null
    r.tableUp = false; r.seatIds = emptyList(); r.bgScore = 0L; r.bgOver = false
    r.tourRound = 0; r.tourRounds = 1; r.tourPts.clear(); r.seed = 1
    r.stakeActive = false; r.stakeC = 0; r.stakeD = 0
    r.lastScore = -1L; r.lastOver = false; r.lastReport = 0L
    r.fleet.clear(); r.fleetTargetGame = ""; r.fleetBoarded = false
    if (chs.roomMid > 0) { chs.roomMid = 0; chs.net = null; cmd("chess_menu", args("end" to true)) }
    if (toMenu) r.screen = "menu"
}

/** Host: switch the room's selected game even after friends have joined. */
fun GameView.roomSwitchGameDialog() {
    val r = room
    val hub = r.hub ?: return
    if (hub.state != "lobby") return
    val labels = ROOM_GAMES.map { it.second }.toTypedArray()
    try {
        AlertDialog.Builder(context)
            .setTitle(tr("Switch Room Game", "રૂમની ગેમ બદલો"))
            .setItems(labels) { _, i ->
                val ng = ROOM_GAMES[i].first
                val seats = if (isTableGame(ng)) tableSeatMax(ng) else if (ng == "combat") 8 else 100
                val here = r.players.count { it.connected }
                if (here > seats) {
                    notice = tr("Too many players for this game (max $seats)", "આ ગેમ માટે ખેલાડી વધારે છે (વધુમાં વધુ $seats)")
                    noticeAt = SystemClock.uptimeMillis()
                    invalidate()
                    return@setItems
                }
                val nm = if (isTableGame(ng)) TABLE_MODES[ng]!!.first().first else if (ng == "combat") "tdm" else "score"
                hub.switchGame(ng, nm, r.durMin, r.combatBots, r.combatLimitSec, r.combatKillTarget)
                if (ng == "combat") combatRoomHello()
                invalidate()
            }
            .setNegativeButton(tr("Cancel", "રદ કરો"), null)
            .show()
    } catch (_: Exception) {}
}

/** Launch the currently selected room game from either the Lobby OR the 3D Space Fleet! */
fun GameView.roomHostLaunchNow() {
    val r = room
    val hub = r.hub ?: return
    if (hub.state != "lobby") return
    val connected = r.players.count { it.connected }
    when {
        r.game == "chess" -> if (connected >= 2) hub.chessStartRound() else { notice = tr("Need at least 2 players", "ઓછામાં ઓછા 2 ખેલાડી જોઈએ"); noticeAt = t }
        isTableGame(r.game) -> roomStartTable()
        r.game == "combat" -> if (connected >= 2) combatRoomStart() else { notice = tr("Need at least 2 players", "ઓછામાં ઓછા 2 ખેલાડી જોઈએ"); noticeAt = t }
        else -> hub.start()
    }
}

private fun GameView.roomExitToMenu() {
    val wasPlaying = room.playing
    roomCleanup(true)
    if (wasPlaying) leaveGameUi()
    ui = "room"
    invalidate()
}

fun GameView.roomLeave() {
    val r = room
    r.client?.send(JSONObject().put("t", "leave"))
    roomCleanup(true)
    r_leaving { cmd("goto_title"); cmd("room_break") }
    goHome()
}

/** Back button. Returns true when consumed. */
fun GameView.roomBack(): Boolean {
    val r = room
    if (r.game == "chess" && ui == "room" && r.screen == "spectate") { r.screen = "bracket"; r.watch = false; r.picker = false; return true }
    if (r.playing || r.spectator || (ui == "room" && r.chessActive())) {
        when {
            r.picker -> r.picker = false
            r.deadPrompt -> r.deadPrompt = false
            r.dash -> r.dash = false
            r.confirmLeave -> r.confirmLeave = false
            r.state == "ended" -> {}
            else -> r.confirmLeave = true
        }
        return true
    }
    if (ui != "room") return false
    when (r.screen) {
        "menu" -> goHome()
        "lobby" -> { r.client?.send(JSONObject().put("t", "leave")); roomCleanup(true) }
        else -> { r.screen = "menu"; r.msg = "" }
    }
    return true
}

fun GameView.roomStripTap() { room.dash = true; room.unread = 0 }

/** Called at the start of each frame: keeps a room player inside the room game screen. */
fun GameView.roomEnforce() {
    val r = room
    roomTableTick()
    if (r.playing && r.watch && ui != "room") ui = "room"
    else if (r.playing && !r.watch && ui != roomGameUi()) { ui = roomGameUi(); if (r.state != "ended") r.confirmLeave = true }
}

// ============================================================================ pages

private fun short(n: Long): String = when {
    n >= 10_000_000L -> "${n / 1_000_000}M"
    n >= 10_000L -> "${n / 1000}k"
    else -> n.toString()
}

private fun GameView.remainingMs(): Long = max(0L, room.remMs - (SystemClock.uptimeMillis() - room.remAt))
private fun clockText(ms: Long): String { val s = (ms + 999) / 1000; return String.format("%d:%02d", s / 60, s % 60) }

private fun GameView.rHeader(c: Canvas, title: String) {
    drawBackdrop(c)
    val back = RectF(10f * u, 10f * u, 54f * u, 54f * u)
    fillRR(c, back, 14f * u, SpaceColors.CARD); strokeRR(c, back, 14f * u, SpaceColors.BORDER, 1.2f * u)
    textC(c, "‹", back.centerX(), back.centerY() - 2f * u, 30f * u, SpaceColors.TEXT, true)
    addHit(back) { roomBack() }
    textL(c, title, 66f * u, 32f * u, 21f * u, SpaceColors.TEXT, true)
}

private fun GameView.rChip(c: Canvas, r: RectF, label: String, on: Boolean, tap: () -> Unit) {
    fillRR(c, r, r.height() / 2.6f, if (on) SpaceColors.CYAN else SpaceColors.CARD)
    strokeRR(c, r, r.height() / 2.6f, if (on) SpaceColors.CYAN else SpaceColors.BORDER_SOFT, 1.2f * u)
    textC(c, label, r.centerX(), r.centerY(), fit(label, 12.5f * u, r.width() - 8f * u, true), if (on) SpaceColors.GOLD_DARK else SpaceColors.TEXT, true)
    addHit(r, tap)
}

fun GameView.drawRoom(c: Canvas) {
    val th = theme
    val r = room
    hits.clear()
    val cx = w / 2f
    val bw = min(w - 40f * u, 340f * u)
    when (r.screen) {
        "menu" -> {
            rHeader(c, tr("👥  Play with friends", "👥  મિત્રો સાથે રમો"))
            var y = 84f * u
            val nr = RectF(cx - bw / 2f, y, cx + bw / 2f, y + 54f * u)
            fillRR(c, nr, 16f * u, SpaceColors.CARD); strokeRR(c, nr, 16f * u, SpaceColors.BORDER, 1.2f * u)
            textL(c, tr("YOUR NAME", "તમારું નામ"), nr.left + 14f * u, nr.centerY() - 10f * u, 10.5f * u, SpaceColors.MUTED, true)
            textL(c, r.name, nr.left + 14f * u, nr.centerY() + 10f * u, 16.5f * u, SpaceColors.TEXT, true)
            textR(c, "✎", nr.right - 14f * u, nr.centerY(), 18f * u, SpaceColors.CYAN, true)
            addHit(nr) { askText(tr("Your name", "તમારું નામ"), r.name, 14) { setName(it) } }
            y += 70f * u
            button(c, RectF(cx - bw / 2f, y, cx + bw / 2f, y + 56f * u), tr("🏠  Create a room", "🏠  રૂમ બનાવો"), SpaceColors.GOLD, SpaceColors.GOLD_DARK, true, 17f * u) { r.screen = "host"; r.msg = "" }
            y += 68f * u
            button(c, RectF(cx - bw / 2f, y, cx + bw / 2f, y + 56f * u), tr("🔑  Join a room", "🔑  રૂમમાં જોડાઓ"), SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 17f * u) { r.screen = "join"; r.entry = ""; r.msg = ""; r.joinWatch = false; r.offerWatch = false }
            y += 66f * u
            val watchBtn = RectF(cx - bw / 2f, y, cx + bw / 2f, y + 48f * u)
            button(c, watchBtn, tr("👀  Watch a room (spectator)", "👀  રૂમ જુઓ (પ્રેક્ષક)"), SpaceColors.CARD, SpaceColors.TEXT, true, 15f * u) { r.screen = "join"; r.entry = ""; r.msg = ""; r.joinWatch = true; r.offerWatch = false }
            strokeRR(c, watchBtn, watchBtn.height() / 2.2f, SpaceColors.BORDER, 1.2f * u)
            y += 68f * u
            val notes = listOf(
                tr("Same Wi-Fi or hotspot — no internet play, no account.", "એક જ Wi-Fi અથવા હોટસ્પોટ — ઇન્ટરનેટ વગર રમો."),
                tr("In the lobby, launch 3D Space Fleet to fly with friends!", "લોબીમાં 3D સ્પેસ ફ્લીટ શરૂ કરીને મિત્રો સાથે ઉડો!"),
                tr("Host pilots the Flagship & can switch games anytime.", "હોસ્ટ મેઇન ફ્લેગશિપ ચલાવે છે અને ગમે ત્યારે ગેમ બદલી શકે છે."),
                tr("Spectators can join any time with the same code.", "પ્રેક્ષકો એ જ કોડથી ગમે ત્યારે જોઈ શકે છે.")
            )
            for (n in notes) { textC(c, ellipsize(n, 11.5f * u, w - 30f * u), cx, y, 11.5f * u, SpaceColors.MUTED); y += 21f * u }
            if (r.msg.isNotEmpty()) textC(c, ellipsize(r.msg, 12f * u, w - 24f * u), cx, y + 14f * u, 12f * u, SpaceColors.CORAL, true)
        }
        "host" -> {
            rHeader(c, tr("🏠  Create a room", "🏠  રૂમ બનાવો"))
            val hvp = RectF(0f, 66f * u, w, h)
            val estH = (if (r.game == "aero") 1540f else if (r.game == "combat") 1460f else 1220f) + (ROOM_GAMES.size - 13) * 46f + (if (r.game == "wordsearch") 240f else if (r.game in TB_GRID) 130f else 0f)
            beginScroll(c, "roomhost", hvp, hvp.top + estH * u)
            var y = 84f * u
            textL(c, tr("GAME", "ગેમ"), 24f * u, y, 11.5f * u, SpaceColors.CYAN, true); y += 14f * u
            for ((i, g) in ROOM_GAMES.withIndex()) { rChip(c, RectF(cx - bw / 2f, y + i * 46f * u, cx + bw / 2f, y + i * 46f * u + 40f * u), g.second, r.game == g.first) { r.game = g.first; r.aeroMode = if (isTableGame(g.first)) TABLE_MODES[g.first]!!.first().first else if (g.first == "combat") "tdm" else "score" } }
            y += ROOM_GAMES.size * 46f * u + 8f * u
            if (r.game == "chess") {
                textL(c, "CLOCK", 24f * u, y, 11.5f * u, SpaceColors.CYAN, true); y += 14f * u
                val cw3 = (bw - 2f * 8f * u) / 3f
                for ((i, ix) in ROOM_CHESS_TC.withIndex()) rChip(c, RectF(cx - bw / 2f + (i % 3) * (cw3 + 8f * u), y + (i / 3) * 44f * u, cx - bw / 2f + (i % 3) * (cw3 + 8f * u) + cw3, y + (i / 3) * 44f * u + 38f * u), CH_TC[ix].first, r.chTc == i) { r.chTc = i }
                y += 92f * u
            } else if (isTableGame(r.game)) {
                val modes = TABLE_MODES[r.game] ?: emptyList()
                textL(c, "RULES  ·  max ${tableSeatMax(r.game)} players", 24f * u, y, 11.5f * u, SpaceColors.CYAN, true); y += 14f * u
                val mw = (bw - (modes.size - 1) * 8f * u) / modes.size
                for ((i, mo) in modes.withIndex()) rChip(c, RectF(cx - bw / 2f + i * (mw + 8f * u), y, cx - bw / 2f + i * (mw + 8f * u) + mw, y + 40f * u), mo.second, r.aeroMode == mo.first) { r.aeroMode = mo.first }
                y += 52f * u
                if (r.game in TB_GRID) {
                    fun row(title: String, opts: List<Pair<Int, String>>, sel: Int, pick: (Int) -> Unit) {
                        textL(c, title, 24f * u, y, 11.5f * u, SpaceColors.CYAN, true); y += 14f * u
                        val ow = (bw - (opts.size - 1) * 8f * u) / opts.size
                        for ((i, o) in opts.withIndex()) rChip(c, RectF(cx - bw / 2f + i * (ow + 8f * u), y, cx - bw / 2f + i * (ow + 8f * u) + ow, y + 38f * u), o.second, sel == o.first) { pick(o.first) }
                        y += 50f * u
                    }
                    val g = r.game
                    val sizes = when (g) {
                        "gomoku" -> listOf(9, 13, 15).map { it to "${it}×$it" }
                        "dots" -> (4..7).map { it to "${it}×$it" }
                        "memory" -> listOf(4, 6, 8).map { it to "${it}×$it" }
                        "mancala" -> (3..6).map { it to "$it" }
                        "sudoku" -> listOf(4, 6, 9).map { it to "${it}×$it" }
                        "wordsearch" -> listOf(8, 10, 12, 14).map { it to "${it}×$it" }
                        "carrom" -> listOf(1, 3, 5).map { it to "$it" }
                        "golf" -> listOf(3, 9, 18).map { it to "$it" }
                        "sumocarrom" -> listOf(4, 6, 9).map { it to "$it" }
                        "pool" -> listOf(1, 3, 5).map { it to "$it" }
                        "hockey" -> listOf(5, 7, 11).map { it to "$it" }
                        "sumo" -> listOf(2, 4, 6, 8).map { it to "$it" }
                        else -> emptyList() // checkers: the rules chips above already pick 8×8 or 10×10
                    }
                    if (sizes.isNotEmpty()) row(if (g == "sumo") tr("WRESTLERS (bots fill empty places)", "કુલ પહેલવાન (ખાલી જગ્યાએ bot)") else if (g == "hockey") tr("GOALS TO WIN", "કેટલા ગોલ") else if (g == "golf") tr("HOLES", "કેટલા hole") else if (g == "sumocarrom") tr("COINS EACH", "દરેકની ગોટી") else if (g == "carrom") tr("BOARDS TO WIN", "કેટલા board જીતવા") else if (g == "pool") tr("BEST OF (FRAMES)", "કેટલી frame (best of)") else if (g == "mancala") tr("SEEDS IN EACH PIT", "દરેક ખાડામાં દાણા") else tr("BOARD SIZE", "બોર્ડનું માપ"), sizes, roomTableSize(g, r.aeroMode)) { r.tbSize[g] = it }
                    if (g == "wordsearch") {
                        row(tr("LANGUAGE", "ભાષા"), listOf(0 to "ગુજરાતી", 1 to "English"), if (r.wordLang == "en") 1 else 0) { r.wordLang = if (it == 1) "en" else "gu" }
                        row(tr("WORDS ABOUT", "શબ્દોનો વિષય"), WORD_THEMES.mapIndexed { i, s -> i to s }, r.wordTheme) { r.wordTheme = it }
                    }
                    // the puzzle races have no turns
                    if (g != "sudoku" && g != "wordsearch" && g != "sumo" && g != "hockey" && g != "golf") row(tr("TURN TIMER", "ચાલ માટે સમય"), listOf(0 to "Off", 10 to "10 s", 20 to "20 s", 30 to "30 s"), r.tbTimer) { r.tbTimer = it }
                }
            } else if (r.game == "combat") {
                textL(c, tr("MODE  ·  2 to 8 players", "મોડ  ·  2 થી 8 ખેલાડી"), 24f * u, y, 11.5f * u, SpaceColors.CYAN, true); y += 14f * u
                for ((i, mo) in listOf("tdm" to "⚔ Friends vs friends (teams)", "coop" to "🤝 All friends vs bots", "ffa" to "🔥 Free for all").withIndex()) rChip(c, RectF(cx - bw / 2f, y + i * 44f * u, cx + bw / 2f, y + i * 44f * u + 38f * u), mo.second, r.aeroMode == mo.first) { r.aeroMode = mo.first; if (mo.first == "coop") r.combatBots = true }
                y += 3 * 44f * u + 10f * u
                textL(c, tr("BOTS", "બોટ્સ"), 24f * u, y, 11.5f * u, SpaceColors.CYAN, true); y += 14f * u
                val bh = (bw - 8f * u) / 2f
                rChip(c, RectF(cx - bw / 2f, y, cx - bw / 2f + bh, y + 38f * u), tr("Friends only (No bots)", "ફક્ત મિત્રો (બોટ્સ બંધ)"), !r.combatBots) { if (r.aeroMode != "coop") r.combatBots = false }
                rChip(c, RectF(cx + 4f * u, y, cx + bw / 2f, y + 38f * u), tr("Fill with bots", "બોટ્સ ઉમેરો"), r.combatBots) { r.combatBots = true }
                y += 48f * u
                textL(c, tr("MATCH TIME LIMIT", "મેચ સમય મર્યાદા"), 24f * u, y, 11.5f * u, SpaceColors.CYAN, true); y += 14f * u
                val tOpts = listOf(60 to "1m", 120 to "2m", 180 to "3m", 300 to "5m", 600 to "10m", 0 to "None")
                val tw6 = (bw - 5f * 5f * u) / 6f
                for ((i, opt) in tOpts.withIndex()) rChip(c, RectF(cx - bw / 2f + i * (tw6 + 5f * u), y, cx - bw / 2f + i * (tw6 + 5f * u) + tw6, y + 36f * u), opt.second, r.combatLimitSec == opt.first) { r.combatLimitSec = opt.first }
                y += 46f * u
                textL(c, tr("KILL LIMIT (OPTIONAL)", "કિલ લિમિટ (વૈકલ્પિક)"), 24f * u, y, 11.5f * u, SpaceColors.CYAN, true); y += 14f * u
                val kOpts = listOf(0 to "Auto", 5 to "5", 10 to "10", 15 to "15", 20 to "20", 30 to "30")
                for ((i, opt) in kOpts.withIndex()) rChip(c, RectF(cx - bw / 2f + i * (tw6 + 5f * u), y, cx - bw / 2f + i * (tw6 + 5f * u) + tw6, y + 36f * u), opt.second, r.combatKillTarget == opt.first) { r.combatKillTarget = opt.first }
                y += 48f * u
                val cs = csave()
                val maps = ccat()?.optJSONArray("maps")
                if (cs != null && maps != null && maps.length() > 0) {
                    val at = (0 until maps.length()).firstOrNull { maps.getJSONObject(it).optString("id") == cs.optString("map") } ?: 0
                    val level = cs.optInt("difficulty").coerceIn(0, 2)
                    rChip(c, RectF(cx - bw / 2f, y, cx + bw / 2f, y + 40f * u), "🗺 Arena: ${maps.getJSONObject(at).optString("name")}  (tap to change)", false) { xcmd("cb_settings", args("map" to maps.getJSONObject((at + 1) % maps.length()).optString("id"))) }
                    y += 46f * u
                    rChip(c, RectF(cx - bw / 2f, y, cx + bw / 2f, y + 40f * u), "🤖 Bot level: ${listOf("Easy", "Normal", "Hard")[level]}  (tap to change)", false) { xcmd("cb_settings", args("difficulty" to (level + 1) % 3)) }
                    y += 50f * u
                }
            } else {
                textL(c, "ROOM TIME", 24f * u, y, 11.5f * u, SpaceColors.CYAN, true); y += 14f * u
                val cw = (bw - 3f * 8f * u) / 4f
                for ((i, d) in ROOM_DURS.withIndex()) rChip(c, RectF(cx - bw / 2f + i * (cw + 8f * u), y, cx - bw / 2f + i * (cw + 8f * u) + cw, y + 40f * u), "$d min", r.durMin == d) { r.durMin = d }
                y += 52f * u
            }
            if (r.game == "aero") {
                textL(c, "MODE", 24f * u, y, 11.5f * u, SpaceColors.CYAN, true); y += 14f * u
                for ((i, mo) in AERO_MODES.withIndex()) rChip(c, RectF(cx - bw / 2f, y + i * 44f * u, cx + bw / 2f, y + i * 44f * u + 38f * u), mo.second, r.aeroMode == mo.first) { r.aeroMode = mo.first }
                y += AERO_MODES.size * 44f * u + 6f * u
                textL(c, "ROUNDS (more than 1 = tournament, no revives)", 24f * u, y, 11.5f * u, SpaceColors.CYAN, true); y += 14f * u
                val rw3 = (bw - 2f * 8f * u) / 3f
                for ((i, n) in intArrayOf(1, 3, 5).withIndex()) rChip(c, RectF(cx - bw / 2f + i * (rw3 + 8f * u), y, cx - bw / 2f + i * (rw3 + 8f * u) + rw3, y + 38f * u), if (n == 1) "1 round" else "$n rounds", r.aeroRounds == n) { r.aeroRounds = n }
                y += 52f * u
            }
            if (r.game == "runner") {
                textL(c, "MODE", 24f * u, y, 11.5f * u, SpaceColors.CYAN, true); y += 14f * u
                for ((i, mo) in RUNNER_MODES.withIndex()) rChip(c, RectF(cx - bw / 2f, y + i * 44f * u, cx + bw / 2f, y + i * 44f * u + 38f * u), mo.second, r.aeroMode == mo.first) { r.aeroMode = mo.first }
                y += RUNNER_MODES.size * 44f * u + 8f * u
            }
            rChip(c, RectF(cx - bw / 2f, y, cx + bw / 2f, y + 40f * u), if (r.allowSpec) "👀 Spectators: allowed" else "👀 Spectators: not allowed", r.allowSpec) { r.allowSpec = !r.allowSpec }
            y += 54f * u
            if (r.game != "combat") {
                textL(c, "BET — winner takes the pot", 24f * u, y, 11.5f * u, SpaceColors.CYAN, true); y += 14f * u
                val sw5 = (bw - 4f * 6f * u) / 5f
                for ((i, v) in ROOM_STAKE_C.withIndex()) rChip(c, RectF(cx - bw / 2f + i * (sw5 + 6f * u), y, cx - bw / 2f + i * (sw5 + 6f * u) + sw5, y + 36f * u), if (v == 0) "Free" else "$v🪙", r.setC == i) { r.setC = i }
                y += 42f * u
                for ((i, v) in ROOM_STAKE_D.withIndex()) rChip(c, RectF(cx - bw / 2f + i * (sw5 + 6f * u), y, cx - bw / 2f + i * (sw5 + 6f * u) + sw5, y + 36f * u), if (v == 0) "0💎" else "$v💎", r.setD == i) { r.setD = i }
                y += 44f * u
                val sumTxt = "Each player stakes: " + stakeText(ROOM_STAKE_C[r.setC], ROOM_STAKE_D[r.setD])
                textC(c, sumTxt, cx, y + 4f * u, fit(sumTxt, 12.5f * u, w - 24f * u, true), SpaceColors.GOLD, true); y += 22f * u
                if (r.setC > 0 || r.setD > 0) { val n2 = "Left early = stake lost. Nobody joins / lobby closed = refund."; textC(c, n2, cx, y + 2f * u, fit(n2, 10.5f * u, w - 20f * u), SpaceColors.MUTED); y += 20f * u }
            }
            val tips = if (isTableGame(r.game)) listOf("Turn-based: the host's phone runs the rules.", "Players = everyone in the lobby when you press start.", "No coins are paid in rooms; only the bet above.")
            else if (r.game == "chess") listOf("Single elimination: winners advance until one is left.", "Draws are replayed with colours swapped.", "Host orders the pairs and starts each round.")
            else if (r.game == "combat") listOf("Host phone runs the match; keep it open.", "Defeated fighters drop guns, ammo, medkits & grenades.", "No bots by default in Friends vs Friends!")
            else listOf("Everyone starts a fresh game of this type.", "Your saved solo game of it will be replaced.", "Ranks: highest score · fastest score per minute.")
            for (n in tips) { textC(c, ellipsize(n, 11.5f * u, w - 30f * u), cx, y, 11.5f * u, SpaceColors.MUTED); y += 19f * u }
            y += 10f * u
            button(c, RectF(cx - bw / 2f, y, cx + bw / 2f, y + 56f * u), tr("✔  Create room", "✔  રૂમ બનાવો"), SpaceColors.GOLD, SpaceColors.GOLD_DARK, true, 17f * u) { startHost() }
            if (r.msg.isNotEmpty()) textC(c, ellipsize(r.msg, 12f * u, w - 24f * u), cx, y + 76f * u, 12f * u, SpaceColors.CORAL, true)
            endScroll(c)
        }
        "join" -> {
            rHeader(c, tr("🔑  Join a room", "🔑  રૂમમાં જોડાઓ"))
            var y = 80f * u
            textC(c, if (r.joining) tr("Connecting…", "જોડાઈ રહ્યું છે…") else if (r.joinWatch) tr("Type the code to watch", "જોવા માટે કોડ લખો") else tr("Type the host's code", "હોસ્ટનો કોડ લખો"), cx, y, 17f * u, SpaceColors.TEXT, true); y += 22f * u
            val hw2 = (bw - 8f * u) / 2f
            rChip(c, RectF(cx - bw / 2f, y, cx - bw / 2f + hw2, y + 36f * u), "🎮 Player", !r.joinWatch) { r.joinWatch = false }
            rChip(c, RectF(cx + 4f * u, y, cx + 4f * u + hw2, y + 36f * u), "👀 Spectator", r.joinWatch) { r.joinWatch = true }
            y += 46f * u
            val shown = r.entry.padEnd(7, '·')
            val code = shown.substring(0, 3) + "  " + shown.substring(3)
            val box = RectF(cx - 134f * u, y, cx + 134f * u, y + 62f * u)
            fillRR(c, box, 16f * u, SpaceColors.CARD); strokeRR(c, box, 16f * u, SpaceColors.CYAN, 2f * u)
            textC(c, code, box.centerX(), box.centerY(), 32f * u, SpaceColors.GOLD, true)
            y += 72f * u
            if (r.msg.isNotEmpty()) textC(c, ellipsize(r.msg, 11.5f * u, w - 20f * u), cx, y, 11.5f * u, SpaceColors.CORAL, true)
            y += 14f * u
            if (r.offerWatch && !r.joining) {
                button(c, RectF(cx - 125f * u, y - 6f * u, cx + 125f * u, y + 30f * u), "👀  Watch instead (spectator)", SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 13f * u) { r.joinWatch = true; r.offerWatch = false; joinRoom(false) }
                y += 38f * u
            }
            val kw = 72f * u; val kh = 48f * u; val gap = 9f * u
            val x0 = cx - (3 * kw + 2 * gap) / 2f
            val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "OK")
            for ((i, k) in keys.withIndex()) {
                val kr = RectF(x0 + (i % 3) * (kw + gap), y + (i / 3) * (kh + gap), x0 + (i % 3) * (kw + gap) + kw, y + (i / 3) * (kh + gap) + kh)
                val ok = k == "OK"
                button(c, kr, k, if (ok) SpaceColors.GOLD else SpaceColors.CARD, if (ok) SpaceColors.GOLD_DARK else SpaceColors.TEXT, !r.joining && (!ok || r.entry.length == 7), 20f * u) {
                    when (k) { "⌫" -> if (r.entry.isNotEmpty()) r.entry = r.entry.dropLast(1); "OK" -> joinRoom(); else -> if (r.entry.length < 7) r.entry += k }
                }
                if (!ok) strokeRR(c, kr, kr.height() / 2.2f, SpaceColors.BORDER_SOFT, 1.1f * u)
            }
            r.preview?.let { drawJoinPreview(c, th, it) }
        }
        "spectate" -> drawSpectate(c, th)
        "bracket" -> drawBracket(c, th, bw)
        else -> drawLobby(c, th, bw)
    }
}

private fun GameView.drawLobby(c: Canvas, th: ThemeData, bw: Float) {
    val r = room
    val cx = w / 2f
    rHeader(c, tr("👥  Room Lobby", "👥  રૂમ લોબી"))
    var y = 74f * u
    val gname = ROOM_GAMES.firstOrNull { it.first == r.game }?.second ?: r.game
    val sub = if (r.game == "combat") {
        val mLabel = when (r.aeroMode) { "coop" -> "vs bots"; "ffa" -> "FFA"; else -> "teams" }
        val bLabel = if (r.combatBots) "bots ON" else "no bots"
        val tLabel = if (r.combatLimitSec == 0) "∞" else "${r.combatLimitSec / 60}m"
        val kLabel = if (r.combatKillTarget > 0) " · ${r.combatKillTarget} kills" else ""
        "$mLabel · $bLabel · $tLabel$kLabel"
    } else if (r.game == "chess") (if (r.chBase == 0) "unlimited" else "${r.chBase}+${r.chInc}")
    else "${r.durMin} min" + (if (r.game == "aero") " · " + aeroModeLabel(r.aeroMode) + (if (r.aeroRounds > 1) " · ${r.aeroRounds}R" else "") else "") + (if (r.game == "runner") " · " + runnerModeName(r.aeroMode) else "")
    textC(c, "$gname  ·  $sub", cx, y + 8f * u, fit("$gname · $sub", 13.5f * u, w - 24f * u, true), SpaceColors.TEXT, true); y += 22f * u
    if (r.stakeC > 0 || r.stakeD > 0) { val n = r.players.count { it.staked }; textC(c, "💰 Pot: " + stakeText(r.stakeC * n, r.stakeD * n) + "  ($n staked)", cx, y + 6f * u, 12.5f * u, SpaceColors.GOLD, true); y += 20f * u }
    if (r.role == 1) {
        val octet = r.ip.substringAfterLast('.').toIntOrNull() ?: 0
        val box = RectF(cx - 122f * u, y, cx + 122f * u, y + 54f * u)
        fillRR(c, box, 16f * u, SpaceColors.CARD); strokeRR(c, box, 16f * u, SpaceColors.CYAN, 2f * u)
        textC(c, String.format("%03d", octet) + "  " + r.token, box.centerX(), box.centerY(), 29f * u, SpaceColors.GOLD, true)
        y += 62f * u
        textC(c, tr("Friends: Play with Friends → Join → enter code", "મિત્રો: મિત્રો સાથે રમો → જોડાઓ → કોડ નાખો"), cx, y, fit("Friends: Play with Friends → Join → enter code", 10.5f * u, w - 20f * u), SpaceColors.MUTED); y += 18f * u
        // Host can switch game even after friends joined!
        val hw = (bw - 8f * u) / 2f
        rChip(c, RectF(cx - bw / 2f, y, cx - bw / 2f + hw, y + 34f * u), tr("🔄 Change Game", "🔄 ગેમ બદલો"), false) { roomSwitchGameDialog() }
        rChip(c, RectF(cx + 4f * u, y, cx + bw / 2f, y + 34f * u), tr("🚀 3D Space Fleet", "🚀 3D સ્પેસ ફ્લીટ"), true) { spaceOpen() }
        y += 42f * u
    } else {
        textC(c, tr("Waiting for host to start…", "હોસ્ટ શરૂ કરે તેની રાહ…"), cx, y + 6f * u, 13f * u, SpaceColors.MUTED); y += 26f * u
        button(c, RectF(cx - bw / 2f, y, cx + bw / 2f, y + 36f * u), tr("🚀 Roam in 3D Space Fleet", "🚀 3D સ્પેસ ફ્લીટમાં ઉડો"), SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 13f * u) { spaceOpen() }
        y += 44f * u
    }
    val listTop = y
    val listBottom = h - (if (r.game == "combat") 176f else 136f) * u
    val vp = RectF(cx - bw / 2f, listTop, cx + bw / 2f, listBottom)
    val ps = r.players
    beginScroll(c, "roomlobby", vp, listTop + ps.size * 44f * u + 4f * u)
    for ((i, p) in ps.withIndex()) {
        val rr = RectF(vp.left, listTop + i * 44f * u, vp.right, listTop + i * 44f * u + 38f * u)
        fillRR(c, rr, 12f * u, SpaceColors.CARD)
        strokeRR(c, rr, 12f * u, if (p.id == r.myId) SpaceColors.CYAN else SpaceColors.BORDER_SOFT, if (p.id == r.myId) 1.5f * u else 1f * u)
        if (r.game == "chess") {
            textR(c, "M${i / 2 + 1}" + (if (i == ps.size - 1 && ps.size % 2 == 1) " (bye)" else ""), rr.right - 12f * u, rr.centerY(), 11f * u, SpaceColors.GOLD, true)
            if (r.swapSel == p.id) strokeRR(c, rr, 12f * u, SpaceColors.GOLD, 2.4f * u)
            if (r.role == 1) addHit(rr) { if (r.swapSel < 0) r.swapSel = p.id else { if (r.swapSel != p.id) r.hub?.handle(0, JSONObject().put("t", "swap").put("a", r.swapSel).put("b", p.id)); r.swapSel = -1 } }
        }
        textL(c, (if (p.id == 0) "👑 " else "🙂 ") + p.name + (if (p.id == r.myId) "  (you)" else ""), rr.left + 12f * u, rr.centerY(), fit(p.name, 14f * u, rr.width() - 70f * u, true), if (p.connected) SpaceColors.TEXT else SpaceColors.MUTED, true)
        if (!p.connected) textR(c, "left", rr.right - 52f * u, rr.centerY(), 11f * u, SpaceColors.CORAL)
    }
    endScroll(c)
    textC(c, "${ps.size} player${if (ps.size == 1) "" else "s"} in the room", cx, listBottom + 14f * u, 11.5f * u, SpaceColors.MUTED)
    var by = listBottom + 28f * u
    if (r.game == "combat") {
        val tally = combatVoteText()
        val label = if (tally.isEmpty()) "🗺 Vote for an arena" else "🗺 $tally"
        val vb = RectF(cx - bw / 2f, by - 6f * u, cx + bw / 2f, by + 28f * u)
        button(c, vb, ellipsize(label, 12.5f * u, bw - 16f * u), SpaceColors.CARD, SpaceColors.TEXT, true, 12.5f * u) { combatVoteDialog() }
        strokeRR(c, vb, vb.height() / 2.2f, SpaceColors.BORDER_SOFT, 1f * u)
        by += 40f * u
    }
    if (r.role == 1) {
        if (r.game == "chess") button(c, RectF(cx - bw / 2f, by, cx + bw / 2f, by + 50f * u), "▶  START BRACKET  (tap two to swap)", SpaceColors.GOLD, SpaceColors.GOLD_DARK, ps.size >= 2, 13f * u) { r.hub?.chessStartRound() }
        else if (isTableGame(r.game)) button(c, RectF(cx - bw / 2f, by, cx + bw / 2f, by + 50f * u), "▶  START  (${ps.count { it.connected }}/${tableSeatMax(r.game)} players, min 2)", SpaceColors.GOLD, SpaceColors.GOLD_DARK, ps.count { it.connected } >= 2, 15f * u) { roomStartTable() }
        else if (r.game == "combat") button(c, RectF(cx - bw / 2f, by, cx + bw / 2f, by + 50f * u), "▶  START MATCH  (${ps.count { it.connected }}/8, min 2)", SpaceColors.GOLD, SpaceColors.GOLD_DARK, ps.count { it.connected } >= 2, 15f * u) { combatRoomStart() }
        else button(c, RectF(cx - bw / 2f, by, cx + bw / 2f, by + 50f * u), "▶  START GAME", SpaceColors.GOLD, SpaceColors.GOLD_DARK, ps.size >= 1, 16f * u) { r.hub?.start() }
        by += 58f * u
    }
    val lb = RectF(cx - bw / 2f, by, cx + bw / 2f, by + 40f * u)
    button(c, lb, tr("Leave room", "રૂમ છોડો"), SpaceColors.BTN_IDLE, SpaceColors.TEXT, true, 14f * u) { roomBack() }
    strokeRR(c, lb, lb.height() / 2.2f, SpaceColors.BORDER_SOFT, 1f * u)
}

// ============================================================================ strip + overlays (game screens)

fun GameView.drawRoomStrip(c: Canvas, inset: Float) {
    val th = theme
    val r = room
    val strip = RectF(0f, 0f, w, inset)
    fillP.shader = null
    fillP.color = Color.argb(235, 16, 18, 30)
    c.drawRect(strip, fillP)
    val sorted = RoomLogic.byScore(r.players)
    val me = RoomLogic.rankOf(sorted, r.myId)
    val rem = if (r.state == "playing") remainingMs() else 0L
    val low = rem in 1..30_000L
    val pill = RectF(6f * u, 5f * u, 62f * u, inset - 5f * u)
    fillRR(c, pill, 10f * u, if (low) Color.rgb(200, 50, 50) else al(Color.WHITE, 0.14f))
    textC(c, "⏱ " + clockText(rem), pill.centerX(), pill.centerY(), 11.5f * u, Color.WHITE, true)
    val right = w - 40f * u
    val medals = arrayOf("🥇", "🥈", "🥉")
    val slotW = (right - 70f * u) / 3f
    for (i in 0 until 3) {
        val p = sorted.getOrNull(i) ?: continue
        val x = 68f * u + i * slotW
        val mine = p.id == r.myId
        if (mine) fillRR(c, RectF(x - 2f * u, 5f * u, x + slotW - 4f * u, inset - 5f * u), 8f * u, al(SpaceColors.CYAN, 0.35f))
        val label = medals[i] + ellipsize(p.name, 10f * u, slotW - 52f * u) + " " + (if (room.game == "runner") scoreText(p.score) else short(p.score))
        textL(c, label, x, inset / 2f, fit(label, 10f * u, slotW - 6f * u, true), Color.WHITE, true)
    }
    val btn = RectF(w - 36f * u, 3f * u, w - 4f * u, inset - 3f * u)
    fillRR(c, btn, 10f * u, al(SpaceColors.CYAN, 0.9f))
    textC(c, if (r.unread > 0) "💬" + r.unread else "📊", btn.centerX(), btn.centerY(), 13f * u, SpaceColors.GOLD_DARK, true)
    if (me > 3) textR(c, "#$me", w - 40f * u, inset - 2f * u, 8.5f * u, Color.WHITE, true)
}

private fun GameView.rDim(c: Canvas, a: Int = 175) { fillRR(c, RectF(0f, 0f, w, h), 0f, Color.argb(a, 0, 0, 0)); hits.clear() }

fun GameView.drawRoomOverlays(c: Canvas) {
    val r = room
    if (!r.playing && !r.spectator && !r.chessActive()) return
    if (r.state == "ended" && r.game != "chess" && r.game != "combat" && !isTableGame(r.game)) drawResults(c)
    if (r.picker) drawPicker(c)
    if (r.deadPrompt && r.state == "playing") drawDeadPrompt(c)
    if (r.asks.isNotEmpty() && r.state == "playing") drawAsk(c)
    if (r.dash) drawDashboard(c)
    if (r.confirmLeave) {
        val th = theme
        rDim(c)
        val card = RectF(24f * u, h * 0.3f, w - 24f * u, h * 0.3f + 190f * u)
        fillRR(c, card, 22f * u, SpaceColors.CARD); strokeRR(c, card, 22f * u, SpaceColors.CYAN, 2f * u)
        textC(c, "Leave the room?", card.centerX(), card.top + 34f * u, 20f * u, SpaceColors.TEXT, true)
        textC(c, "Your game stops and you drop out of the ranking.", card.centerX(), card.top + 64f * u, fit("Your game stops and you drop out of the ranking.", 12.5f * u, card.width() - 20f * u), SpaceColors.MUTED)
        val hw = (card.width() - 48f * u) / 2f
        button(c, RectF(card.left + 16f * u, card.top + 104f * u, card.left + 16f * u + hw, card.top + 152f * u), "Keep playing", SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 14f * u) { r.confirmLeave = false }
        button(c, RectF(card.right - 16f * u - hw, card.top + 104f * u, card.right - 16f * u, card.top + 152f * u), "Leave", Color.rgb(200, 60, 60), Color.WHITE, true, 14f * u) { roomLeave() }
    }
}

private fun GameView.drawDashboard(c: Canvas) {
    val th = theme
    val r = room
    rDim(c, 200)
    val card = RectF(10f * u, 8f * u, w - 10f * u, h - 8f * u)
    fillRR(c, card, 20f * u, SpaceColors.CARD); strokeRR(c, card, 20f * u, SpaceColors.CYAN, 2f * u)
    val rem = if (r.state == "playing") remainingMs() else 0L
    textL(c, "Dashboard", card.left + 16f * u, card.top + 26f * u, 18f * u, SpaceColors.TEXT, true)
    textR(c, "⏱ " + clockText(rem) + "  (game paused, clock runs)", card.right - 52f * u, card.top + 26f * u, fit("⏱ 0:00  (game paused, clock runs)", 10.5f * u, card.width() * 0.5f), SpaceColors.MUTED, true)
    val close = RectF(card.right - 44f * u, card.top + 6f * u, card.right - 8f * u, card.top + 44f * u)
    textC(c, "✕", close.centerX(), close.centerY(), 20f * u, SpaceColors.TEXT, true)
    addHit(close) { r.dash = false }
    if (r.game == "chess") r.tab = 2
    val tabs = listOf("🏆 Score", "⚡ Speed", "💬 Chat" + if (r.unread > 0) " ${r.unread}" else "")
    val tw = (card.width() - 32f * u - 16f * u) / 3f
    if (r.game != "chess") for ((i, tl) in tabs.withIndex()) rChip(c, RectF(card.left + 16f * u + i * (tw + 8f * u), card.top + 52f * u, card.left + 16f * u + i * (tw + 8f * u) + tw, card.top + 88f * u), tl, r.tab == i) { r.tab = i; if (i == 2) r.unread = 0 }
    val body = RectF(card.left + 10f * u, card.top + 96f * u, card.right - 10f * u, card.bottom - (if (r.tab == 2) 56f * u else 10f * u))
    if (r.tab == 2) drawChat(c, th, body, card) else drawRanks(c, th, body)
}

private fun GameView.drawRanks(c: Canvas, th: ThemeData, body: RectF) {
    val r = room
    val sorted = if (r.tab == 0) RoomLogic.byScore(r.players) else RoomLogic.bySpeed(r.players)
    textL(c, "#   PLAYER", body.left + 6f * u, body.top + 8f * u, 10.5f * u, SpaceColors.MUTED, true)
    textR(c, if (r.tab == 0) "SCORE" else "PTS / MIN", body.right - 6f * u, body.top + 8f * u, 10.5f * u, SpaceColors.MUTED, true)
    val vp = RectF(body.left, body.top + 20f * u, body.right, body.bottom)
    val rowH = 38f * u
    beginScroll(c, "roomrank" + r.tab, vp, vp.top + sorted.size * rowH + 4f * u)
    for ((i, p) in sorted.withIndex()) {
        val rr = RectF(vp.left, vp.top + i * rowH, vp.right, vp.top + i * rowH + rowH - 4f * u)
        val mine = p.id == r.myId
        fillRR(c, rr, 11f * u, if (mine) al(SpaceColors.CYAN, 0.28f) else al(SpaceColors.DIVIDER, 0.14f))
        if (r.targets.contains(p.id)) strokeRR(c, rr, 11f * u, SpaceColors.CYAN, 2f * u)
        val medal = when (i) { 0 -> "🥇"; 1 -> "🥈"; 2 -> "🥉"; else -> "${i + 1}" }
        textL(c, medal, rr.left + 8f * u, rr.centerY(), 14f * u, SpaceColors.TEXT, true)
        val nm = p.name + (if (mine) " (you)" else "") + (if (p.over) " ☠" else "") + (if (!p.connected) " ✖" else "")
        textL(c, nm, rr.left + 44f * u, rr.centerY(), fit(nm, 13.5f * u, rr.width() - 140f * u, true), SpaceColors.TEXT, true)
        val v = if (r.tab == 0) scoreText(p.score) else RoomLogic.rate(p).toLong().toString()
        textR(c, v, rr.right - 10f * u, rr.centerY(), 14f * u, SpaceColors.CYAN, true)
        if (p.id != r.myId && p.connected) addHit(rr) { if (!r.targets.add(p.id)) r.targets.remove(p.id) }
    }
    endScroll(c)
}

private fun GameView.drawChat(c: Canvas, th: ThemeData, body: RectF, card: RectF) {
    val r = room
    val vp = RectF(body.left, body.top, body.right, body.bottom)
    val lines = r.chat
    val rowH = 34f * u
    val contentH = max(vp.height(), lines.size * rowH + 6f * u)
    beginScroll(c, "roomchat", vp, vp.top + contentH)
    val s = scrolls["roomchat"]
    if (s != null && s.offset == 0f && s.max > 0f && r.chat.size != lastChatCount) { s.offset = s.max; lastChatCount = r.chat.size }
    if (lines.isEmpty()) textC(c, "No messages yet. Tap names on the Score tab to pick who you write to.", vp.centerX(), vp.top + 40f * u, 12f * u, SpaceColors.MUTED)
    for ((i, m) in lines.withIndex()) {
        val y = vp.top + i * rowH + rowH / 2f
        val mine = m.from == r.myId
        val head = (if (mine) "You" else m.name) + (if (m.toAll) "" else " 🔒") + ": "
        val txt = head + m.text
        textL(c, ellipsize(txt, 12.5f * u, vp.width() - 12f * u), vp.left + 6f * u, y, 12.5f * u, if (mine) SpaceColors.CYAN else SpaceColors.TEXT, mine)
    }
    endScroll(c)
    val to = if (r.targets.isEmpty()) "Everyone" else r.players.filter { r.targets.contains(it.id) }.joinToString(", ") { it.name }
    val bar = RectF(card.left + 10f * u, card.bottom - 50f * u, card.right - 10f * u, card.bottom - 8f * u)
    val toR = RectF(bar.left, bar.top, bar.left + bar.width() * 0.42f, bar.bottom)
    fillRR(c, toR, 12f * u, al(SpaceColors.DIVIDER, 0.2f))
    textC(c, "To: " + ellipsize(to, 11.5f * u, toR.width() - 20f * u), toR.centerX(), toR.centerY(), 11.5f * u, SpaceColors.TEXT, true)
    addHit(toR) { r.targets.clear() }
    button(c, RectF(toR.right + 8f * u, bar.top, bar.right, bar.bottom), "✎  Write a message", SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 13f * u) {
        askText("Message", "", 200) { txt ->
            val clean = RoomLogic.cleanChat(txt)
            if (clean.isNotEmpty()) {
                val m = JSONObject().put("t", "chat").put("text", clean).put("to", org.json.JSONArray().also { a -> for (x in r.targets) a.put(x) })
                r.hub?.handle(0, m) ?: r.client?.send(m)
            }
        }
    }
}

private var lastChatCount = -1

private fun GameView.drawResults(c: Canvas) {
    val th = theme
    val r = room
    rDim(c, 205)
    val tall = (r.game == "aero" && r.tourRounds > 1) || ((r.game == "aero" || r.game == "runner") && r.aeroMode == "team")
    val card = RectF(16f * u, 14f * u, w - 16f * u, min(h - 14f * u, 14f * u + (if (tall) 560f else 440f) * u))
    fillRR(c, card, 24f * u, SpaceColors.CARD); strokeRR(c, card, 24f * u, SpaceColors.CYAN, 2.2f * u)
    val tourDone = r.game == "aero" && r.tourRounds > 1 && r.tourRound >= r.tourRounds
    textC(c, if (r.game == "aero" && r.tourRounds > 1) (if (tourDone) "🏆  Tournament over" else "🏁  Round ${r.tourRound}/${r.tourRounds}") else "🏁  Time's up!", card.centerX(), card.top + 36f * u, 26f * u, SpaceColors.TEXT, true)
    val byS = RoomLogic.byScore(r.players)
    val byR = RoomLogic.bySpeed(r.players)
    var y = card.top + 70f * u
    if ((r.game == "aero" || r.game == "runner") && r.aeroMode == "team") {
        val ta = r.players.filter { it.id % 2 == 0 }.sumOf { it.score }; val tb = r.players.filter { it.id % 2 == 1 }.sumOf { it.score }
        val mine = if (r.myId % 2 == 0) "A" else "B"
        textC(c, "Team A $ta  vs  Team B $tb  —  " + (if (ta == tb) "draw" else if (ta > tb) "A wins" else "B wins") + "   (you: $mine)", card.centerX(), y - 6f * u, 13f * u, SpaceColors.CYAN, true)
        y += 18f * u
    }
    if (r.game == "aero" && r.tourRounds > 1) {
        textL(c, "🏅 TOURNAMENT POINTS", card.left + 18f * u, y, 12f * u, SpaceColors.CYAN, true); y += 18f * u
        val tl = r.players.sortedByDescending { r.tourPts[it.id] ?: 0 }
        for (i in 0 until min(3, tl.size)) { val p = tl[i]; textL(c, listOf("🥇", "🥈", "🥉")[i] + " " + p.name, card.left + 24f * u, y + 8f * u, 14f * u, SpaceColors.TEXT, true); textR(c, "${r.tourPts[p.id] ?: 0} pts", card.right - 22f * u, y + 8f * u, 14f * u, SpaceColors.TEXT, true); y += 24f * u }
        y += 8f * u
    }
    // "points per minute" means nothing for distance or time races
    for (k in 0 until (if (r.game == "runner" && r.aeroMode != "score") 1 else 2)) {
        val list = if (k == 0) byS else byR
        textL(c, if (k == 0) (if (r.game == "aero") "🏆 " + aeroModeLabel(r.aeroMode).uppercase() else if (r.game == "runner") "🏆 " + runnerModeName(r.aeroMode).uppercase() else "🏆 HIGHEST SCORE") else "⚡ FASTEST (pts/min)", card.left + 18f * u, y, 12f * u, SpaceColors.CYAN, true)
        y += 18f * u
        for (i in 0 until min(3, list.size)) {
            val p = list[i]
            val v = if (k == 0) (if (r.game == "aero" && r.aeroMode == "survival") "${p.score / 10}s" else scoreText(p.score)) else RoomLogic.rate(p).toLong().toString()
            val line = listOf("🥇", "🥈", "🥉")[i] + " " + p.name + (if (p.id == r.myId) " (you)" else "")
            textL(c, line, card.left + 24f * u, y + 10f * u, fit(line, 14f * u, card.width() - 130f * u, true), SpaceColors.TEXT, true)
            textR(c, v, card.right - 22f * u, y + 10f * u, 14f * u, SpaceColors.TEXT, true)
            y += 26f * u
        }
        val mine = RoomLogic.rankOf(list, r.myId)
        textL(c, "You: #$mine of ${list.size}", card.left + 24f * u, y + 6f * u, 12.5f * u, SpaceColors.MUTED, true)
        y += 34f * u
    }
    val bw = card.width() - 36f * u
    button(c, RectF(card.left + 18f * u, y, card.left + 18f * u + bw, y + 42f * u), "📊  Full dashboard & chat", SpaceColors.CARD, SpaceColors.TEXT, true, 13.5f * u) { r.dash = true }
    y += 50f * u
    if (r.role == 1) { button(c, RectF(card.left + 18f * u, y, card.left + 18f * u + bw, y + 44f * u), if (r.game == "aero" && r.tourRounds > 1 && !tourDone) "▶  Next round (back to lobby)" else "🔁  Play again (back to lobby)", SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 14f * u) { r.hub?.reset() }; y += 52f * u }
    button(c, RectF(card.left + 18f * u, y, card.left + 18f * u + bw, y + 44f * u), "Leave room", SpaceColors.CARD, SpaceColors.TEXT, true, 14f * u) { roomLeave() }
}


private fun GameView.drawDeadPrompt(c: Canvas) {
    val th = theme
    val r = room
    rDim(c, 185)
    val card = RectF(22f * u, h * 0.22f, w - 22f * u, h * 0.22f + 300f * u)
    fillRR(c, card, 22f * u, SpaceColors.CARD); strokeRR(c, card, 22f * u, SpaceColors.CYAN, 2f * u)
    val me = r.players.firstOrNull { it.id == r.myId }
    textC(c, if (r.life == 2) "🙏 A friend allowed it!" else "Game over", card.centerX(), card.top + 36f * u, 22f * u, SpaceColors.TEXT, true)
    textC(c, "Your score: " + scoreText(me?.score ?: 0L), card.centerX(), card.top + 66f * u, 15f * u, SpaceColors.CYAN, true)
    val sub = when (r.life) {
        1 -> r.lifeMsg
        2 -> "Watch one short ad and continue exactly where you ended."
        3 -> r.lifeMsg
        else -> "Your friends are still playing."
    }
    textC(c, sub, card.centerX(), card.top + 92f * u, fit(sub, 12.5f * u, card.width() - 24f * u), SpaceColors.MUTED)
    val bw = card.width() - 40f * u
    var y = card.top + 116f * u
    val used = r.players.size
    when (r.life) {
        2 -> { button(c, RectF(card.left + 20f * u, y, card.left + 20f * u + bw, y + 50f * u), "▶  Watch ad & continue", SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 15f * u) { roomStartLifeAd() }; y += 58f * u }
        1 -> { textC(c, "…", card.centerX(), y + 20f * u, 26f * u, SpaceColors.CYAN, true); room.let { }; y += 58f * u }
        else -> if (used > 1) { button(c, RectF(card.left + 20f * u, y, card.left + 20f * u + bw, y + 50f * u), "🙏  Ask friends for a life", SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 15f * u) { roomAskLife() }; y += 58f * u }
    }
    button(c, RectF(card.left + 20f * u, y, card.left + 20f * u + bw, y + 46f * u), "👀  Watch the others live", SpaceColors.CARD, SpaceColors.TEXT, true, 14f * u) {
        r.deadPrompt = false; r.watch = true; r.screen = "spectate"; r.watchId = -1; ui = "room"; roomAutoWatch()
    }
    y += 54f * u
    button(c, RectF(card.left + 20f * u, y, card.left + 20f * u + bw, y + 40f * u), "Leave room", SpaceColors.CARD, SpaceColors.TEXT, true, 13f * u) { roomLeave() }
}

private fun GameView.drawAsk(c: Canvas) {
    val th = theme
    val r = room
    val ask = r.asks.firstOrNull() ?: return
    rDim(c, 190)
    val card = RectF(22f * u, h * 0.3f, w - 22f * u, h * 0.3f + 210f * u)
    fillRR(c, card, 22f * u, SpaceColors.CARD); strokeRR(c, card, 22f * u, SpaceColors.CYAN, 2f * u)
    textC(c, "🙏 One more life?", card.centerX(), card.top + 34f * u, 20f * u, SpaceColors.TEXT, true)
    val t1 = "${ask.second} lost and wants one more life."
    textC(c, t1, card.centerX(), card.top + 66f * u, fit(t1, 13f * u, card.width() - 24f * u), SpaceColors.TEXT)
    textC(c, "Your game is paused; the room clock keeps running.", card.centerX(), card.top + 90f * u, fit("Your game is paused; the room clock keeps running.", 11f * u, card.width() - 24f * u), SpaceColors.MUTED)
    val hw = (card.width() - 48f * u) / 2f
    fun answer(ok: Boolean) {
        r.asks.removeAll { it.first == ask.first }
        val m = JSONObject().put("t", "life_ans").put("rid", ask.first).put("ok", ok)
        r.hub?.handle(0, m) ?: r.client?.send(m)
    }
    button(c, RectF(card.left + 16f * u, card.top + 120f * u, card.left + 16f * u + hw, card.top + 170f * u), "✔ Allow", SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 15f * u) { answer(true) }
    button(c, RectF(card.right - 16f * u - hw, card.top + 120f * u, card.right - 16f * u, card.top + 170f * u), "✖ Deny", SpaceColors.CARD, SpaceColors.TEXT, true, 15f * u) { answer(false) }
}

private fun GameView.drawPicker(c: Canvas) {
    val th = theme
    val r = room
    rDim(c, 200)
    val card = RectF(14f * u, 10f * u, w - 14f * u, h - 10f * u)
    fillRR(c, card, 20f * u, SpaceColors.CARD); strokeRR(c, card, 20f * u, SpaceColors.CYAN, 2f * u)
    textL(c, "Who do you want to watch?", card.left + 16f * u, card.top + 26f * u, 16f * u, SpaceColors.TEXT, true)
    val close = RectF(card.right - 44f * u, card.top + 6f * u, card.right - 8f * u, card.top + 44f * u)
    textC(c, "✕", close.centerX(), close.centerY(), 20f * u, SpaceColors.TEXT, true)
    addHit(close) { r.picker = false }
    val list = RoomLogic.byScore(r.players.filter { it.connected })
    val vp = RectF(card.left + 10f * u, card.top + 54f * u, card.right - 10f * u, card.bottom - 10f * u)
    beginScroll(c, "roompick", vp, vp.top + list.size * 42f * u + 4f * u)
    for ((i, p) in list.withIndex()) {
        val rr = RectF(vp.left, vp.top + i * 42f * u, vp.right, vp.top + i * 42f * u + 38f * u)
        fillRR(c, rr, 11f * u, if (p.id == r.watchId) al(SpaceColors.CYAN, 0.3f) else al(SpaceColors.DIVIDER, 0.14f))
        val medal = when (i) { 0 -> "🥇"; 1 -> "🥈"; 2 -> "🥉"; else -> "${i + 1}" }
        textL(c, medal, rr.left + 8f * u, rr.centerY(), 14f * u, SpaceColors.TEXT, true)
        val nm = p.name + (if (p.id == r.myId) " (you)" else "") + (if (p.over) " ☠" else "")
        textL(c, nm, rr.left + 44f * u, rr.centerY(), fit(nm, 13.5f * u, rr.width() - 130f * u, true), SpaceColors.TEXT, true)
        textR(c, scoreText(p.score), rr.right - 10f * u, rr.centerY(), 14f * u, SpaceColors.CYAN, true)
        addHit(rr) { roomWatch(p.id); r.picker = false }
    }
    endScroll(c)
}

private fun GameView.drawSpectate(c: Canvas, th: ThemeData) {
    val r = room
    hits.clear()
    drawBackdrop(c)
    val now = SystemClock.uptimeMillis()
    // one interstitial per 15 min (the shared cooldown lives in the Rust core) — spectators only, never during their own play
    if (now - r.lastBreakPoll > 30_000L) { r.lastBreakPoll = now; post { cmd("room_break") } }
    val back = RectF(10f * u, 8f * u, 52f * u, 50f * u)
    fillRR(c, back, 14f * u, SpaceColors.CARD); strokeRR(c, back, 14f * u, SpaceColors.BORDER_SOFT, 1.2f * u)
    textC(c, "‹", back.centerX(), back.centerY() - 2f * u, 28f * u, SpaceColors.TEXT, true)
    addHit(back) { roomBack() }
    val rem = if (r.state == "playing") remainingMs() else 0L
    val pill = RectF(60f * u, 12f * u, 132f * u, 46f * u)
    fillRR(c, pill, 12f * u, if (rem in 1..30_000L) Color.rgb(200, 50, 50) else SpaceColors.CARD)
    textC(c, "⏱ " + clockText(rem), pill.centerX(), pill.centerY(), 13f * u, SpaceColors.TEXT, true)
    val dash = RectF(w - 52f * u, 8f * u, w - 10f * u, 50f * u)
    fillRR(c, dash, 14f * u, SpaceColors.CYAN)
    textC(c, if (r.unread > 0) "💬${r.unread}" else "📊", dash.centerX(), dash.centerY(), 17f * u, SpaceColors.GOLD_DARK, true)
    addHit(dash) { r.dash = true; r.unread = 0 }
    textC(c, "👀 Watching", (pill.right + dash.left) / 2f, 30f * u, 14f * u, SpaceColors.MUTED, true)
    if (r.state != "playing") {
        textC(c, if (r.state == "ended") "The game has finished." else "Waiting for the host to start…", w / 2f, h * 0.4f, 16f * u, SpaceColors.TEXT, true)
        textC(c, "${r.players.size} player${if (r.players.size == 1) "" else "s"} in the room", w / 2f, h * 0.4f + 28f * u, 12.5f * u, SpaceColors.MUTED)
        return
    }
    val who = r.players.firstOrNull { it.id == r.watchId }
    val sn = r.snaps[r.watchId]
    val hdr = if (sn != null && sn.has("n")) sn.getString("n") + "  ·  move " + sn.optInt("score", 1) else if (who == null) "Pick a player" else who.name + "  ·  " + scoreText(who.score) + (if (who.over) "  ☠ out" else "")
    textC(c, ellipsize(hdr, 16f * u, w - 30f * u), w / 2f, 72f * u, fit(hdr, 16f * u, w - 30f * u, true), SpaceColors.TEXT, true)
    val bs = min(w - 28f * u, h - 72f * u - 14f * u - 56f * u - 52f * u - 16f * u)
    val box = RectF((w - bs) / 2f, 86f * u, (w + bs) / 2f, 86f * u + bs)
    fillRR(c, RectF(box.left - 4f * u, box.top - 4f * u, box.right + 4f * u, box.bottom + 4f * u), 12f * u, al(SpaceColors.DIVIDER, 0.35f))
    if (sn == null) textC(c, "Waiting for the board…", box.centerX(), box.centerY(), 14f * u, SpaceColors.MUTED, true)
    else drawSnap(c, sn, box, th)
    val by = box.bottom + 14f * u
    val sw = (w - 28f * u - 16f * u) / 3f
    button(c, RectF(14f * u, by, 14f * u + sw, by + 46f * u), "◀  Prev", SpaceColors.CARD, SpaceColors.TEXT, true, 14f * u) { cycleWatch(-1) }
    button(c, RectF(22f * u + sw, by, 22f * u + 2 * sw, by + 46f * u), "👥 Players", SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 14f * u) { r.picker = true }
    button(c, RectF(30f * u + 2 * sw, by, 30f * u + 3 * sw, by + 46f * u), "Next  ▶", SpaceColors.CARD, SpaceColors.TEXT, true, 14f * u) { cycleWatch(1) }
}

private fun GameView.cycleWatch(d: Int) {
    val r = room
    val all = RoomLogic.byScore(r.players.filter { it.connected })
    val list = if (r.game == "chess") all.filter { r.snaps.containsKey(it.id) }.ifEmpty { all } else all
    if (list.isEmpty()) return
    val i = list.indexOfFirst { it.id == r.watchId }
    roomWatch(list[((if (i < 0) 0 else i) + d + list.size) % list.size].id)
}

private fun GameView.drawSnap(c: Canvas, sn: JSONObject, box: RectF, th: ThemeData) {
    val g = sn.optString("g")
    if (g == "aero") { aeroSnapDraw(c, sn, box); return }
    if (g == "runner") {
        fillRR(c, box, 14f * u, SpaceColors.CARD)
        textC(c, "🏃 ${sn.optInt("d")} m", box.centerX(), box.centerY() - 14f * u, 24f * u, SpaceColors.TEXT, true)
        textC(c, scoreText(sn.optLong("score")), box.centerX(), box.centerY() + 18f * u, 15f * u, SpaceColors.MUTED, true)
        return
    }
    val cells = sn.getJSONArray("c")
    if (g == "chess") {
        val cth = CHESS_THEMES[game.state.getJSONObject("chess").getJSONObject("settings").getInt("theme").coerceIn(0, 5)]
        val pset = game.state.getJSONObject("chess").getJSONObject("settings").getInt("pieces")
        val cs8 = min(box.width(), box.height()) / 8f
        val ox8 = box.centerX() - cs8 * 4f; val oy8 = box.centerY() - cs8 * 4f
        val last = sn.optString("last")
        val lf = if (last.length >= 4) (last[0] - 'a') + 8 * (last[1] - '1') else -1
        val lt = if (last.length >= 4) (last[2] - 'a') + 8 * (last[3] - '1') else -1
        for (sq in 0 until 64) {
            val rr = RectF(ox8 + (sq % 8) * cs8, oy8 + (7 - sq / 8) * cs8, ox8 + (sq % 8 + 1) * cs8, oy8 + (7 - sq / 8 + 1) * cs8)
            fillP.shader = null
            fillP.color = if ((sq % 8 + sq / 8) % 2 == 1) cth.light else cth.dark
            c.drawRect(rr, fillP)
            if (sq == lf || sq == lt) { fillP.color = al(cth.accent, 0.38f); c.drawRect(rr, fillP) }
            val v = cells.getInt(sq)
            if (v != 0) drawChessPiece(c, kotlin.math.abs(v), v > 0, rr.centerX(), rr.centerY(), cs8 * 0.92f, pset)
        }
        return
    }
    val n = cells.length()
    val cw = max(1, sn.optInt("w", 1))
    val rows = max(1, (n + cw - 1) / cw)
    val cs = min(box.width() / cw, box.height() / rows)
    val ox = box.centerX() - cs * cw / 2f
    val oy = box.centerY() - cs * rows / 2f
    val tl = tiles()
    val labels = sn.optJSONArray("l")
    val g48 = G2048_THEMES[game.state.getJSONObject("g2048").getJSONObject("settings").getInt("theme").coerceIn(0, 5)]
    for (i in 0 until n) {
        val rr = RectF(ox + (i % cw) * cs + 1.5f * u, oy + (i / cw) * cs + 1.5f * u, ox + (i % cw + 1) * cs - 1.5f * u, oy + (i / cw + 1) * cs - 1.5f * u)
        when (g) {
            "2048" -> {
                val v = cells.getInt(i)
                fillRR(c, rr, 6f * u, if (v == 0) al(SpaceColors.DIVIDER, 0.25f) else g48.tileColor(v))
                if (v != 0) textC(c, v.toString(), rr.centerX(), rr.centerY(), fit(v.toString(), 20f * u, rr.width() - 6f * u, true), Color.WHITE, true)
            }
            "nm" -> {
                val v = cells.getLong(i)
                fillRR(c, rr, 6f * u, if (v <= 0L) al(SpaceColors.DIVIDER, 0.25f) else nmTileColor(v, 0))
                if (v > 0L && labels != null) { val l = labels.getString(i); textC(c, l, rr.centerX(), rr.centerY(), fit(l, 14f * u, rr.width() - 4f * u, true), Color.BLACK, true) }
            }
            else -> {
                val v = cells.getInt(i)
                fillRR(c, rr, 4f * u, if (v == 0) al(SpaceColors.DIVIDER, 0.22f) else tl[((v - 1) % 10).coerceIn(0, tl.size - 1)].base)
            }
        }
    }
}


// ============================================================================ chess bracket screen

private fun GameView.drawBracket(c: Canvas, th: ThemeData, bw: Float) {
    val r = room
    hits.clear()
    rHeader(c, "🏆  Chess bracket")
    val now = SystemClock.uptimeMillis()
    if ((r.spectator || r.watch) && now - r.lastBreakPoll > 30_000L) { r.lastBreakPoll = now; post { cmd("room_break") } }
    val cx = w / 2f
    fun nm(id: Int) = if (id < 0) "—" else r.players.firstOrNull { it.id == id }?.name ?: "Player $id"
    var y = 70f * u
    // my status line
    var status = if (r.spectator) "👀 You are watching" else "Waiting for the host to start the next round"
    if (!r.spectator) {
        val last = r.rounds.lastOrNull()?.firstOrNull { it.a == r.myId || it.b == r.myId }
        if (r.champ == r.myId) status = "🏆 YOU ARE THE CHAMPION!"
        else if (r.champ >= 0) status = "Champion: " + nm(r.champ)
        else if (last == null) status = "😢 You are out — watch the live matches"
        else if (last.w == r.myId) status = "✅ You advance!"
        else if (last.w >= 0 && last.w != r.myId) status = "😢 You are out — watch the live matches"
        else if (last.started) status = "♟ Your match is live"
    } else if (r.champ >= 0) status = "🏆 Champion: " + nm(r.champ)
    textC(c, status, cx, y + 8f * u, fit(status, 15f * u, w - 24f * u, true), SpaceColors.CYAN, true); y += 30f * u
    val bottom = h - (if (r.role == 1) 150f else 100f) * u
    val vp = RectF(12f * u, y, w - 12f * u, bottom)
    var rows = 0
    for (rd in r.rounds) rows += rd.size + 1
    beginScroll(c, "roombracket", vp, vp.top + rows * 46f * u + 8f * u)
    var yy = vp.top
    for ((ri, rd) in r.rounds.withIndex()) {
        val title = if (rd.size == 1 && ri == r.rounds.size - 1) "FINAL" else "ROUND ${ri + 1}"
        textL(c, title, vp.left + 6f * u, yy + 12f * u, 11.5f * u, SpaceColors.MUTED, true); yy += 24f * u
        for (m in rd) {
            val rr = RectF(vp.left, yy, vp.right, yy + 40f * u)
            val mine = m.a == r.myId || m.b == r.myId
            fillRR(c, rr, 12f * u, if (mine) al(SpaceColors.CYAN, 0.22f) else SpaceColors.CARD)
            val live = m.started && m.w == -2 && m.b >= 0
            val icon = if (m.b < 0) "➡" else if (m.w != -2) "✔" else if (live) "♟" else "⏳"
            val a = nm(m.a) + (if (m.w == m.a) " 🏆" else "")
            val b = if (m.b < 0) "bye" else nm(m.b) + (if (m.w == m.b) " 🏆" else "")
            val line = "$icon  $a  vs  $b"
            textL(c, line, rr.left + 10f * u, rr.centerY(), fit(line, 12.5f * u, rr.width() - (if (live && !mine) 84f * u else 20f * u), true), SpaceColors.TEXT, true)
            if (live && !mine) {
                val wb = RectF(rr.right - 74f * u, rr.top + 6f * u, rr.right - 6f * u, rr.bottom - 6f * u)
                button(c, wb, "👀 Watch", SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 11.5f * u) { r.watch = true; r.screen = "spectate"; r.picker = false; roomWatchPublic(m.a) }
            }
            yy += 46f * u
        }
    }
    if (r.rounds.isEmpty()) textC(c, "Waiting for the host…", cx, vp.top + 40f * u, 14f * u, SpaceColors.MUTED)
    endScroll(c)
    var by = bottom + 8f * u
    if (r.role == 1) {
        val label = if (r.champ >= 0) "🔁  New bracket (back to lobby)" else if (r.roundDone) "▶  Start next round" else "Round in progress…"
        val on = r.champ >= 0 || r.roundDone
        button(c, RectF(cx - bw / 2f, by, cx + bw / 2f, by + 46f * u), label, if (on) SpaceColors.CYAN else SpaceColors.CARD, if (on) SpaceColors.GOLD_DARK else SpaceColors.MUTED, on, 14.5f * u) { if (r.champ >= 0) r.hub?.chessReset() else r.hub?.chessStartRound() }
        by += 54f * u
    }
    val hw = (bw - 10f * u) / 2f
    button(c, RectF(cx - bw / 2f, by, cx - bw / 2f + hw, by + 42f * u), if (r.unread > 0) "💬 Chat ${r.unread}" else "💬 Chat", SpaceColors.CARD, SpaceColors.TEXT, true, 13.5f * u) { r.dash = true; r.tab = 2; r.unread = 0 }
    button(c, RectF(cx + 5f * u, by, cx + bw / 2f, by + 42f * u), "Leave room", SpaceColors.CARD, SpaceColors.TEXT, true, 13.5f * u) { r.confirmLeave = true }
}

fun GameView.roomWatchPublic(id: Int) { room.watchId = id; val m = JSONObject().put("t", "watch").put("id", id); roomSend(m) }


private fun GameView.drawJoinPreview(c: Canvas, th: ThemeData, info: JSONObject) {
    val r = room
    rDim(c, 200)
    val sc = info.optInt("sc"); val sd = info.optInt("sd")
    val (wc, wd) = wallet()
    val can = wc >= sc && wd >= sd
    val card = RectF(18f * u, h * 0.2f, w - 18f * u, h * 0.2f + 330f * u)
    fillRR(c, card, 22f * u, SpaceColors.CARD); strokeRR(c, card, 22f * u, SpaceColors.CYAN, 2f * u)
    val gname = ROOM_GAMES.firstOrNull { it.first == info.optString("game") }?.second ?: info.optString("game")
    textC(c, "Room found", card.centerX(), card.top + 34f * u, 20f * u, SpaceColors.TEXT, true)
    textC(c, gname, card.centerX(), card.top + 64f * u, 15f * u, SpaceColors.CYAN, true)
    textC(c, "${info.optInt("n")} player(s) inside", card.centerX(), card.top + 86f * u, 12f * u, SpaceColors.MUTED)
    val sRow = RectF(card.left + 20f * u, card.top + 104f * u, card.right - 20f * u, card.top + 164f * u)
    fillRR(c, sRow, 14f * u, al(SpaceColors.CYAN, 0.18f))
    textC(c, "STAKE TO PLAY", sRow.centerX(), sRow.top + 16f * u, 10.5f * u, SpaceColors.MUTED, true)
    textC(c, stakeText(sc, sd), sRow.centerX(), sRow.top + 40f * u, 22f * u, SpaceColors.TEXT, true)
    textC(c, "You have $wc 🪙  $wd 💎  ·  winner takes the pot", card.centerX(), card.top + 184f * u, fit("You have $wc 🪙  $wd 💎  ·  winner takes the pot", 11.5f * u, card.width() - 20f * u), if (can) SpaceColors.MUTED else Color.rgb(255, 120, 120))
    val bw = card.width() - 40f * u
    button(c, RectF(card.left + 20f * u, card.top + 204f * u, card.left + 20f * u + bw, card.top + 252f * u), if (can) "✔  Join & stake" else "Not enough to stake", SpaceColors.CYAN, SpaceColors.GOLD_DARK, can, 15f * u) { r.preview = null; joinRoom(false) }
    button(c, RectF(card.left + 20f * u, card.top + 262f * u, card.left + 20f * u + bw, card.top + 306f * u), "Cancel", SpaceColors.CARD, SpaceColors.TEXT, true, 14f * u) { r.preview = null }
}


// ============================================================================ table games over a room (host = referee)

private fun GameView.roomStartTable() {
    val r = room
    val hub = r.hub ?: return
    val ids = r.players.filter { it.connected }.map { it.id }.take(tableSeatMax(r.game))
    if (ids.size < 2) { notice = tr("Need at least 2 players", "ઓછામાં ઓછા 2 ખેલાડી જોઈએ"); noticeAt = t; return }
    if (r.game == "pool" && ids.size == 3) { notice = tr("Pool needs 2 or 4 players", "Pool માં 2 અથવા 4 ખેલાડી જોઈએ"); noticeAt = t; return }
    if (r.game == "carrom" && ids.size == 3) { notice = tr("Carrom needs 2 or 4 players", "Carrom માં 2 અથવા 4 ખેલાડી જોઈએ"); noticeAt = t; return }
    val cfg = JSONObject().put("seats", ids.size).put("mode", r.aeroMode).put("seed", (System.nanoTime() and 0x7fffffffL).toInt())
    if (r.game in TB_GRID) {
        cfg.put("timer", if (r.game == "sumo" || r.game == "hockey" || r.game == "golf") 0 else r.tbTimer)
        val opts = JSONObject()
        if (r.game == "mancala") opts.put("seeds", roomTableSize(r.game, r.aeroMode))
        else if (r.game == "carrom" || r.game == "pool") opts.put("boards", roomTableSize(r.game, r.aeroMode))
        else if (r.game == "golf") { opts.put("holes", roomTableSize(r.game, r.aeroMode)); opts.put("race", true) }
        else if (r.game == "sumocarrom") opts.put("coins", roomTableSize(r.game, r.aeroMode))
        else if (r.game == "hockey") opts.put("points", roomTableSize(r.game, r.aeroMode))
        else if (r.game != "checkers") opts.put("size", roomTableSize(r.game, r.aeroMode))
        if (r.game == "checkers") opts.put("forced", true)
        if (r.game == "sudoku") { opts.put("limit", 3); opts.put("check", true); opts.put("hints", 0) }
        if (r.game == "wordsearch") { opts.put("theme", r.wordTheme); opts.put("lang", r.wordLang); opts.put("hints", 0) }
        if (r.game == "sumo") {
            // the chosen ring size, but never fewer places than people
            val places = max(ids.size, roomTableSize(r.game, r.aeroMode))
            cfg.put("seats", places)
            opts.remove("size")
            opts.put("humans", ids.size)
            opts.put("bot", 2)
        }
        cfg.put("opts", opts)
    }
    val arr = org.json.JSONArray(); for (i in ids) arr.put(i)
    hub.start(JSONObject().put("seat_ids", arr).put("cfg", cfg))
}

/** The host's board size (mancala: seeds per pit), or the game's default. */
private fun GameView.roomTableSize(g: String, mode: String): Int =
    room.tbSize[g] ?: if (g == "mancala") (if (mode == "pallanguzhi") 5 else 4) else tbDefaultSize(g)

private fun GameView.roomTableOnStart(m: JSONObject) {
    val r = room
    r.liveTimer = m.optJSONObject("cfg")?.optInt("timer", 0) ?: 0
    r.startEp = m.optInt("ep", r.startEp)
    r.game = m.optString("game", r.game)
    r.state = "playing"; r.remMs = m.optLong("remMs"); r.remAt = SystemClock.uptimeMillis()
    val a = m.optJSONArray("seat_ids")
    r.seatIds = if (a == null) emptyList() else (0 until a.length()).map { a.getInt(it) }
    r.tableUp = false; r.dash = false; r.confirmLeave = false; r.watch = false; r.myOver = false
    val seat = r.seatIds.indexOf(r.myId)
    if (r.hub != null) {
        tableRoomStartHost(r.game, m.optJSONObject("cfg") ?: JSONObject(), seat.coerceAtLeast(0))
        r.tableUp = true; r.playing = true
        roomTableChanged(null)
    }
    // guests / spectators wait for the first "tview" (see roomOnMsg)
}

/** Host → one phone: the view that phone is allowed to see (per seat; spectators get the public view). */
fun GameView.roomTableSendTo(id: Int, ev: org.json.JSONArray?) {
    val hub = room.hub ?: return
    val v = tableRoomView(room.seatIds.indexOf(id)) ?: return
    hub.sendToId(id, JSONObject().put("t", "tview").put("view", v).put("ev", ev ?: org.json.JSONArray()))
}

/** Host: the live Air Hockey table to every other phone (no private information in it). */
fun GameView.roomHockeySend(view: JSONObject, ev: org.json.JSONArray) {
    val hub = room.hub ?: return
    val msg = JSONObject().put("t", "tview").put("view", view).put("ev", ev)
    for (id in room.seatIds) if (id != 0 && hub.isConnected(id)) hub.sendToId(id, msg)
    for (id in hub.spectatorIds()) hub.sendToId(id, msg)
}

/** Host: Air Hockey seats whose phone has dropped, so the bot can stand in. */
fun GameView.hockeyGone(): org.json.JSONArray {
    val a = org.json.JSONArray()
    val hub = room.hub ?: return a
    room.seatIds.forEachIndexed { seat, id -> if (id != 0 && !hub.isConnected(id)) a.put(seat) }
    return a
}

fun GameView.roomTableChanged(ev: org.json.JSONArray?) {
    val r = room
    val hub = r.hub ?: return
    for (id in r.seatIds) if (id != 0 && hub.isConnected(id)) roomTableSendTo(id, ev)
    for (id in hub.spectatorIds()) roomTableSendTo(id, ev)
    if (tableRoomEnded() && hub.state == "playing") {
        val win = tableRoomView(0)?.let { if (it.isNull("winner")) -1 else it.optInt("winner", -1) } ?: -1
        // a doubles pot has two winners, so everybody gets their stake back instead
        val draw = tableRoomView(0)?.let { it.optBoolean("draw") || it.optBoolean("teams") || it.optBoolean("botwin") } == true
        hub.finishTable(if (draw) STAKE_DRAW else if (win >= 0) r.seatIds.getOrElse(win) { -1 } else -1)
    }
}

fun GameView.roomTableSendAct(a: JSONObject) {
    room.client?.send(JSONObject().put("t", "tact").put("a", a))
}

/** Host only: a seat whose phone left, or whose turn time ran out, is played by the AI. */
private fun GameView.roomTableTick() {
    val r = room
    val hub = r.hub ?: return
    if (!r.playing || !isTableGame(r.game) || r.state != "playing" || !r.tableUp || tbl.over) return
    if (t - r.lastTableTick < 900L) return
    r.lastTableTick = t
    // a race has no turns, so nobody is ever played by the AI
    if (tbl.view?.optBoolean("race") == true) {
        // golf waits for everybody, so a phone that left has to be counted out
        if (r.game == "golf") for ((s, id) in r.seatIds.withIndex()) {
            if (id != 0 && !hub.isConnected(id) && !tbAb(tbl.view?.optJSONArray("out"), s)) {
                val res = tbCall("tb_act", "slot" to "room", "seat" to s, "a" to JSONObject().put("t", "giveup"), "vseat" to tbl.mySeat)
                if (tbApply(res)) roomTableChanged(res.optJSONArray("ev"))
            }
        }
        return
    }
    val id = r.seatIds.getOrNull(tbl.turn) ?: return
    val gone = id != 0 && !hub.isConnected(id)
    val limit = tbTimerLimit()
    val late = limit > 0 && t - tbl.turnAt > limit * 1000L
    // let a flick finish rolling first
    if (t < tbl.lastEnd || (!gone && !late)) return
    if (!gone && id == 0) tbToast("Time up — moved for you")
    val res = tbCall("tb_ai", "slot" to "room", "level" to if (gone) 2 else 1, "vseat" to tbl.mySeat)
    if (tbApply(res)) roomTableChanged(res.optJSONArray("ev"))
}

/** Called by the game screens when the player leaves a finished room game (or quits mid-game). */
fun GameView.roomLeaveFromGame() {
    val r = room
    if (r.state != "ended") { roomLeave(); return }
    if (isTableGame(r.game) && r.hub != null) xcmd("tb_drop", args("slot" to "room"))
    r.playing = false; r.myOver = false; r.dash = false; r.confirmLeave = false; r.tableUp = false
    if (r.spectator) { r.screen = "spectate"; r.watch = true } else { r.screen = "lobby"; r.watch = false }
    r.hub?.reset()
    ui = "room"
    invalidate()
}

/** Score races (Bottle / Gravity): the game screen reports its score; the room throttles and relays it. */
fun GameView.roomScoreReport(score: Long, finished: Boolean) {
    val r = room
    if (!r.playing || r.state != "playing") return
    r.bgScore = score; r.bgOver = finished
    roomReport(finished)
}
