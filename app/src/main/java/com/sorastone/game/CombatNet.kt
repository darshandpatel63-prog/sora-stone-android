package com.sorastone.game

import android.app.AlertDialog
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Combat Arena with friends (Friends → Create room).
 * The host's phone runs the only engine. Friends send their buttons ("ci") and receive
 * their own screen ("cv"), so a friend's phone cannot change health, damage or score.
 */

private const val SEND_MS = 33L

/** My look and weapons, sent to the host from the lobby. */
internal fun GameView.combatRoomHello() {
    val s = csave() ?: return
    val lo = JSONObject()
    for (k in arrayOf("primary", "attach", "nade", "skill", "pet", "skin", "wskin")) lo.put(k, s.optString(k))
    lo.put("passives", s.optJSONArray("passives") ?: JSONArray())
    room.client?.send(JSONObject().put("t", "cl").put("lo", lo))
}

/** Lobby: pick the arena you would like; the most wanted one is played. */
internal fun GameView.combatVoteDialog() {
    val maps = ccat()?.optJSONArray("maps") ?: return
    val names = Array(maps.length()) { maps.getJSONObject(it).optString("name") }
    try {
        AlertDialog.Builder(context).setTitle("Vote for an arena")
            .setItems(names) { _, i ->
                val id = maps.getJSONObject(i).optString("id")
                room.myVote = id
                roomSend(JSONObject().put("t", "mv").put("map", id))
                invalidate()
            }.show()
    } catch (e: Exception) {}
}

/** The arena with most votes; the host's own choice wins a tie or when nobody voted. */
private fun GameView.combatVotedMap(): String {
    val mine = csave()?.optString("map") ?: ""
    val votes = room.hub?.mapVotes() ?: return mine
    val best = votes.values.maxOrNull() ?: return mine
    val top = votes.filterValues { it == best }.keys
    return if (mine in top) mine else top.sorted().first()
}

internal fun GameView.combatVoteText(): String {
    val maps = ccat()?.optJSONArray("maps") ?: return ""
    val names = HashMap<String, String>()
    for (i in 0 until maps.length()) maps.getJSONObject(i).let { names[it.optString("id")] = it.optString("name") }
    return room.votes.entries.sortedByDescending { it.value }.joinToString("  ·  ") { "${names[it.key] ?: it.key} ${it.value}" }
}

/** Host pressed START in the lobby. */
internal fun GameView.combatRoomStart() {
    val r = room
    val hub = r.hub ?: return
    if (hub.state != "lobby") return
    val ids = r.players.filter { it.id != 0 && it.connected }.map { it.id }.take(7)
    if (ids.isEmpty()) return
    val guests = JSONArray()
    for (id in ids) {
        val name = r.players.first { it.id == id }.name
        guests.put(JSONObject().put("name", name).put("lo", hub.combatLoadout(id)))
    }
    val out = xcmd(
        "cb_room_new",
        args(
            "mode" to r.aeroMode,
            "name" to r.name,
            "guests" to guests,
            "map" to combatVotedMap(),
            "bots" to r.combatBots,
            "limit_sec" to r.combatLimitSec,
            "kill_target" to r.combatKillTarget
        )
    ).optJSONObject("cb")
    val view = out?.optJSONObject("view")
    if (view == null) { notice = "Could not start the match"; noticeAt = t; return }
    cbt.hostView = view
    val seats = JSONArray().put(0)
    for (id in ids) seats.put(id)
    hub.start(JSONObject().put("map", out.getJSONObject("map")).put("names", out.getJSONArray("names")).put("seat_ids", seats))
}

