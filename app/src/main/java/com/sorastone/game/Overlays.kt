package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import kotlin.math.min

fun adCopy(p: String): Pair<String, String> = when {
    p == "revive" -> "Second Breath" to "Clears the centre 3×3 and deals a fresh playable tray"
    p == "bomb" -> "+1 Bomb charge 💣" to "Blast a 3×3 area"
    p == "lightning" -> "+1 Lightning charge ⚡" to "Clear a full row or column"
    p == "prism" -> "+1 Rainbow Prism 🌈" to "Detonate a 9-cell star"
    p == "hammer" -> "+1 Stone Hammer 🔨" to "Shatter a single stone"
    p == "undo" -> "Extra Undo ↶" to "Take back your last move"
    p == "hint" -> "Extra Hint 💡" to "Highlights the best move"
    p == "refresh" -> "Fresh tray 🔄" to "Deal a new set of three pieces"
    p == "watch_diamonds" -> "Diamond ladder 💎" to "Earn diamonds (10 → 30 → 50)"
    p == "watch_coins" -> "Bonus coins 🪙" to "+40 coins"
    p == "double_run_rewards" -> "2× run rewards" to "Doubles this run's coins & diamonds"
    p == "nm_swap2" -> "Swap tool ⇄" to "Swap two touching tiles"
    p == "nm_swap4" -> "Swap-4 tool ✣" to "Swap two pairs of tiles anywhere"
    p == "nm_undo" -> "Extra Undo ↶" to "Take back your last merge"
    p == "nm_hint" -> "Extra Hint 💡" to "Highlights a good group to trace"
    p == "nm_shuffle" -> "Shuffle 🔀" to "Rearranges the tiles so new groups appear"
    p == "nm_remove" -> "Remove tool 🔨" to "Remove any single tile"
    p == "nm_bomb" -> "Bomb 💣" to "Blast a 3×3 area"
    p == "af_revive" -> "Second Wind 🐦" to "Keep flying from where you crashed"
    p == "af_double" -> "2× wallet reward" to "Doubles this run's coin reward (daily cap applies)"
    p == "rn_revive" -> "Second Chance 🏃" to "Continue your run once"
    p == "gf_revive" -> "Second Chance 🌀" to "Continue your Gravity Flip run once"
    p == "2048_undo" -> "Extra Undo ↶" to "Take back your last 2048 move"
    p == "2048_hint" -> "Extra Hint 💡" to "Shows a good swipe direction"
    p == "2048_revive" -> "Extra Life ❤️" to "Clears the smallest tiles so you can keep going"
    p.startsWith("double_task:") -> "2× mission reward" to "Doubles the reward you are claiming"
    p.startsWith("trial:") -> "Free trial" to "Use this item free for 24–48 hours"
    else -> "Reward" to "Watch to earn your reward"
}

private const val AD_SECONDS = 5000L

private fun GameView.dim(c: Canvas, a: Float) {
    fillRR(c, RectF(0f, 0f, w, h), 0f, Color.argb((255 * a).toInt(), 0, 0, 0))
}

