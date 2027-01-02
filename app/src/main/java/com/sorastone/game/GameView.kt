package com.sorastone.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class Hit(val r: RectF, val tap: () -> Unit)

class Scroll {
    var offset = 0f
    var max = 0f
    var vel = 0f
    val viewport = RectF()
}

class TrayP(j: JSONObject) {
    val cells: List<IntArray>
    val rows = j.getInt("rows")
    val cols = j.getInt("cols")
    val color = j.getInt("color")
    val used = j.getBoolean("used")

    init {
        val a = j.getJSONArray("cells")
        cells = (0 until a.length()).map { val p = a.getJSONArray(it); intArrayOf(p.getInt(0), p.getInt(1)) }
    }
}

class RunV(j: JSONObject) {
    val mode: String = j.getString("mode")
    val board = IntArray(81)
    val tray: List<TrayP>
    val score = j.getLong("score")
    val streak = j.getInt("streak")
    val charges: JSONObject = j.getJSONObject("charges")
    val tool: String = j.getString("tool")
    val reviveOffer = j.getBoolean("reviveOffer")
    val doubleClaimed = j.getBoolean("doubleClaimed")
    val remaining = j.getInt("remainingBlossoms")
    val target = j.getInt("blossomTarget")
    val hint: IntArray?

    init {
        val b = j.getJSONArray("board")
        for (i in 0 until 81) board[i] = b.getInt(i)
        val t = j.getJSONArray("tray")
        tray = (0 until t.length()).map { TrayP(t.getJSONObject(it)) }
        val h = j.optJSONObject("hint")
        hint = if (h == null) null else intArrayOf(h.getInt("piece"), h.getInt("row"), h.getInt("col"))
    }

    fun charge(k: String): Int = charges.getInt(k)
}

class Burst(
    val start: Long,
    val cells: List<IntArray>,
    val color: Int,
    val label: String,
    val sub: String,
    val prio: Int,
    val cr: Float,
    val cc: Float,
    val rows: List<Int>,
    val cols: List<Int>,
    val perfect: Boolean,
    reduced: Boolean
) {
    val n = cells.size * (if (reduced) 1 else 5)
    val px = FloatArray(n)
    val py = FloatArray(n)
    val vx = FloatArray(n)
    val vy = FloatArray(n)
    val sz = FloatArray(n)

    init {
        val rnd = java.util.Random(start)
        for (i in 0 until n) {
            val cell = cells[i % cells.size]
            px[i] = cell[1] + 0.5f
            py[i] = cell[0] + 0.5f
            val ang = rnd.nextFloat() * 6.2831f
            val sp = 0.002f + rnd.nextFloat() * 0.006f
            vx[i] = kotlin.math.cos(ang) * sp
            vy[i] = kotlin.math.sin(ang) * sp - 0.002f
            sz[i] = 0.08f + rnd.nextFloat() * 0.14f
        }
    }
}

class Celebration(val kind: String, val title: String, val sub: String, val amount: String, val start: Long)

/**
 * The whole UI is drawn on one Canvas (like a game engine): immediate-mode screens register
 * hit rectangles while drawing, and touch events are routed to them.
 */
class GameView(ctx: Context, val game: Game, val sfx: Sfx) : View(ctx) {
    // ---------------------------------------------------------------- state
    var ui = "title" // title | play | shop | missions | settings | g2048
    var shopTab = 0
    var missionTab = 2
    var exchangeOpen = false
    var exchangeFrom = "main"
    var exchangeTo = "aero"
    var exchangeAmount = 3
    var u = 1f
    var t = 0L
    var w = 0f
    var h = 0f // usable height: the bottom banner strip is reserved and never overlaps content
    var fullH = 0f
    var bannerH = 0f
    val g2048 = G2048Ui()
    val nm = NmUi()
    val chs = ChessUi()
    val aero = AeroUi()
    val room = RoomUi()
    val tbl = TableUi()
    val bf = BottleUi()
    val gf = GravityUi()
    val rn = RunnerUi()
    val cbt = CombatUi()
    val uiPrefs = UiPrefs(ctx)
    val space = SpaceUi()
    val onboarding = OnboardingUi()
    var returnToSpace: String? = null
    /** The 3D layer under this Canvas (Sora Runner and the 3D Space Hub use it). */
    var r3: R3Host? = null
    var hubTab = 0
    var dailyPick = false
    var gmSel = 0
    var topInset = 0f
    var interDue = 0L
    var offer: String? = null
    private var ignoreGesture = false

    var run: RunV? = null
    var uiScreen = "title" // mirror of Rust screen (title/playing/gameover)
    var prevRevive = false
    var endOverlayAt = 0L

    val bursts = ArrayList<Burst>()
    val pops = LongArray(81)
    var prevBoard = IntArray(81)
    var notice: String? = null
    var noticeAt = 0L
    var celeb: Celebration? = null
    var adPurpose: String? = null
    var adStage = 0 // rewarded ad: 0 not asked yet, 1 waiting for Google, 2 reward earned
    var ads: AdHost? = null