/** "start" arrived (host and friends). */
internal fun GameView.combatRoomBegin(m: JSONObject) {
    val r = room
    val seats = m.optJSONArray("seat_ids") ?: return
    val ids = (0 until seats.length()).map { seats.getInt(it) }
    val seat = if (r.spectator) 0 else ids.indexOf(r.myId)
    val map = m.optJSONObject("map")
    val names = m.optJSONArray("names")
    if (seat < 0 || map == null || names == null) return
    val g = cbt
    g.net = if (r.hub != null) 1 else if (r.spectator) 3 else 2
    g.watchSeat = 0
    g.replayClear()
    g.seatIds = ids
    g.map = map
    g.names = (0 until names.length()).map { names.getString(it) }
    g.v = if (g.net == 1) g.hostView else null
    g.target = null
    g.last = null
    g.done = false; g.overAt = 0L; g.paused = false; g.sentOver = false
    g.releaseAll()
    g.wasAlive = true
    g.fx.clear(); g.feed.clear()
    g.camSet = false; g.shake = 0f; g.hurtAt = 0L; g.hitMarkAt = 0L
    g.lastT = t; g.startAt = t; g.lastSent = 0L
    g.banner = if (g.net == 3) "YOU ARE WATCHING" else "FRIENDS MATCH"; g.bannerAt = t
    g.screen = "play"
    r.playing = !r.spectator; r.watch = r.spectator; r.dash = false; r.confirmLeave = false
    ui = "combat"
    sfx.play("start")
}

/** One frame of a friends match. `inp` holds my buttons. */
internal fun GameView.combatRoomStep(dt: Long, inp: JSONObject) {
    val g = cbt
    val r = room
    if (g.net == 1) {
        val hub = r.hub ?: return
        val remote = JSONArray()
        val drop = JSONArray()
        val inputs = hub.takeCombatInputs()
        for ((seat, id) in g.seatIds.withIndex()) {
            if (seat == 0) continue
            if (hub.combatGone(id)) drop.put(seat)
            else inputs[id]?.let { remote.put(it.put("i", seat)) }
        }
        val over = g.v?.optBoolean("over") == true
        val send = t - g.lastSent >= SEND_MS
        val watches = if (send) hub.combatWatches() else emptyMap()
        if (watches.isNotEmpty()) inp.put("watch", JSONArray(watches.values.distinct()))
        inp.put("r", remote).put("drop", drop).put("all", send)
        if (over) return
        val nv = game.sim("combat", dt.toInt(), inp.toString())
        if (!nv.has("f")) return
        // the moment the match ends everybody must get the last screen
        val ended = nv.optBoolean("over")
        var all = nv
        if (ended && !nv.has("vs")) {
            val ask = JSONObject().put("all", true).put("watch", JSONArray(hub.combatWatches().values.distinct()))
            all = game.sim("combat", 0, ask.toString())
        }
        val others = all.optJSONArray("vs")
        if (others != null) {
            g.lastSent = t
            for (i in 0 until others.length()) {
                val pair = others.getJSONArray(i)
                val id = g.seatIds.getOrNull(pair.getInt(0)) ?: continue
                hub.sendView(id, JSONObject().put("t", "cv").put("v", pair.getJSONObject(1)).toString(), ended)
            }
            val ws = all.optJSONArray("ws")
            if (ws != null) for ((id, followed) in hub.combatWatches()) {
                for (i in 0 until ws.length()) {
                    val pair = ws.getJSONArray(i)
                    if (pair.getInt(0) == followed) hub.sendView(id, JSONObject().put("t", "cv").put("v", pair.getJSONObject(1)).toString(), ended)
                }
            }
        }
        nv.remove("vs")
        nv.remove("ws")
        g.v = nv
        combatEvents(nv.optJSONArray("ev"))
    } else {
        val c = r.client ?: return
        // presses go at once, held buttons about 30 times a second
        if ((inp.optJSONArray("a")?.length() ?: 0) > 0 || t - g.lastSent >= SEND_MS) {
            g.lastSent = t
            c.send(inp.put("t", "ci"))
        }
        combatSmooth(dt)
    }
}

