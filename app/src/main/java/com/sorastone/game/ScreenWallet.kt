package com.sorastone.game

import android.graphics.Canvas
import android.graphics.RectF

// Universal coins plus one wallet per coin-paying game. Rates come from the Rust core
// ("walletRates": how many of that coin equal one universal coin); Rust does the real math.

internal val WALLET_IDS = listOf("main", "aero", "runner", "gravity", "bottle", "table", "combat")

/** Same value as REWARDED_COIN_PACK in the core. */
private const val AD_PACK = 40L

internal fun walletIcon(id: String) = when (id) {
    "aero" -> "🐦"; "runner" -> "🏃"; "gravity" -> "🌀"; "bottle" -> "🍾"; "table" -> "🎲"; "combat" -> "🎯"
    else -> "🪙"
}

internal fun GameView.walletName(id: String) = when (id) {
    "aero" -> "AeroFlock"; "runner" -> "Runner"; "gravity" -> "Gravity"; "bottle" -> "Bottle"
    "table" -> tr("Board games", "બોર્ડ ગેમ"); "combat" -> "Combat"
    else -> tr("Universal", "યુનિવર્સલ")
}

internal fun GameView.walletRate(id: String): Long =
    if (id == "main") 1L else (game.state.optJSONObject("walletRates")?.optLong(id, 1L) ?: 1L).coerceAtLeast(1L)

internal fun GameView.walletBalance(id: String): Long =
    if (id == "main") prof.optLong("coins") else prof.optJSONObject("gameCoins")?.optLong(id) ?: 0L

/** The wallet that belongs to a game id (planet / screen), or "main". */
internal fun walletForGame(id: String?): String = when {
    id == null -> "main"
    id in WALLET_IDS -> id
    isTableGame(id) -> "table"
    else -> "main"
}

/** The game wallet of the screen on show, or null where only universal coins matter. */
internal fun GameView.screenWallet(): String? {
    val id = when (ui) {
        "aero", "runner", "gravity", "bottle", "table", "combat" -> ui
        "shop" -> if (shopTab >= 3) "aero" else null
        "space" -> space.planetId
        else -> null
    }
    return walletForGame(id).takeIf { it != "main" }
}

/** Shop price label and whether it can be bought; shows exactly how many universal coins it will take. */
internal fun GameView.gamePrice(wallet: String, base: Int): Pair<String, Boolean> {
    val rate = walletRate(wallet)
    val cost = base * rate
    val own = minOf(walletBalance(wallet), cost)
    val main = (cost - own + rate - 1) / rate
    val label = when {
        main == 0L -> "${walletIcon(wallet)} $cost"
        own == 0L -> "${walletIcon(wallet)} $cost"
        else -> "${walletIcon(wallet)} $own + 🪙 $main"
    }
    return label to (walletBalance("main") >= main)
}

/** Rewarded-ad purpose that pays the wallet of [gameId]. */
internal fun coinAdPurpose(gameId: String?): String =
    walletForGame(gameId).let { if (it == "main") "watch_coins" else "gc_$it" }

internal fun GameView.openExchange() {
    val here = screenWallet()
    exchangeFrom = "main"
    exchangeTo = here ?: "aero"
    exchangeOpen = true
    invalidate()
}

