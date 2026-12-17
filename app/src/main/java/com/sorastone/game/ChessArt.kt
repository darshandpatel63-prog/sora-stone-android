package com.sorastone.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// ============================================================================ board themes

class ChessTheme(
    val name: String, val light: Int, val dark: Int, val bg: Int, val panel: Int,
    val text: Int, val muted: Int, val accent: Int, val grid: Boolean
)

private fun cc(s: String) = Color.parseColor(s)

val CHESS_THEMES = listOf(
    ChessTheme("Classic", cc("#F0D9B5"), cc("#B58863"), cc("#2B2118"), cc("#3A2D21"), cc("#FFF3E0"), cc("#BFA58A"), cc("#F6C453"), false),
    ChessTheme("Wood", cc("#E8C99B"), cc("#A66B3D"), cc("#1F140C"), cc("#33210F"), cc("#FFF1DC"), cc("#C9A57A"), cc("#FFB347"), false),
    ChessTheme("Dark", cc("#6E7681"), cc("#3B424B"), cc("#101316"), cc("#1D2227"), cc("#ECEFF3"), cc("#8E98A3"), cc("#5B8CFF"), false),
    ChessTheme("Neon", cc("#1B1F3B"), cc("#0E1128"), cc("#05060F"), cc("#0E1030"), cc("#E6E9FF"), cc("#7C84C8"), cc("#00F0FF"), true),
    ChessTheme("Ocean", cc("#CFE8F2"), cc("#5A9BB8"), cc("#0B2A38"), cc("#12394A"), cc("#E8F8FF"), cc("#8EC3D8"), cc("#37D0C9"), false),
    ChessTheme("Forest", cc("#EEEED2"), cc("#769656"), cc("#1A2314"), cc("#27341D"), cc("#F4F8E8"), cc("#A5BA8C"), cc("#E9C46A"), false)
)
val CHESS_PIECE_SETS = listOf("Classic", "Wood", "Neon", "Glass", "Gold & Silver", "Candy")
val CHESS_STICKERS = listOf("😀", "😎", "🦁", "🐯", "🐉", "👑", "🔥", "⭐", "🦊", "🐼")

// ============================================================================ piece silhouettes (unit space, y down)

private fun poly(vararg v: Float): Path {
    val p = Path()
    p.moveTo(v[0], v[1])
    var i = 2
    while (i < v.size) { p.lineTo(v[i], v[i + 1]); i += 2 }
    p.close()
    return p
}

