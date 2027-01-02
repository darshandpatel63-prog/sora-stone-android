package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.json.JSONObject
import kotlin.math.roundToInt
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ============================================================================ helpers

fun GameView.claimableCount(): Int {
    var n = 0
    for (key in arrayOf("tasks", "weeklyTasks", "monthlyTasks")) {
        val a = prof.getJSONArray(key)
        for (i in 0 until a.length()) {
            val tk = a.getJSONObject(i)
            if (!tk.getBoolean("claimed") && tk.getLong("progress") >= tk.getLong("target")) n++
        }
    }
    val l = prof.getJSONArray("milestoneLadders")
    for (i in 0 until l.length()) {
        val x = l.getJSONObject(i)
        if (x.getLong("lifetimeProgress") >= x.getLong("nextMilestone")) n++
    }
    if (game.derived.getBoolean("loginCanClaim")) n++
    n += gmClaimable()
    return n
}

fun GameView.badge(c: Canvas, x: Float, y: Float, n: Int) {
    if (n <= 0) return
    val r = 9f * u
    circle(c, x, y, r, Color.parseColor("#E5484D"))
    textC(c, if (n > 9) "9+" else n.toString(), x, y, 10f * u, Color.WHITE, true)
}

fun GameView.minutesText(ms: Long): String {
    val m = (ms + 59999L) / 60000L
    return if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
}

/** Keeps Runner's internal lesson language flag synced with the app-wide language toggle. */
fun GameView.syncRunnerLang() {
    val want = if (uiPrefs.isGujarati) 0 else 1
    try {
        xcmd("rn_settings", args("lang" to want))
    } catch (_: Exception) {
        // Runner save may not be loaded yet; gu() already reads uiPrefs.isGujarati directly.
    }
}

// ============================================================================ title (Space Command Home)

