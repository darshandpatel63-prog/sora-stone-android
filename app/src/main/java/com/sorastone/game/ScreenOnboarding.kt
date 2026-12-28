package com.sorastone.game

import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.RectF
import android.graphics.Shader
import android.text.InputType
import android.widget.EditText
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class OnboardingUi {
    var ageDraft = 0
    var agreed = false
    var ageDialogOpen = false
}

/** Draw subtle animated cosmic backdrop shared by Onboarding and the redesigned Home screen. */
fun GameView.drawCosmicBackdrop(c: Canvas, withPlanets: Boolean = true) {
    val t = if (reduced) 0L else this.t
    fillP.colorFilter = null
    fillP.color = Color.WHITE
    fillP.shader = LinearGradient(0f, 0f, 0f, h, SpaceColors.BG_TOP, SpaceColors.BG_BOT, Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, w, h, fillP)
    fillP.shader = null

    // Soft nebula blooms
    val pulse = sin(t / 3200.0).toFloat()
    circle(c, w * 0.22f, h * 0.18f, (150f + pulse * 10f) * u, al(0xFF3E68FF.toInt(), 0.14f))
    circle(c, w * 0.84f, h * 0.42f, (170f - pulse * 12f) * u, al(0xFF8B47FF.toInt(), 0.11f))
    circle(c, w * 0.50f, h * 0.82f, (190f + pulse * 8f) * u, al(0xFF1EC8C8.toInt(), 0.08f))

    // Procedural twinkling starfield
    for (i in 0 until 64) {
        val sx = (((i * 73 + 19) % 97) / 97f) * w
        val sy = (((i * 41 + 11) % 89) / 89f) * h
        val tw = 0.35f + 0.65f * ((sin(t / (900.0 + (i % 7) * 280.0) + i * 1.7) + 1.0) * 0.5).toFloat()
        val sr = (0.8f + (i % 3) * 0.55f) * u
        val col = when (i % 5) { 0 -> 0xFFB8E4FF.toInt(); 1 -> 0xFFFFEAB5.toInt(); else -> Color.WHITE }
        circle(c, sx, sy, sr, al(col, tw * 0.78f))
    }

    if (withPlanets) {
        // Subtle miniature orbital silhouette in the backdrop
        val cx = w * 0.5f
        val cy = h * 0.24f
        strokeP.color = al(SpaceColors.CYAN, 0.09f)
        strokeP.strokeWidth = 1.2f * u
        c.drawCircle(cx, cy, 118f * u, strokeP)
        c.drawCircle(cx, cy, 178f * u, strokeP)
        val a1 = (t / 7000.0).toFloat()
        val a2 = -(t / 10500.0).toFloat() + 1.9f
        circle(c, cx + cos(a1) * 118f * u, cy + sin(a1) * 118f * u, 5f * u, al(SpaceColors.GOLD, 0.55f))
        circle(c, cx + cos(a2) * 178f * u, cy + sin(a2) * 178f * u, 6.5f * u, al(SpaceColors.VIOLET, 0.5f))
    }
}

