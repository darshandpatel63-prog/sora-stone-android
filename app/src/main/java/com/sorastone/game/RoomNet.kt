package com.sorastone.game

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue

// ============================================================================ pure room logic (unit-testable)

class RPlayer(val id: Int, var name: String) {
    var score = 0L
    var over = false
    var playMs = 0L // time this player actually played (frozen at game over)
    var connected = true
    var startedAt = 0L
    var endedAt = 0L
    var staked = false
    var deadMs = 0L // time spent game-over before an allowed extra life (not counted as play time)
}

object RoomLogic {
    const val MIN_RATE_MS = 5000L

    /** Highest score first; tie → less time wins; then lower id. */
    fun byScore(ps: List<RPlayer>): List<RPlayer> =
        ps.sortedWith(compareByDescending<RPlayer> { it.score }.thenBy { it.playMs }.thenBy { it.id })

    /** Points per minute (best "most score in least time"). Very short plays are clamped so 1 lucky move cannot win. */
    fun rate(p: RPlayer): Double = p.score * 60000.0 / maxOf(p.playMs, MIN_RATE_MS)

    fun bySpeed(ps: List<RPlayer>): List<RPlayer> =
        ps.sortedWith(compareByDescending<RPlayer> { rate(it) }.thenByDescending { it.score }.thenBy { it.id })

    /** One number per runner race mode; higher is always better. */
    fun runnerMetric(mode: String, dist: Double, score: Long, finished: Boolean, seconds: Double): Long = when (mode) {
        "distance" -> dist.toLong()
        "sprint" -> if (finished) SPRINT_DONE - Math.round(seconds * 10) else dist.toLong()
        "survival" -> Math.round(seconds * 10)
        else -> score
    }

    fun runnerValue(mode: String, v: Long): String = when {
        mode == "distance" -> "$v m"
        mode == "sprint" && v > SPRINT_DONE / 2 -> "${(SPRINT_DONE - v) / 10}.${(SPRINT_DONE - v) % 10} s"
        mode == "sprint" -> "$v m"
        mode == "survival" -> "${v / 10} s"
        else -> "$v"
    }

    /**
     * Host side sanity check of a reported runner number. It only rejects the impossible;
     * a modified app can still report believable fake numbers.
     */
    fun runnerPlausible(mode: String, v: Long, elapsedMs: Long): Boolean {
        val s = elapsedMs.coerceAtLeast(0L) / 1000.0 + 3.0
        return v >= 0 && when (mode) {
            "distance" -> v <= s * 32
            "sprint" -> if (v > SPRINT_DONE / 2) (SPRINT_DONE - v) / 10.0 in 33.0..s else v <= 1100
            "survival" -> v <= s * 10
            else -> v <= s * 200 + 500
        }
    }

    const val SPRINT_DONE = 1_000_000L

    fun rankOf(sorted: List<RPlayer>, id: Int): Int = sorted.indexOfFirst { it.id == id } + 1

    fun cleanName(raw: String): String {
        val n = raw.filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' }.trim().take(14)
        return if (n.isEmpty()) "Player" else n
    }

    fun cleanChat(raw: String): String = raw.filter { !it.isISOControl() }.trim().take(200)

    /** The host-side update rule for a reported score. Scores never jump backwards in time after game over. */
    fun applyReport(p: RPlayer, score: Long, over: Boolean, nowMs: Long, startMs: Long) {
        if (p.over) return
        p.score = score.coerceIn(0L, 1_000_000_000_000L)
        p.playMs = (nowMs - startMs - p.deadMs).coerceAtLeast(0L)
        if (over) { p.over = true; p.endedAt = nowMs }
    }
}

// ============================================================================ chess bracket (single elimination)

class BMatch(val mid: Int, val round: Int, val a: Int, val b: Int) {
    var winner = UNSET
    var started = false
    var draws = 0
    val reports = HashMap<Int, Int>()
    fun isBye() = b < 0
    companion object { const val UNSET = -2; const val DRAW = -1 }
}

/** Single-elimination bracket. Draws replay with swapped colours; after 3 draws a seeded coin decides. */
class Bracket(order: List<Int>, private val seed: Long) {
    val rounds = ArrayList<List<BMatch>>()
    var champion = -1
    private var nextMid = 1

    init { makeRound(order) }

    private fun makeRound(ids: List<Int>) {
        if (ids.size <= 1) { champion = ids.firstOrNull() ?: -1; return }
        val ms = ArrayList<BMatch>()
        var i = 0
        while (i < ids.size) {
            if (i + 1 < ids.size) ms.add(BMatch(nextMid++, rounds.size, ids[i], ids[i + 1]))
            else ms.add(BMatch(nextMid++, rounds.size, ids[i], -1).also { it.winner = ids[i] })
            i += 2
        }
        rounds.add(ms)
    }

    val current: List<BMatch>? get() = rounds.lastOrNull()
    fun roundDone() = current?.all { it.winner != BMatch.UNSET } == true
    fun find(mid: Int): BMatch? = current?.firstOrNull { it.mid == mid }
    fun matchOf(pid: Int): BMatch? = current?.firstOrNull { it.started && it.winner == BMatch.UNSET && (it.a == pid || it.b == pid) }
    fun whiteOf(m: BMatch) = if (m.draws % 2 == 0) m.a else m.b