fun GameView.drawTitle(c: Canvas) {
    drawCosmicBackdrop(c, true)
    val cx = w / 2f
    val pad = 14f * u

    // Top bar: Age badge left + Wallet right
    val ageChip = RectF(pad, 14f * u, pad + 82f * u, 40f * u)
    fillRR(c, ageChip, 13f * u, SpaceColors.CARD_SOFT)
    strokeRR(c, ageChip, 13f * u, SpaceColors.BORDER, 1f * u)
    textC(
        c,
        tr("Pilot ${uiPrefs.userAge}y", "${uiPrefs.userAge} વર્ષ"),
        ageChip.centerX(), ageChip.centerY(), 10.5f * u, SpaceColors.CYAN, true
    )
    addHit(ageChip) { ui = "settings" }
    drawWalletAt(c, w - pad, 27f * u)

    // Hero emblem + brand title
    val logoCy = h * 0.17f
    val pulse = sin(t / 1100.0).toFloat()
    circle(c, cx, logoCy, (44f + pulse * 3f) * u, al(SpaceColors.GOLD, 0.12f))
    circle(c, cx, logoCy, 32f * u, al(SpaceColors.CYAN, 0.18f))
    circle(c, cx, logoCy, 22f * u, SpaceColors.GOLD)
    textC(c, "✦", cx, logoCy, 24f * u, 0xFF1A1200.toInt(), true)

    textC(c, "SORA STONE", cx, logoCy + 54f * u, fit("SORA STONE", 38f * u, w - 36f * u, true), SpaceColors.TEXT, true)
    val sub = tr("13 Game Planets · 3D Space Universe", "13 ગેમ ગ્રહો · 3D અવકાશ વિશ્વ")
    textC(c, sub, cx, logoCy + 82f * u, fit(sub, 12.5f * u, w - 36f * u, true), SpaceColors.CYAN, true)

    // ---- 4 Primary Hub Buttons (NO "More games" button, NO flat game card list!) ----
    val bw = min(w - 40f * u, 328f * u)
    var y = max(logoCy + 114f * u, h * 0.37f)

    // 1. PLAY (launches directly into the 3D Space Universe in the player's own aircraft)
    val playH = 62f * u
    val playR = RectF(cx - bw / 2f, y, cx + bw / 2f, y + playH)
    fillRR(c, RectF(playR.left - 3f * u, playR.top - 3f * u, playR.right + 3f * u, playR.bottom + 3f * u), 24f * u, al(SpaceColors.GOLD, 0.24f + 0.08f * pulse))
    button(c, playR, tr("🚀  PLAY", "🚀  રમો (PLAY)"), SpaceColors.GOLD, 0xFF1A1200.toInt(), true, 22f * u) {
        returnToSpace = null
        spaceOpen(null)
    }
    textC(c, tr("All 13 games inside your 3D spacecraft", "બધી 13 ગેમ્સ તમારા 3D અવકાશયાનમાં"), cx, playR.bottom - 12f * u, 9.8f * u, 0xAA261800.toInt(), true)
    y += playH + 14f * u

    // Daily completion counter across all 13 games
    val gmDaily = game.state.optJSONObject("x")?.optJSONObject("gm")?.optJSONArray("daily")
    var dn = if (game.derived.getBoolean("dailyDone")) 1 else 0
    var dt = 1
    if (gmDaily != null) for (i in 0 until gmDaily.length()) { dt++; if (gmDaily.getJSONObject(i).optBoolean("done")) dn++ }

    // 2. Daily Challenge
    val bh = 54f * u
    val dailyR = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    fillRR(c, dailyR, 20f * u, SpaceColors.CARD)
    strokeRR(c, dailyR, 20f * u, SpaceColors.EMERALD, 1.6f * u)
    textL(c, "🎯  " + tr("Daily Challenge", "ડેઇલી ચેલેન્જ"), dailyR.left + 18f * u, dailyR.centerY(), 16f * u, SpaceColors.TEXT, true)
    textR(c, "$dn / $dt  ›", dailyR.right - 18f * u, dailyR.centerY(), 13.5f * u, SpaceColors.EMERALD, true)
    addHit(dailyR) { dailyPick = true }
    y += bh + 12f * u

    // 3. Play with Friends
    val friendsR = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    fillRR(c, friendsR, 20f * u, SpaceColors.CARD)
    strokeRR(c, friendsR, 20f * u, SpaceColors.CYAN, 1.6f * u)
    textL(c, "👥  " + tr("Play with Friends", "મિત્રો સાથે રમો"), friendsR.left + 18f * u, friendsR.centerY(), 16f * u, SpaceColors.TEXT, true)
    textR(c, tr("Wi-Fi  ›", "Wi-Fi  ›"), friendsR.right - 18f * u, friendsR.centerY(), 12.5f * u, SpaceColors.CYAN, true)
    addHit(friendsR) {
        returnToSpace = null
        roomOpen()
    }
    y += bh + 12f * u

    // 4. Settings
    val settingsR = RectF(cx - bw / 2f, y, cx + bw / 2f, y + bh)
    fillRR(c, settingsR, 20f * u, SpaceColors.CARD)
    strokeRR(c, settingsR, 20f * u, SpaceColors.BORDER, 1.4f * u)
    textL(c, "⚙  " + tr("Settings", "સેટિંગ્સ"), settingsR.left + 18f * u, settingsR.centerY(), 16f * u, SpaceColors.TEXT, true)
    textR(c, if (uiPrefs.isGujarati) "ગુજરાતી  ›" else "English  ›", settingsR.right - 18f * u, settingsR.centerY(), 12.5f * u, SpaceColors.MUTED, true)
    addHit(settingsR) {
        returnToSpace = null
        ui = "settings"
    }
    y += bh + 18f * u

    // Compact utility strip (keeps Shop, Missions + rewards accessible without crowding the 4 hero buttons)
    val gap = 10f * u
    val iw = (bw - gap) / 2f
    val shopR = RectF(cx - bw / 2f, y, cx - bw / 2f + iw, y + 40f * u)
    val misR = RectF(shopR.right + gap, y, cx + bw / 2f, y + 40f * u)
    fillRR(c, shopR, 14f * u, SpaceColors.CARD_SOFT); strokeRR(c, shopR, 14f * u, SpaceColors.BORDER, 1f * u)
    textC(c, "🛍  " + tr("Shop", "શોપ"), shopR.centerX(), shopR.centerY(), 12.5f * u, SpaceColors.TEXT, true)
    addHit(shopR) { returnToSpace = null; ui = "shop" }
    fillRR(c, misR, 14f * u, SpaceColors.CARD_SOFT); strokeRR(c, misR, 14f * u, SpaceColors.BORDER, 1f * u)
    textC(c, "🏅  " + tr("Missions", "મિશન"), misR.centerX(), misR.centerY(), 12.5f * u, SpaceColors.TEXT, true)
    addHit(misR) { returnToSpace = null; ui = "missions" }
    badge(c, misR.right - 8f * u, misR.top + 8f * u, claimableCount())
    y += 50f * u

    // Optional rewarded ad strips tucked softly at bottom
    if (y + 38f * u < h - 18f * u) {
        val lad = game.derived.getJSONObject("ladder")
        val strip = RectF(cx - bw / 2f, y, cx + bw / 2f, y + 36f * u)
        if (lad.getBoolean("canWatch")) {
            button(c, strip, tr("▶ Watch ad  +${lad.getInt("nextReward")} 💎  (${lad.getInt("step") + 1}/3)", "▶ જાહેરાત જુઓ  +${lad.getInt("nextReward")} 💎  (${lad.getInt("step") + 1}/3)"), al(SpaceColors.CYAN, 0.14f), SpaceColors.CYAN, true, 11.5f * u) {
                cmd("request_ad", args("purpose" to "watch_diamonds"))
            }
        } else {
            fillRR(c, strip, 14f * u, al(Color.WHITE, 0.06f))
            textC(c, tr("💎 resets in ${minutesText(lad.getLong("cooldownMs"))}", "💎 ${minutesText(lad.getLong("cooldownMs"))} માં ફરી શરૂ"), strip.centerX(), strip.centerY(), 11f * u, SpaceColors.MUTED, true)
        }
        y += 42f * u
    }
    if (y + 34f * u < h - 10f * u) {
        val coinStrip = RectF(cx - bw / 2f, y, cx + bw / 2f, y + 32f * u)
        button(c, coinStrip, tr("▶ Watch ad  +40 🪙", "▶ જાહેરાત જુઓ  +40 🪙"), al(SpaceColors.GOLD, 0.12f), SpaceColors.GOLD, true, 11f * u) {
            cmd("request_ad", args("purpose" to "watch_coins"))
        }
    }

    if (dailyPick) drawDailyPicker(c)
}

