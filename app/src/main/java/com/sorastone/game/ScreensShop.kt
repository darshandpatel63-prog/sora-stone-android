package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

private fun GameView.tabs(c: Canvas, y: Float, names: List<String>, cur: Int, onPick: (Int) -> Unit) {
    val gap = 6f * u
    val tw = (w - 24f * u - gap * (names.size - 1)) / names.size
    for ((i, n) in names.withIndex()) {
        val r = RectF(12f * u + i * (tw + gap), y, 12f * u + i * (tw + gap) + tw, y + 34f * u)
        val on = i == cur
        fillRR(c, r, 17f * u, if (on) SpaceColors.GOLD else SpaceColors.CARD)
        strokeRR(c, r, 17f * u, if (on) SpaceColors.GOLD else SpaceColors.BORDER, 1.2f * u)
        textC(c, n, r.centerX(), r.centerY(), fit(n, 11.5f * u, tw - 6f * u, true), if (on) SpaceColors.GOLD_DARK else SpaceColors.TEXT, true)
        addHit(r) { onPick(i) }
    }
}

private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

fun GameView.drawShop(c: Canvas) {
    val th = theme
    val top = drawHeader(c, tr("Shop", "શોપ"))
    tabs(c, top, listOf("Themes", "Frames", "Blocks", "🐦 Birds", "✨ Skins", "🐣 Chirps"), shopTab) { shopTab = it }
    if (shopTab >= 3) { drawAeroShop(c, top + 44f * u); return }
    val cat = game.catalog
    val category = when (shopTab) { 0 -> "theme"; 1 -> "frame"; else -> "palette" }
    val items: List<ShopEntry> = when (shopTab) { 0 -> cat.themes; 1 -> cat.frames; else -> cat.palettes }
    val owned = prof.getJSONArray(when (shopTab) { 0 -> "unlockedThemes"; 1 -> "unlockedFrames"; else -> "unlockedPalettes" }).strings()
    val active = prof.getString(when (shopTab) { 0 -> "activeTheme"; 1 -> "activeFrame"; else -> "activePalette" })
    val trials = game.derived.getJSONObject("trialLeft")

    val viewport = RectF(0f, top + 44f * u, w, h)
    val rowH = 136f * u
    beginScroll(c, "shop$shopTab", viewport, items.size * rowH + 12f * u)
    var y = viewport.top
    for (item in items) {
        val r = RectF(12f * u, y, w - 12f * u, y + rowH - 10f * u)
        fillRR(c, r, 18f * u, SpaceColors.CARD)
        strokeRR(c, r, 18f * u, if (item.id == active) SpaceColors.GOLD else SpaceColors.BORDER, if (item.id == active) 2.2f * u else 1.2f * u)

        // preview swatch
        val sw = RectF(r.left + 10f * u, r.top + 10f * u, r.left + 74f * u, r.top + 74f * u)
        when (shopTab) {
            0 -> {
                val t0 = item as ThemeData
                fillRR(c, sw, 12f * u, t0.pageBg)
                rect.set(sw.left + 4f * u, sw.top + 4f * u, sw.right - 4f * u, sw.bottom - 4f * u)
                fillRR(c, rect, 9f * u, t0.frameInner)
                for (k in 0 until 4) drawTile(c, sw.left + 7f * u + (k % 2) * 26f * u, sw.top + 7f * u + (k / 2) * 26f * u, 26f * u, t0.tiles[k], 1f, false)
            }
            1 -> {
                val f0 = item as FrameData
                fillRR(c, sw, 12f * u, f0.color)
                rect.set(sw.left + 9f * u, sw.top + 9f * u, sw.right - 9f * u, sw.bottom - 9f * u)
                fillRR(c, rect, 7f * u, th.cellLight)
            }
            else -> {
                val p0 = item as PaletteData
                fillRR(c, sw, 12f * u, th.cellLight)
                val tl = p0.tiles ?: th.tiles
                for (k in 0 until 4) drawTile(c, sw.left + 4f * u + (k % 2) * 28f * u, sw.top + 4f * u + (k / 2) * 28f * u, 28f * u, tl[k], 1f, false)
            }
        }
        val tx = r.left + 86f * u
        val tw = r.width() - 96f * u
        textL(c, item.name, tx, r.top + 22f * u, fit(item.name, 15f * u, tw, true), SpaceColors.TEXT, true)
        val rc = when (item.rarity) { "ultra" -> "#C48AFF"; "premium" -> "#FFD166"; "rare" -> "#56DCFF"; else -> "#9EB0D0" }
        textL(c, item.rarity.uppercase(), tx, r.top + 42f * u, 10.5f * u, Color.parseColor(rc), true)
        textL(c, ellipsize(item.subtitle, 11f * u, tw), tx, r.top + 60f * u, 11f * u, SpaceColors.MUTED)

        // action row
        val by0 = r.bottom - 42f * u
        val isOwned = owned.contains(item.id)
        val left = trials.optLong("$category:${item.id}", 0L)
        val id = item.id
        if (isOwned || left > 0L) {
            val b = RectF(r.left + 10f * u, by0, r.left + 10f * u + (r.width() - 20f * u) * 0.5f, by0 + 32f * u)
            if (id == active) {
                fillRR(c, b, b.height() / 2.6f, al(SpaceColors.EMERALD, 0.22f))
                textC(c, tr("✓ Equipped", "✓ ચાલુ છે"), b.centerX(), b.centerY(), 13f * u, SpaceColors.EMERALD, true)
            } else {
                button(c, b, tr("Equip", "વાપરો"), SpaceColors.GOLD, SpaceColors.GOLD_DARK, true, 13f * u) { cmd("equip", args("category" to category, "id" to id)) }
            }
            if (!isOwned) textL(c, "Trial " + minutesText(left), b.right + 10f * u, b.centerY(), 12f * u, SpaceColors.MUTED, true)
        }
        if (!isOwned) {
            val coin = item.coinCost ?: 0
            val dia = item.diamondCost ?: 0
            var x = r.left + 10f * u
            val bw = (r.width() - 20f * u - 8f * u * 2f) / 3f
            if (left <= 0L) {
                val trR = RectF(x, by0, x + bw, by0 + 32f * u)
                button(c, trR, "Try ▶", SpaceColors.BTN_IDLE, SpaceColors.CYAN, true, 12.5f * u) { cmd("request_ad", args("purpose" to "trial:$category:$id")) }
                x += bw + 8f * u
            } else x = r.left + 10f * u + (r.width() - 20f * u) * 0.5f + 8f * u + 88f * u
            if (coin > 0) {
                val b = RectF(x, by0, x + bw, by0 + 32f * u)
                button(c, b, "🪙 $coin", SpaceColors.GOLD, SpaceColors.GOLD_DARK, prof.getLong("coins") >= coin, 12.5f * u) { cmd("buy", args("category" to category, "id" to id, "currency" to "coins")) }
                x += bw + 8f * u
            }
            if (dia > 0) {
                val b = RectF(x, by0, x + bw, by0 + 32f * u)
                button(c, b, "💎 $dia", SpaceColors.CYAN, SpaceColors.GOLD_DARK, prof.getLong("diamonds") >= dia, 12.5f * u) { cmd("buy", args("category" to category, "id" to id, "currency" to "diamonds")) }
            }
        }
        y += rowH
    }
    endScroll(c)
}