    // geometry of the play screen (filled while drawing)
    var bx = 0f
    var by = 0f
    var cs = 0f
    val trayRects = Array(3) { RectF() }

    // drag / tool hover
    var dragIdx = -1
    var dragX = 0f
    var dragY = 0f
    var dragRow = -99
    var dragCol = -99
    var dragValid = false
    var dragClear: List<IntArray> = emptyList()
    var hoverRow = -99
    var hoverCol = -99
    var hoverCells: List<IntArray> = emptyList()

    // ---------------------------------------------------------------- drawing helpers
    val hits = ArrayList<Hit>()
    val scrollAreas = ArrayList<Scroll>()
    val scrolls = HashMap<String, Scroll>()
    private var scrollClip: RectF? = null
    private var curOffset = 0f
    val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    val textP = Paint(Paint.ANTI_ALIAS_FLAG)
    val rect = RectF()

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var moved = false
    private var dragMode = 0 // 1 tray, 2 tool hover, 3 scroll
    private var activeScroll: Scroll? = null
    private var vt: VelocityTracker? = null
    private var lastFrame = 0L

    val theme: ThemeData get() = game.catalog.theme(game.profile.getString("activeTheme"))
    val prof: JSONObject get() = game.profile

    init {
        if (uiPrefs.needsOnboarding) ui = "onboarding"
        refresh()
        applySettings()
    }

    /** Returns to the planet atmosphere if launched from 3D space, otherwise to the home screen. */
    fun goHome() {
        exchangeOpen = false
        ads?.hideNativeDock()
        val backPlanet = returnToSpace
        if (backPlanet != null) {
            returnToSpace = null
            spaceOpen(backPlanet)
        } else {
            runFade { ui = "title" }
        }
    }

    // ---- Smooth global Fade-Out / Fade-In screen transitions ----
    private var fadePhase = 0 // 0 idle, 1 fading out, 2 fading in
    private var fadeAlpha = 0f
    private var fadeAction: (() -> Unit)? = null
    private var fadeLastMs = 0L

    private var fadePriority = false

    /** [priority] actions (a room match starting) are never replaced by an ordinary transition. */
    fun runFade(label: String = "", priority: Boolean = false, action: () -> Unit) {
        if (reduced) { action(); invalidate(); return }
        if (fadePriority && !priority) return
        fadePriority = priority
        fadeLabel = label
        fadeAction = action
        fadePhase = 1
        fadeLastMs = SystemClock.uptimeMillis()
        invalidate()
    }

    var fadeLabel = ""

    private fun tickFade(c: Canvas, now: Long) {
        if (fadePhase == 0) return
        val dt = ((now - fadeLastMs).coerceIn(1L, 50L)) / 1000f
        fadeLastMs = now
        val rate = 4.6f // ~220ms out + ~220ms in
        if (fadePhase == 1) {
            fadeAlpha = (fadeAlpha + dt * rate).coerceAtMost(1f)
            if (fadeAlpha >= 1f) {
                val act = fadeAction
                fadeAction = null
                fadePriority = false
                try { act?.invoke() } catch (_: Exception) {}
                // the action may have queued another transition; run that one too
                fadePhase = if (fadeAction != null) 1 else 2
            }
        } else if (fadePhase == 2) {
            fadeAlpha = (fadeAlpha - dt * rate).coerceAtLeast(0f)
            if (fadeAlpha <= 0f) {
                fadePhase = 0
                fadeLabel = ""
            }
        }
        if (fadeAlpha > 0.005f) {
            fillP.shader = null
            fillP.colorFilter = null
            fillP.color = Color.argb((fadeAlpha * 255f).toInt(), 5, 9, 22)
            c.drawRect(0f, 0f, w, fullH, fillP)
            if (fadeLabel.isNotEmpty() && fadeAlpha > 0.35f) {
                textC(c, fadeLabel, w * 0.5f, h * 0.5f, fit(fadeLabel, 17f * u, w - 40f * u, true), al(SpaceColors.CYAN, ((fadeAlpha - 0.25f) / 0.75f).coerceIn(0f, 1f)), true)
            }
        }
    }

    fun isShellDark(): Boolean = ui == "onboarding" || ui == "title" || ui == "space" || ui == "settings" || ui == "shop" || ui == "missions" || ui == "room"

    fun tiles(): List<Tile> {
        val pal = game.catalog.palette(prof.getString("activePalette"))
        return pal.tiles ?: theme.tiles
    }

    fun al(color: Int, a: Float): Int =
        Color.argb((Color.alpha(color) * a.coerceIn(0f, 1f)).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    fun fmt(n: Long): String = String.format(Locale.US, "%,d", n)

    fun fillRR(c: Canvas, r: RectF, rad: Float, color: Int) {
        fillP.shader = null
        fillP.color = color
        c.drawRoundRect(r, rad, rad, fillP)
    }

    fun strokeRR(c: Canvas, r: RectF, rad: Float, color: Int, width: Float) {
        strokeP.color = color
        strokeP.strokeWidth = width
        c.drawRoundRect(r, rad, rad, strokeP)
    }

    fun circle(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        fillP.shader = null
        fillP.color = color
        c.drawCircle(x, y, r, fillP)
    }

    private fun prep(size: Float, color: Int, bold: Boolean, align: Paint.Align) {
        textP.textSize = size
        textP.color = color
        textP.isFakeBoldText = bold
        textP.textAlign = align
    }

    fun textC(c: Canvas, s: String, cx: Float, cy: Float, size: Float, color: Int, bold: Boolean = false) {
        prep(size, color, bold, Paint.Align.CENTER)
        val fm = textP.fontMetrics
        c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, textP)
    }