internal fun GameView.drawExchange(c: Canvas) {
    hits.clear()
    scrollAreas.clear()
    ads?.hideAllNativeBanners()
    fillP.shader = null
    fillP.color = 0xF2070B18.toInt()
    c.drawRect(0f, 0f, w, h, fillP)

    val wd = minOf(w - 24f * u, 420f * u)
    val x = (w - wd) / 2f
    var y = maxOf(10f * u, (h - 640f * u) / 2f)

    fun chip(r: RectF, label: String, on: Boolean, size: Float, tap: () -> Unit) {
        button(c, r, label, if (on) SpaceColors.CYAN else SpaceColors.BTN_IDLE, if (on) SpaceColors.GOLD_DARK else SpaceColors.TEXT, true, size, tap)
    }

    textC(c, tr("Coin Exchange", "સિક્કા અદલાબદલી"), w / 2f, y + 18f * u, 20f * u, SpaceColors.TEXT, true)
    y += 42f * u

    val half = (wd - 8f * u) / 2f
    WALLET_IDS.forEachIndexed { i, id ->
        val left = x + (i % 2) * (half + 8f * u)
        val r = RectF(left, y + (i / 2) * 36f * u, left + half, y + (i / 2) * 36f * u + 30f * u)
        fillRR(c, r, 10f * u, SpaceColors.CARD)
        val line = "${walletIcon(id)} ${walletName(id)}  ${fmt(walletBalance(id))}"
        textC(c, line, r.centerX(), r.centerY(), fit(line, 12f * u, half - 12f * u, true), SpaceColors.TEXT, true)
    }
    y += 4 * 36f * u + 4f * u

    val cell = (wd - 3 * 6f * u) / 4f
    fun picker(head: String, selected: String, pick: (String) -> Unit) {
        textL(c, head, x, y + 8f * u, 11.5f * u, SpaceColors.MUTED, true)
        y += 18f * u
        WALLET_IDS.forEachIndexed { i, id ->
            val left = x + (i % 4) * (cell + 6f * u)
            val top = y + (i / 4) * 38f * u
            chip(RectF(left, top, left + cell, top + 33f * u), "${walletIcon(id)} ${walletName(id)}", id == selected, 10.5f * u) { pick(id) }
        }
        y += 2 * 38f * u + 4f * u
    }
    picker(tr("FROM", "આમાંથી"), exchangeFrom) { exchangeFrom = it }
    picker(tr("TO", "આમાં"), exchangeTo) { exchangeTo = it }

    val bal = walletBalance(exchangeFrom)
    val amounts = longArrayOf(minOf(10L, bal), minOf(100L, bal), bal / 2, bal)
    val labels = arrayOf("10", "100", tr("Half", "અડધા"), tr("All", "બધા"))
    for (i in 0 until 4) {
        val left = x + i * (cell + 6f * u)
        chip(RectF(left, y, left + cell, y + 34f * u), labels[i], exchangeAmount == i, 12f * u) { exchangeAmount = i }
    }
    y += 44f * u

    val rf = walletRate(exchangeFrom)
    val rt = walletRate(exchangeTo)
    val amount = amounts[exchangeAmount.coerceIn(0, 3)]
    val got = amount * rt / rf
    val spent = if (got > 0) (got * rf + rt - 1) / rt else 0L
    val preview = "${walletIcon(exchangeFrom)} $spent  →  ${walletIcon(exchangeTo)} $got"
    textC(c, preview, w / 2f, y + 10f * u, 17f * u, SpaceColors.GOLD, true)
    textC(c, tr("$rf ${walletName(exchangeFrom)} = $rt ${walletName(exchangeTo)}", "$rf ${walletName(exchangeFrom)} = $rt ${walletName(exchangeTo)}"), w / 2f, y + 30f * u, 11f * u, SpaceColors.MUTED)
    y += 42f * u

    val ok = got > 0 && exchangeFrom != exchangeTo
    button(c, RectF(x, y, x + wd, y + 46f * u), tr("Exchange", "અદલાબદલી કરો"), SpaceColors.GOLD, SpaceColors.GOLD_DARK, ok, 15f * u) {
        if (ok) cmd("wallet_convert", args("from" to exchangeFrom, "to" to exchangeTo, "amount" to amount))
    }
    y += 54f * u
    val reward = AD_PACK * rt
    button(c, RectF(x, y, x + wd, y + 44f * u), tr("▶ Watch ad: +$reward ${walletIcon(exchangeTo)}", "▶ જાહેરાત જુઓ: +$reward ${walletIcon(exchangeTo)}"), SpaceColors.EMERALD, 0xFF041C11.toInt(), true, 13.5f * u) {
        cmd("request_ad", args("purpose" to coinAdPurpose(exchangeTo)))
    }
    y += 52f * u
    button(c, RectF(x, y, x + wd, y + 40f * u), tr("Close", "બંધ કરો"), SpaceColors.BTN_IDLE, SpaceColors.TEXT, true, 13f * u) { exchangeOpen = false }
}