fun GameView.drawOverlays(c: Canvas) {
    val th = theme
    val r = run
    // ---------------------------------------------------------- revive / game over (play screen)
    if (ui == "play" && r != null && t >= endOverlayAt && endOverlayAt > 0L) {
        if (r.reviveOffer) {
            hits.clear()
            dim(c, 0.6f)
            val card = RectF(24f * u, h * 0.28f, w - 24f * u, h * 0.28f + 250f * u)
            fillRR(c, card, 24f * u, th.surfaceBg); strokeRR(c, card, 24f * u, th.accent, 2f * u)
            textC(c, "No moves left", card.centerX(), card.top + 38f * u, 24f * u, th.text, true)
            textC(c, "Take a Second Breath?", card.centerX(), card.top + 72f * u, 15f * u, th.accent, true)
            textC(c, "Clears the centre 3×3 and deals a fresh tray", card.centerX(), card.top + 98f * u, fit("Clears the centre 3×3 and deals a fresh tray", 12f * u, card.width() - 24f * u), th.muted)
            button(c, RectF(card.left + 20f * u, card.top + 128f * u, card.right - 20f * u, card.top + 182f * u), "▶  Watch ad · Revive", th.accent, th.accentText, true, 16f * u) { cmd("request_ad", args("purpose" to "revive")) }
            button(c, RectF(card.left + 20f * u, card.top + 192f * u, card.right - 20f * u, card.top + 236f * u), "No thanks", al(th.divider, 0.25f), th.text, true, 14f * u) { cmd("revive_decline") }
        } else if (uiScreen == "gameover") {
            drawGameOver(c)
        }
    }
    // ---------------------------------------------------------- celebration banner
    val cb = celeb
    if (cb != null) {
        val age = t - cb.start
        if (age > 2800L) celeb = null else {
            val k = if (age < 250L) age / 250f else 1f
            val fade = if (age > 2400L) (2800L - age) / 400f else 1f
            dim(c, 0.35f * fade)
            val ch = 190f * u * (0.8f + 0.2f * k)
            val card = RectF(30f * u, h * 0.5f - ch / 2f, w - 30f * u, h * 0.5f + ch / 2f)
            fillRR(c, card, 24f * u, al(th.surfaceBg, fade)); strokeRR(c, card, 24f * u, al(th.accent, fade), 2.5f * u)
            val icon = when (cb.kind) { "diamonds" -> "💎"; "coins" -> "🪙"; else -> "✨" }
            textC(c, icon, card.centerX(), card.top + 44f * u, 38f * u, Color.WHITE)
            textC(c, cb.title, card.centerX(), card.top + 90f * u, fit(cb.title, 19f * u, card.width() - 24f * u, true), al(th.text, fade), true)
            if (cb.sub.isNotEmpty()) textC(c, cb.sub, card.centerX(), card.top + 116f * u, fit(cb.sub, 12f * u, card.width() - 24f * u), al(th.muted, fade))
            if (cb.amount.isNotEmpty()) textC(c, cb.amount, card.centerX(), card.top + 150f * u, fit(cb.amount, 22f * u, card.width() - 24f * u, true), al(th.accent, fade), true)
        }
    }
    // ---------------------------------------------------------- simulated interstitial
    if (interDue > 0L && t >= interDue && adPurpose == null && nm.path.isEmpty()) {
        interDue = 0L; interOpen = true; interOpenAt = t
    }
    if (interOpen) {
        hits.clear()
        dim(c, 0.94f)
        val card = RectF(24f * u, h * 0.2f, w - 24f * u, h * 0.2f + 340f * u)
        fillRR(c, card, 24f * u, th.surfaceBg); strokeRR(c, card, 24f * u, th.surfaceBorder, 1.5f * u)
        textC(c, "TEST INTERSTITIAL · SIMULATED", card.centerX(), card.top + 26f * u, 11f * u, th.muted, true)
        val ad = RectF(card.left + 20f * u, card.top + 44f * u, card.right - 20f * u, card.top + 210f * u)
        fillRR(c, ad, 16f * u, al(th.accent, 0.18f))
        textC(c, "Full-screen ad would play here", ad.centerX(), ad.centerY(), 13f * u, th.muted, true)
        if (interReason.isNotEmpty()) textC(c, interReason, card.centerX(), card.top + 234f * u, fit(interReason, 12f * u, card.width() - 24f * u), th.muted)
        val left = 3000L - (t - interOpenAt)
        val b = RectF(card.left + 24f * u, card.top + 262f * u, card.right - 24f * u, card.top + 310f * u)
        if (left <= 0L) {
            button(c, b, "✕  Close & continue", th.accent, th.accentText, true, 16f * u) { interOpen = false }
        } else {
            fillRR(c, b, b.height() / 2.6f, al(th.divider, 0.25f))
            textC(c, "You can close in ${left / 1000L + 1L}s", b.centerX(), b.centerY(), 14f * u, th.muted, true)
        }
    }
    // ---------------------------------------------------------- tool offer: rewarded ad OR diamonds
    val offerP = offer
    if (offerP != null && adPurpose == null) {
        hits.clear()
        dim(c, 0.86f)
        val card = RectF(24f * u, h * 0.2f, w - 24f * u, h * 0.2f + 350f * u)
        fillRR(c, card, 24f * u, th.surfaceBg); strokeRR(c, card, 24f * u, th.surfaceBorder, 1.5f * u)
        val (title, desc) = adCopy(offerP)
        textC(c, "Out of free uses", card.centerX(), card.top + 34f * u, 13f * u, th.muted, true)
        textC(c, title, card.centerX(), card.top + 70f * u, fit(title, 22f * u, card.width() - 24f * u, true), th.text, true)
        textC(c, desc, card.centerX(), card.top + 98f * u, fit(desc, 12.5f * u, card.width() - 24f * u), th.muted)
        val dia = game.state.getJSONObject("profile").getLong("diamonds")
        textC(c, "💎 You have $dia", card.centerX(), card.top + 124f * u, 13f * u, th.text, true)
        button(c, RectF(card.left + 22f * u, card.top + 146f * u, card.right - 22f * u, card.top + 196f * u), "▶  Watch ad  ·  +1 use", th.accent, th.accentText, true, 16f * u) {
            offer = null; adPurpose = offerP; adStart = t
        }
        val b1 = RectF(card.left + 22f * u, card.top + 204f * u, card.right - 22f * u, card.top + 248f * u)
        val b2 = RectF(card.left + 22f * u, card.top + 256f * u, card.right - 22f * u, card.top + 300f * u)
        button(c, b1, "💎 100  ·  +1 use", al(th.text, if (dia >= 100) 0.14f else 0.05f), al(th.text, if (dia >= 100) 1f else 0.4f), true, 14f * u) { offer = null; cmd("buy_tool", args("purpose" to offerP, "qty" to 1)) }
        button(c, b2, "💎 200  ·  +2 uses", al(th.text, if (dia >= 200) 0.14f else 0.05f), al(th.text, if (dia >= 200) 1f else 0.4f), true, 14f * u) { offer = null; cmd("buy_tool", args("purpose" to offerP, "qty" to 2)) }
        val no = RectF(card.left + 22f * u, card.top + 306f * u, card.right - 22f * u, card.top + 340f * u)
        button(c, no, "Not now", al(th.text, 0.0f), th.muted, true, 13f * u) { offer = null; cmd(if (offerP.startsWith("nm_")) "nm_cancel_ad" else "2048_cancel_ad") }
        return
    }
    // ---------------------------------------------------------- simulated rewarded ad
    val p = adPurpose
    if (p != null) {
        hits.clear()
        dim(c, 0.82f)
        val (title, desc) = adCopy(p)
        val card = RectF(24f * u, h * 0.22f, w - 24f * u, h * 0.22f + 330f * u)
        fillRR(c, card, 24f * u, th.surfaceBg); strokeRR(c, card, 24f * u, th.surfaceBorder, 1.5f * u)
        textC(c, "TEST AD · SIMULATED", card.centerX(), card.top + 26f * u, 11f * u, th.muted, true)
        val ad = RectF(card.left + 20f * u, card.top + 44f * u, card.right - 20f * u, card.top + 150f * u)
        fillRR(c, ad, 16f * u, al(th.accent, 0.18f))
        textC(c, "▶", ad.centerX(), ad.centerY() - 8f * u, 34f * u, th.accent, true)
        textC(c, "Your ad would play here", ad.centerX(), ad.centerY() + 26f * u, 12f * u, th.muted)
        textC(c, title, card.centerX(), card.top + 180f * u, fit(title, 18f * u, card.width() - 24f * u, true), th.text, true)
        textC(c, desc, card.centerX(), card.top + 204f * u, fit(desc, 12f * u, card.width() - 24f * u), th.muted)
        val elapsed = t - adStart
        val done = elapsed >= AD_SECONDS
        progressBar(c, RectF(card.left + 30f * u, card.top + 226f * u, card.right - 30f * u, card.top + 236f * u), min(1f, elapsed / AD_SECONDS.toFloat()), th.accent)
        val b = RectF(card.left + 24f * u, card.top + 252f * u, card.right - 24f * u, card.top + 300f * u)
        if (done) {
            button(c, b, "🎁  Claim reward", th.accent, th.accentText, true, 16f * u) {
                adPurpose = null
                cmd("reward_complete", args("purpose" to p))
            }
        } else {
            val secs = ((AD_SECONDS - elapsed) / 1000L) + 1L
            fillRR(c, b, b.height() / 2.6f, al(th.divider, 0.25f))
            textC(c, "Reward in ${secs}s", b.centerX(), b.centerY(), 14f * u, th.muted, true)
        }
        // closing early never grants a reward
        val x = RectF(card.right - 44f * u, card.top + 6f * u, card.right - 6f * u, card.top + 44f * u)
        textC(c, "✕", x.centerX(), x.centerY(), 18f * u, th.muted, true)
        addHit(x) { adPurpose = null; notice = "Ad closed early — no reward"; noticeAt = t }
    }
}