fun GameView.drawTaskRow(c: Canvas, y: Float, t0: JSONObject, claimId: String, rewardText: String, mult: Boolean): Float {
    val rowH = 120f * u
    val r = RectF(12f * u, y, w - 12f * u, y + rowH - 10f * u)
    fillRR(c, r, 16f * u, SpaceColors.CARD); strokeRR(c, r, 16f * u, SpaceColors.BORDER, 1.2f * u)
    val prog = t0.getLong("progress")
    val target = t0.getLong("target")
    val claimed = t0.optBoolean("claimed", false)
    textL(c, ellipsize(t0.getString("title"), 13.5f * u, r.width() - 24f * u), r.left + 12f * u, r.top + 18f * u, 13.5f * u, SpaceColors.TEXT, true)
    progressBar(c, RectF(r.left + 12f * u, r.top + 32f * u, r.right - 12f * u, r.top + 42f * u), if (target > 0) prog.toFloat() / target else 0f, SpaceColors.EMERALD)
    textL(c, "${fmt(min(prog, target))} / ${fmt(target)}   ·   $rewardText", r.left + 12f * u, r.top + 58f * u, fit("${fmt(min(prog, target))} / ${fmt(target)}   ·   $rewardText", 11.5f * u, r.width() - 24f * u), SpaceColors.MUTED)
    val ready = !claimed && prog >= target
    val bw = (r.width() - 24f * u - 8f * u) / 2f
    val b1 = RectF(r.left + 12f * u, r.bottom - 40f * u, r.left + 12f * u + bw, r.bottom - 8f * u)
    if (claimed) {
        fillRR(c, b1, b1.height() / 2.6f, SpaceColors.BTN_IDLE)
        textC(c, tr("✓ Claimed", "✓ લીધું"), b1.centerX(), b1.centerY(), 12f * u, SpaceColors.EMERALD, true)
    } else {
        button(c, b1, tr("Claim", "લો"), SpaceColors.GOLD, SpaceColors.GOLD_DARK, ready, 12.5f * u) { cmd("claim_task", args("id" to claimId)) }
        if (mult) {
            val b2 = RectF(b1.right + 8f * u, b1.top, b1.right + 8f * u + bw, b1.bottom)
            button(c, b2, "2× ▶ ad", SpaceColors.BTN_IDLE, SpaceColors.CYAN, ready, 12.5f * u) { cmd("request_ad", args("purpose" to "double_task:$claimId")) }
        }
    }
    return rowH
}