    fun textL(c: Canvas, s: String, x: Float, cy: Float, size: Float, color: Int, bold: Boolean = false) {
        prep(size, color, bold, Paint.Align.LEFT)
        val fm = textP.fontMetrics
        c.drawText(s, x, cy - (fm.ascent + fm.descent) / 2f, textP)
    }

    fun textR(c: Canvas, s: String, x: Float, cy: Float, size: Float, color: Int, bold: Boolean = false) {
        prep(size, color, bold, Paint.Align.RIGHT)
        val fm = textP.fontMetrics
        c.drawText(s, x, cy - (fm.ascent + fm.descent) / 2f, textP)
    }

    fun measure(s: String, size: Float, bold: Boolean = false): Float {
        prep(size, Color.BLACK, bold, Paint.Align.LEFT)
        return textP.measureText(s)
    }

    fun fit(s: String, size: Float, maxW: Float, bold: Boolean = false): Float {
        val wd = measure(s, size, bold)
        return if (wd > maxW && wd > 0f) size * maxW / wd else size
    }

    fun ellipsize(s: String, size: Float, maxW: Float): String {
        if (measure(s, size) <= maxW) return s
        var n = s.length
        while (n > 1 && measure(s.substring(0, n) + "…", size) > maxW) n--
        return s.substring(0, n) + "…"
    }

    fun addHit(r: RectF, tap: () -> Unit) {
        val rr = RectF(r)
        rr.offset(0f, -curOffset)
        val clip = scrollClip
        if (clip != null && !rr.intersect(clip)) return
        hits.add(Hit(rr, tap))
    }

    fun button(c: Canvas, r: RectF, label: String, bg: Int, fg: Int, enabled: Boolean = true, size: Float = 14f * u, onTap: () -> Unit) {
        fillRR(c, r, r.height() / 2.6f, if (enabled) bg else al(bg, 0.45f))
        textC(c, label, r.centerX(), r.centerY(), fit(label, size, r.width() - 10f * u, true), if (enabled) fg else al(fg, 0.6f), true)
        if (enabled) addHit(r, onTap)
    }

    fun progressBar(c: Canvas, r: RectF, frac: Float, color: Int) {
        fillRR(c, r, r.height() / 2f, al(theme.divider, 0.25f))
        if (frac > 0f) {
            rect.set(r.left, r.top, r.left + max(r.height(), r.width() * frac.coerceIn(0f, 1f)), r.bottom)
            fillRR(c, rect, r.height() / 2f, color)
        }
    }

    fun beginScroll(c: Canvas, key: String, viewport: RectF, contentH: Float) {
        val s = scrolls.getOrPut(key) { Scroll() }
        s.max = max(0f, contentH - viewport.height())
        s.offset = s.offset.coerceIn(0f, s.max)
        s.viewport.set(viewport)
        scrollAreas.add(s)
        scrollClip = RectF(viewport)
        curOffset = s.offset
        c.save()
        c.clipRect(viewport)
        c.translate(0f, -s.offset)
    }

    fun endScroll(c: Canvas) {
        c.restore()
        scrollClip = null
        curOffset = 0f
    }

    fun drawBackdrop(c: Canvas) {
        fillP.colorFilter = null
        fillP.color = Color.WHITE
        if (isShellDark()) {
            drawCosmicBackdrop(c, ui == "title" || ui == "onboarding")
            return
        }
        val th = theme
        fillP.shader = LinearGradient(0f, 0f, 0f, h, th.pageBg, th.surfaceBg, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, fillP)
        fillP.shader = null
    }

    /** Wallet pills: diamonds, universal coins and (inside a game) that game's coins. Tap = exchange. */
    fun drawWalletAt(c: Canvas, rightX: Float, cy: Float) {
        val dark = isShellDark() || ui == "runner" || ui == "combat"
        val bg = if (dark) SpaceColors.CARD else theme.surfaceBg
        val bd = if (dark) SpaceColors.BORDER else theme.surfaceBorder
        val fg = if (dark) SpaceColors.TEXT else theme.text
        val s = 12.5f * u
        val hh = 28f * u
        val labels = ArrayList<String>()
        labels.add("💎 " + fmt(prof.getLong("diamonds")))
        labels.add("🪙 " + fmt(prof.getLong("coins")) + " ⇄")
        screenWallet()?.let { labels.add(walletIcon(it) + " " + fmt(walletBalance(it))) }
        var right = rightX
        for (label in labels) {
            val wd = measure(label, s, true) + 18f * u
            rect.set(right - wd, cy - hh / 2f, right, cy + hh / 2f)
            fillRR(c, rect, hh / 2f, bg); strokeRR(c, rect, hh / 2f, bd, 1.2f * u)
            textC(c, label, rect.centerX(), rect.centerY(), s, fg, true)
            right -= wd + 6f * u
        }
        addHit(RectF(right, cy - hh / 2f - 6f * u, rightX, cy + hh / 2f + 6f * u)) { openExchange() }
    }