// ============================================================================ settings

fun GameView.toggleRow(c: Canvas, y: Float, label: String, on: Boolean, onTap: () -> Unit) {
    val r = RectF(16f * u, y, w - 16f * u, y + 50f * u)
    fillRR(c, r, 14f * u, SpaceColors.CARD)
    strokeRR(c, r, 14f * u, if (on) al(SpaceColors.EMERALD, 0.5f) else SpaceColors.BORDER, 1.2f * u)
    textL(c, ellipsize(label, 14f * u, r.width() - 92f * u), r.left + 16f * u, r.centerY(), 14f * u, SpaceColors.TEXT, true)
    val sw = RectF(r.right - 64f * u, r.centerY() - 15f * u, r.right - 14f * u, r.centerY() + 15f * u)
    fillRR(c, sw, 15f * u, if (on) SpaceColors.EMERALD else SpaceColors.BTN_IDLE)
    circle(c, if (on) sw.right - 15f * u else sw.left + 15f * u, sw.centerY(), 11f * u, Color.WHITE)
    addHit(r, onTap)
}

fun GameView.patch(key: String, value: Any) {
    cmd("settings", args("patch" to JSONObject().put(key, value)))
}

fun GameView.drawSettings(c: Canvas) {
    val top = drawHeader(c, tr("Settings", "સેટિંગ્સ"))
    val s = prof.getJSONObject("settings")
    val vp = RectF(0f, top, w, h)
    beginScroll(c, "settings", vp, 992f * u)
    var y = top + 6f * u

    // Language selector (Default: English; switchable to Gujarati here!)
    val lr = RectF(16f * u, y, w - 16f * u, y + 54f * u)
    fillRR(c, lr, 14f * u, SpaceColors.CARD); strokeRR(c, lr, 14f * u, SpaceColors.CYAN, 1.6f * u)
    textL(c, tr("Language", "ભાષા"), lr.left + 16f * u, lr.centerY(), 14.5f * u, SpaceColors.TEXT, true)
    val enR = RectF(lr.right - 172f * u, lr.top + 8f * u, lr.right - 92f * u, lr.bottom - 8f * u)
    val guR = RectF(lr.right - 86f * u, lr.top + 8f * u, lr.right - 8f * u, lr.bottom - 8f * u)
    button(c, enR, "English", if (!uiPrefs.isGujarati) SpaceColors.GOLD else SpaceColors.BTN_IDLE, if (!uiPrefs.isGujarati) SpaceColors.GOLD_DARK else SpaceColors.TEXT, true, 12f * u) {
        uiPrefs.isGujarati = false
        syncRunnerLang()
    }
    button(c, guR, "ગુજરાતી", if (uiPrefs.isGujarati) SpaceColors.GOLD else SpaceColors.BTN_IDLE, if (uiPrefs.isGujarati) SpaceColors.GOLD_DARK else SpaceColors.TEXT, true, 12f * u) {
        uiPrefs.isGujarati = true
        syncRunnerLang()
    }
    y += 62f * u

    toggleRow(c, y, tr("Sound effects", "અવાજ ઇફેક્ટ્સ"), prof.optBoolean("soundEnabled", true)) { patch("soundEnabled", !prof.optBoolean("soundEnabled", true)) }
    y += 58f * u
    fun volumeRow(label: String, percent: Int, change: (Float) -> Unit) {
        val mr = RectF(16f * u, y, w - 16f * u, y + 50f * u)
        fillRR(c, mr, 14f * u, SpaceColors.CARD); strokeRR(c, mr, 14f * u, SpaceColors.BORDER, 1.2f * u)
        textL(c, "$label  $percent%", mr.left + 16f * u, mr.centerY(), 14f * u, SpaceColors.TEXT, true)
        button(c, RectF(mr.right - 104f * u, mr.top + 7f * u, mr.right - 58f * u, mr.bottom - 7f * u), "–", SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 20f * u) { change(-0.1f) }
        button(c, RectF(mr.right - 52f * u, mr.top + 7f * u, mr.right - 8f * u, mr.bottom - 7f * u), "+", SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 20f * u) { change(0.1f) }
        y += 58f * u
    }
    toggleRow(c, y, tr("Music (beat)", "Music (તાલ)"), uiPrefs.musicOn) { uiPrefs.musicOn = !uiPrefs.musicOn }
    y += 58f * u
    volumeRow(tr("Music volume", "Music નો અવાજ"), (uiPrefs.musicVolume * 100).roundToInt()) { uiPrefs.musicVolume += it }
    toggleRow(c, y, tr("Song (tune)", "Song (ધૂન)"), uiPrefs.songOn) { uiPrefs.songOn = !uiPrefs.songOn }
    y += 58f * u
    volumeRow(tr("Song volume", "Song નો અવાજ"), (uiPrefs.songVolume * 100).roundToInt()) { uiPrefs.songVolume += it }
    toggleRow(c, y, tr("Haptic feedback", "વાઇબ્રેશન"), s.optBoolean("hapticsEnabled", true)) { patch("hapticsEnabled", !s.optBoolean("hapticsEnabled", true)) }
    y += 58f * u
    toggleRow(c, y, tr("Reduced motion", "ઓછું એનિમેશન"), s.optBoolean("reducedMotion", false)) { patch("reducedMotion", !s.optBoolean("reducedMotion", false)) }
    y += 58f * u
    toggleRow(c, y, tr("Text callouts", "ટેક્સ્ટ સંદેશ"), s.optBoolean("textCalloutsEnabled", true)) { patch("textCalloutsEnabled", !s.optBoolean("textCalloutsEnabled", true)) }
    y += 58f * u

    // 3D Space Hub Graphics Quality
    val qNames = arrayOf(tr("Low", "ઓછી"), tr("Balanced", "સંતુલિત"), tr("High", "ઊંચી"))
    val qr = RectF(16f * u, y, w - 16f * u, y + 50f * u)
    fillRR(c, qr, 14f * u, SpaceColors.CARD); strokeRR(c, qr, 14f * u, SpaceColors.BORDER, 1.2f * u)
    textL(c, tr("3D Space quality", "3D અવકાશ ક્વોલિટી"), qr.left + 16f * u, qr.centerY(), 14f * u, SpaceColors.TEXT, true)
    textR(c, qNames[uiPrefs.spaceQuality] + "  ›", qr.right - 16f * u, qr.centerY(), 13.5f * u, SpaceColors.CYAN, true)
    addHit(qr) { uiPrefs.spaceQuality = (uiPrefs.spaceQuality + 1) % 3 }
    y += 58f * u

    // presentation style cycle
    val styles = arrayOf("calm", "balanced", "arcade")
    val cur = s.optString("presentationStyle", "balanced")
    val r = RectF(16f * u, y, w - 16f * u, y + 50f * u)
    fillRR(c, r, 14f * u, SpaceColors.CARD); strokeRR(c, r, 14f * u, SpaceColors.BORDER, 1.2f * u)
    textL(c, tr("Presentation style", "રજૂઆત સ્ટાઇલ"), r.left + 16f * u, r.centerY(), 14f * u, SpaceColors.TEXT, true)
    textR(c, cur.uppercase() + "  ›", r.right - 16f * u, r.centerY(), 13f * u, SpaceColors.CYAN, true)
    addHit(r) { patch("presentationStyle", styles[(styles.indexOf(cur) + 1) % styles.size]) }
    y += 58f * u

    // master volume
    val vr = RectF(16f * u, y, w - 16f * u, y + 50f * u)
    fillRR(c, vr, 14f * u, SpaceColors.CARD); strokeRR(c, vr, 14f * u, SpaceColors.BORDER, 1.2f * u)
    val vol = s.optDouble("masterVolume", 0.85)
    textL(c, tr("Volume  ${(vol * 100).toInt()}%", "અવાજ  ${(vol * 100).toInt()}%"), vr.left + 16f * u, vr.centerY(), 14f * u, SpaceColors.TEXT, true)
    val minus = RectF(vr.right - 104f * u, vr.top + 7f * u, vr.right - 58f * u, vr.bottom - 7f * u)
    val plus = RectF(vr.right - 52f * u, vr.top + 7f * u, vr.right - 8f * u, vr.bottom - 7f * u)
    button(c, minus, "–", SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 20f * u) { patch("masterVolume", max(0.0, vol - 0.1)) }
    button(c, plus, "+", SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 20f * u) { patch("masterVolume", min(1.0, vol + 0.1)) }
    y += 62f * u

    // Age & Privacy / Terms links
    val ar = RectF(16f * u, y, w - 16f * u, y + 50f * u)
    fillRR(c, ar, 14f * u, SpaceColors.CARD); strokeRR(c, ar, 14f * u, SpaceColors.BORDER, 1.2f * u)
    textL(c, tr("Age: ${uiPrefs.userAge} years (${uiPrefs.ageGroup()})", "ઉંમર: ${uiPrefs.userAge} વર્ષ (${uiPrefs.ageGroup()})"), ar.left + 16f * u, ar.centerY(), 13.5f * u, SpaceColors.TEXT, true)
    textR(c, tr("Edit  ›", "બદલો  ›"), ar.right - 16f * u, ar.centerY(), 12.5f * u, SpaceColors.GOLD, true)
    addHit(ar) {
        onboarding.ageDraft = uiPrefs.userAge
        onboarding.agreed = uiPrefs.consentAccepted
        runFade { ui = "onboarding" }
    }
    y += 58f * u

    val gap = 8f * u
    val lw = (w - 32f * u - gap) / 2f
    val pR = RectF(16f * u, y, 16f * u + lw, y + 44f * u)
    button(c, pR, tr("Privacy Policy ↗", "પ્રાઇવસી પોલિસી ↗"), SpaceColors.BTN_IDLE, SpaceColors.CYAN, true, 12.5f * u) {
        openExternalUrl(SoraLinks.PRIVACY)
    }
    strokeRR(c, pR, pR.height() / 2.6f, al(SpaceColors.CYAN, 0.55f), 1.2f * u)
    val tR = RectF(16f * u + lw + gap, y, w - 16f * u, y + 44f * u)
    button(c, tR, tr("Terms & Pages ↗", "શરતો અને પેજ ↗"), SpaceColors.BTN_IDLE, SpaceColors.VIOLET, true, 12.5f * u) {
        openExternalUrl(SoraLinks.TERMS_AND_HUB)
    }
    strokeRR(c, tR, tR.height() / 2.6f, al(SpaceColors.VIOLET, 0.55f), 1.2f * u)
    y += 52f * u

    val sR = RectF(16f * u, y, w - 16f * u, y + 42f * u)
    button(c, sR, tr("Security & Local Network Guide ↗", "સુરક્ષા અને લોકલ નેટવર્ક માહિતી ↗"), SpaceColors.CARD_SOFT, SpaceColors.TEXT, true, 12f * u) {
        openExternalUrl(SoraLinks.SECURITY)
    }
    strokeRR(c, sR, sR.height() / 2.6f, SpaceColors.BORDER, 1.1f * u)
    y += 52f * u

    if (ads?.privacyOptionsRequired == true) {
        val apR = RectF(16f * u, y, w - 16f * u, y + 44f * u)
        button(c, apR, tr("Ad privacy choices", "જાહેરાત પ્રાઇવસી પસંદગી"), SpaceColors.BTN_IDLE, SpaceColors.GOLD, true, 13.5f * u) { ads?.showPrivacyOptions() }
        strokeRR(c, apR, apR.height() / 2.6f, al(SpaceColors.GOLD, 0.5f), 1.1f * u)
        y += 54f * u
    }

    val adNote = if (BuildConfig.DEBUG) tr("Debug build: Google TEST ads only.", "ડીબગ બિલ્ડ: ફક્ત Google TEST જાહેરાતો.") else tr("Ads by Google AdMob.", "Google AdMob દ્વારા જાહેરાતો.")
    val note = "$adNote\n" + tr("Progress is stored only on this device.", "પ્રોગ્રેસ ફક્ત તમારા ફોનમાં જ સેવ થાય છે.")
    for (line in note.split("\n")) {
        textC(c, line, w / 2f, y + 6f * u, fit(line, 11.5f * u, w - 32f * u), SpaceColors.MUTED)
        y += 18f * u
    }
    textC(c, "Sora Stone ${BuildConfig.VERSION_NAME} · Rust core · Kotlin UI", w / 2f, y + 12f * u, 11f * u, SpaceColors.MUTED)
    endScroll(c)
}

