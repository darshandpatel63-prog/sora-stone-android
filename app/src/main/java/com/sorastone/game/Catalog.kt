package com.sorastone.game

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

/** Parses "#RRGGBB" and "rgba(r, g, b, a)" strings coming from the catalog. */
fun parseColor(s: String?, fallback: Int = Color.MAGENTA): Int {
    if (s == null) return fallback
    return try {
        if (s.startsWith("rgba")) {
            val p = s.substringAfter('(').substringBefore(')').split(',').map { it.trim() }
            Color.argb((p[3].toFloat() * 255f).toInt(), p[0].toFloat().toInt(), p[1].toFloat().toInt(), p[2].toFloat().toInt())
        } else {
            Color.parseColor(s)
        }
    } catch (e: Exception) {
        fallback
    }
}

fun JSONObject.optIntOrNull(key: String): Int? = if (has(key) && !isNull(key)) getInt(key) else null

fun <T> JSONArray.mapObjects(f: (JSONObject) -> T): List<T> {
    val out = ArrayList<T>()
    for (i in 0 until length()) out.add(f(getJSONObject(i)))
    return out
}

class Tile(j: JSONObject) {
    val base = parseColor(j.optString("base"))
    val top = parseColor(j.optString("top"))
    val shadow = parseColor(j.optString("shadow"))
    val rim = parseColor(j.optString("rim"))
    val spark = parseColor(j.optString("spark"))
}

private fun tiles(a: JSONArray?): List<Tile>? = a?.mapObjects { Tile(it) }

/** Shared fields of every purchasable cosmetic. */
open class ShopEntry(j: JSONObject) {
    val id: String = j.getString("id")
    val name: String = j.getString("name")
    val subtitle: String = j.optString("subtitle")
    val rarity: String = j.optString("rarity", "common")
    val coinCost: Int? = j.optIntOrNull("coinCost")
    val diamondCost: Int? = j.optIntOrNull("diamondCost")
}

class ThemeData(j: JSONObject) : ShopEntry(j) {
    val isDark = j.optBoolean("isDark")
    val pageBg = parseColor(j.optString("pageBg"))
    val surfaceBg = parseColor(j.optString("surfaceBg"))
    val surfaceBorder = parseColor(j.optString("surfaceBorder"))
    val text = parseColor(j.optString("textPrimary"))
    val muted = parseColor(j.optString("textMuted"))
    val accent = parseColor(j.optString("accentBg"))
    val accentText = parseColor(j.optString("accentText"))
    val frameOuter = parseColor(j.optString("boardFrameOuter"))
    val frameInner = parseColor(j.optString("boardFrameInner"))
    val cellLight = parseColor(j.optString("cellLight"))
    val cellAlt = parseColor(j.optString("cellAlt"))
    val cellStroke = parseColor(j.optString("cellStroke"))
    val divider = parseColor(j.optString("subgridDivider"))
    val hint = parseColor(j.optString("hintOutline"))
    val blossomCore = parseColor(j.optString("blossomCore"))
    val blossomPetal = parseColor(j.optString("blossomPetal"))
    val ghostValidFill = parseColor(j.optString("ghostValidFill"))
    val ghostValidStroke = parseColor(j.optString("ghostValidStroke"))
    val ghostInvalidFill = parseColor(j.optString("ghostInvalidFill"))
    val clearGlow = parseColor(j.optString("clearPreviewGlow"))
    val tiles: List<Tile> = tiles(j.getJSONArray("tiles"))!!
}

class PaletteData(j: JSONObject) : ShopEntry(j) {
    val tiles: List<Tile>? = tiles(j.optJSONArray("tiles"))
}

class FrameData(j: JSONObject) : ShopEntry(j) {
    val color = parseColor(j.optString("previewHex"))
}

class BuildingData(j: JSONObject) {
    val id: String = j.getString("id")
    val name: String = j.getString("name")
    val tagline: String = j.optString("tagline")
    val maxLevel = j.getInt("maxLevel")
    val costs: List<Int> = j.getJSONArray("upgradeCosts").let { a -> (0 until a.length()).map { a.getInt(it) } }
    val diamondCost: Int = j.optIntOrNull("diamondCost") ?: 0
    val coinsPerLevel = j.getInt("coinsPerLevel")
    val roof = parseColor(j.optString("roofColor"))
    val wall = parseColor(j.optString("wallColor"))
}

class LoginDay(j: JSONObject) {
    val day = j.getInt("day")
    val title: String = j.optString("title")
    val subtitle: String = j.optString("subtitle")
    val coins = j.optInt("coins")
    val diamonds = j.optInt("diamonds")
}

class Catalog(j: JSONObject) {
    val themes = j.getJSONArray("themes").mapObjects { ThemeData(it) }
    val palettes = j.getJSONArray("palettes").mapObjects { PaletteData(it) }
    val frames = j.getJSONArray("frames").mapObjects { FrameData(it) }
    val town = j.getJSONArray("town").mapObjects { BuildingData(it) }
    val login = j.getJSONArray("login").mapObjects { LoginDay(it) }

    fun theme(id: String): ThemeData = themes.firstOrNull { it.id == id } ?: themes[0]
    fun palette(id: String): PaletteData = palettes.firstOrNull { it.id == id } ?: palettes[0]
    fun frame(id: String): FrameData = frames.firstOrNull { it.id == id } ?: frames[0]
}