    /** Standard header of sub screens. Returns the y where content may start. */
    fun drawHeader(c: Canvas, title: String): Float {
        drawBackdrop(c)
        val dark = isShellDark()
        val bg = if (dark) SpaceColors.CARD else theme.surfaceBg
        val bd = if (dark) SpaceColors.BORDER else theme.surfaceBorder
        val fg = if (dark) SpaceColors.TEXT else theme.text
        val back = RectF(10f * u, 10f * u, 54f * u, 54f * u)
        fillRR(c, back, 14f * u, bg)
        strokeRR(c, back, 14f * u, bd, 1.3f * u)
        textC(c, "‹", back.centerX(), back.centerY() - 2f * u, 30f * u, fg, true)
        addHit(back) { goHome() }
        textL(c, ellipsize(title, 22f * u, w - 82f * u), 66f * u, 32f * u, 22f * u, fg, true)
        drawWalletAt(c, w - 12f * u, 74f * u)
        return 96f * u
    }

    // ---------------------------------------------------------------- state sync
    private fun boardOf(r: RunV?): IntArray = r?.board ?: IntArray(81)

    fun refresh() {
        val st = game.state
        val rj = st.optJSONObject("run")
        run = if (rj == null) null else RunV(rj)
        uiScreen = st.getString("screen")
    }

    /** Per-game sound/haptics switch for the 2048 and Number Merge screens. */
    private fun gameFlag(key: String): Boolean = when (ui) {
        "g2048" -> game.state.getJSONObject("g2048").getJSONObject("settings").getBoolean(key)
        "nm" -> game.state.getJSONObject("nm").getJSONObject("settings").getBoolean(key)
        "chess" -> game.state.getJSONObject("chess").getJSONObject("settings").getBoolean(key)
        else -> true
    }

    fun applySettings() {
        val s = prof.getJSONObject("settings")
        val gSound = gameFlag("sound")
        sfx.enabled = prof.optBoolean("soundEnabled", true) && gSound
        sfx.volume = (s.optDouble("masterVolume", 0.85) * s.optDouble("sfxVolume", 0.9)).toFloat()
    }

    val reduced: Boolean get() = prof.getJSONObject("settings").optBoolean("reducedMotion", false)
    val haptics: Boolean get() = prof.getJSONObject("settings").optBoolean("hapticsEnabled", true)

    /** Sends a command to the Rust core and applies the returned view model + events. */
    fun cmd(name: String, a: JSONObject = JSONObject()) {
        if (room.playing && !room.leaving && name == "goto_title") { room.confirmLeave = true; invalidate(); return }
        val before = boardOf(run)
        val prevScreen = uiScreen
        val st = game.call(name, a)
        refresh()
        val now = SystemClock.uptimeMillis()
        // pop-in animation for newly filled cells
        val after = boardOf(run)
        if (name != "new_run") {
            for (i in 0 until 81) if (before[i] == 0 && after[i] != 0) pops[i] = now
        }
        prevBoard = after
        handleEvents(st.optJSONArray("events"), now)
        if (name.startsWith("chess_")) chessAfterCmd()
        roomAfterCmd()
        val reviveNow = run?.reviveOffer ?: false
        if ((uiScreen == "gameover" && prevScreen != "gameover") || (reviveNow && !prevRevive)) endOverlayAt = now + 480L
        prevRevive = reviveNow
        // BUG FIX: after a revive / new run the end-overlay timer must be cleared, otherwise it blocks every touch forever
        if (!reviveNow && uiScreen != "gameover") endOverlayAt = 0L
        if (name == "new_run") {
            ui = "play"
            bursts.clear()
            endOverlayAt = 0L
            dragIdx = -1
            for (i in 0 until 81) pops[i] = 0L
        }
        applySettings()
        invalidate()
    }

    /** Extension command (tb_/bf_/gf_/gm_): applies sounds/notices/ads, refreshes the mirrored state. */
    fun xcmd(name: String, a: JSONObject = JSONObject()): JSONObject {
        val out = game.x(name, a)
        val now = SystemClock.uptimeMillis()
        val ev = out.optJSONArray("events") ?: out.optJSONObject("view")?.optJSONArray("events")
        refresh()
        handleEvents(ev, now)
        applySettings()
        invalidate()
        return out
    }