fun GameView.drawOnboarding(c: Canvas) {
    drawCosmicBackdrop(c, true)
    val ob = onboarding
    if (ob.ageDraft <= 0 && uiPrefs.userAge > 0) ob.ageDraft = uiPrefs.userAge
    val pad = 16f * u
    val cw = min(w - pad * 2f, 380f * u)
    val left = (w - cw) / 2f
    val right = left + cw

    // Top language switch (default English)
    val langW = 108f * u
    val langR = RectF(right - langW, 12f * u, right, 42f * u)
    fillRR(c, langR, 15f * u, SpaceColors.CARD_SOFT)
    strokeRR(c, langR, 15f * u, SpaceColors.BORDER, 1.2f * u)
    textC(c, if (uiPrefs.isGujarati) "🌐 English" else "🌐 ગુજરાતી", langR.centerX(), langR.centerY(), 11.5f * u, SpaceColors.CYAN, true)
    addHit(langR) {
        uiPrefs.isGujarati = !uiPrefs.isGujarati
        syncRunnerLang()
    }

    // Header brand badge
    val logoY = 58f * u
    circle(c, w / 2f, logoY, 24f * u, al(SpaceColors.GOLD, 0.2f))
    circle(c, w / 2f, logoY, 17f * u, SpaceColors.GOLD)
    textC(c, "✦", w / 2f, logoY, 18f * u, 0xFF1A1200.toInt(), true)
    textC(c, "SORA STONE", w / 2f, logoY + 40f * u, fit("SORA STONE", 28f * u, cw, true), SpaceColors.TEXT, true)
    textC(
        c,
        tr("Welcome pilot! Quick setup before launch", "સ્વાગત છે પાયલટ! શરૂ કરતાં પહેલાં નાનું સેટઅપ"),
        w / 2f, logoY + 64f * u, fit(tr("Welcome pilot! Quick setup before launch", "સ્વાગત છે પાયલટ! શરૂ કરતાં પહેલાં નાનું સેટઅપ"), 12f * u, cw), SpaceColors.MUTED
    )

    val vpTop = logoY + 80f * u
    val btnH = 52f * u
    val vpBot = h - btnH - 24f * u
    val vp = RectF(left - 2f * u, vpTop, right + 2f * u, vpBot)
    val contentH = 515f * u
    beginScroll(c, "onboarding", vp, contentH)

    var y = vpTop + 4f * u

    // ---- Card 1: Age Gate ----
    val ageCard = RectF(left, y, right, y + 188f * u)
    fillRR(c, ageCard, 20f * u, SpaceColors.CARD)
    strokeRR(c, ageCard, 20f * u, if (ob.ageDraft > 0) al(SpaceColors.EMERALD, 0.65f) else SpaceColors.BORDER, 1.5f * u)
    textL(c, tr("1. How old are you?", "૧. તમારી ઉંમર કેટલા વર્ષ છે?"), ageCard.left + 16f * u, ageCard.top + 24f * u, 16f * u, SpaceColors.TEXT, true)
    textL(c, tr("Please enter your age in years to continue.", "આગળ વધવા માટે તમારી ઉંમર (વર્ષમાં) પસંદ કરો."), ageCard.left + 16f * u, ageCard.top + 46f * u, 11.5f * u, SpaceColors.MUTED)

    // Numeric stepper + direct entry box
    val boxY = ageCard.top + 62f * u
    val boxH = 48f * u
    val minusR = RectF(ageCard.left + 16f * u, boxY, ageCard.left + 68f * u, boxY + boxH)
    val plusR = RectF(ageCard.right - 68f * u, boxY, ageCard.right - 16f * u, boxY + boxH)
    val valR = RectF(minusR.right + 10f * u, boxY, plusR.left - 10f * u, boxY + boxH)
    button(c, minusR, "−", al(SpaceColors.CYAN, 0.2f), SpaceColors.TEXT, true, 24f * u) {
        ob.ageDraft = if (ob.ageDraft <= 0) 12 else (ob.ageDraft - 1).coerceAtLeast(1)
    }
    fillRR(c, valR, 14f * u, 0xFF0A1124.toInt())
    strokeRR(c, valR, 14f * u, if (ob.ageDraft > 0) SpaceColors.CYAN else SpaceColors.BORDER, 1.4f * u)
    val ageText = if (ob.ageDraft > 0) tr("${ob.ageDraft} years", "${ob.ageDraft} વર્ષ") else tr("Tap to enter age", "ઉંમર લખવા ટચ કરો")
    textC(c, ageText, valR.centerX(), valR.centerY(), fit(ageText, 16f * u, valR.width() - 12f * u, true), if (ob.ageDraft > 0) SpaceColors.GOLD else SpaceColors.MUTED, true)
    addHit(valR) { openAgeInputDialog() }
    button(c, plusR, "+", al(SpaceColors.CYAN, 0.2f), SpaceColors.TEXT, true, 24f * u) {
        ob.ageDraft = if (ob.ageDraft <= 0) 13 else (ob.ageDraft + 1).coerceAtMost(120)
    }

    // Quick age chips
    val chipLabels = listOf(
        tr("10 yrs", "૧૦ વર્ષ") to 10,
        tr("15 yrs", "૧૫ વર્ષ") to 15,
        tr("18 yrs", "૧૮ વર્ષ") to 18,
        tr("25 yrs", "૨૫ વર્ષ") to 25
    )
    val cg = 8f * u
    val chW = (cw - 32f * u - cg * 3f) / 4f
    val cy = boxY + boxH + 12f * u
    for ((i, pair) in chipLabels.withIndex()) {
        val r = RectF(ageCard.left + 16f * u + i * (chW + cg), cy, ageCard.left + 16f * u + i * (chW + cg) + chW, cy + 32f * u)
        val sel = ob.ageDraft == pair.second
        fillRR(c, r, 12f * u, if (sel) SpaceColors.CYAN else al(Color.WHITE, 0.08f))
        textC(c, pair.first, r.centerX(), r.centerY(), fit(pair.first, 11.5f * u, chW - 4f * u, true), if (sel) 0xFF06101F.toInt() else SpaceColors.TEXT, true)
        addHit(r) { ob.ageDraft = pair.second }
    }

    val ageNote = when {
        ob.ageDraft in 1..12 -> tr("Parent or guardian supervision is recommended for players under 13.", "૧૩ વર્ષથી નાના ખેલાડીઓ માટે માતા-પિતાની દેખરેખ રાખવી જરૂરી છે.")
        ob.ageDraft > 0 -> tr("Age saved locally on your device only.", "ઉંમર ફક્ત તમારા ફોનમાં જ સુરક્ષિત રહેશે.")
        else -> tr("Required before entering Sora Stone.", "આગળ વધવા માટે ઉંમર પસંદ કરવી જરૂરી છે.")
    }
    textC(
        c, ageNote, ageCard.centerX(), ageCard.bottom - 16f * u,
        fit(ageNote, 10.5f * u, cw - 24f * u, ob.ageDraft in 1..12),
        if (ob.ageDraft in 1..12) SpaceColors.GOLD else SpaceColors.MUTED,
        ob.ageDraft in 1..12
    )

    y = ageCard.bottom + 14f * u

    // ---- Card 2: Privacy Policy & Terms Consent ----
    val privCard = RectF(left, y, right, y + 300f * u)
    fillRR(c, privCard, 20f * u, SpaceColors.CARD)
    strokeRR(c, privCard, 20f * u, if (ob.agreed) al(SpaceColors.EMERALD, 0.65f) else SpaceColors.BORDER, 1.5f * u)
    textL(c, tr("2. Privacy Policy & Terms", "૨. પ્રાઇવસી પોલિસી અને શરતો"), privCard.left + 16f * u, privCard.top + 24f * u, 16f * u, SpaceColors.TEXT, true)

    val bullets = if (uiPrefs.isGujarati) listOf(
        "• ગેમ પ્રોગ્રેસ ફક્ત તમારા ફોનમાં જ સેવ થાય છે (ક્લાઉડ એકાઉન્ટ નથી).",
        "• Friends રૂમ ફક્ત લોકલ Wi-Fi / હોટસ્પોટ પર ચાલે છે (E2E એન્ક્રિપ્ટેડ નથી).",
        "• Google Mobile Ads અને UMP કન્સેન્ટ જાહેરાતો માટે ડેટા વાપરી શકે છે.",
        "• નીચેની લિંક પરથી પ્રાઇવસી, શરતો અને અન્ય જરૂરી પેજ વાંચી શકો છો."
    ) else listOf(
        "• Game progress stays locally on your device (no cloud account).",
        "• Friends rooms use local Wi-Fi/hotspot (not end-to-end encrypted).",
        "• Google Mobile Ads & UMP may process ad/consent data.",
        "• Open the links below to read Privacy, Terms, and Security details."
    )
    var by = privCard.top + 50f * u
    for (line in bullets) {
        for (wl in wrapSpaceLines(line, 11.2f * u, cw - 32f * u)) {
            textL(c, wl, privCard.left + 16f * u, by, 11.2f * u, SpaceColors.MUTED)
            by += 16f * u
        }
        by += 2f * u
    }

    // Link buttons
    by += 6f * u
    val linkGap = 8f * u
    val lw2 = (cw - 32f * u - linkGap) / 2f
    val pBtn = RectF(privCard.left + 16f * u, by, privCard.left + 16f * u + lw2, by + 38f * u)
    val tBtn = RectF(pBtn.right + linkGap, by, privCard.right - 16f * u, by + 38f * u)
    button(c, pBtn, tr("Privacy Policy ↗", "પ્રાઇવસી પોલિસી ↗"), al(SpaceColors.CYAN, 0.16f), SpaceColors.CYAN, true, 12f * u) {
        openExternalUrl(SoraLinks.PRIVACY)
    }
    strokeRR(c, pBtn, pBtn.height() / 2.6f, al(SpaceColors.CYAN, 0.55f), 1.1f * u)
    button(c, tBtn, tr("Terms & Pages ↗", "શરતો અને પેજ ↗"), al(SpaceColors.VIOLET, 0.18f), SpaceColors.VIOLET, true, 12f * u) {
        openExternalUrl(SoraLinks.TERMS_AND_HUB)
    }
    strokeRR(c, tBtn, tBtn.height() / 2.6f, al(SpaceColors.VIOLET, 0.55f), 1.1f * u)

    by += 46f * u
    val sBtn = RectF(privCard.left + 16f * u, by, privCard.right - 16f * u, by + 32f * u)
    button(c, sBtn, tr("Security & Local Network Guide ↗", "સુરક્ષા અને લોકલ નેટવર્ક માહિતી ↗"), al(Color.WHITE, 0.06f), SpaceColors.MUTED, true, 11f * u) {
        openExternalUrl(SoraLinks.SECURITY)
    }

    // Agreement Checkbox
    val cbY = privCard.bottom - 52f * u
    val cbRow = RectF(privCard.left + 12f * u, cbY, privCard.right - 12f * u, cbY + 42f * u)
    fillRR(c, cbRow, 12f * u, if (ob.agreed) al(SpaceColors.EMERALD, 0.14f) else al(Color.WHITE, 0.05f))
    val chk = RectF(cbRow.left + 8f * u, cbRow.centerY() - 12f * u, cbRow.left + 32f * u, cbRow.centerY() + 12f * u)
    fillRR(c, chk, 7f * u, if (ob.agreed) SpaceColors.EMERALD else 0xFF0A1124.toInt())
    strokeRR(c, chk, 7f * u, if (ob.agreed) SpaceColors.EMERALD else SpaceColors.CYAN, 1.6f * u)
    if (ob.agreed) textC(c, "✓", chk.centerX(), chk.centerY(), 16f * u, 0xFF061610.toInt(), true)
    val agreeText = tr(
        "I have read and agree to the Privacy Policy & Terms",
        "મેં પ્રાઇવસી પોલિસી અને શરતો વાંચી છે અને હું સંમત છું"
    )
    textL(c, ellipsize(agreeText, 11.2f * u, cbRow.width() - 48f * u), chk.right + 10f * u, cbRow.centerY(), fit(agreeText, 11.5f * u, cbRow.width() - 48f * u, true), SpaceColors.TEXT, true)
    addHit(cbRow) { ob.agreed = !ob.agreed }

    endScroll(c)

    // Pinned Continue button
    val ready = ob.ageDraft in 1..120 && ob.agreed
    val goR = RectF(left, h - btnH - 12f * u, right, h - 12f * u)
    if (ready) {
        fillRR(c, RectF(goR.left - 3f * u, goR.top - 3f * u, goR.right + 3f * u, goR.bottom + 3f * u), 22f * u, al(SpaceColors.CYAN, 0.25f))
    }
    button(
        c, goR,
        tr("CONTINUE TO SORA STONE  ▸", "SORA STONE માં આગળ વધો  ▸"),
        if (ready) SpaceColors.GOLD else 0xFF28344E.toInt(),
        if (ready) 0xFF1A1200.toInt() else SpaceColors.MUTED,
        ready, 16f * u
    ) {
        uiPrefs.userAge = ob.ageDraft
        uiPrefs.consentAccepted = true
        ui = "title"
        sfx.play("tap")
    }
}