    /** Moves to the next round (or crowns the champion). Returns true when something changed. */
    fun advance(): Boolean {
        if (champion >= 0 || !roundDone()) return false
        makeRound(current!!.map { it.winner })
        return true
    }

    /** "wait" · "done" · "replay" · "ignore". `otherGone` = the opponent left, so one report is enough. */
    fun report(mid: Int, pid: Int, w: Int, otherGone: Boolean): String {
        val m = find(mid) ?: return "ignore"
        if (m.winner != BMatch.UNSET || m.isBye() || (pid != m.a && pid != m.b)) return "ignore"
        if (w != BMatch.DRAW && w != m.a && w != m.b) return "ignore"
        m.reports[pid] = w
        if (m.reports.size < 2 && !otherGone) return "wait"
        val vals = m.reports.values.toSet()
        if (vals.size == 1) {
            val r = vals.first()
            if (r != BMatch.DRAW) { m.winner = r; return "done" }
        }
        // draw or disagreement → replay with swapped colours; third time a seeded coin decides
        m.draws++
        m.reports.clear()
        if (m.draws >= 3) { m.winner = if (((seed xor (m.mid * 2654435761L)) and 1L) == 0L) m.a else m.b; return "done" }
        return "replay"
    }
}

// ============================================================================ network

/** Every game on the shared table engine (host authoritative). */
/** Payout "winner" of a drawn match: every stake goes back. */
const val STAKE_DRAW = -2

val TABLE_IDS = listOf("ludo", "isto", "snl", "uno", "gomoku", "dots", "memory", "checkers", "mancala", "sudoku", "wordsearch", "carrom", "hockey", "pool", "sumo", "sumocarrom", "golf")
fun isTableGame(g: String): Boolean = g in TABLE_IDS
fun tableSeatMax(g: String): Int = when (g) { "uno" -> 6; "gomoku" -> 2; "checkers" -> 2; "mancala" -> 2; "hockey" -> 2; "sumo" -> 8; "golf" -> 8; else -> 4 }

class RoomSettings(
    var game: String,
    var durMin: Int,
    var spectators: Boolean = true,
    var chessBase: Int = 3,
    var chessInc: Int = 0,
    var stakeC: Int = 0,
    var stakeD: Int = 0,
    var maxPlayers: Int = 100,
    var aeroMode: String = "score",
    var aeroRounds: Int = 1,
    var combatBots: Boolean = false,
    var combatLimitSec: Int = 180,
    var combatKillTarget: Int = 0
)

private fun readLine(ins: InputStream, max: Int): String? {
    val bo = ByteArrayOutputStream()
    while (true) {
        val b = ins.read()
        if (b < 0) return if (bo.size() == 0) null else bo.toString("UTF-8")
        if (b == '\n'.code) return bo.toString("UTF-8")
        if (bo.size() >= max) throw IOException("line too long")
        bo.write(b)
    }
}

private class Conn(val sock: Socket, val id: Int) {
    val q = LinkedBlockingQueue<String>(300)
    @Volatile var alive = true
    @Volatile var watching = -1
    var spectator = false
    fun send(line: String) { if (alive && !q.offer(line)) close() }
    fun close() { alive = false; try { sock.close() } catch (e: Exception) {} ; q.offer("") }
}

/**
 * Room hub = the host's phone. Star topology: every other phone has ONE socket to the host.
 * Each phone validates its own game; the host only collects scores and relays chat. Max 150 sockets.
 * All callbacks run on worker threads.
 */
class RoomHub(val token: String, val settings: RoomSettings, hostName: String, private val onLocal: (JSONObject) -> Unit) {
    private val players = ConcurrentHashMap<Int, RPlayer>()
    private val cInputs = HashMap<Int, JSONObject>() // guarded by itself
    private val cLoadouts = ConcurrentHashMap<Int, JSONObject>()
    private val cVotes = ConcurrentHashMap<Int, String>()
    private val cWatch = ConcurrentHashMap<Int, Int>() // Combat Arena spectator -> followed seat
    private val cQuit = java.util.Collections.newSetFromMap(ConcurrentHashMap<Int, Boolean>())
    private val conns = ConcurrentHashMap<Int, Conn>()
    private val specs = ConcurrentHashMap<Int, String>()
    private val snaps = ConcurrentHashMap<Int, String>()
    private val fleetPos = ConcurrentHashMap<Int, JSONArray>()
    @Volatile private var hostWatch = -1
    @Volatile private var server: ServerSocket? = null
    @Volatile private var closed = false
    @Volatile var state = "lobby" // lobby | playing | ended
    @Volatile var startMs = 0L
    @Volatile var endMs = 0L
    @Volatile var epoch = 0
    @Volatile var seatIds: List<Int> = emptyList()
    @Volatile private var lastStart: String = ""
    val tableGame: Boolean get() = isTableGame(settings.game)
    private var nextId = 1
    private class LifeReq(val rid: Int, val requester: Int, val askees: Set<Int>, val expires: Long) { val answered = HashSet<Int>(); var granted = false }
    private val lifeReqs = ConcurrentHashMap<Int, LifeReq>() // by requester id
    private val livesUsed = ConcurrentHashMap<Int, Int>()
    private var nextRid = 1
    private val order = java.util.concurrent.CopyOnWriteArrayList<Int>()
    @Volatile private var bracket: Bracket? = null
    private var failures = 0
    private var lockUntil = 0L
    private val lock = Any()

