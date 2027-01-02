package com.sorastone.game

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/** Verified Sora Stone web pages (D.D. Tech Labs Hub). */
object SoraLinks {
    const val PRIVACY = "https://dd-tech-labs-hub.vercel.app/products/sora-stone/privacy.html"
    const val TERMS_AND_HUB = "https://dd-tech-labs-hub.vercel.app/products/sora-stone/index.html"
    const val SECURITY = "https://dd-tech-labs-hub.vercel.app/products/sora-stone/security.html"
    const val SUPPORT_EMAIL = "hello.ddtechlabshub@gmail.com"
}

/**
 * Persistent UI preferences kept separate from the Rust game save namespaces so onboarding,
 * language selection, and 3D quality never disturb saved game progress.
 */
class UiPrefs(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("sora_stone_ui_v1", Context.MODE_PRIVATE)

    var userAge: Int
        get() = prefs.getInt(KEY_AGE, -1)
        set(v) = prefs.edit().putInt(KEY_AGE, v.coerceIn(-1, 120)).apply()

    var consentAccepted: Boolean
        get() = prefs.getBoolean(KEY_CONSENT, false)
        set(v) = prefs.edit().putBoolean(KEY_CONSENT, v).apply()

    /** App-wide language: false = English (default), true = Gujarati. */
    var isGujarati: Boolean
        get() = prefs.getBoolean(KEY_GU, false)
        set(v) = prefs.edit().putBoolean(KEY_GU, v).apply()

    /** Background music: kept here, outside the game save. */
    var musicOn: Boolean
        get() = prefs.getBoolean("music_on", true)
        set(v) = prefs.edit().putBoolean("music_on", v).apply()

    var musicVolume: Float
        get() = prefs.getFloat("music_volume", 0.5f).coerceIn(0.1f, 1f)
        set(v) = prefs.edit().putFloat("music_volume", v.coerceIn(0.1f, 1f)).apply()

    var songOn: Boolean
        get() = prefs.getBoolean("song_on", true)
        set(v) = prefs.edit().putBoolean("song_on", v).apply()

    var songVolume: Float
        get() = prefs.getFloat("song_volume", 0.6f).coerceIn(0.1f, 1f)
        set(v) = prefs.edit().putFloat("song_volume", v.coerceIn(0.1f, 1f)).apply()

    /** 3D Space Hub quality: 0 = Low, 1 = Balanced, 2 = High. */
    var spaceQuality: Int
        get() = prefs.getInt(KEY_QUALITY, 1).coerceIn(0, 2)
        set(v) = prefs.edit().putInt(KEY_QUALITY, v.coerceIn(0, 2)).apply()

    val needsOnboarding: Boolean
        get() = !consentAccepted || userAge <= 0

    fun ageGroup(): String = when {
        userAge < 0 -> "Not set"
        userAge < 13 -> "Under 13"
        userAge < 18 -> "13–17"
        else -> "18+"
    }

    companion object {
        private const val KEY_AGE = "user_age"
        private const val KEY_CONSENT = "privacy_terms_accepted_v1"
        private const val KEY_GU = "lang_gujarati"
        private const val KEY_QUALITY = "space_3d_quality"
    }
}

/** Helper for bilingual English (default) / Gujarati text. */
fun GameView.tr(en: String, gu: String): String = if (uiPrefs.isGujarati) gu else en

fun GameView.openExternalUrl(url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, tr("Could not open link", "લિંક ખોલી શકાઈ નથી"), Toast.LENGTH_SHORT).show()
    }
}

/** Common cosmic UI colors shared across Onboarding, Home, Settings, Shop, Missions, Daily, Room, and 3D Space HUD. */
object SpaceColors {
    const val BG_TOP = 0xFF060A16.toInt()
    const val BG_MID = 0xFF0B142C.toInt()
    const val BG_BOT = 0xFF101C3D.toInt()
    const val CARD = 0xE6101933.toInt()
    const val CARD_SOFT = 0xCC142040.toInt()
    const val BORDER = 0x6675C8FF.toInt()
    const val BORDER_SOFT = 0x33A4B4D4.toInt()
    const val DIVIDER = 0x448EA6D6.toInt()
    const val CYAN = 0xFF56DCFF.toInt()
    const val GOLD = 0xFFFFCA4B.toInt()
    const val GOLD_DARK = 0xFF1A1200.toInt()
    const val EMERALD = 0xFF39E09B.toInt()
    const val CORAL = 0xFFFF6B7A.toInt()
    const val VIOLET = 0xFFAE7BFF.toInt()
    const val TEXT = 0xFFF3F7FF.toInt()
    const val MUTED = 0xFFB0C0DF.toInt()
    const val BTN_IDLE = 0xFF1B294B.toInt()
}