fun GameView.drawMissions(c: Canvas) {
    val top = drawHeader(c, tr("Missions", "મિશન"))
    tabs(c, top, listOf("Login", "Goals", "Daily", "Weekly", "Monthly", "🎮 Games"), missionTab) { missionTab = it }
    val viewport = RectF(0f, top + 44f * u, w, h)
    when (missionTab) {
        0 -> drawLogin(c, viewport)
        1 -> {
            val a = prof.getJSONArray("milestoneLadders")
            val rewards = game.derived.getJSONObject("ladderRewards")
            beginScroll(c, "m1", viewport, a.length() * 120f * u + 10f * u)
            var y = viewport.top
            for (i in 0 until a.length()) {
                val l = a.getJSONObject(i)
                val id = l.getString("id")
                val rw = rewards.getJSONArray(id)
                val fake = JSONObject()
                fake.put("title", l.getString("title") + " · Stage " + l.getLong("stage"))
                fake.put("progress", l.getLong("lifetimeProgress"))
                fake.put("target", l.getLong("nextMilestone"))
                fake.put("claimed", false)
                val txt = "+${rw.getInt(0)} 🪙" + (if (rw.getInt(1) > 0) " +${rw.getInt(1)} 💎" else "")
                y += drawTaskRow(c, y, fake, "milestone:$id", txt, true)
            }
            endScroll(c)
        }
        5 -> drawGameMissions(c, viewport)
        else -> {
            val key = when (missionTab) { 2 -> "tasks"; 3 -> "weeklyTasks"; else -> "monthlyTasks" }
            val a = prof.getJSONArray(key)
            val ready = (0 until a.length()).map { a.getJSONObject(it) }.filter { !it.getBoolean("claimed") && it.getLong("progress") >= it.getLong("target") }
            val cb = RectF(12f * u, viewport.top, w - 12f * u, viewport.top + 38f * u)
            button(c, cb, tr("Collect all", "બધું લો") + if (ready.isNotEmpty()) " (${ready.size})" else "", SpaceColors.GOLD, SpaceColors.GOLD_DARK, ready.isNotEmpty(), 13f * u) {
                for (tk in ready) cmd("claim_task", args("id" to tk.getString("id")))
            }
            val vp2 = RectF(0f, viewport.top + 44f * u, w, viewport.bottom)
            beginScroll(c, "m$missionTab", vp2, a.length() * 120f * u + 10f * u)
            var y = vp2.top
            for (i in 0 until a.length()) {
                val tk = a.getJSONObject(i)
                y += drawTaskRow(c, y, tk, tk.getString("id"), "+${tk.getInt("rewardCoins")} 🪙 +${tk.getInt("rewardDiamonds")} 💎", true)
            }
            endScroll(c)
        }
    }
}

fun GameView.drawLogin(c: Canvas, viewport: RectF) {
    val cal = prof.getJSONObject("loginCalendar")
    val cur = cal.getInt("currentDay")
    val claimedDays = cal.getJSONArray("claimedDays")
    val claimed = (0 until claimedDays.length()).map { claimedDays.getInt(it) }
    val can = game.derived.getBoolean("loginCanClaim")
    beginScroll(c, "m0", viewport, 7 * 74f * u + 110f * u)
    var y = viewport.top
    for ((i, d) in game.catalog.login.withIndex()) {
        val r = RectF(12f * u, y, w - 12f * u, y + 66f * u)
        val isCur = d.day == cur
        fillRR(c, r, 16f * u, SpaceColors.CARD)
        strokeRR(c, r, 16f * u, if (isCur) SpaceColors.GOLD else SpaceColors.BORDER, if (isCur) 2.2f * u else 1.2f * u)
        textL(c, "Day ${d.day}", r.left + 14f * u, r.top + 20f * u, 14f * u, SpaceColors.TEXT, true)
        textL(c, d.title, r.left + 14f * u, r.top + 40f * u, fit(d.title, 12f * u, r.width() - 110f * u, true), SpaceColors.CYAN, true)
        textL(c, ellipsize(d.subtitle, 10.5f * u, r.width() - 110f * u), r.left + 14f * u, r.top + 56f * u, 10.5f * u, SpaceColors.MUTED)
        textR(c, "🪙${d.coins}" + (if (d.diamonds > 0) "  💎${d.diamonds}" else ""), r.right - 12f * u, r.top + 24f * u, 12f * u, SpaceColors.GOLD, true)
        if (claimed.contains(d.day) && d.day < cur) textR(c, "✓", r.right - 12f * u, r.top + 48f * u, 20f * u, SpaceColors.EMERALD, true)
        y += 74f * u
        if (i == 6) y += 0f
    }
    val b = RectF(24f * u, y + 6f * u, w - 24f * u, y + 56f * u)
    button(c, b, if (can) "🎁  Claim Day $cur" else tr("Come back tomorrow", "કાલે ફરી આવો"), SpaceColors.GOLD, SpaceColors.GOLD_DARK, can, 16f * u) { cmd("claim_login") }
    endScroll(c)
}
