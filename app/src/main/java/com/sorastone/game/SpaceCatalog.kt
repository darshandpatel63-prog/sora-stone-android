package com.sorastone.game

import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Role of each orbiting moon around a game planet.
 * Moons act as fast orbital terminals for modes/play, rules/guide, shop/office, and daily/tools.
 */
class PlanetMoon(
    val role: String, // play | rules | shop | tools
    val labelEn: String,
    val labelGu: String,
    val icon: String,
    val color: Int,
    val dist: Float,
    val size: Float,
    val speed: Float,
    val phase: Float,
    val tiltDeg: Float,
)

/** Definition of one game planet in the Sora Stone 3D solar system. */
class GamePlanet(
    val id: String,
    val nameEn: String,
    val nameGu: String,
    val taglineEn: String,
    val taglineGu: String,
    val icon: String,
    val color: Int,
    val accent: Int,
    val ringColor: Int,
    val hasRing: Boolean,
    val inclinationDeg: Float,
    val ascNodeDeg: Float,
    val loadTier: String, // LIGHT | MEDIUM | HEAVY | 3D HEAVY
    val loadScore: Int, // 1..100, shown as the load tier
    val storageMb: Float, // estimated storage share of this game
    val ramMb: Float, // estimated RAM while playing; with storageMb it sets size and orbit
    val waterColor: Int = 0x2FA8D8,
    val storageNoteEn: String,
    val storageNoteGu: String,
    val category: String, // Arcade | Puzzle | Board | Strategy | Action | 3D
    val skyTop: Int,
    val skyBottom: Int,
    val groundColor: Int,
    val rulesEn: List<String>,
    val rulesGu: List<String>,
    val howEn: List<String>,
    val howGu: List<String>,
    val moons: List<PlanetMoon>,
) {
    /** Heavier games are bigger planets on farther orbits. */
    val weight: Float get() = storageMb * 10f + ramMb
    val isStation: Boolean get() = category == STATION
    val radius: Float get() = if (isStation) 2.3f else (1.2f + 0.22f * sqrt(weight.coerceAtLeast(0f))).coerceIn(1.7f, 4.8f)

    // set once by SpaceCatalog's layout
    var orbitRadius = 0f
    var periodSec = 0.0
    var phaseOffset = 0f

    fun name(gu: Boolean): String = if (gu) nameGu else nameEn
    fun tagline(gu: Boolean): String = if (gu) taglineGu else taglineEn
    fun storageNote(gu: Boolean): String = if (gu) storageNoteGu else storageNoteEn
    fun rules(gu: Boolean): List<String> = if (gu) rulesGu else rulesEn
    fun how(gu: Boolean): List<String> = if (gu) howGu else howEn
    fun enterRadius(): Float = radius + 6.5f
    fun warpDistance(): Float = radius + 9.2f
}

const val STATION = "Ads"

/** 3D point helper. */
data class V3(val x: Float, val y: Float, val z: Float)

/** Projected 2D screen point from a 3D world coordinate. */
class ScreenPt(val x: Float, val y: Float, val ndcZ: Float, val visible: Boolean, val behind: Boolean)

object SpaceCatalog {
    private val STATION_COLORS = intArrayOf(0xFFB830, 0x56DCFF, 0xAE7BFF, 0x39E09B)

    /** Hard solar shield barrier: aircraft cannot approach closer to the Sun center than this. */
    const val SUN_RADIUS = 7.4f
    const val SUN_SAFE_RADIUS = 14.5f

    private const val INNER_ORBIT = 24f
    private const val ORBIT_GAP = 3.5f
    /** The innermost planet takes exactly one real hour per orbit; outer ones follow Kepler (r^1.5). */
    private const val INNER_PERIOD_SEC = 3600.0
    /** One ad station after every this many game planets. */
    private const val STATION_EVERY = 3

    private fun stdMoons(accent: Int, color: Int): List<PlanetMoon> = listOf(
        PlanetMoon("play", "Launch", "શરૂ કરો", "▶", 0xFFD166, 3.6f, 0.48f, 0.92f, 0.4f, 18f),
        PlanetMoon("rules", "Rules", "નિયમો", "📜", 0x39E09B, 4.7f, 0.40f, 0.64f, 2.2f, -22f),
        PlanetMoon("shop", "Office Shop", "ઓફિસ શોપ", "🏢", accent, 5.8f, 0.44f, 0.46f, 4.0f, 14f),
        PlanetMoon("tools", "Tools & Daily", "ટૂલ્સ / ડેઇલી", "⚙", color, 6.9f, 0.36f, 0.33f, 5.4f, -15f),
    )