    init { players[0] = RPlayer(0, RoomLogic.cleanName(hostName)); order.add(0) }

    fun open(): Boolean {
        return try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(PORT))
            server = ss
            Thread { acceptLoop(ss) }.start()
            Thread { ticker() }.start()
            Thread { apLoop() }.start()
            true
        } catch (e: Exception) { false }
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (!closed) {
            val s = try { ss.accept() } catch (e: Exception) { break }
            Thread { handshake(s) }.start()
        }
    }

    private fun handshake(s: Socket) {
        try {
            s.tcpNoDelay = true
            s.soTimeout = 8000
            val first = readLine(s.getInputStream(), 1024) ?: throw IOException("no hello")
            val h = JSONObject(first)
            val now = System.currentTimeMillis()
            var reason = ""
            synchronized(lock) {
                if (now < lockUntil) reason = "Too many wrong codes. Try again in a moment."
                else if (h.optString("t") != "hello" || h.optInt("v") != VERSION) reason = "Version mismatch"
                else if (h.optString("token") != token) { failures++; if (failures >= 20) { lockUntil = now + 30_000L; failures = 0 }; reason = "Wrong code" }
                else if (h.optString("role") == "watch" && !settings.spectators) reason = "Spectators are not allowed in this room"
                else if (h.optString("role") == "watch" && settings.game == "combat" && specs.size >= COMBAT_SPECTATORS) reason = "All spectator places are taken"
                else if (h.optString("role") != "watch" && state == "playing") reason = "Room already started"
                else if (h.optString("role") != "watch" && players.size >= settings.maxPlayers) reason = "Room is full"
                else if (conns.size >= 149) reason = "Room is full"
            }
            val out = s.getOutputStream()
            if (reason.isEmpty() && h.optBoolean("peek")) {
                val info = JSONObject().put("t", "info").put("game", settings.game).put("durMin", settings.durMin).put("allowSpec", settings.spectators)
                    .put("cBase", settings.chessBase).put("cInc", settings.chessInc).put("sc", settings.stakeC).put("sd", settings.stakeD).put("mode", settings.aeroMode).put("rounds", settings.aeroRounds)
                    .put("bots", settings.combatBots).put("cLimit", settings.combatLimitSec).put("cKill", settings.combatKillTarget)
                    .put("state", state).put("n", players.size)
                out.write((info.toString() + "\n").toByteArray()); out.flush(); s.close(); return
            }
            if (reason.isNotEmpty()) {
                out.write((JSONObject().put("t", "reject").put("reason", reason).toString() + "\n").toByteArray()); out.flush(); s.close(); return
            }
            s.soTimeout = 0
            val id: Int
            val watch = h.optString("role") == "watch"
            val cleanNm = RoomLogic.cleanName(h.optString("name"))
            synchronized(lock) {
                if (state == "ended" && !watch) {
                    state = "lobby"; paid = false; bracket = null; tRound = 0; tPts.clear()
                    for (pl in players.values) pl.staked = false
                }
                val reuse = if (!watch) players.values.firstOrNull { !it.connected && it.id != 0 && it.name.equals(cleanNm, ignoreCase = true) } else null
                id = if (reuse != null) { if (state == "lobby") reuse.staked = false; reuse.connected = true; reuse.name = cleanNm; reuse.id } else { nextId++ }
                if (watch) specs[id] = cleanNm
                else if (reuse == null) { players[id] = RPlayer(id, cleanNm); order.add(id) }
            }
            val c = Conn(s, id)
            c.spectator = watch
            conns[id] = c
            Thread { writer(c) }.start()
            c.send(JSONObject().put("t", "welcome").put("id", id).put("game", settings.game).put("durMin", settings.durMin).put("spec", watch).put("allowSpec", settings.spectators).put("cBase", settings.chessBase).put("cInc", settings.chessInc).put("sc", settings.stakeC).put("sd", settings.stakeD).put("mode", settings.aeroMode).put("rounds", settings.aeroRounds).put("bots", settings.combatBots).put("cLimit", settings.combatLimitSec).put("cKill", settings.combatKillTarget).put("ep", epoch).toString())
            broadcastRoster()
            if (watch && state == "playing" && tableGame) {
                if (lastStart.isNotEmpty()) c.send(lastStart)
                try { onLocal(JSONObject().put("t", "need_view").put("id", id)) } catch (e: Exception) {}
            }
            // a combat spectator who arrives late needs the arena of the running match
            if (watch && state == "playing" && settings.game == "combat" && lastStart.isNotEmpty()) c.send(lastStart)
            reader(c)
        } catch (e: Exception) { try { s.close() } catch (x: Exception) {} }
    }

    private fun writer(c: Conn) {
        try {
            val os = c.sock.getOutputStream()
            while (c.alive) {
                val line = c.q.take()
                if (line.isEmpty()) break
                os.write((line + "\n").toByteArray(Charsets.UTF_8)); os.flush()
            }
        } catch (e: Exception) { c.alive = false }
    }

    private fun reader(c: Conn) {
        try {
            val ins = c.sock.getInputStream()
            while (c.alive && !closed) {
                val line = readLine(ins, 8192) ?: break
                val m = try { JSONObject(line) } catch (e: Exception) { continue }
                handle(c.id, m)
            }
        } catch (e: Exception) { /* dropped */ }
        c.close(); conns.remove(c.id); specs.remove(c.id); cWatch.remove(c.id); fleetPos.remove(c.id)
        bracket?.matchOf(c.id)?.let { m -> sendTo(if (m.a == c.id) m.b else m.a, JSONObject().put("t", "cx").put("m", JSONObject().put("t", "bye"))) }
        players[c.id]?.let { it.connected = false; if (state == "lobby") it.staked = false } // lobby leavers refund their own stake
        broadcastRoster()
    }

    /** Messages from clients AND from the host's own UI (id 0). */
    fun handle(from: Int, m: JSONObject) {
        val p = players[from]
        val who = p?.name ?: specs[from] ?: return
        when (m.optString("t")) {
            "ap" -> if (p != null && state == "playing" && (settings.game == "aero" || settings.game == "runner")) aps[from] = doubleArrayOf(m.optDouble("d"), m.optDouble("y"), if (m.optBoolean("o")) 1.0 else 0.0)
            "tact" -> if (p != null && state == "playing" && tableGame) onLocal(JSONObject().put("t", "tact").put("from", from).put("a", m.optJSONObject("a") ?: JSONObject()))
            "score" -> if (p != null && state == "playing" && (settings.game != "runner" || RoomLogic.runnerPlausible(settings.aeroMode, m.optLong("score"), System.currentTimeMillis() - startMs))) { RoomLogic.applyReport(p, m.optLong("score"), m.optBoolean("over"), System.currentTimeMillis(), startMs) }
            "snap" -> if (p != null) {
                val b = m.optJSONObject("b") ?: return
                val line = JSONObject().put("t", "snap").put("id", from).put("b", b).toString()
                if (line.length > 6000) return
                snaps[from] = line
                for (c in conns.values) if (c.watching == from) c.send(line)
                if (hostWatch == from) try { onLocal(JSONObject(line)) } catch (e: Exception) {}
            }
            "cx" -> { val inner = m.optJSONObject("m") ?: return; bracket?.matchOf(from)?.let { bm -> if (!bm.isBye()) sendTo(if (bm.a == from) bm.b else bm.a, JSONObject().put("t", "cx").put("m", inner)) } }
            "cres" -> chessReport(from, m.optInt("mid"), m.optInt("w", BMatch.DRAW))
            "swap" -> if (from == 0 && state == "lobby") {
                val i = order.indexOf(m.optInt("a")); val j = order.indexOf(m.optInt("b"))
                if (i >= 0 && j >= 0 && i != j) { val x = order[i]; order[i] = order[j]; order[j] = x; broadcastRoster() }
            }
            "staked" -> if (p != null) { p.staked = true; broadcastRoster() }
            "life_req" -> if (p != null) lifeRequest(from, p)
            "life_ans" -> lifeAnswer(from, m.optInt("rid"), m.optBoolean("ok"))
            "life_used" -> {
                val lr = lifeReqs[from]
                if (p != null && lr != null && lr.granted && p.over && state == "playing") {
                    p.over = false
                    p.deadMs += (System.currentTimeMillis() - p.endedAt).coerceAtLeast(0L)
                    p.endedAt = 0
                    livesUsed[from] = (livesUsed[from] ?: 0) + 1
                    lifeReqs.remove(from)
                    broadcastRoster()
                }
            }
            "watch" -> {
                val target = m.optInt("id", -1)
                if (from == 0) hostWatch = target else conns[from]?.watching = target
                val cached = snaps[target]
                if (cached != null) { if (from == 0) try { onLocal(JSONObject(cached)) } catch (e: Exception) {} else conns[from]?.send(cached) }
            }
            "chat" -> {
                val text = RoomLogic.cleanChat(m.optString("text"))
                if (text.isEmpty()) return
                val to = m.optJSONArray("to")
                val ids = HashSet<Int>()
                if (to != null) for (i in 0 until minOf(to.length(), 50)) ids.add(to.getInt(i))
                val out = JSONObject().put("t", "chat").put("from", from).put("n", who).put("text", text)
                    .put("to", JSONArray().also { a -> for (x in ids) a.put(x) })
                val line = out.toString()
                if (ids.isEmpty()) { for (c in conns.values) c.send(line); onLocal(out) }
                else { ids.add(from); for (id in ids) { if (id == 0) onLocal(out) else conns[id]?.send(line) } }
            }
            "leave" -> { conns[from]?.close() }
            "cl" -> if (p != null && settings.game == "combat") m.optJSONObject("lo")?.let { if (it.toString().length < 600) cLoadouts[from] = it }
            "mv" -> if (p != null && state == "lobby" && settings.game == "combat") {
                val map = m.optString("map")
                if (map.length in 1..20) { cVotes[from] = map; broadcastVotes() }
            }
            "cq" -> if (p != null) cQuit.add(from)
            "cw" -> if (specs.containsKey(from) && settings.game == "combat") cWatch[from] = m.optInt("i").coerceIn(0, 63)
            "fpos" -> if (p != null && state == "lobby") {
                val arr = JSONArray()
                    .put(from)
                    .put(m.optDouble("x", 0.0))
                    .put(m.optDouble("y", 0.0))
                    .put(m.optDouble("z", 0.0))
                    .put(m.optDouble("yaw", 0.0))
                    .put(m.optDouble("pit", 0.0))
                    .put(m.optString("pl", "").take(24))
                    .put(p.name)
                fleetPos[from] = arr
            }
            "fleet_go" -> if (from == 0 && state == "lobby") {
                val out = JSONObject().put("t", "fleet_go").put("game", settings.game).put("pl", m.optString("pl", settings.game))
                val line = out.toString()
                for (c in conns.values) c.send(line)
                onLocal(out)
            }
            "ci" -> if (p != null && state == "playing" && settings.game == "combat") synchronized(cInputs) {
                // newest buttons win; presses are kept until the host has used them
                val acts = cInputs[from]?.optJSONArray("a") ?: JSONArray()
                val more = m.optJSONArray("a")
                if (more != null) for (i in 0 until more.length()) if (acts.length() < 6) acts.put(more.optString(i))
                cInputs[from] = m.put("a", acts)
            }
        }
    }

    // ---- Combat Arena (the host's engine; this class only carries buttons and screens)
    /** Arena votes of the people who are still here: map id -> count. */
    fun mapVotes(): Map<String, Int> = cVotes.filterKeys { it == 0 || isConnected(it) }.values.groupingBy { it }.eachCount()

    private fun broadcastVotes() {
        val o = JSONObject()
        for ((map, n) in mapVotes()) o.put(map, n)
        val msg = JSONObject().put("t", "votes").put("v", o)
        onLocal(msg)
        for (c in conns.values) c.send(msg.toString())
    }

    fun combatLoadout(id: Int): JSONObject = cLoadouts[id] ?: JSONObject()

    fun takeCombatInputs(): Map<Int, JSONObject> = synchronized(cInputs) {
        val out = HashMap<Int, JSONObject>()
        for ((id, m) in cInputs) {
            out[id] = JSONObject(m.toString())
            m.put("a", JSONArray())
        }
        out
    }

    /** True when this friend left the match or the room. */
    /** Combat Arena spectators that are still here, with the seat each one follows. */
    fun combatWatches(): Map<Int, Int> = spectatorIds().associateWith { cWatch[it] ?: 0 }

    fun combatGone(id: Int): Boolean = id in cQuit || !isConnected(id)

    /** A screen for one friend. Old screens are worthless, so a slow phone simply skips some. */
    fun sendView(id: Int, line: String, mustArrive: Boolean) {
        if (id in cQuit) return
        val c = conns[id] ?: return
        if (mustArrive || c.q.size < 3) c.send(line)
    }

    fun finishCombat() {
        if (state != "playing" || settings.game != "combat") return
        state = "ended"
        broadcastRoster()
    }

    /** The host stopped the match: everybody goes back to the lobby. */
    fun abortCombat() {
        if (state != "playing" || settings.game != "combat") return
        state = "lobby"
        broadcastRoster()
    }

    private fun sendTo(id: Int, m: JSONObject) { if (id == 0) onLocal(m) else conns[id]?.send(m.toString()) }

    // ---- chess bracket
    private fun matchMsg(m: BMatch, to: Int): JSONObject {
        val opp = if (m.a == to) m.b else m.a
        val white = (bracket?.whiteOf(m) ?: m.a) == to
        return JSONObject().put("t", "cmatch").put("mid", m.mid).put("opp", opp).put("on", players[opp]?.name ?: "?").put("mn", players[to]?.name ?: "?")
            .put("white", white).put("base", settings.chessBase).put("inc", settings.chessInc)
    }

    private fun bracketJson(): JSONObject {
        val b = bracket
        val rounds = JSONArray()
        if (b != null) for (r in b.rounds) {
            val ra = JSONArray()
            for (m in r) ra.put(JSONObject().put("m", m.mid).put("a", m.a).put("b", m.b).put("w", m.winner).put("s", m.started))
            rounds.put(ra)
        }
        return JSONObject().put("t", "bracket").put("rounds", rounds).put("champ", b?.champion ?: -1).put("done", b?.roundDone() ?: false)
    }

    fun broadcastBracket() {
        val j = bracketJson(); val line = j.toString()
        for (c in conns.values) c.send(line)
        onLocal(j)
    }

    private val staking get() = settings.stakeC > 0 || settings.stakeD > 0
    @Volatile private var paid = false

    private fun dropUnstaked() {
        if (!staking) return
        for (p in players.values) if (p.id != 0 && !p.staked) { conns[p.id]?.let { it.send(JSONObject().put("t", "reject").put("reason", "Stake missing").toString()); it.close() } }
    }

    /** Winner takes the whole pot (stake × players who staked). Sent once; the winner's phone settles it. */
    private fun payout(winner: Int) {
        if (!staking || paid) return
        paid = true
        val n = players.values.count { it.staked }
        val m = JSONObject().put("t", "payout").put("winner", winner).put("c", settings.stakeC * n).put("d", settings.stakeD * n)
        for (c in conns.values) c.send(m.toString())
        onLocal(m)
    }

    /** Host: starts the bracket (lobby) or the next round (when the current one is complete). */
    fun chessStartRound() {
        if (settings.game != "chess") return
        var b = bracket
        if (b == null) {
            if (state != "lobby") return
            val ids = order.filter { id -> players[id]?.connected == true }
            if (ids.size < 2) return
            dropUnstaked()
            paid = false
            b = Bracket(ids, System.nanoTime())
            bracket = b
            state = "playing"
            val m = JSONObject().put("t", "start").put("game", "chess").put("remMs", 0)
            for (c in conns.values) c.send(m.toString())
            onLocal(m)
        } else {
            if (!b.roundDone() || b.champion >= 0) return
            b.advance()
        }
        if (b.champion >= 0) { state = "ended"; payout(b.champion); broadcastBracket(); broadcastRoster(); return }
        for (m in b.current!!) if (!m.isBye() && !m.started && m.winner == BMatch.UNSET) {
            m.started = true
            sendTo(m.a, matchMsg(m, m.a)); sendTo(m.b, matchMsg(m, m.b))
        }
        finishIfFinal(b)
        broadcastBracket(); broadcastRoster()
    }

    private fun finishIfFinal(b: Bracket) {
        if (b.roundDone() && b.current!!.size == 1) { b.advance(); if (b.champion >= 0) { state = "ended"; payout(b.champion) } }
    }

    private fun chessReport(from: Int, mid: Int, w: Int) {
        val b = bracket ?: return
        val m = b.find(mid) ?: return
        val opp = if (m.a == from) m.b else m.a
        val gone = players[opp]?.connected != true
        when (b.report(mid, from, w, gone)) {
            "done" -> { finishIfFinal(b); broadcastBracket(); broadcastRoster() }
            "replay" -> { sendTo(m.a, matchMsg(m, m.a)); sendTo(m.b, matchMsg(m, m.b)); broadcastBracket() }
        }
    }

    /** Host: back to the lobby for a new bracket. */
    fun chessReset() { if (settings.game == "chess" && state == "ended") { bracket = null; state = "lobby"; paid = false; for (p in players.values) p.staked = false; broadcastBracket(); broadcastRoster() } }

    private fun lifeRequest(from: Int, p: RPlayer) {
        if (settings.game == "aero" && settings.aeroRounds > 1) { sendTo(from, JSONObject().put("t", "life_no").put("why", "no revives in tournaments")); return }
        if (state != "playing" || !p.over || !p.connected) { sendTo(from, JSONObject().put("t", "life_no").put("why", "not available")); return }
        if ((livesUsed[from] ?: 0) >= MAX_LIVES) { sendTo(from, JSONObject().put("t", "life_no").put("why", "no extra lives left")); return }
        if (lifeReqs.containsKey(from)) return
        val askees = players.values.filter { it.id != from && it.connected }.map { it.id }.toSet()
        if (askees.isEmpty()) { sendTo(from, JSONObject().put("t", "life_no").put("why", "nobody to ask")); return }
        val rid = synchronized(lock) { nextRid++ }
        lifeReqs[from] = LifeReq(rid, from, askees, System.currentTimeMillis() + LIFE_WAIT_MS)
        val ask = JSONObject().put("t", "life_ask").put("rid", rid).put("from", from).put("n", p.name)
        for (id in askees) sendTo(id, ask)
        sendTo(from, JSONObject().put("t", "life_wait").put("n", askees.size))
    }

    private fun lifeAnswer(from: Int, rid: Int, ok: Boolean) {
        val lr = lifeReqs.values.firstOrNull { it.rid == rid } ?: return
        if (lr.granted || from !in lr.askees) return
        if (ok) {
            lr.granted = true
            sendTo(lr.requester, JSONObject().put("t", "life_ok").put("rid", rid))
            val done = JSONObject().put("t", "life_done").put("rid", rid)
            for (id in lr.askees) if (id != from) sendTo(id, done)
        } else {
            lr.answered.add(from)
            if (lr.answered.containsAll(lr.askees)) { lifeReqs.remove(lr.requester); sendTo(lr.requester, JSONObject().put("t", "life_no").put("why", "your friends said no")) }
        }
    }

    private fun lifeExpire() {
        val now = System.currentTimeMillis()
        for (lr in lifeReqs.values) if (!lr.granted && now >= lr.expires) {
            lifeReqs.remove(lr.requester)
            sendTo(lr.requester, JSONObject().put("t", "life_no").put("why", "no answer in time"))
            val done = JSONObject().put("t", "life_done").put("rid", lr.rid)
            for (id in lr.askees) sendTo(id, done)
        }
    }

    /** Sends one message to a single connection (id 0 = the host's own UI). */
    fun sendToId(id: Int, m: JSONObject) = sendTo(id, m)

    fun spectatorIds(): List<Int> = conns.values.filter { it.spectator && it.alive }.map { it.id }

    fun isConnected(id: Int): Boolean = id == 0 || (conns[id]?.alive == true)

    /** Host: a table game is over. Ends the room round and settles the stake pot. */
    fun finishTable(winnerId: Int) {
        if (state != "playing" || !tableGame) return
        state = "ended"
        payout(winnerId)
        broadcastRoster()
    }

    fun start(extra: JSONObject? = null) {
        if (state != "lobby") return
        dropUnstaked()
        val now = System.currentTimeMillis()
        val safeMin = settings.durMin.coerceAtLeast(1)
        startMs = now; endMs = now + (if (settings.game == "chess" || settings.game == "combat") 120 else safeMin) * 60_000L
        state = "playing"
        for (p in players.values) { p.score = 0; p.over = false; p.playMs = 0; p.endedAt = 0; p.deadMs = 0 }
        lifeReqs.clear(); livesUsed.clear(); tourScored = false; tRound++
        aps.clear()
        fleetPos.clear()
        synchronized(cInputs) { cInputs.clear() }
        cQuit.clear()
        cWatch.clear()
        epoch++
        val m = JSONObject()
            .put("t", "start")
            .put("game", settings.game)
            .put("remMs", endMs - now)
            .put("mode", settings.aeroMode)
            .put("round", tRound)
            .put("seed", (now and 0x3fffffffL).toInt() or 1)
            .put("ep", epoch)
            .put("bots", settings.combatBots)
            .put("cLimit", settings.combatLimitSec)
            .put("cKill", settings.combatKillTarget)
        if (extra != null) {
            val keys = extra.keys()
            while (keys.hasNext()) { val k = keys.next(); m.put(k, extra.get(k)) }
            val ids = extra.optJSONArray("seat_ids")
            seatIds = if (ids == null) emptyList() else (0 until ids.length()).map { ids.getInt(it) }
        }
        lastStart = m.toString()
        for (c in conns.values) c.send(m.toString())
        onLocal(m)
        broadcastRoster()
    }

    /** Wi-Fi tournament (AeroFlock): placement points per round, cumulative; revives are off. */
    private val tPts = java.util.concurrent.ConcurrentHashMap<Int, Int>()
    @Volatile private var tRound = 0
    @Volatile private var tourScored = false
    private val TOUR_POINTS = intArrayOf(10, 7, 5, 3, 2, 1)

    private fun scoreTour() {
        if (tourScored || settings.game != "aero" || settings.aeroRounds <= 1) return
        tourScored = true
        val rank = RoomLogic.byScore(players.values.filter { it.connected })
        for ((i, p) in rank.withIndex()) tPts[p.id] = (tPts[p.id] ?: 0) + TOUR_POINTS[minOf(i, TOUR_POINTS.size - 1)]
    }

    /** Host: live game & option switch while in lobby (works even after friends joined). */
    fun switchGame(
        newGame: String,
        newMode: String = settings.aeroMode,
        newDurMin: Int = settings.durMin,
        bots: Boolean = settings.combatBots,
        limitSec: Int = settings.combatLimitSec,
        killTarget: Int = settings.combatKillTarget
    ) {
        if (state != "lobby") return
        val tbl = isTableGame(newGame)
        val combat = newGame == "combat"
        // chess (0) and board games (120) use special values; do not carry them into another game
        val fromSpecial = settings.game == "chess" || isTableGame(settings.game)
        val dur = if (fromSpecial && newDurMin == settings.durMin) 5 else newDurMin
        settings.game = newGame
        settings.aeroMode = newMode
        settings.durMin = if (newGame == "chess") 0 else if (tbl) 120 else dur
        settings.maxPlayers = if (tbl) tableSeatMax(newGame) else if (combat) 8 else 100
        settings.combatBots = bots
        settings.combatLimitSec = limitSec
        settings.combatKillTarget = killTarget
        // Combat has no bets: every phone refunds its locked stake when it sees sc = sd = 0
        if (combat) { settings.stakeC = 0; settings.stakeD = 0; cVotes.clear(); for (pl in players.values) pl.staked = false }
        lastStart = ""
        val cfg = JSONObject()
            .put("t", "cfg")
            .put("game", settings.game)
            .put("durMin", settings.durMin)
            .put("mode", settings.aeroMode)
            .put("rounds", settings.aeroRounds)
            .put("bots", settings.combatBots)
            .put("cLimit", settings.combatLimitSec)
            .put("cKill", settings.combatKillTarget)
            .put("sc", settings.stakeC)
            .put("sd", settings.stakeD)
        val line = cfg.toString()
        for (c in conns.values) c.send(line)
        onLocal(cfg)
        broadcastRoster()
    }

    private fun rosterJson(): JSONObject {
        val now = System.currentTimeMillis()
        val arr = JSONArray()
        for (p in (if (settings.game == "chess") order.mapNotNull { players[it] } else players.values.sortedBy { it.id })) {
            if (state == "playing" && !p.over) p.playMs = (now - startMs - p.deadMs).coerceAtLeast(0L).coerceAtMost(settings.durMin * 60_000L)
            arr.put(JSONObject().put("i", p.id).put("n", p.name).put("s", p.score).put("o", p.over).put("ms", p.playMs).put("c", p.connected).put("k", p.staked))
        }
        val rem = if (state == "playing") (endMs - now).coerceAtLeast(0L) else 0L
        val tp = JSONArray(); for ((id, v) in tPts) tp.put(JSONArray().put(id).put(v))
        return JSONObject().put("t", "roster").put("ep", epoch).put("state", state).put("remMs", rem).put("sp", specs.size).put("players", arr)
            .put("game", settings.game).put("mode", settings.aeroMode).put("durMin", settings.durMin)
            .put("bots", settings.combatBots).put("cLimit", settings.combatLimitSec).put("cKill", settings.combatKillTarget)
            .put("tr", tRound).put("trs", settings.aeroRounds).put("tp", tp)
    }

    /** Host: results → back to the lobby for another round. */
    fun reset() {
        if (state == "ended") {
            if (tRound >= settings.aeroRounds) { tRound = 0; tPts.clear() }
            state = "lobby"; paid = false; lastStart = ""
            cQuit.clear(); synchronized(cInputs) { cInputs.clear() }; aps.clear()
            for (p in players.values) p.staked = false
            broadcastRoster()
        }
    }

    fun broadcastRoster() {
        val j = rosterJson()
        val line = j.toString()
        for (c in conns.values) c.send(line)
        onLocal(j)
    }

    /** AeroFlock/Runner ghost positions AND Space Fleet positions: one batched message every 250 ms. */
    private val aps = java.util.concurrent.ConcurrentHashMap<Int, DoubleArray>()

    private fun apLoop() {
        while (!closed) {
            try { Thread.sleep(250) } catch (e: InterruptedException) { break }
            if (state == "lobby" && fleetPos.isNotEmpty()) {
                val arr = JSONArray()
                for ((id, v) in fleetPos.entries) {
                    if (id == 0 || isConnected(id)) arr.put(v)
                }
                if (arr.length() > 0) {
                    val m = JSONObject().put("t", "fps").put("p", arr)
                    val line = m.toString()
                    for (c in conns.values) c.send(line)
                    onLocal(m)
                }
                continue
            }
            if (state != "playing" || (settings.game != "aero" && settings.game != "runner") || aps.isEmpty()) continue
            val arr = org.json.JSONArray()
            for ((id, v) in aps.entries.sortedByDescending { it.value[0] }.take(60)) arr.put(org.json.JSONArray().put(id).put(v[0]).put(v[1]).put(v[2]))
            val m = JSONObject().put("t", "aps").put("p", arr)
            val line = m.toString()
            for (c in conns.values) c.send(line)
            onLocal(m)
        }
    }

    private fun ticker() {
        while (!closed) {
            try { Thread.sleep(1000) } catch (e: InterruptedException) { break }
            if (state == "playing" && settings.game != "chess" && settings.game != "combat") {
                lifeExpire()
                val now = System.currentTimeMillis()
                val live = players.values.filter { it.connected }
                if (now >= endMs || live.all { it.over }) {
                    for (p in players.values) if (!p.over) { p.endedAt = now; p.playMs = (minOf(now, endMs) - startMs).coerceAtLeast(0L) }
                    state = "ended"
                    scoreTour()
                    payout(RoomLogic.byScore(players.values.filter { it.connected && it.staked }).firstOrNull()?.id ?: -1)
                }
            }
            broadcastRoster()
        }
    }

    fun close() {
        closed = true
        val m = JSONObject().put("t", "closed").toString()
        for (c in conns.values) { c.send(m); c.close() }
        try { server?.close() } catch (e: Exception) {}
    }

    companion object { const val PORT = 48124; const val VERSION = 2; const val MAX_LIVES = 2; const val LIFE_WAIT_MS = 20_000L; const val COMBAT_SPECTATORS = 4 }
}

