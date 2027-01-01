package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF

fun adCopy(p: String, g: Boolean = false): Pair<String, String> = when {
    p == "revive" -> (if (g) "બીજી તક" else "Second Breath") to (if (g) "વચ્ચેનો 3×3 ભાગ સાફ થશે અને નવા ટુકડા મળશે" else "Clears the centre 3×3 and deals a fresh playable tray")
    p == "bomb" -> (if (g) "+1 બોમ્બ 💣" else "+1 Bomb charge 💣") to (if (g) "3×3 ભાગ ઉડાવો" else "Blast a 3×3 area")
    p == "lightning" -> (if (g) "+1 વીજળી ⚡" else "+1 Lightning charge ⚡") to (if (g) "આખી હાર કે સ્તંભ સાફ કરો" else "Clear a full row or column")
    p == "prism" -> (if (g) "+1 પ્રિઝમ 🌈" else "+1 Rainbow Prism 🌈") to (if (g) "9 ખાનાનો તારો ફોડો" else "Detonate a 9-cell star")
    p == "hammer" -> (if (g) "+1 હથોડો 🔨" else "+1 Stone Hammer 🔨") to (if (g) "એક પથ્થર તોડો" else "Shatter a single stone")
    p == "undo" -> (if (g) "વધારાનું Undo ↶" else "Extra Undo ↶") to (if (g) "છેલ્લી ચાલ પાછી લો" else "Take back your last move")
    p == "tb_hint" -> (if (g) "વધારાનો સંકેત 💡" else "Extra Hint 💡") to (if (g) "આ મેચ માટે નવો સંકેત" else "One more hint pack for this match")
    p == "hint" -> (if (g) "વધારાનો સંકેત 💡" else "Extra Hint 💡") to (if (g) "સૌથી સારી ચાલ બતાવે છે" else "Highlights the best move")
    p == "refresh" -> (if (g) "નવા ટુકડા 🔄" else "Fresh tray 🔄") to (if (g) "ત્રણ નવા ટુકડા મેળવો" else "Deal a new set of three pieces")
    p == "watch_diamonds" -> (if (g) "ડાયમંડ ઈનામ 💎" else "Diamond ladder 💎") to (if (g) "ડાયમંડ કમાઓ (10 → 30 → 50)" else "Earn diamonds (10 → 30 → 50)")
    p == "watch_coins" -> (if (g) "બોનસ સિક્કા 🪙" else "Bonus coins 🪙") to (if (g) "+40 સિક્કા" else "+40 coins")
    p == "double_run_rewards" -> (if (g) "2× ઈનામ" else "2× run rewards") to (if (g) "આ run ના સિક્કા અને ડાયમંડ બમણા" else "Doubles this run's coins & diamonds")
    p == "nm_swap2" -> (if (g) "અદલાબદલી ⇄" else "Swap tool ⇄") to (if (g) "અડીને આવેલી બે tile બદલો" else "Swap two touching tiles")
    p == "nm_swap4" -> (if (g) "4 ની અદલાબદલી ✣" else "Swap-4 tool ✣") to (if (g) "ગમે તે બે જોડી બદલો" else "Swap two pairs of tiles anywhere")
    p == "nm_undo" -> (if (g) "વધારાનું Undo ↶" else "Extra Undo ↶") to (if (g) "છેલ્લું merge પાછું લો" else "Take back your last merge")
    p == "nm_hint" -> (if (g) "વધારાનો સંકેત 💡" else "Extra Hint 💡") to (if (g) "સારું ગ્રૂપ બતાવે છે" else "Highlights a good group to trace")
    p == "nm_shuffle" -> (if (g) "ભેળવો 🔀" else "Shuffle 🔀") to (if (g) "tile ની નવી ગોઠવણ" else "Rearranges the tiles so new groups appear")
    p == "nm_remove" -> (if (g) "કાઢવાનું ટૂલ 🔨" else "Remove tool 🔨") to (if (g) "કોઈ એક tile કાઢો" else "Remove any single tile")
    p == "nm_bomb" -> (if (g) "બોમ્બ 💣" else "Bomb 💣") to (if (g) "3×3 ભાગ ઉડાવો" else "Blast a 3×3 area")
    p == "af_revive" -> (if (g) "બીજી તક 🐦" else "Second Wind 🐦") to (if (g) "જ્યાં અથડાયા ત્યાંથી ઊડો" else "Keep flying from where you crashed")
    p == "af_double" -> (if (g) "2× wallet ઈનામ" else "2× wallet reward") to (if (g) "આ run ના સિક્કા બમણા" else "Doubles this run's coin reward")
    p == "rn_revive" -> (if (g) "બીજી તક 🏃" else "Second Chance 🏃") to (if (g) "run એક વાર ચાલુ રાખો" else "Continue your run once")
    p == "gf_revive" -> (if (g) "બીજી તક 🌀" else "Second Chance 🌀") to (if (g) "Gravity Flip run એક વાર ચાલુ રાખો" else "Continue your Gravity Flip run once")
    p == "2048_undo" -> (if (g) "વધારાનું Undo ↶" else "Extra Undo ↶") to (if (g) "છેલ્લી 2048 ચાલ પાછી લો" else "Take back your last 2048 move")
    p == "2048_hint" -> (if (g) "વધારાનો સંકેત 💡" else "Extra Hint 💡") to (if (g) "સારી swipe દિશા બતાવે છે" else "Shows a good swipe direction")
    p == "2048_revive" -> (if (g) "વધારાનું જીવન ❤️" else "Extra Life ❤️") to (if (g) "નાની tile સાફ થશે, રમત ચાલુ રાખો" else "Clears the smallest tiles so you can keep going")
    p.startsWith("double_task:") -> (if (g) "2× મિશન ઈનામ" else "2× mission reward") to (if (g) "તમે લઈ રહ્યા છો તે ઈનામ બમણું થશે" else "Doubles the reward you are claiming")
    p.startsWith("trial:") -> (if (g) "મફત અજમાયશ" else "Free trial") to (if (g) "આ વસ્તુ 24–48 કલાક મફત વાપરો" else "Use this item free for 24–48 hours")
    p.startsWith("gc_") -> (if (g) "ગેમ સિક્કા" else "Game coins") + " " + walletIcon(p.removePrefix("gc_")) to (if (g) "આ ગેમના સિક્કા મેળવો" else "Coins for this game's shop")
    else -> (if (g) "ઈનામ" else "Reward") to (if (g) "ઈનામ મેળવવા જુઓ" else "Watch to earn your reward")
}