    /**
     * One entry per game. Orbit, size, speed and ad stations are all derived from this list
     * (see docs/PLANETS_COINS_ADS.md); only the tilt angles are hand-picked.
     */
    private val games: List<GamePlanet> = listOf(
        GamePlanet(
            id = "bottle", nameEn = "Bottle Flip", nameGu = "બોટલ ફ્લિપ",
            taglineEn = "Flick, spin and land upright", taglineGu = "બોટલ ઉછાળો, ફેરવો અને સીધી ઉતારો",
            icon = "🍾", color = 0x32C48D, accent = 0x8FF5C8, ringColor = 0xC6FFE4, hasRing = false,
            inclinationDeg = 9f, ascNodeDeg = 18f,
            loadTier = "LIGHT", loadScore = 10, storageMb = 0.2f, ramMb = 24f, waterColor = 0x2FA8D8, storageNoteEn = "~0.2 MB · Light 2D physics", storageNoteGu = "~0.2 MB · હળવું 2D ફિઝિક્સ",
            category = "Arcade", skyTop = 0x163858, skyBottom = 0x7EC8E3, groundColor = 0xD9B98B,
            rulesEn = listOf(
                "Flick the bottle upward and add spin so it rotates cleanly in mid-air.",
                "Land upright on the target pad to score points and build a streak.",
                "Consecutive perfect landings multiply your reward coins.",
                "Knock it off or land sideways and the run ends.",
            ),
            rulesGu = listOf(
                "બોટલને ઉપરની તરફ ઉછાળો અને હવામાં પૂરતું સ્પિન આપો.",
                "ટાર્ગેટ પેડ પર સીધી ઉતારો તો પોઈન્ટ અને સ્ટ્રીક વધે છે.",
                "સતત સચોટ લેન્ડિંગથી વધુ સિક્કા મળે છે.",
                "બોટલ આડી પડે કે બહાર પડે તો રમત પૂરી થાય છે.",
            ),
            howEn = listOf(
                "Drag upward from the bottle to aim height and power.",
                "Use the spin slider before releasing for tight rotations.",
                "Unlock new bottles and trails at the Office Shop.",
            ),
            howGu = listOf(
                "બોટલ પરથી ઉપર ખેંચીને ઊંચાઈ અને પાવર નક્કી કરો.",
                "સ્પિન સ્લાઇડરથી બોટલનું ફેરવવાનું સેટ કરો.",
                "ઓફિસ શોપમાંથી નવી બોટલ અને ટ્રેઇલ અનલોક કરો.",
            ),
            moons = stdMoons(0x8FF5C8, 0x32C48D)
        ),
        GamePlanet(
            id = "gravity", nameEn = "Gravity Flip", nameGu = "ગ્રેવિટી ફ્લિપ",
            taglineEn = "Reverse gravity and dodge hazards", taglineGu = "ગુરુત્વાકર્ષણ ઉલટાવો અને બચો",
            icon = "🌀", color = 0x3898FF, accent = 0x7CE8FF, ringColor = 0x62B8FF, hasRing = true,
            inclinationDeg = -12f, ascNodeDeg = 64f,
            loadTier = "LIGHT", loadScore = 16, storageMb = 0.3f, ramMb = 26f, waterColor = 0x3D5AFE, storageNoteEn = "~0.3 MB · Minimalist runner", storageNoteGu = "~0.3 MB · હળવો રનર",
            category = "Arcade", skyTop = 0x0A1030, skyBottom = 0x243B8A, groundColor = 0x1E2F63,
            rulesEn = listOf(
                "Tap to instantly flip gravity between floor and ceiling.",
                "Avoid glowing walls, lasers, and spikes to travel further.",
                "Collect coins along the lane; milestones trigger Coin Rush.",
                "In Time 90s mode, maximize score before the timer hits zero.",
            ),
            rulesGu = listOf(
                "ફ્લોર અને સીલિંગ વચ્ચે ગ્રેવિટી ઉલટાવવા સ્ક્રીન પર ટચ કરો.",
                "દીવાલો, લેઝર અને અવરોધોથી બચીને આગળ દોડો.",
                "સિક્કા ભેગા કરો; માઇલસ્ટોન પર Coin Rush શરૂ થાય છે.",
                "Time 90s મોડમાં 90 સેકન્ડમાં સૌથી વધુ સ્કોર બનાવો.",
            ),
            howEn = listOf(
                "Quick taps flip gravity sharply — time flips just before barriers.",
                "During Coin Rush, drag vertically to steer smoothly through waves.",
                "Visit the Office Shop for characters and luminous trails.",
            ),
            howGu = listOf(
                "અવરોધ આવતા પહેલાં ટચ કરીને ગ્રેવિટી બદલો.",
                "Coin Rush દરમિયાન ઉપર-નીચે ખેંચીને સિક્કા પકડો.",
                "ઓફિસ શોપમાંથી નવા કેરેક્ટર અને ટ્રેઇલ લો.",
            ),
            moons = stdMoons(0x7CE8FF, 0x3898FF)
        ),
        GamePlanet(
            id = "2048", nameEn = "2048", nameGu = "2048",
            taglineEn = "Endless number sliding puzzle", taglineGu = "અનંત નંબર મર્જ પઝલ",
            icon = "🔢", color = 0xF59F45, accent = 0xFFD97D, ringColor = 0xFFE299, hasRing = false,
            inclinationDeg = 6f, ascNodeDeg = 122f,
            loadTier = "LIGHT", loadScore = 22, storageMb = 0.3f, ramMb = 28f, waterColor = 0xD9A24E, storageNoteEn = "~0.3 MB · 4×4 grid state", storageNoteGu = "~0.3 MB · 4×4 ગ્રિડ",
            category = "Puzzle", skyTop = 0x261B14, skyBottom = 0x6E4C30, groundColor = 0xBBADA0,
            rulesEn = listOf(
                "Every swipe slides all tiles in that direction across the 4×4 grid.",
                "Two matching tiles collide and merge into double their value.",
                "A tile merges only once per swipe; a new 2 (90%) or 4 (10%) spawns.",
                "No cap at 2048 — keep pushing to 4096, 8192 and beyond!",
            ),
            rulesGu = listOf(
                "સ્વાઇપ કરવાથી 4×4 બોર્ડના બધા ટાઇલ્સ તે દિશામાં ખસે છે.",
                "એકસરખા બે નંબર ભેગા થઈને બમણા બને છે.",
                "દરેક સ્વાઇપમાં એક ટાઇલ એક જ વાર મર્જ થાય છે; નવો 2 કે 4 આવે છે.",
                "2048 પછી પણ રમત ચાલુ રહે છે — 4096, 8192 સુધી જાઓ!",
            ),
            howEn = listOf(
                "Keep your largest tile tucked safely in one corner.",
                "Use Undo and Hint carefully; extra uses unlock via ad or gems.",
                "Try Classic, Dark, Neon, Ocean, Forest, or Mono themes.",
            ),
            howGu = listOf(
                "સૌથી મોટો નંબર હંમેશા એક ખૂણામાં સુરક્ષિત રાખો.",
                "Undo અને Hint નો સમજદારીથી ઉપયોગ કરો.",
                "Classic, Dark, Neon, Ocean, Forest અથવા Mono થીમ પસંદ કરો.",
            ),
            moons = stdMoons(0xFFD97D, 0xF59F45)
        ),
        GamePlanet(
            id = "block", nameEn = "Sora Block", nameGu = "સોરા બ્લોક",
            taglineEn = "Calm 9×9 stone placement puzzle", taglineGu = "શાંત 9×9 બ્લોક પઝલ",
            icon = "🧱", color = 0x4F8A7B, accent = 0x9DE3CE, ringColor = 0x73B8A6, hasRing = false,
            inclinationDeg = -9f, ascNodeDeg = 175f,
            loadTier = "LIGHT", loadScore = 28, storageMb = 0.5f, ramMb = 32f, waterColor = 0x4FC3C9, storageNoteEn = "~0.5 MB · 9×9 block puzzle", storageNoteGu = "~0.5 MB · 9×9 બ્લોક પઝલ",
            category = "Puzzle", skyTop = 0x102826, skyBottom = 0x3D6E64, groundColor = 0x628A7E,
            rulesEn = listOf(
                "Drag stone pieces from the tray onto the 9×9 board.",
                "Complete any full horizontal row or vertical column to clear it.",
                "Clear multiple lines at once or keep a streak alive for big combos.",
                "In Daily Calm, clear every marked blossom tile to finish the board.",
            ),
            rulesGu = listOf(
                "નીચેના ટ્રેમાંથી પથ્થરના ટુકડા ખેંચીને 9×9 બોર્ડ પર મૂકો.",
                "કોઈપણ આડી હરોળ કે ઊભી કૉલમ પૂરી થાય એટલે તે સાફ થાય છે.",
                "એકસાથે વધુ લાઈન સાફ કરો અથવા સ્ટ્રીક જાળવી કોમ્બો બોનસ મેળવો.",
                "Daily Calm મોડમાં ફૂલવાળા બધા બ્લોક સાફ કરવાના હોય છે.",
            ),
            howEn = listOf(
                "Leave space for large 3×3 or long 5-cell pieces.",
                "Use Bomb, Lightning, Prism, Hammer, Undo, or Hint boosters when stuck.",
                "Visit the Office Shop for 11 themes, 6 frames, and 8 block palettes.",
            ),
            howGu = listOf(
                "મોટા 3×3 અથવા લાંબા ટુકડા માટે બોર્ડમાં જગ્યા ખાલી રાખો.",
                "ફસાઈ જાઓ ત્યારે Bomb, Lightning, Prism, Hammer કે Hint વાપરો.",
                "ઓફિસ શોપમાં 11 થીમ, 6 ફ્રેમ અને 8 બ્લોક પેલેટ ઉપલબ્ધ છે.",
            ),
            moons = stdMoons(0x9DE3CE, 0x4F8A7B)
        ),
        GamePlanet(
            id = "nm", nameEn = "Number Merge", nameGu = "નંબર મર્જ",
            taglineEn = "Trace chains of matching even tiles", taglineGu = "સરખા નંબર જોડીને મોટો બ્લોક બનાવો",
            icon = "🧩", color = 0x6E78FF, accent = 0xA8B0FF, ringColor = 0x8F9BFF, hasRing = true,
            inclinationDeg = 14f, ascNodeDeg = 228f,
            loadTier = "MEDIUM", loadScore = 36, storageMb = 0.7f, ramMb = 34f, waterColor = 0x35D0FF, storageNoteEn = "~0.7 MB · 5×8 trace & fx", storageNoteGu = "~0.7 MB · 5×8 ટ્રેસ ગેમ",
            category = "Puzzle", skyTop = 0x0B0E26, skyBottom = 0x26326E, groundColor = 0x1F2A59,
            rulesEn = listOf(
                "Trace a continuous path through matching adjacent tiles (horizontal, vertical, or diagonal).",
                "Release to merge the entire chain into their combined even sum.",
                "Tiles fall with gravity and refill from the top; reach new suffix milestones (K, L, M, Cr…).",
                "Progress auto-saves even mid-run so you can resume anytime.",
            ),
            rulesGu = listOf(
                "સરખા આંકડાવાળા પાડોશી ટાઇલ્સ (આડા, ઊભા કે ત્રાંસા) પર આંગળી ફેરવો.",
                "છોડો એટલે બધા ટાઇલ્સ ભેગા થઈને એક મોટો નંબર બને છે.",
                "નવા ટાઇલ્સ ઉપરથી પડે છે; K, L, M, Cr જેવા મોટા નંબર બનાવો.",
                "અધૂરી રમત આપમેળે સેવ થાય છે અને ત્યાંથી જ ફરી ચાલુ થાય છે.",
            ),
            howEn = listOf(
                "Longer chains build higher values and higher combo multipliers.",
                "Use Swap, Swap-4, Shuffle, Remove, Bomb, Undo, or Hint boosters.",
                "Customise themes, colour-blind palette, stickers, and merge effects.",
            ),
            howGu = listOf(
                "લાંબી ચેઇન બનાવો તો વધુ મોટો નંબર અને કોમ્બો મળે છે.",
                "Swap, Swap-4, Shuffle, Remove, Bomb અને Hint ટૂલ્સ વાપરો.",
                "થીમ, કલર-બ્લાઇન્ડ પેલેટ, સ્ટીકર અને ઇફેક્ટ્સ બદલી શકો છો.",
            ),
            moons = stdMoons(0xA8B0FF, 0x6E78FF)
        ),
        GamePlanet(
            id = "uno", nameEn = "Color Cards", nameGu = "કલર કાર્ડ્સ",
            taglineEn = "Match colours, numbers & call last card", taglineGu = "રંગ અને નંબર મેળવો, છેલ્લું કાર્ડ!",
            icon = "🃏", color = 0xE84B5A, accent = 0xFF9AA3, ringColor = 0xFFD166, hasRing = false,
            inclinationDeg = -7f, ascNodeDeg = 278f,
            loadTier = "MEDIUM", loadScore = 43, storageMb = 0.9f, ramMb = 38f, waterColor = 0x5A2FA8, storageNoteEn = "~0.9 MB · Table card engine", storageNoteGu = "~0.9 MB · કાર્ડ એન્જિન",
            category = "Board", skyTop = 0x2B0C18, skyBottom = 0x7A1E32, groundColor = 0x3F1D2C,
            rulesEn = listOf(
                "Play a card matching the colour, number, or symbol of the top discard pile.",
                "Action cards skip turns, reverse direction, or force draws (+2 / +4).",
                "Stack draw cards or use 7-0 swaps when House Rules mode is active.",
                "First player to empty their hand wins the round.",
            ),
            rulesGu = listOf(
                "ઉપર રહેલા કાર્ડનો રંગ, નંબર અથવા નિશાની મેળ ખાતું કાર્ડ રમો.",
                "સ્પેશિયલ કાર્ડ્સ વારો છોડાવે, દિશા ઉલટાવે કે +2/+4 આપે.",
                "House rules મોડમાં ડ્રો કાર્ડ સ્ટેક અને 7-0 સ્વેપ ચાલે છે.",
                "જેના હાથમાં સૌથી પહેલાં કાર્ડ પૂરા થાય તે જીતે છે.",
            ),
            howEn = listOf(
                "Tap a highlighted card in your hand to play, or tap the deck to draw.",
                "Play solo against AI or host a local Wi-Fi table with friends.",
                "Save wild cards for tight moments near the end of the match.",
            ),
            howGu = listOf(
                "ચાલી શકાય તેવા કાર્ડ પર ટચ કરો અથવા ડેકમાંથી કાર્ડ ખેંચો.",
                "AI સામે એકલા અથવા મિત્રો સાથે લોકલ Wi-Fi રૂમમાં રમો.",
                "વાઇલ્ડ કાર્ડ્સ મુશ્કેલ સમય માટે બચાવી રાખો.",
            ),
            moons = stdMoons(0xFF9AA3, 0xE84B5A)
        ),
        GamePlanet(
            id = "snl", nameEn = "Snakes & Ladders", nameGu = "સાપ સીડી",
            taglineEn = "Climb ladders, dodge snakes to 100", taglineGu = "સીડી ચડો, સાપથી બચો, 100 સુધી પહોંચો",
            icon = "🐍", color = 0x52B756, accent = 0xB7F07A, ringColor = 0x99E265, hasRing = false,
            inclinationDeg = 11f, ascNodeDeg = 326f,
            loadTier = "MEDIUM", loadScore = 49, storageMb = 1.0f, ramMb = 40f, waterColor = 0x2E9E8F, storageNoteEn = "~1.0 MB · 100-square board", storageNoteGu = "~1.0 MB · 100 ખાનાનું બોર્ડ",
            category = "Board", skyTop = 0x0E2A16, skyBottom = 0x2F703B, groundColor = 0x3D7A44,
            rulesEn = listOf(
                "Roll the die and move your token forward from square 1 toward 100.",
                "Landing at the bottom of a ladder jumps you straight up to its top.",
                "Landing on a snake's head slides you down to its tail.",
                "Exact finish requires rolling the precise number to land on 100.",
            ),
            rulesGu = listOf(
                "પાસો ફેંકીને 1 થી 100 સુધી તમારી ગોટી આગળ વધારો.",
                "સીડીના નીચેના ભાગે આવતા તમે સીધા ઉપર ચડી જાઓ છો.",
                "સાપના મોઢા પર આવતા તમે તેની પૂંછડી સુધી નીચે લસરી જાઓ છો.",
                "Exact finish નિયમમાં 100 પર પહોંચવા ચોક્કસ નંબર જોઈએ.",
            ),
            howEn = listOf(
                "Tap the die on your turn to roll and watch your token hop.",
                "Switch between Classic and Power modes or toggle pass-and-play.",
                "Customize boards and tokens inside the Office Shop.",
            ),
            howGu = listOf(
                "તમારા વારા પર પાસા પર ટચ કરો અને ગોટીને આગળ વધતા જુઓ.",
                "Classic અને Power મોડ અથવા pass-and-play પસંદ કરી શકો છો.",
                "ઓફિસ શોપમાંથી બોર્ડ અને ટોકન બદલો.",
            ),
            moons = stdMoons(0xB7F07A, 0x52B756)
        ),
        GamePlanet(
            id = "isto", nameEn = "ISTO", nameGu = "ઇસ્ટો",
            taglineEn = "Traditional 5×5 cowrie race board", taglineGu = "5×5 બોર્ડ પર કોડીની પરંપરાગત રમત",
            icon = "🐚", color = 0xD98B4C, accent = 0xFFD2A1, ringColor = 0xE6AD78, hasRing = false,
            inclinationDeg = -15f, ascNodeDeg = 42f,
            loadTier = "MEDIUM", loadScore = 54, storageMb = 1.1f, ramMb = 40f, waterColor = 0x3C8DAD, storageNoteEn = "~1.1 MB · 5×5 cowrie rules", storageNoteGu = "~1.1 MB · 5×5 ઇસ્ટો નિયમો",
            category = "Board", skyTop = 0x2B190E, skyBottom = 0x7A4B28, groundColor = 0xC99C72,
            rulesEn = listOf(
                "Toss the four cowrie shells to move your tokens around the outer 5×5 loop.",
                "Safe squares (marked crosses) protect tokens from being captured.",
                "Depending on house rules, you may need at least one capture to enter the inner ring.",
                "Bring all of your tokens to the center home square first to win.",
            ),
            rulesGu = listOf(
                "ચાર કોડી ઉછાળીને 5×5 બોર્ડના બહારના રસ્તે ગોટીઓ ફેરવો.",
                "ચોકડીવાળા સુરક્ષિત ખાનાઓમાં ગોટી મરાતી નથી.",
                "નિયમ મુજબ અંદરના રસ્તે જવા ઓછામાં ઓછી એક ગોટી મારવી પડી શકે છે.",
                "બધી ગોટીઓને સૌથી પહેલાં વચ્ચેના ઘરમાં પહોંચાડો અને જીતો.",
            ),
            howEn = listOf(
                "Tap to throw the cowries, then pick a highlighted token to move.",
                "Adjust local ISTO toggles (capture requirement, extra turn rules) in Tools.",
                "Play against AI, on one phone, or over local Wi-Fi.",
            ),
            howGu = listOf(
                "કોડી ફેંકવા ટચ કરો, પછી બતાવેલી ગોટી પસંદ કરીને ચાલો.",
                "ટૂલ્સમાંથી લોકલ ઇસ્ટો નિયમો (મારવું, વધારાનો વારો) બદલી શકો છો.",
                "AI સામે, એક ફોનમાં અથવા Wi-Fi રૂમમાં મિત્રો સાથે રમો.",
            ),
            moons = stdMoons(0xFFD2A1, 0xD98B4C)
        ),
        GamePlanet(
            id = "ludo", nameEn = "Ludo", nameGu = "લૂડો",
            taglineEn = "Classic 4-colour token race home", taglineGu = "4 રંગની ગોટીઓને ઘર સુધી પહોંચાડો",
            icon = "🎲", color = 0xE6B422, accent = 0xFFE680, ringColor = 0xFF7043, hasRing = true,
            inclinationDeg = 8f, ascNodeDeg = 94f,
            loadTier = "MEDIUM", loadScore = 60, storageMb = 1.2f, ramMb = 42f, waterColor = 0x4AA3FF, storageNoteEn = "~1.2 MB · 4–6 seat board", storageNoteGu = "~1.2 MB · ક્લાસિક લૂડો",
            category = "Board", skyTop = 0x1D1E42, skyBottom = 0x454B8C, groundColor = 0xD6CBB8,
            rulesEn = listOf(
                "Roll a 6 to release a token from your yard (or play Quick mode to start faster).",
                "Circle the track clockwise and enter your coloured home lane.",
                "Land on an opponent's unprotected token to send it back to their yard.",
                "Rolling a 6 or capturing earns an extra turn. Bring all tokens home to win!",
            ),
            rulesGu = listOf(
                "ગોટી બહાર કાઢવા 6 લાવો (અથવા Quick મોડથી ઝડપથી શરૂ કરો).",
                "ટ્રેક પર ફરીને તમારા રંગની હોમ લાઇનમાં પ્રવેશ કરો.",
                "સુરક્ષિત ખાના બહાર બીજાની ગોટી પર આવતા તે પાછી ઘરમાં જશે.",
                "6 આવતા કે ગોટી મારતા વધારાનો વારો મળે છે. બધી ગોટી અંદર લાવી જીતો!",
            ),
            howEn = listOf(
                "Tap the glowing die to roll, then select which valid token to advance.",
                "Star squares are safe zones — camp strategically before capturing.",
                "Choose Classic, Quick, or Power modes and visit the Office Shop for skins.",
            ),
            howGu = listOf(
                "પાસા પર ટચ કરો અને પછી ચાલવા માટે યોગ્ય ગોટી પસંદ કરો.",
                "સ્ટારવાળા ખાના સુરક્ષિત છે — ત્યાંથી વ્યૂહરચના બનાવો.",
                "Classic, Quick કે Power મોડ પસંદ કરો અને ઓફિસ શોપમાંથી સ્કિન લો.",
            ),
            moons = stdMoons(0xFFE680, 0xE6B422)
        ),
        GamePlanet(
            id = "chess", nameEn = "Chess", nameGu = "ચેસ",
            taglineEn = "FIDE strategy vs 5 bot levels or friends", taglineGu = "FIDE ચેસ · 5 બોટ લેવલ અને મિત્રો",
            icon = "♟", color = 0x9FA8C7, accent = 0xE4EAFF, ringColor = 0xD5B87A, hasRing = true,
            inclinationDeg = -13f, ascNodeDeg = 152f,
            loadTier = "HEAVY", loadScore = 72, storageMb = 2.0f, ramMb = 55f, waterColor = 0x6C7A9C, storageNoteEn = "~2.0 MB · Full FIDE AI engine", storageNoteGu = "~2.0 MB · FIDE AI એન્જિન",
            category = "Strategy", skyTop = 0x10131F, skyBottom = 0x2F364E, groundColor = 0x4A4E5E,
            rulesEn = listOf(
                "Full FIDE chess rules: castling, en passant, promotion, check, checkmate & stalemate.",
                "Draws also cover threefold repetition, 50/75-move rule, and dead positions.",
                "Select Unlimited, Bullet, Blitz, Rapid, or Custom time controls.",
                "Checkmate or win on time before your opponent to claim victory.",
            ),
            rulesGu = listOf(
                "સંપૂર્ણ FIDE નિયમો: castling, en passant, promotion, checkmate અને stalemate.",
                "3-fold repetition, 50/75-move અને dead position થી પણ ડ્રો થાય છે.",
                "Unlimited, Bullet, Blitz, Rapid કે Custom સમય પસંદ કરી શકો છો.",
                "સામેના રાજાને ચેકમેટ કરો અથવા સમય પર જીત મેળવો.",
            ),
            howEn = listOf(
                "Tap or drag any piece to view legal destination squares and make your move.",
                "Pick 5 bot difficulties (Beginner to Master), pass-and-play, or Friends bracket.",
                "Change board themes, piece styles, and avatar stickers from Settings/Shop.",
            ),
            howGu = listOf(
                "કોઈપણ પ્યાદા પર ટચ કે ડ્રેગ કરીને ચાલવાની યોગ્ય જગ્યાઓ જુઓ.",
                "5 બોટ લેવલ, એક ફોનમાં 2 ખેલાડી, અથવા Wi-Fi બ્રેકેટ રમો.",
                "બોર્ડ થીમ, પ્યાદાની સ્ટાઇલ અને અવતાર સ્ટીકર બદલી શકો છો.",
            ),
            moons = stdMoons(0xE4EAFF, 0xD5B87A)
        ),
        GamePlanet(
            id = "aero", nameEn = "AeroFlock Arena", nameGu = "એરોફ્લોક એરેના",
            taglineEn = "High-speed bird flight & Coin Rush", taglineGu = "પક્ષી ઉડાણ અને Coin Rush એરેના",
            icon = "🐦", color = 0x24C8E8, accent = 0xA8F3FF, ringColor = 0x6BE5FF, hasRing = false,
            inclinationDeg = 16f, ascNodeDeg = 212f,
            loadTier = "HEAVY", loadScore = 80, storageMb = 2.8f, ramMb = 60f, waterColor = 0x1FB6E8, storageNoteEn = "~2.8 MB · 60Hz flight sim", storageNoteGu = "~2.8 MB · 60Hz ફ્લાઇટ સિમ",
            category = "Arcade", skyTop = 0x0D3B66, skyBottom = 0x4EC5F1, groundColor = 0x3FA34D,
            rulesEn = listOf(
                "Tap to flap and glide through pipes, shifting worlds, and hazards.",
                "Build near-miss streaks to trigger golden Coin Rush phases.",
                "Equip up to 3 bird skills and 1 Chirplet ability before flying.",
                "In Wi-Fi rooms, race Score, Distance, Coin, Survival, or Team tournaments!",
            ),
            rulesGu = listOf(
                "ટચ કરીને ઉડો અને પાઇપ તથા અવરોધોમાંથી સુરક્ષિત પસાર થાઓ.",
                "નજીકથી પસાર થાવ તો સ્ટ્રીક વધે અને સોનેરી Coin Rush શરૂ થાય.",
                "ઉડતાં પહેલાં 3 બર્ડ સ્કિલ અને 1 Chirplet સેટ કરી શકો છો.",
                "Wi-Fi રૂમમાં Score, Distance, Coin, Survival કે Team મોડ રમો!",
            ),
            howEn = listOf(
                "Tap quickly for crisp height bursts; drag during Coin Rush to steer.",
                "Trigger your active skill button at the corner when danger closes in.",
                "Visit the Office Shop for Birds, Skins, and Chirps!",
            ),
            howGu = listOf(
                "ઝડપથી ઊંચાઈ લેવા ટચ કરો; Coin Rush માં ખેંચીને ઉડો.",
                "ખતરો હોય ત્યારે ખૂણામાં રહેલું સ્કિલ બટન દબાવો.",
                "ઓફિસ શોપમાં નવા Birds, Skins અને Chirps અનલોક કરો!",
            ),
            moons = stdMoons(0xA8F3FF, 0x24C8E8)
        ),
        GamePlanet(
            id = "combat", nameEn = "Combat Arena", nameGu = "કોમ્બેટ એરેના",
            taglineEn = "Action TDM, FFA & Battle Royale", taglineGu = "TDM, FFA અને બેટલ રોયાલ એક્શન",
            icon = "⚔", color = 0xFF6B3D, accent = 0xFFD166, ringColor = 0xFF8C61, hasRing = true,
            inclinationDeg = -10f, ascNodeDeg = 290f,
            loadTier = "HEAVY", loadScore = 88, storageMb = 4.2f, ramMb = 90f, waterColor = 0x7A3B2E, storageNoteEn = "~4.2 MB · Multi-bot 10 maps", storageNoteGu = "~4.2 MB · 10 મેપ એક્શન ગેમ",
            category = "Action", skyTop = 0x1F1016, skyBottom = 0x5C251C, groundColor = 0x393E4A,
            rulesEn = listOf(
                "Fight in Team Deathmatch, Free For All, Battle Royale (Solo/Duo/Squad), or Training.",
                "Headshots deal double damage; crouch to present a smaller target.",
                "Stay inside the safe ring in Battle Royale and stand near downed allies 3s to revive.",
                "Outside Battle Royale, health regenerates after 4 seconds without taking damage.",
            ),
            rulesGu = listOf(
                "Team Deathmatch, Free For All, Battle Royale અથવા Training મોડમાં લડો.",
                "માથા પરનો ઘા બમણું નુકસાન કરે છે; ઝૂકીને નિશાન નાનું બનાવો.",
                "Battle Royale માં લાલ ઝોનની બહાર રહો અને સાથી પાસે 3 સેકન્ડ ઊભા રહી revive કરો.",
                "BR સિવાય 4 સેકન્ડ માર ન પડે તો health પાછી આવે છે.",
            ),
            howEn = listOf(
                "Left thumb: move. Drag up to jump, hold to activate jetpack, down to crouch/drop.",
                "Hold red FIRE button for auto-aim shooting, or drag FIRE to aim manually.",
                "Close combat: punch combo (jab→cross→hook→uppercut), kick, and timed parry shield!",
            ),
            howGu = listOf(
                "ડાબો અંગૂઠો: ખસો. ઉપર = કૂદકો, પકડો = jetpack, નીચે = ઝૂકો.",
                "લાલ FIRE બટન પકડો = auto-aim, ખેંચો = જાતે નિશાન.",
                "નજીકની લડાઈ: પંચ કોમ્બો, લાત અને સમયસર ઢાલથી parry!",
            ),
            moons = stdMoons(0xFFD166, 0xFF6B3D)
        ),
        GamePlanet(
            id = "runner", nameEn = "Sora Runner 3D", nameGu = "સોરા રનર 3D",
            taglineEn = "10 procedural 3D worlds & endless chase", taglineGu = "10 3D દુનિયાઓ અને અનંત દોડ",
            icon = "🏃", color = 0xB26BFF, accent = 0x63E6FF, ringColor = 0xD2A8FF, hasRing = true,
            inclinationDeg = 13f, ascNodeDeg = 350f,
            loadTier = "3D HEAVY", loadScore = 98, storageMb = 8.5f, ramMb = 140f, waterColor = 0x1C9BD6, storageNoteEn = "~8.5 MB · Full 3D OpenGL ES", storageNoteGu = "~8.5 MB · સંપૂર્ણ 3D એન્જિન",
            category = "3D", skyTop = 0x0B102E, skyBottom = 0x35256E, groundColor = 0x2FA84F,
            rulesEn = listOf(
                "Outrun the pursuer across 10 living 3D biomes: Jungle, Road, Desert, Ice, River, Moon, Mountain, Sea, Space, Underwater.",
                "One hit brings the pursuer close; a second hit within 6 seconds ends the run.",
                "Collect Magnet, Shield, Board, and Double power-ups plus golden coins.",
                "Play Endless, Daily Route, Time Trial 90s, Sprint 1000m, Tutorial, or Move Lab.",
            ),
            rulesGu = listOf(
                "10 3D દુનિયાઓમાં પીછો કરનારથી બચીને દોડો: જંગલ, રસ્તો, રણ, બરફ, નદી, ચંદ્ર, પર્વત, દરિયો, અવકાશ, પાણી નીચે.",
                "એક ટક્કરથી પીછો કરનાર નજીક આવે; 6 સેકન્ડમાં બીજી ટક્કર = પકડાયા.",
                "Magnet, Shield, Board અને Double power-up તથા સિક્કા ભેગા કરો.",
                "Endless, Daily, Time Trial 90s, Sprint 1000m, Tutorial કે Move Lab રમો.",
            ),
            howEn = listOf(
                "Swipe left/right to switch lanes; swipe up to jump (twice to glide); down to slide/dive.",
                "At forest gaps, jump and tap to swing branch-to-branch before the bar empties.",
                "Visit the Office Shop for Human & Vanara skins, gear, and companion pets.",
            ),
            howGu = listOf(
                "ડાબે/જમણે સરકાવી lane બદલો; ઉપર = કૂદકો (બે વાર = glide); નીચે = લસરો/ડૂબકી.",
                "ખીણ આવે ત્યારે કૂદીને લીલી પટ્ટી ખાલી થાય તે પહેલાં આગળની ડાળી પકડો.",
                "ઓફિસ શોપમાંથી માનવ/વાનર સ્કિન, ગિયર અને પેટ અનલોક કરો.",
            ),
            moons = stdMoons(0x63E6FF, 0xB26BFF)
        ),
    )