    fun handleEvents(evs: JSONArray?, now: Long) {
        if (evs == null) return
        for (i in 0 until evs.length()) {
            val e = evs.getJSONObject(i)
            when (e.getString("t")) {
                "sound" -> {
                    val n = e.getString("n")
                    if (n.startsWith("g_")) sfx.play(n, game.state.getJSONObject("g2048").getJSONObject("settings").getInt("theme"), 0)
                    else sfx.play(n, e.optInt("v", 0), e.optInt("streak", 0))
                }
                "nm_fx", "nm_newmax", "nm_target", "nm_over" -> nmOnEvent(e, now)
                "interstitial" -> if (!(room.playing && !room.watch && room.state == "playing")) interDue = now + (if (ui == "nm") 1100L else 500L)
                "chess_move" -> chessOnMove(e, now)
                "g2048_move" -> g2048.onMove(e, now)
                "g2048_win" -> g2048.winAt = now
                "g2048_over" -> g2048.overAt = now
                "haptic" -> buzz(e.getString("n"))
                "notice" -> { notice = e.getString("msg"); noticeAt = now }
                "celebrate" -> celeb = Celebration(e.getString("kind"), e.getString("title"), e.optString("sub"), e.optString("amount"), now)
                "ad_request" -> {
                    val pu = e.getString("purpose")
                    if (room.playing && !room.lifeOk && (pu.contains("revive") || pu == "nm_life")) { notice = "Ask your friends for a life first"; noticeAt = now; continue }
                    if ((pu.startsWith("nm_") && pu != "nm_life") || pu == "2048_undo" || pu == "2048_hint") offer = pu
                    else { adPurpose = pu; adStage = 0 }
                }
                "clear" -> addBurst(e, now)
            }
        }
    }

    private fun addBurst(e: JSONObject, now: Long) {
        val ca = e.getJSONArray("cells")
        val cells = (0 until ca.length()).map { val p = ca.getJSONArray(it); intArrayOf(p.getInt(0), p.getInt(1)) }
        if (cells.isEmpty()) return
        val ci = e.optInt("color", -1)
        val tl = tiles()
        val color = if (ci >= 0) tl[ci.coerceIn(0, tl.size - 1)].spark else parseColor(e.optString("colorHex"), Color.WHITE)
        fun ints(k: String): List<Int> {
            val a = e.optJSONArray(k) ?: return emptyList()
            return (0 until a.length()).map { a.getInt(it) }
        }
        bursts.add(
            Burst(
                now, cells, color, e.optString("label"), e.optString("sub"), e.optInt("priority", 1),
                e.optDouble("cr", 4.0).toFloat(), e.optDouble("cc", 4.0).toFloat(),
                ints("rows"), ints("cols"), e.optBoolean("perfect"), reduced
            )
        )
    }

    private fun buzz(level: String) {
        val gOk = gameFlag("haptics")
        if (!haptics || !gOk) return
        val kind = when (level) {
            "heavy", "success", "error" -> HapticFeedbackConstants.LONG_PRESS
            "medium" -> HapticFeedbackConstants.VIRTUAL_KEY
            else -> HapticFeedbackConstants.KEYBOARD_TAP
        }
        performHapticFeedback(kind)
    }

    // ---------------------------------------------------------------- drawing
    override fun onSizeChanged(nw: Int, nh: Int, ow: Int, oh: Int) {
        w = nw.toFloat()
        fullH = nh.toFloat()
        val u0 = min(w / 360f, fullH / 700f).coerceAtLeast(0.6f)
        bannerH = max(50f * u0, ads?.bannerHeightPx()?.toFloat() ?: 0f)
        h = fullH - bannerH
        u = min(w / 360f, h / 700f).coerceAtLeast(0.6f)
    }

    val music = Music(ctx)

    /** The theme that suits the screen; games play it softer under their sound effects. */
    private fun syncMusic() {
        val name = when (ui) {
            "space" -> "space"
            "table" -> when (tbl.game) {
                "ludo", "isto", "snl" -> "board"
                "uno" -> "cards"
                "chess", "checkers", "gomoku", "mancala", "dots" -> "mind"
                "sudoku", "wordsearch", "memory" -> "puzzle"
                "carrom", "sumocarrom" -> "carrom"
                "golf" -> "space"
                "pool" -> "pool"
                "hockey" -> "hockey"
                "sumo" -> "sumo"
                else -> "board"
            }
            "chess" -> "mind"
            "play", "g2048", "nm" -> "puzzle"
            "runner" -> "runner"
            "combat" -> "combat"
            "aero", "gravity", "bottle" -> "sky"
            else -> "home"
        }
        val inGame = name != "home" && name != "space" && (ui != "table" || tbl.screen == "play")
        val duck = if (inGame) 0.6f else 1f
        music.want(
            name,
            if (uiPrefs.musicOn) uiPrefs.musicVolume * duck else 0f,
            if (uiPrefs.songOn) uiPrefs.songVolume * duck else 0f,
        )
    }