fun GameView.closeRewarded(message: String? = null) {
    ads?.cancelRewarded()
    space.bonusAd = false
    adPurpose = null
    adStage = 0
    if (message != null) { notice = message; noticeAt = t }
    invalidate()
}

fun GameView.claimReward() {
    val p = adPurpose ?: return
    adPurpose = null
    adStage = 0
    cmd("reward_complete", args("purpose" to p))
    if (p == "tb_hint") tbl.hints = game.state.optInt("tbHints")
}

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
            dim(c, 0.72f)
            val card = RectF(24f * u, h * 0.28f, w - 24f * u, h * 0.28f + 250f * u)
            fillRR(c, card, 24f * u, 0xFA0E1730.toInt()); strokeRR(c, card, 24f * u, SpaceColors.GOLD, 2f * u)
            textC(c, tr("No moves left", "હવે કોઈ ચાલ નથી"), card.centerX(), card.top + 38f * u, 24f * u, SpaceColors.TEXT, true)
            textC(c, tr("Take a Second Breath?", "બીજી તક લેશો?"), card.centerX(), card.top + 72f * u, 15f * u, SpaceColors.CYAN, true)
            val why = tr("Clears the centre 3×3 and deals a fresh tray", "વચ્ચેનો 3×3 ભાગ સાફ થશે અને નવા ટુકડા મળશે")
            textC(c, why, card.centerX(), card.top + 98f * u, fit(why, 12f * u, card.width() - 24f * u), SpaceColors.MUTED)
            button(c, RectF(card.left + 20f * u, card.top + 128f * u, card.right - 20f * u, card.top + 182f * u), tr("▶  Watch ad · Revive", "▶  જાહેરાત જુઓ · ફરી રમો"), SpaceColors.GOLD, SpaceColors.GOLD_DARK, true, 16f * u) { cmd("request_ad", args("purpose" to "revive")) }
            button(c, RectF(card.left + 20f * u, card.top + 192f * u, card.right - 20f * u, card.top + 236f * u), tr("No thanks", "ના, આભાર"), SpaceColors.BTN_IDLE, SpaceColors.TEXT, true, 14f * u) { cmd("revive_decline") }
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
            dim(c, 0.45f * fade)
            val ch = 190f * u * (0.8f + 0.2f * k)
            val card = RectF(30f * u, h * 0.5f - ch / 2f, w - 30f * u, h * 0.5f + ch / 2f)
            fillRR(c, card, 24f * u, al(0xFA0E1730.toInt(), fade)); strokeRR(c, card, 24f * u, al(SpaceColors.GOLD, fade), 2.5f * u)
            val icon = when (cb.kind) { "diamonds" -> "💎"; "coins" -> "🪙"; else -> "✨" }
            textC(c, icon, card.centerX(), card.top + 44f * u, 38f * u, Color.WHITE)
            textC(c, cb.title, card.centerX(), card.top + 90f * u, fit(cb.title, 19f * u, card.width() - 24f * u, true), al(SpaceColors.TEXT, fade), true)
            if (cb.sub.isNotEmpty()) textC(c, cb.sub, card.centerX(), card.top + 116f * u, fit(cb.sub, 12f * u, card.width() - 24f * u), al(SpaceColors.MUTED, fade))
            if (cb.amount.isNotEmpty()) textC(c, cb.amount, card.centerX(), card.top + 150f * u, fit(cb.amount, 22f * u, card.width() - 24f * u, true), al(SpaceColors.GOLD, fade), true)
        }
    }
    // ---------------------------------------------------------- interstitial (AdMob draws its own full screen)
    if (interDue > 0L && t >= interDue && adPurpose == null && nm.path.isEmpty()) {
        interDue = 0L
        post { ads?.showInterstitial() }
    }
    // ---------------------------------------------------------- tool offer: rewarded ad OR diamonds
    val offerP = offer
    if (offerP != null && adPurpose == null) {
        hits.clear()
        dim(c, 0.86f)
        val card = RectF(24f * u, h * 0.2f, w - 24f * u, h * 0.2f + 350f * u)
        fillRR(c, card, 24f * u, 0xFA0E1730.toInt()); strokeRR(c, card, 24f * u, SpaceColors.BORDER, 1.5f * u)
        val (title, desc) = adCopy(offerP, uiPrefs.isGujarati)
        textC(c, "Out of free uses", card.centerX(), card.top + 34f * u, 13f * u, SpaceColors.MUTED, true)
        textC(c, title, card.centerX(), card.top + 70f * u, fit(title, 22f * u, card.width() - 24f * u, true), SpaceColors.TEXT, true)
        textC(c, desc, card.centerX(), card.top + 98f * u, fit(desc, 12.5f * u, card.width() - 24f * u), SpaceColors.MUTED)
        val dia = game.state.getJSONObject("profile").getLong("diamonds")
        textC(c, "💎 You have $dia", card.centerX(), card.top + 124f * u, 13f * u, SpaceColors.CYAN, true)
        button(c, RectF(card.left + 22f * u, card.top + 146f * u, card.right - 22f * u, card.top + 196f * u), "▶  Watch ad  ·  +1 use", SpaceColors.GOLD, SpaceColors.GOLD_DARK, true, 16f * u) {
            offer = null; adPurpose = offerP; adStage = 0
        }
        val b1 = RectF(card.left + 22f * u, card.top + 204f * u, card.right - 22f * u, card.top + 248f * u)
        val b2 = RectF(card.left + 22f * u, card.top + 256f * u, card.right - 22f * u, card.top + 300f * u)
        button(c, b1, "💎 100  ·  +1 use", SpaceColors.BTN_IDLE, if (dia >= 100) SpaceColors.TEXT else SpaceColors.MUTED, true, 14f * u) { offer = null; cmd("buy_tool", args("purpose" to offerP, "qty" to 1)) }
        button(c, b2, "💎 200  ·  +2 uses", SpaceColors.BTN_IDLE, if (dia >= 200) SpaceColors.TEXT else SpaceColors.MUTED, true, 14f * u) { offer = null; cmd("buy_tool", args("purpose" to offerP, "qty" to 2)) }
        val no = RectF(card.left + 22f * u, card.top + 306f * u, card.right - 22f * u, card.top + 340f * u)
        button(c, no, tr("Not now", "હમણાં નહીં"), Color.TRANSPARENT, SpaceColors.MUTED, true, 13f * u) { offer = null; cmd(if (offerP.startsWith("nm_")) "nm_cancel_ad" else "2048_cancel_ad") }
        return
    }
    // ---------------------------------------------------------- rewarded ad
    val p = adPurpose
    if (p != null) {
        hits.clear()
        dim(c, 0.84f)
        val (title, desc) = adCopy(p, uiPrefs.isGujarati)
        val card = RectF(24f * u, h * 0.25f, w - 24f * u, h * 0.25f + 210f * u)
        fillRR(c, card, 24f * u, 0xFA0E1730.toInt()); strokeRR(c, card, 24f * u, SpaceColors.CYAN, 1.5f * u)
        textC(c, title, card.centerX(), card.top + 42f * u, fit(title, 20f * u, card.width() - 24f * u, true), SpaceColors.TEXT, true)
        textC(c, desc, card.centerX(), card.top + 72f * u, fit(desc, 12.5f * u, card.width() - 24f * u), SpaceColors.MUTED)
        val b = RectF(card.left + 24f * u, card.top + 132f * u, card.right - 24f * u, card.top + 180f * u)
        if (adStage == 2) {
            button(c, b, tr("🎁  Claim reward", "🎁  ઈનામ લો"), SpaceColors.GOLD, SpaceColors.GOLD_DARK, true, 16f * u) { claimReward() }
        } else {
            textC(c, tr("Loading ad…", "જાહેરાત લોડ થાય છે…"), card.centerX(), card.top + 106f * u, 14f * u, SpaceColors.CYAN, true)
            button(c, b, tr("Cancel", "રદ કરો"), SpaceColors.BTN_IDLE, SpaceColors.TEXT, true, 14f * u) { closeRewarded() }
            if (adStage == 0) {
                adStage = 1
                post { requestRewarded(p) }
            }
        }
    }
}