    /** Game planets, lightest first. */
    val planets: List<GamePlanet> = (games + boardPlanets(::stdMoons)).sortedBy { it.weight }

    private fun station(n: Int): GamePlanet = GamePlanet(
        id = "ad_$n", nameEn = "Ads Station $n", nameGu = "એડ સ્ટેશન $n",
        taglineEn = "Sponsored boards and reward pillars", taglineGu = "જાહેરાત બોર્ડ અને ઈનામ પિલર",
        icon = "📺", color = STATION_COLORS[(n - 1) % STATION_COLORS.size], accent = 0xFFF1C2, ringColor = 0xFFE38A, hasRing = true,
        inclinationDeg = if (n % 2 == 0) -15f else 17f, ascNodeDeg = (n * 107f) % 360f,
        loadTier = "REWARD", loadScore = 1, storageMb = 0f, ramMb = 0f, waterColor = 0x2FC4B2,
        storageNoteEn = "Watch ads here only if you want rewards", storageNoteGu = "ઈનામ જોઈએ તો જ અહીં રિવોર્ડ એડ જુઓ",
        category = STATION, skyTop = 0x1A1040, skyBottom = 0x6A3FA0, groundColor = 0x3B3566,
        rulesEn = emptyList(), rulesGu = emptyList(), howEn = emptyList(), howGu = emptyList(),
        moons = emptyList()
    )