private fun GameView.drawGameOver(c: Canvas) {
    val th = theme
    val s = game.snapshot ?: return
    val r = run ?: return
    hits.clear()
    dim(c, 0.62f)
    val card = RectF(20f * u, h * 0.12f, w - 20f * u, h * 0.12f + 470f * u)
    fillRR(c, card, 26f * u, th.surfaceBg); strokeRR(c, card, 26f * u, th.accent, 2f * u)
    val victory = s.getBoolean("victory")
    textC(c, if (victory) "🌸 DAILY COMPLETE" else "RUN COMPLETE", card.centerX(), card.top + 36f * u, fit(if (victory) "🌸 DAILY COMPLETE" else "RUN COMPLETE", 24f * u, card.width() - 24f * u, true), th.text, true)
    textC(c, fmt(s.getLong("score")), card.centerX(), card.top + 86f * u, 44f * u, th.accent, true)
    if (s.getBoolean("newBest")) textC(c, "★ NEW BEST ★", card.centerX(), card.top + 120f * u, 14f * u, th.blossomCore, true)
    else textC(c, "BEST " + fmt(s.getLong("best")), card.centerX(), card.top + 120f * u, 13f * u, th.muted, true)
    val stats = listOf(
        "Lines cleared" to s.getInt("lines").toString(),
        "Best combo" to "×" + s.getInt("maxStreak"),
        "Moves" to s.getInt("moves").toString(),
        "Coins earned" to "🪙 " + fmt(s.getLong("coins")),
        "Diamonds earned" to "💎 " + fmt(s.getLong("diamonds"))
    )
    var y = card.top + 156f * u
    for ((k, v) in stats) {
        textL(c, k, card.left + 28f * u, y, 14f * u, th.muted)
        textR(c, v, card.right - 28f * u, y, 15f * u, th.text, true)
        y += 28f * u
    }
    val mode = s.getString("mode")
    var by = card.top + 310f * u
    if (!r.doubleClaimed) {
        button(c, RectF(card.left + 20f * u, by, card.right - 20f * u, by + 46f * u), "2× rewards ▶ ad", al(th.accent, 0.2f), th.text, true, 15f * u) { cmd("request_ad", args("purpose" to "double_run_rewards")) }
    }
    by += 56f * u
    button(c, RectF(card.left + 20f * u, by, card.right - 20f * u, by + 50f * u), "Play again", th.accent, th.accentText, true, 16f * u) { cmd("new_run", args("mode" to mode)) }
    by += 60f * u
    button(c, RectF(card.left + 20f * u, by, card.right - 20f * u, by + 44f * u), "Home", al(th.divider, 0.25f), th.text, true, 14f * u) { cmd("goto_title"); ui = "title" }
}