    override fun onDraw(c: Canvas) {
        syncMusic()
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 16L else (now - lastFrame).coerceAtMost(50L)
        lastFrame = now
        t = now
        // Reset shared paints every frame so no alpha/shader/colorFilter ever leaks between screens.
        fillP.shader = null
        fillP.colorFilter = null
        fillP.color = Color.WHITE
        strokeP.shader = null
        strokeP.colorFilter = null
        strokeP.color = Color.WHITE
        textP.colorFilter = null
        hits.clear()
        scrollAreas.clear()
        if (ui != "runner" && ui != "space") r3?.hide()
        if (ui != "space") ads?.hideNativeDock()
        combatOrientation()
        for (s in scrolls.values) {
            if (abs(s.vel) > 30f) {
                s.offset = (s.offset - s.vel * dt / 1000f).coerceIn(0f, s.max)
                s.vel *= 0.94f
            } else s.vel = 0f
        }
        roomEnforce()
        val inset = roomInset()
        topInset = inset
        if (inset > 0f) { h -= inset; c.save(); c.translate(0f, inset) }
        when (ui) {
            "onboarding" -> drawOnboarding(c)
            "space" -> drawSpace(c)
            "room" -> drawRoom(c)
            "title" -> drawTitle(c)
            "play" -> drawPlay(c)
            "shop" -> drawShop(c)
            "missions" -> drawMissions(c)
            "g2048" -> drawG2048(c)
            "nm" -> drawNm(c)
            "chess" -> drawChess(c)
            "aero" -> drawAero(c)
            "hub" -> spaceOpen(null)
            "table" -> drawTable(c)
            "bottle" -> drawBottle(c)
            "gravity" -> drawGravity(c)
            "runner" -> drawRunner(c)
            "combat" -> drawCombat(c)
            "settings" -> drawSettings(c)
        }
        if (exchangeOpen) drawExchange(c)
        drawOverlays(c)
        drawRoomOverlays(c)
        if (inset > 0f) { c.restore(); h += inset }
        drawBanner(c)
        if (inset > 0f) drawRoomStrip(c, inset)
        tickFade(c, now)
        val animating = fadePhase != 0 || ui == "space" || (!reduced && (ui == "onboarding" || ui == "title" || ui == "settings" || ui == "shop" || ui == "missions" || ui == "room")) || interDue > 0L || (ui == "nm" && game.state.getJSONObject("nm").let { nm.animating(t, !it.isNull("hint"), it.getBoolean("over")) }) || (ui == "g2048" && g2048.animating(t, !game.state.getJSONObject("g2048").isNull("hint"), game.state.getJSONObject("g2048").getBoolean("wonPending"))) || ui == "play" || ui == "aero" || ui == "table" || ui == "bottle" || ui == "gravity" || ui == "runner" || ui == "combat" || room.playing || room.spectator || (ui == "chess" && chessAnimating()) || celeb != null || adPurpose != null ||
            scrolls.values.any { abs(it.vel) > 30f } || notice != null
        if (animating) postInvalidateOnAnimation()
    }

    // ---------------------------------------------------------------- input
    fun overlayBlocking(): Boolean =
        fadePhase != 0 || adPurpose != null || offer != null || celeb != null || roomBlocking() || (ui == "play" && t >= endOverlayAt && endOverlayAt > 0L)

    fun boardContains(x: Float, y: Float): Boolean = x >= bx && x <= bx + cs * 9f && y >= by && y <= by + cs * 9f

    private fun canPlay(): Boolean {
        val r = run ?: return false
        return ui == "play" && uiScreen == "playing" && !r.reviveOffer && !exchangeOpen && !overlayBlocking()
    }