private fun GameView.requestRewarded(purpose: String) {
    if (adPurpose != purpose) return
    val host = ads ?: return closeRewarded("Ad not available")
    val bonus = space.bonusAd && purpose == "watch_coins"
    space.bonusAd = false
    val done = { earned: Boolean ->
        if (adPurpose == purpose) {
            if (earned) { adStage = 2; invalidate() }
            else closeRewarded("No ad reward. Check internet and try again")
        }
    }
    if (bonus) host.showRewardedInterstitial(done) else host.showRewarded(done)
}

private fun GameView.drawGameOver(c: Canvas) {
    val th = theme
    val s = game.snapshot ?: return
    val r = run ?: return
    hits.clear()
    dim(c, 0.72f)
    val card = RectF(20f * u, h * 0.12f, w - 20f * u, h * 0.12f + 470f * u)
    fillRR(c, card, 26f * u, 0xFA0E1730.toInt()); strokeRR(c, card, 26f * u, SpaceColors.GOLD, 2f * u)
    val victory = s.getBoolean("victory")
    textC(c, if (victory) "🌸 DAILY COMPLETE" else "RUN COMPLETE", card.centerX(), card.top + 36f * u, fit(if (victory) "🌸 DAILY COMPLETE" else "RUN COMPLETE", 24f * u, card.width() - 24f * u, true), SpaceColors.TEXT, true)
    textC(c, fmt(s.getLong("score")), card.centerX(), card.top + 86f * u, 44f * u, SpaceColors.GOLD, true)
    if (s.getBoolean("newBest")) textC(c, "★ NEW BEST ★", card.centerX(), card.top + 120f * u, 14f * u, th.blossomCore, true)
    else textC(c, "BEST " + fmt(s.getLong("best")), card.centerX(), card.top + 120f * u, 13f * u, SpaceColors.MUTED, true)
    val stats = listOf(
        "Lines cleared" to s.getInt("lines").toString(),
        "Best combo" to "×" + s.getInt("maxStreak"),
        "Moves" to s.getInt("moves").toString(),
        "Coins earned" to "🪙 " + fmt(s.getLong("coins")),
        "Diamonds earned" to "💎 " + fmt(s.getLong("diamonds"))
    )
    var y = card.top + 156f * u
    for ((k, v) in stats) {
        textL(c, k, card.left + 28f * u, y, 14f * u, SpaceColors.MUTED)
        textR(c, v, card.right - 28f * u, y, 15f * u, SpaceColors.TEXT, true)
        y += 28f * u
    }
    val mode = s.getString("mode")
    var by = card.top + 310f * u
    if (!r.doubleClaimed) {
        button(c, RectF(card.left + 20f * u, by, card.right - 20f * u, by + 46f * u), tr("2× rewards ▶ ad", "2× ઈનામ ▶ જાહેરાત"), SpaceColors.BTN_IDLE, SpaceColors.CYAN, true, 15f * u) { cmd("request_ad", args("purpose" to "double_run_rewards")) }
    }
    by += 56f * u
    button(c, RectF(card.left + 20f * u, by, card.right - 20f * u, by + 50f * u), tr("Play again", "ફરી રમો"), SpaceColors.GOLD, SpaceColors.GOLD_DARK, true, 16f * u) { cmd("new_run", args("mode" to mode)) }
    by += 60f * u
    button(c, RectF(card.left + 20f * u, by, card.right - 20f * u, by + 44f * u), tr("Home", "હોમ"), SpaceColors.BTN_IDLE, SpaceColors.TEXT, true, 14f * u) { cmd("goto_title"); goHome() }
}