/** Joiner side: one socket to the hub. */
class RoomClient(private val onMsg: (JSONObject) -> Unit, private val onState: (String) -> Unit) {
    @Volatile private var sock: Socket? = null
    @Volatile private var closed = false
    private val q = LinkedBlockingQueue<String>(200)

    fun join(ip: String, token: String, name: String, watch: Boolean = false, peek: Boolean = false) {
        closed = false
        Thread {
            try {
                val s = Socket()
                s.connect(InetSocketAddress(ip, RoomHub.PORT), 5000)
                s.tcpNoDelay = true
                sock = s
                val os = s.getOutputStream()
                os.write((JSONObject().put("t", "hello").put("token", token).put("name", name).put("role", if (watch) "watch" else "play").put("peek", peek).put("v", RoomHub.VERSION).toString() + "\n").toByteArray()); os.flush()
                Thread { try { while (!closed) { val l = q.take(); if (l.isEmpty()) break; os.write((l + "\n").toByteArray()); os.flush() } } catch (e: Exception) {} }.start()
                val ins = s.getInputStream()
                while (!closed) {
                    val line = readLine(ins, 262_144) ?: break
                    val msg = try { JSONObject(line) } catch (e: Exception) { null }
                    if (msg != null) {
                        try { onMsg(msg) } catch (e: Exception) {}
                        // A peek (or a reject) ends with the host closing the socket. That EOF is expected: mark this
                        // client closed HERE so no stale "lost" event can ever reach the UI (the old "connection fail" bug).
                        val tt = msg.optString("t")
                        if (tt == "reject" || (peek && tt == "info")) { closed = true; q.offer(""); try { s.close() } catch (e: Exception) {}; break }
                    }
                }
            } catch (e: Exception) { if (!closed) onState("failed") }
            if (!closed) onState("lost")
        }.start()
    }

    fun send(o: JSONObject) { q.offer(o.toString()) }

    fun close() {
        closed = true
        q.offer("")
        try { sock?.close() } catch (e: Exception) {}
    }
}