/** A new screen from the host (friend's phone). */
internal fun GameView.combatRoomView(m: JSONObject) {
    val g = cbt
    if (!(g.net == 2 && room.playing || g.net == 3) || g.done) return
    val nv = m.optJSONObject("v") ?: return
    if (!nv.has("f")) return
    combatGlide(nv)
    combatEvents(nv.optJSONArray("ev"))
}

/** Show a newer screen, letting fighters glide from where they are drawn now. */
internal fun GameView.combatGlide(nv: JSONObject) {
    val g = cbt
    // keep what is on screen so fighters glide to their new places
    val old = g.v?.optJSONArray("f")
    val f = nv.getJSONArray("f")
    val target = FloatArray(f.length() * 2)
    for (i in 0 until f.length()) {
        val a = f.getJSONArray(i)
        target[i * 2] = a.getDouble(2).toFloat()
        target[i * 2 + 1] = a.getDouble(3).toFloat()
        val o = old?.optJSONArray(i)
        if (o != null && abs(o.getDouble(2) - a.getDouble(2)) < 70.0 && abs(o.getDouble(3) - a.getDouble(3)) < 70.0) {
            a.put(2, o.getDouble(2)); a.put(3, o.getDouble(3))
        }
    }
    g.target = target
    g.v = nv
}

/** Between two screens from the host: move fighters and bullets a little every frame. */
internal fun GameView.combatSmooth(dt: Long) {
    val g = cbt
    val v = g.v ?: return
    val target = g.target ?: return
    val f = v.optJSONArray("f") ?: return
    val k = (dt / 45f).coerceIn(0f, 1f)
    for (i in 0 until minOf(f.length(), target.size / 2)) {
        val a = f.getJSONArray(i)
        a.put(2, a.getDouble(2) + (target[i * 2] - a.getDouble(2)) * k)
        a.put(3, a.getDouble(3) + (target[i * 2 + 1] - a.getDouble(3)) * k)
    }
    val b = v.optJSONArray("b") ?: return
    for (i in 0 until b.length()) {
        val s = b.getJSONArray(i)
        s.put(0, s.getDouble(0) + s.getDouble(2) * dt / 16.0)
        s.put(1, s.getDouble(1) + s.getDouble(3) * dt / 16.0)
    }
}

/** The match on screen is finished: free the host's engine and keep the result. */
internal fun GameView.combatRoomFinished() {
    val g = cbt
    if (g.net == 1) {
        xcmd("cb_finish")
        room.hub?.finishCombat()
    }
}

/** "Back to room" on the result screen, or "Leave match" from the pause screen. */
internal fun GameView.combatRoomBack() {
    val g = cbt
    val r = room
    if (g.net == 1) {
        if (!g.done) xcmd("cb_finish")
        val hub = r.hub
        if (g.done) hub?.reset() else hub?.abortCombat()
    } else if (g.net == 2 && !g.done) {
        r.client?.send(JSONObject().put("t", "cq"))
    }
    val watched = g.net == 3
    combatRoomClose()
    r.playing = false; r.dash = false; r.screen = if (watched) "spectate" else "lobby"
    ui = "room"
    xcmd("cb_break")
}

/** Forget the match (also when the room itself closes). */
internal fun GameView.combatRoomClose() {
    val g = cbt
    if (g.net == 1 && !g.done) xcmd("cb_finish")
    if (g.net != 0) {
        g.net = 0; g.screen = "menu"; g.v = null; g.hostView = null; g.target = null; g.paused = false
        g.replayClear()
        g.releaseAll()
    }
}

/** Spectator: follow the next (or previous) fighter who is still standing. */
internal fun GameView.combatWatchStep(d: Int) {
    val g = cbt
    val f = g.v?.optJSONArray("f") ?: return
    val n = f.length()
    if (n == 0) return
    var seat = g.watchSeat
    for (step in 1..n) {
        seat = ((seat + d) % n + n) % n
        if (f.getJSONArray(seat).getInt(6) and 1 != 0) break
    }
    g.watchSeat = seat
    g.camSet = false
    room.client?.send(JSONObject().put("t", "cw").put("i", seat))
}