    /** Background of the reserved bottom strip; the AdMob banner view sits on top of it (see Ads.kt). */
    private fun drawBanner(c: Canvas) {
        val th = theme
        val gThemeBg = when {
            isShellDark() || ui == "runner" || ui == "combat" -> SpaceColors.BG_TOP
            ui == "g2048" -> G2048_THEMES[game.state.getJSONObject("g2048").getJSONObject("settings").getInt("theme").coerceIn(0, 5)].bg
            ui == "chess" -> CHESS_THEMES[game.state.getJSONObject("chess").getJSONObject("settings").getInt("theme").coerceIn(0, 5)].panel
            ui == "nm" -> NM_THEMES[game.state.getJSONObject("nm").getJSONObject("settings").getInt("theme").coerceIn(0, 5)].bg
            else -> th.surfaceBg
        }
        fillP.shader = null
        fillP.color = gThemeBg
        c.drawRect(0f, h, w, fullH, fillP)
        fillP.color = if (isShellDark() || ui == "runner" || ui == "combat") al(SpaceColors.CYAN, 0.25f) else al(th.divider, 0.5f)
        c.drawRect(0f, h, w, h + 1.2f * u, fillP)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // 3D Space Hub uses multi-touch (virtual flight stick + boost + look around).
        if (ui == "space" && spaceTouch(e)) return true
        // Combat Arena needs several fingers at once (move, aim, buttons).
        if (ui == "combat" && cbt.screen == "layout") return layoutTouch(e)
        if (ui == "combat" && cbt.screen == "play" &&
            ((e.actionMasked == MotionEvent.ACTION_DOWN && !combatOverlay()) || (e.actionMasked != MotionEvent.ACTION_DOWN && cbt.swallow))
        ) return combatTouch(e)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) cbt.swallow = false
        if (topInset > 0f) {
            if (e.y < topInset) { if (e.actionMasked == MotionEvent.ACTION_UP) roomStripTap(); invalidate(); return true }
            e.offsetLocation(0f, -topInset)
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) ignoreGesture = e.y > h
        if (ignoreGesture) return true // taps/swipes on the banner never reach the game
        if (hockeyTouch(e)) return true // two mallets need every finger
        if (sumoTouch(e)) return true // stick and dash at the same time
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastY = e.y; moved = false; dragMode = 0
                vt?.recycle()
                vt = VelocityTracker.obtain()
                vt?.addMovement(e)
                for (s in scrolls.values) s.vel = 0f
                if (canPlay()) {
                    val r = run!!
                    var slot = -1
                    for (i in 0 until 3) {
                        if (i < r.tray.size && !r.tray[i].used && trayRects[i].contains(e.x, e.y)) slot = i
                    }
                    if (slot >= 0) {
                        if (r.tool != "place") cmd("cancel_tool")
                        dragMode = 1; dragIdx = slot; dragRow = -99; dragCol = -99
                        updateDrag(e.x, e.y)
                    } else if (r.tool != "place" && boardContains(e.x, e.y)) {
                        dragMode = 2
                        updateHover(e.x, e.y)
                    }
                }
                if (ui == "g2048" && !g2048.blocking() && !overlayBlocking() && hits.none { it.r.contains(e.x, e.y) }) {
                    dragMode = 4; g2048.swipeFired = false
                }
                if (dragMode == 0 && ui == "aero" && aeroDown(e.x, e.y)) dragMode = 8
                if (dragMode == 0 && ui == "bottle" && !overlayBlocking() && bottleDown(e.x, e.y)) dragMode = 9
                if (dragMode == 0 && ui == "gravity" && !overlayBlocking() && gravDown(e.x, e.y)) dragMode = 10
                if (dragMode == 0 && ui == "runner" && !overlayBlocking() && runnerDown(e.x, e.y)) dragMode = 11
                if (dragMode == 0 && ui == "chess" && !overlayBlocking() && chessDown(e.x, e.y)) dragMode = 7
                if (dragMode == 0 && ui == "nm" && !overlayBlocking() && nmDown(e.x, e.y)) dragMode = 6
                if (dragMode == 0 && ui == "table" && !overlayBlocking() && !exchangeOpen && celeb == null && carromDown(e.x, e.y)) dragMode = 12
                if (dragMode == 0 && ui == "table" && !overlayBlocking() && !exchangeOpen && celeb == null && sumoCDown(e.x, e.y)) dragMode = 14
                if (dragMode == 0 && ui == "table" && !overlayBlocking() && !exchangeOpen && celeb == null && golfDown(e.x, e.y)) dragMode = 15
                if (dragMode == 0 && ui == "table" && !overlayBlocking() && !exchangeOpen && celeb == null && poolDown(e.x, e.y)) dragMode = 13
                if (dragMode == 0) activeScroll = scrollAreas.lastOrNull { it.viewport.contains(e.x, e.y) }
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                if (!moved && (abs(e.x - downX) > slop || abs(e.y - downY) > slop)) moved = true
                when (dragMode) {
                    1 -> updateDrag(e.x, e.y)
                    2 -> updateHover(e.x, e.y)
                    6 -> nmMove(e.x, e.y)
                    7 -> chessMove(e.x, e.y)
                    8 -> aeroMove(e.y)
                    9 -> bottleMove(e.x, e.y)
                    10 -> gravMove(e.x, e.y)
                    11 -> runnerMove(e.x, e.y)
                    12 -> carromMove(e.x, e.y)
                    14 -> sumoCMove(e.x, e.y)
                    15 -> golfMove(e.x, e.y)
                    13 -> poolMove(e.x, e.y)
                    4 -> if (!g2048.swipeFired) {
                        val d = swipeDir(e.x - downX, e.y - downY, 24f * u)
                        if (d >= 0) { g2048.swipeFired = true; cmd("2048_move", args("dir" to d)) } // one move per gesture
                    }
                    0 -> if (moved && activeScroll != null) dragMode = 3
                }
                if (dragMode == 3) {
                    val s = activeScroll!!
                    s.offset = (s.offset - (e.y - lastY)).coerceIn(0f, s.max)
                }
                lastY = e.y
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                vt?.addMovement(e)
                when (dragMode) {
                    1 -> finishDrag()
                    2 -> {
                        if (boardContains(e.x, e.y)) {
                            val row = ((e.y - by) / cs).toInt()
                            val col = ((e.x - bx) / cs).toInt()
                            cmd("skill", args("row" to row, "col" to col))
                        }
                        hoverRow = -99; hoverCol = -99; hoverCells = emptyList()
                    }
                    4 -> {}
                    6 -> nmUp(e.x, e.y)
                    7 -> chessUp(e.x, e.y)
                    8 -> {}
                    9 -> bottleUp(e.x, e.y)
                    10 -> gravUp(e.x, e.y)
                    11 -> runnerUp()
                    12 -> carromUp(e.x, e.y)
                    14 -> sumoCUp(e.x, e.y)
                    15 -> golfUp(e.x, e.y)
                    13 -> poolUp(e.x, e.y)
                    3 -> {
                        vt?.computeCurrentVelocity(1000)
                        activeScroll?.vel = vt?.yVelocity ?: 0f
                    }
                    else -> if (!moved) dispatchTap(e.x, e.y)
                }
                dragMode = 0
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                dragIdx = -1; hoverCells = emptyList(); hoverRow = -99; dragMode = 0; nmCancel(); chessCancel(); bottleCancel(); gravCancel(); carromCancel(); poolCancel(); sumoCCancel(); golfCancel()
                invalidate()
            }
        }
        return true
    }

    private fun dispatchTap(x: Float, y: Float) {
        // celebration banner: tap anywhere to dismiss (unless an ad is showing)
        if (adPurpose == null && celeb != null) {
            celeb = null
            return
        }
        for (i in hits.indices.reversed()) {
            val hh = hits[i]
            if (hh.r.contains(x, y)) {
                sfx.play("tap")
                hh.tap()
                invalidate()
                return
            }
        }
    }

    private fun updateDrag(x: Float, y: Float) {
        val r = run ?: return
        if (dragIdx < 0 || dragIdx >= r.tray.size || cs <= 0f) return
        dragX = x; dragY = y
        val tp = r.tray[dragIdx]
        val left = x - tp.cols * cs / 2f
        val top = y - 2.6f * cs - tp.rows * cs / 2f
        val col = ((left - bx) / cs).roundToInt()
        val row = ((top - by) / cs).roundToInt()
        if (row != dragRow || col != dragCol) {
            dragRow = row; dragCol = col
            val pv = game.preview(args("piece" to dragIdx, "row" to row, "col" to col))
            dragValid = pv.optBoolean("valid")
            dragClear = cellList(pv.optJSONArray("cells"))
        }
    }

    private fun finishDrag() {
        val idx = dragIdx
        val ok = dragValid
        val row = dragRow
        val col = dragCol
        dragIdx = -1
        dragClear = emptyList()
        if (idx >= 0 && ok) cmd("place", args("piece" to idx, "row" to row, "col" to col)) else if (idx >= 0) sfx.play("soft")
    }

    private fun updateHover(x: Float, y: Float) {
        if (!boardContains(x, y)) { hoverCells = emptyList(); hoverRow = -99; hoverCol = -99; return }
        val row = ((y - by) / cs).toInt()
        val col = ((x - bx) / cs).toInt()
        if (row != hoverRow || col != hoverCol) {
            hoverRow = row; hoverCol = col
            hoverCells = cellList(game.preview(args("what" to "skill", "row" to row, "col" to col)).optJSONArray("cells"))
        }
    }

    private fun cellList(a: JSONArray?): List<IntArray> {
        if (a == null) return emptyList()
        return (0 until a.length()).map { val p = a.getJSONArray(it); intArrayOf(p.getInt(0), p.getInt(1)) }
    }

    /** App went to background: pause 2048 (never lose or advance a round silently). */
    fun onHostPause() {
        if (ui == "g2048") g2048.paused = true
        nm.path.clear()
        chessOnPause()
        aeroPause()
        bottlePause()
        gravPause()
        runnerPause()
        combatPause()
    }

    /** Android back button. Returns true when consumed. */
    fun onBack(): Boolean {
        if (ui == "onboarding") { if (uiPrefs.needsOnboarding) return false; ui = "settings"; return true }
        if (dailyPick) { dailyPick = false; return true }
        if (adPurpose != null) { if (adStage == 2) claimReward() else closeRewarded(); return true }
        if (exchangeOpen) { exchangeOpen = false; return true }
        if (celeb != null) { celeb = null; return true }
        if (ui == "space") return spaceBack()
        if (roomBack()) return true
        if (ui == "chess") return chessBack()
        if (ui == "aero") return aeroBack()
        if (ui == "table") return tableBack()
        if (ui == "bottle") return bottleBack()
        if (ui == "gravity") return gravBack()
        if (ui == "runner") return runnerBack()
        if (ui == "combat") return combatBack()
        if (ui == "hub") { spaceOpen(null); return true }
        if (ui == "nm") {
            if (nm.settings) { nm.settings = false; return true }
            if (nm.confirm != 0) { nm.confirm = 0; return true }
            exitNm(); return true
        }
        if (ui == "g2048") {
            val g = g2048
            if (g.settings) { g.settings = false; return true }
            if (g.confirmNew) { g.confirmNew = false; return true }
            if (g.paused) { g.paused = false; return true }
            exit2048(); return true
        }
        val r = run
        if (ui == "play") {
            if (r != null && r.reviveOffer && t >= endOverlayAt) { cmd("revive_decline"); return true }
            cmd("goto_title"); goHome(); return true
        }
        if (ui != "title") { goHome(); return true }
        return false
    }
}