    /** Every planet in the sky, inner to outer: games with an ad station after every third one. */
    val all: List<GamePlanet> = buildList {
        planets.forEachIndexed { i, p ->
            add(p)
            if ((i + 1) % STATION_EVERY == 0) add(station((i + 1) / STATION_EVERY))
        }
    }

    init {
        var r = INNER_ORBIT
        all.forEachIndexed { i, p ->
            if (i > 0) r += all[i - 1].radius + p.radius + ORBIT_GAP
            p.orbitRadius = r
            p.periodSec = INNER_PERIOD_SEC * (r / INNER_ORBIT).toDouble().pow(1.5)
            p.phaseOffset = (i * 2.3999631f) % 6.2831855f // golden angle: planets never line up
        }
    }

    val maxFlightRadius: Float = all.last().orbitRadius + 40f

    /** Between two middle orbits, so the rocks never cross a planet. */
    val beltRadius: Float = (all[all.size / 2 - 1].orbitRadius + all[all.size / 2].orbitRadius) / 2f

    fun byId(id: String?): GamePlanet? = all.firstOrNull { it.id == id }

    /**
     * The planet's position now. It follows the wall clock, so orbits keep their place between
     * app starts and match on friends' phones.
     */
    fun planetPos(p: GamePlanet): V3 {
        val turn = (System.currentTimeMillis() / 1000.0 / p.periodSec) % 1.0
        val theta = p.phaseOffset + (turn * 2.0 * Math.PI).toFloat()
        val lx = cos(theta) * p.orbitRadius
        val lz = sin(theta) * p.orbitRadius
        val inc = p.inclinationDeg * 0.017453292f
        val asc = p.ascNodeDeg * 0.017453292f
        // Rotate around X by inclination, then around Y by ascending node.
        val y1 = -lz * sin(inc)
        val z1 = lz * cos(inc)
        return V3(lx * cos(asc) + z1 * sin(asc), y1, -lx * sin(asc) + z1 * cos(asc))
    }