private fun circ(cx: Float, cy: Float, r: Float, n: Int = 18): Path {
    val p = Path()
    for (i in 0 until n) {
        val a = 2.0 * PI * i / n
        val x = cx + r * cos(a).toFloat()
        val y = cy + r * sin(a).toFloat()
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    return p
}

/** index 1..6 = P N B R Q K; each piece = list of closed shapes. Designed in-app (no external art). */
val CHESS_SHAPES: Array<List<Path>> = arrayOf(
    emptyList(),
    // pawn
    listOf(circ(0f, -0.22f, 0.135f), poly(-0.10f, -0.10f, 0.10f, -0.10f, 0.13f, 0.02f, 0.22f, 0.22f, 0.30f, 0.28f, 0.30f, 0.36f, -0.30f, 0.36f, -0.30f, 0.28f, -0.22f, 0.22f, -0.13f, 0.02f)),
    // knight
    listOf(poly(-0.30f, 0.36f, -0.30f, 0.26f, -0.20f, 0.14f, -0.10f, 0.06f, -0.17f, -0.02f, -0.33f, -0.03f, -0.36f, -0.10f, -0.24f, -0.20f, -0.12f, -0.30f, -0.06f, -0.40f, 0.00f, -0.31f, 0.07f, -0.34f, 0.14f, -0.20f, 0.24f, 0.02f, 0.29f, 0.22f, 0.30f, 0.36f)),
    // bishop
    listOf(circ(0f, -0.41f, 0.055f), poly(0f, -0.38f, 0.10f, -0.30f, 0.15f, -0.16f, 0.12f, -0.04f, 0.07f, 0.02f, 0.17f, 0.16f, 0.27f, 0.24f, 0.30f, 0.28f, 0.30f, 0.36f, -0.30f, 0.36f, -0.30f, 0.28f, -0.27f, 0.24f, -0.17f, 0.16f, -0.07f, 0.02f, -0.12f, -0.04f, -0.15f, -0.16f, -0.10f, -0.30f)),
    // rook
    listOf(poly(-0.26f, -0.36f, -0.16f, -0.36f, -0.16f, -0.28f, -0.06f, -0.28f, -0.06f, -0.36f, 0.06f, -0.36f, 0.06f, -0.28f, 0.16f, -0.28f, 0.16f, -0.36f, 0.26f, -0.36f, 0.26f, -0.20f, 0.17f, -0.12f, 0.17f, 0.14f, 0.26f, 0.24f, 0.30f, 0.24f, 0.30f, 0.36f, -0.30f, 0.36f, -0.30f, 0.24f, -0.26f, 0.24f, -0.17f, 0.14f, -0.17f, -0.12f, -0.26f, -0.20f)),
    // queen
    listOf(circ(-0.30f, -0.30f, 0.045f), circ(-0.15f, -0.34f, 0.045f), circ(0f, -0.38f, 0.05f), circ(0.15f, -0.34f, 0.045f), circ(0.30f, -0.30f, 0.045f),
        poly(-0.30f, 0.36f, -0.30f, 0.26f, -0.19f, 0.18f, -0.30f, -0.26f, -0.22f, -0.06f, -0.15f, -0.30f, -0.08f, -0.10f, 0f, -0.34f, 0.08f, -0.10f, 0.15f, -0.30f, 0.22f, -0.06f, 0.30f, -0.26f, 0.19f, 0.18f, 0.30f, 0.26f, 0.30f, 0.36f)),
    // king
    listOf(poly(-0.04f, -0.44f, 0.04f, -0.44f, 0.04f, -0.36f, 0.12f, -0.36f, 0.12f, -0.28f, 0.04f, -0.28f, 0.04f, -0.20f, -0.04f, -0.20f, -0.04f, -0.28f, -0.12f, -0.28f, -0.12f, -0.36f, -0.04f, -0.36f),
        poly(-0.30f, 0.36f, -0.30f, 0.26f, -0.22f, 0.16f, -0.26f, -0.08f, -0.16f, -0.16f, -0.08f, -0.18f, 0.08f, -0.18f, 0.16f, -0.16f, 0.26f, -0.08f, 0.22f, 0.16f, 0.30f, 0.26f, 0.30f, 0.36f))
)

private class PStyle(val fill: Int, val stroke: Int, val glow: Int, val shine: Boolean)

private fun styleOf(set: Int, white: Boolean): PStyle = when (set) {
    1 -> if (white) PStyle(cc("#F1D9A8"), cc("#6B4423"), 0, false) else PStyle(cc("#5A3A22"), cc("#24150A"), 0, false)
    2 -> if (white) PStyle(cc("#0B2A3A"), cc("#00F0FF"), cc("#00F0FF"), false) else PStyle(cc("#2A0B2E"), cc("#FF3DDC"), cc("#FF3DDC"), false)
    3 -> if (white) PStyle(Color.argb(150, 255, 255, 255), Color.WHITE, 0, true) else PStyle(Color.argb(170, 25, 30, 60), cc("#9CC9FF"), 0, true)
    4 -> if (white) PStyle(cc("#D9DEE6"), cc("#6D7480"), 0, true) else PStyle(cc("#E0B13A"), cc("#7A5A10"), 0, true)
    5 -> if (white) PStyle(cc("#FFC1DD"), cc("#C2185B"), 0, true) else PStyle(cc("#7C4DFF"), cc("#311B92"), 0, true)
    else -> if (white) PStyle(cc("#F7F3E8"), cc("#2B2B2B"), 0, false) else PStyle(cc("#2B2B2B"), cc("#0A0A0A"), 0, false)
}

/** Draws piece `kind` (1..6) centred at (cx, cy) inside a square of `size` px. */
fun GameView.drawChessPiece(c: Canvas, kind: Int, white: Boolean, cx: Float, cy: Float, size: Float, set: Int, alpha: Float = 1f) {
    if (kind < 1 || kind > 6) return
    val st = styleOf(set, white)
    c.save()
    c.translate(cx, cy)
    c.scale(size, size)
    val shapes = CHESS_SHAPES[kind]
    for (sh in shapes) {
        if (st.glow != 0) {
            strokeP.color = al(st.glow, 0.28f * alpha); strokeP.strokeWidth = 0.11f
            c.drawPath(sh, strokeP)
        }
        fillP.shader = null
        fillP.color = al(st.fill, alpha)
        c.drawPath(sh, fillP)
        strokeP.color = al(st.stroke, alpha); strokeP.strokeWidth = 0.038f
        c.drawPath(sh, strokeP)
    }
    if (st.shine) {
        strokeP.color = al(Color.WHITE, 0.55f * alpha); strokeP.strokeWidth = 0.035f
        c.drawLine(-0.14f, -0.02f, -0.14f, 0.28f, strokeP)
    }
    // small decorative detail so every piece reads clearly even at tiny sizes
    strokeP.color = al(st.stroke, 0.9f * alpha); strokeP.strokeWidth = 0.03f
    when (kind) {
        2 -> c.drawLine(-0.15f, -0.17f, -0.12f, -0.17f, strokeP)
        3 -> c.drawLine(0.04f, -0.26f, -0.04f, -0.12f, strokeP)
        6 -> c.drawLine(-0.2f, 0.2f, 0.2f, 0.2f, strokeP)
        else -> {}
    }
    c.restore()
    strokeP.strokeWidth = 2f
}
