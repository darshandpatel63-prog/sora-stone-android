package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject

/**
 * Replay of the last seconds of a match. Pictures of the screen are kept in memory
 * only; nothing is written to the save, the disk or the network.
 */
class ReplayFrame(val at: Long, val view: String)

private const val EVERY_MS = 50L
private const val KEEP_MS = 8000L
private const val SLOW_MS = 1500L // the very end plays in slow motion

internal fun CombatUi.replayClear() {
    rec.clear(); recEv.clear(); recAt = 0L
    replaying = false; replayEnd = null
}

/** Called once per frame while the match runs. */
internal fun GameView.combatRecord() {
    val g = cbt
    val v = g.v ?: return
    if (t - g.recAt < EVERY_MS) return
    // a finished match stands still: keep only a little of it
    if (v.optBoolean("over") && g.overAt != 0L && t - g.overAt > 500L) return
    g.recAt = t
    // the events of all frames since the last picture travel with this one
    val own = v.opt("ev")
    v.put("ev", JSONArray(g.recEv))
    g.rec.addLast(ReplayFrame(t, v.toString()))
    if (own != null) v.put("ev", own) else v.remove("ev")
    g.recEv.clear()
    while (g.rec.isNotEmpty() && t - g.rec.first().at > KEEP_MS) g.rec.removeFirst()
}

internal fun GameView.combatReplayStart() {
    val g = cbt
    if (g.rec.isEmpty()) return
    g.replayEnd = g.v
    g.replaying = true
    g.replayPos = 0f
    g.replayNext = 0
    g.target = null
    g.v = JSONObject(g.rec.first().view)
    g.fx.clear(); g.feed.clear()
    g.bannerAt = 0L; g.hurtAt = 0L; g.hitMarkAt = 0L; g.shake = 0f
    g.camSet = false; g.wasAlive = true
}

internal fun GameView.combatReplayStop() {
    val g = cbt
    if (!g.replaying) return
    g.replaying = false
    g.v = g.replayEnd
    g.replayEnd = null
    g.target = null
    g.fx.clear(); g.feed.clear()
    g.camSet = false
}

internal fun GameView.combatReplayStep(dt: Long) {
    val g = cbt
    if (g.rec.isEmpty()) { combatReplayStop(); return }
    val first = g.rec.first().at
    val length = g.rec.last().at - first
    val step = if (length - g.replayPos < SLOW_MS) dt * 0.4f else dt.toFloat()
    g.replayPos += step
    while (g.replayNext < g.rec.size && g.rec[g.replayNext].at - first <= g.replayPos) {
        val nv = JSONObject(g.rec[g.replayNext].view)
        combatGlide(nv)
        combatEvents(nv.optJSONArray("ev"))
        g.replayNext++
    }
    combatSmooth(step.toLong())
    if (g.replayPos > length + 900f) combatReplayStop()
}

internal fun GameView.drawReplayBar(c: Canvas) {
    val g = cbt
    if (g.rec.isEmpty()) return
    val k = cu
    val length = (g.rec.last().at - g.rec.first().at).coerceAtLeast(1L)
    textC(c, if (length - g.replayPos < SLOW_MS) "⏪ REPLAY · slow motion" else "⏪ REPLAY", w / 2f, h * 0.22f, 16f * k, Color.WHITE, true)
    val y = h - 46f * k
    fillP.shader = null
    fillP.color = 0x66FFFFFF
    c.drawRect(w * 0.2f, y, w * 0.8f, y + 4f * k, fillP)
    fillP.color = 0xFF63E6FF.toInt()
    c.drawRect(w * 0.2f, y, w * 0.2f + w * 0.6f * (g.replayPos / length).coerceIn(0f, 1f), y + 4f * k, fillP)
    button(c, RectF(w / 2f - 60f * k, h - 36f * k, w / 2f + 60f * k, h - 6f * k), "✕ Close", 0x80141B36.toInt(), Color.WHITE, true, 13f * k) { combatReplayStop() }
}