    /** Computes a moon's position in world space relative to its parent planet. */
    fun moonPos(planet: GamePlanet, parent: V3, m: PlanetMoon, timeSec: Float): V3 {
        val a = m.phase + timeSec * m.speed
        val tilt = m.tiltDeg * 0.017453292f
        val dist = m.dist + (planet.radius - 2f) // stay outside bigger planets
        val lx = cos(a) * dist
        val lz = sin(a) * dist
        val wy = -lz * sin(tilt)
        val wz = lz * cos(tilt)
        return V3(parent.x + lx, parent.y + wy, parent.z + wz)
    }

    /** Projects a 3D world coordinate through [viewProj] onto pixel coordinates (w × h). */
    fun project(pos: V3, vp: FloatArray, w: Float, h: Float): ScreenPt {
        val cx = vp[0] * pos.x + vp[4] * pos.y + vp[8] * pos.z + vp[12]
        val cy = vp[1] * pos.x + vp[5] * pos.y + vp[9] * pos.z + vp[13]
        val cz = vp[2] * pos.x + vp[6] * pos.y + vp[10] * pos.z + vp[14]
        val cw = vp[3] * pos.x + vp[7] * pos.y + vp[11] * pos.z + vp[15]
        if (cw <= 0.1f) {
            return ScreenPt(w * 0.5f, h * 0.5f, -1f, false, true)
        }
        val nx = cx / cw
        val ny = cy / cw
        val nz = cz / cw
        val sx = (nx * 0.5f + 0.5f) * w
        val sy = (0.5f - ny * 0.5f) * h
        val vis = nx >= -1.25f && nx <= 1.25f && ny >= -1.25f && ny <= 1.25f && nz >= -1f && nz <= 1f
        return ScreenPt(sx, sy, nz, vis, false)
    }

    fun dist(a: V3, b: V3): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
}