fun GameView.openAgeInputDialog() {
    if (onboarding.ageDialogOpen) return
    onboarding.ageDialogOpen = true
    post {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = tr("Enter age (1–120)", "ઉંમર લખો (1–120)")
            if (onboarding.ageDraft > 0) setText(onboarding.ageDraft.toString())
        }
        AlertDialog.Builder(context)
            .setTitle(tr("Your Age (Years)", "તમારી ઉંમર (વર્ષ)"))
            .setView(input)
            .setPositiveButton(tr("Save", "સેવ કરો")) { _, _ ->
                val v = input.text.toString().trim().toIntOrNull()
                if (v != null && v in 1..120) {
                    onboarding.ageDraft = v
                } else {
                    notice = tr("Enter a valid age between 1 and 120", "1 થી 120 ની વચ્ચેની સાચી ઉંમર લખો")
                    noticeAt = t
                }
                onboarding.ageDialogOpen = false
                invalidate()
            }
            .setNegativeButton(tr("Cancel", "રદ કરો")) { _, _ ->
                onboarding.ageDialogOpen = false
            }
            .setOnDismissListener { onboarding.ageDialogOpen = false }
            .show()
    }
}

fun GameView.wrapSpaceLines(text: String, size: Float, maxW: Float): List<String> {
    val out = ArrayList<String>()
    var line = ""
    for (word in text.split(" ")) {
        val next = if (line.isEmpty()) word else "$line $word"
        if (line.isNotEmpty() && measure(next, size, false) > maxW) {
            out.add(line)
            line = word
        } else {
            line = next
        }
    }
    if (line.isNotEmpty()) out.add(line)
    return out
}