// ============================================================================ tile drawing (shared)

fun GameView.drawTile(c: Canvas, x: Float, y: Float, s: Float, tile: Tile, alpha: Float, blossom: Boolean) {
    val pad = s * 0.07f
    val rad = s * 0.22f
    rect.set(x + pad, y + pad + s * 0.05f, x + s - pad, y + s - pad + s * 0.05f)
    fillRR(c, rect, rad, al(tile.shadow, alpha))
    rect.set(x + pad, y + pad, x + s - pad, y + s - pad)
    fillRR(c, rect, rad, al(tile.base, alpha))
    rect.set(x + pad + s * 0.05f, y + pad + s * 0.04f, x + s - pad - s * 0.05f, y + pad + (s - 2f * pad) * 0.52f)
    fillRR(c, rect, rad * 0.8f, al(tile.top, alpha * 0.85f))
    rect.set(x + pad, y + pad, x + s - pad, y + s - pad)
    strokeRR(c, rect, rad, al(tile.rim, alpha * 0.55f), max(1f, s * 0.04f))
    if (blossom) {
        val cx = x + s / 2f
        val cy = y + s / 2f
        val th = theme
        for (i in 0 until 5) {
            val a = i * 2f * PI.toFloat() / 5f - PI.toFloat() / 2f
            circle(c, cx + kotlin.math.cos(a) * s * 0.17f, cy + kotlin.math.sin(a) * s * 0.17f, s * 0.12f, al(th.blossomPetal, alpha))
        }
        circle(c, cx, cy, s * 0.1f, al(th.blossomCore, alpha))
    }
}
