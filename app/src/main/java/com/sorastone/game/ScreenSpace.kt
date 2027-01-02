package com.sorastone.game

import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.widget.EditText
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** State for the 3D Solar System flight menu & living Planet Atmosphere interior. */
class SpaceUi {
    var planetId: String? = null // null = flying in solar system, else inside planet atmosphere
    var timeSec = 0f
    var lastFrameMs = 0L

    // Aircraft kinematics
    var shipX = 0f
    var shipY = 12f
    var shipZ = 58f
    var shipYaw = 0f // 0 looks toward -Z (straight at the Sun & planets)
    var shipPitch = -0.14f
    var shipRoll = 0f
    var speed = 10f
    var cruise = false
    var boostHeld = false
    var brakeHeld = false
    var boostId = -1
    var brakeId = -1
    var autopilot = false

    // Free Fire / BGMI-style independent 360° camera (never snaps back while looking around!)
    var camYaw = 0f
    var camPitch = -0.14f
    var planetYaw = 0f
    var planetPitch = 0.14f
    var targetYaw: Float? = null
    var planetVelYaw = 0f

    // Third-person character exploration inside planets
    var charX = 0f
    var charZ = 2.6f
    var charYaw = 3.14159f // facing toward center/Play portal on exit from ship
    var charWalk = 0f
    var charMoving = false

    // Target lock, sun shield, warp teleport FX & Friends Fleet launch
    var targetId: String? = "block"
    var shieldPulse = 0f
    var sunBuzzAt = 0L
    var warpAt = 0L
    var warpDest: String? = null
    var fleetLaunching = false
    var fleetStartAt = 0L

    // Overlays
    var searchOpen = false
    var searchQuery = ""
    var searchFilter = 0 // 0 All, 1 Light, 2 Board, 3 Action, 4 3D
    var panel: String? = null // null | rules | how | tools | daily | native_ad | station_offer
    var adSlot = 0 // native ad slot of the open ad panel
    var touching = false
    var stillSince = 0L
    var boardSlot = -1 // board ad on screen, -1 when none
    var offerLeft = 0f // seconds left on the station bonus intro
    var offerShownAt = 0L
    var bonusAd = false // the pending rewarded ad is the rewarded interstitial

    // Multi-touch controls
    var joyId = -1
    var joyCx = 0f
    var joyCy = 0f
    var joyX = 0f // -1..1
    var joyY = 0f // -1..1
    var lookId = -1
    var lookLastX = 0f
    var lookLastY = 0f
    var lookMoved = false
    var swallow = false
    var boostRect = RectF()
    var brakeRect = RectF()
    var lastVp: FloatArray? = null
    var lastTapBlockAt = 0L

    fun shipPos() = V3(shipX, shipY, shipZ)

    fun resetChar() {
        charX = 0f; charZ = 2.6f; charYaw = 3.14159f; charWalk = 0f; charMoving = false
    }

    fun resetFlight() {
        planetId = null
        panel = null
        searchOpen = false
        autopilot = false
        fleetLaunching = false
        cruise = false
        boostHeld = false
        brakeHeld = false
        joyId = -1; joyX = 0f; joyY = 0f
        lookId = -1; lookMoved = false
        shipX = 0f; shipY = 12f; shipZ = 60f
        shipYaw = 0f; shipPitch = -0.14f; shipRoll = 0f; speed = 0f
        camYaw = 0f; camPitch = -0.14f
        shieldPulse = 0f
    }
}

/** Enters the 3D Solar System directly in the player's own aircraft with fade transition. */
fun GameView.spaceOpen(initialPlanet: String? = null) {
    runFade(if (initialPlanet == null) tr("ENTERING SPACE", "અવકાશમાં પ્રવેશ") else tr("LANDING", "ઉતરાણ")) {
        ui = "space"
        returnToSpace = null
        space.lastFrameMs = 0L
        space.searchOpen = false
        space.panel = null
        space.fleetLaunching = false
        if (initialPlanet == null) {
            if (space.planetId != null) {
                val p = SpaceCatalog.byId(space.planetId)
                space.planetId = null
                if (p != null) {
                    val pp = SpaceCatalog.planetPos(p)
                    val out = hypot(pp.x, pp.z).coerceAtLeast(1f)
                    space.shipX = pp.x + (pp.x / out) * (p.warpDistance() + 3f)
                    space.shipY = pp.y + 2.5f
                    space.shipZ = pp.z + (pp.z / out) * (p.warpDistance() + 3f)
                    space.shipYaw = atan2(space.shipX - pp.x, space.shipZ - pp.z)
                    space.shipPitch = -0.08f
                    space.camYaw = space.shipYaw
                    space.camPitch = -0.12f
                    space.targetId = p.id
                }
            } else if (space.shipPos().let { SpaceCatalog.dist(it, V3(0f, 0f, 0f)) } < SpaceCatalog.SUN_SAFE_RADIUS + 2f) {
                space.resetFlight()
            }
            if (room.active()) space.targetId = room.game
        } else {
            space.planetId = initialPlanet
            space.planetYaw = 0f
            space.planetPitch = 0.14f
            space.targetYaw = null
            space.targetId = initialPlanet
            space.resetChar()
        }
        space.lastTapBlockAt = t + 200L
    }
}

fun GameView.spaceEnterPlanet(id: String, then: (() -> Unit)? = null) {
    val p = SpaceCatalog.byId(id) ?: return
    val gu = uiPrefs.isGujarati
    runFade("${p.icon}  ${p.name(gu)}") {
        space.planetId = p.id
        space.targetId = p.id
        space.planetYaw = 0f
        space.planetPitch = 0.14f
        space.targetYaw = null
        space.planetVelYaw = 0f
        space.panel = null
        space.searchOpen = false
        space.autopilot = false
        space.cruise = false
        space.boostHeld = false
        space.brakeHeld = false
        space.joyId = -1; space.joyX = 0f; space.joyY = 0f
        space.lookId = -1
        space.resetChar()
        sfx.play("tap")
        if (p.isStation) spaceOfferStationBonus()
        then?.invoke()
    }
    if (haptics) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
}

fun GameView.spaceExitPlanet() {
    val p = SpaceCatalog.byId(space.planetId)
    runFade(tr("LAUNCHING TO ORBIT", "અવકાશમાં પ્રસ્થાન")) {
        ads?.hideNativeDock()
        space.planetId = null
        space.panel = null
        space.searchOpen = false
        space.planetVelYaw = 0f
        space.targetYaw = null
        if (p != null) {
            val pp = SpaceCatalog.planetPos(p)
            val dirLen = sqrt(pp.x * pp.x + pp.z * pp.z).coerceAtLeast(1f)
            val ux = pp.x / dirLen
            val uz = pp.z / dirLen
            val d = p.warpDistance() + 3.5f
            space.shipX = pp.x + ux * d
            space.shipY = pp.y + 3.0f
            space.shipZ = pp.z + uz * d
            space.shipYaw = atan2(space.shipX - pp.x, space.shipZ - pp.z)
            space.shipPitch = -0.10f
            space.camYaw = space.shipYaw
            space.camPitch = -0.14f
            space.targetId = p.id
        }
        sfx.play("tap")
    }
}

fun GameView.spaceTeleport(id: String) {
    val p = SpaceCatalog.byId(id) ?: return
    space.searchOpen = false
    space.panel = null
    space.targetId = p.id
    space.autopilot = false
    space.warpAt = t
    space.warpDest = p.id
    space.planetId = null
    val pp = SpaceCatalog.planetPos(p)
    val len = sqrt(pp.x * pp.x + pp.z * pp.z).coerceAtLeast(1f)
    val wx = pp.x + (pp.x / len) * p.warpDistance()
    val wy = pp.y + 2.0f
    val wz = pp.z + (pp.z / len) * p.warpDistance()
    space.shipX = wx; space.shipY = wy; space.shipZ = wz
    space.shipYaw = atan2(wx - pp.x, wz - pp.z)
    space.shipPitch = -0.06f; space.shipRoll = 0f; space.speed = 6f
    space.camYaw = space.shipYaw; space.camPitch = -0.12f
    sfx.play("coins")
    if (haptics) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    notice = tr("Warped to ${p.name(false)}", "${p.name(true)} પર ટેલિપોર્ટ થયા")
    noticeAt = t
    invalidate()
}

/** Starts the room match once the fleet flight time is over, whatever the pilot touched meanwhile. */
private fun GameView.spaceFleetTick() {
    val s = space
    if (!s.fleetLaunching || t - s.fleetStartAt <= 2800L) return
    s.fleetLaunching = false
    s.autopilot = false
    val id = s.targetId ?: return
    if (room.role == 1) roomHostLaunchNow() else spaceEnterPlanet(id)
}

/** Called when host launches the Friends Fleet toward the chosen game planet. */
fun GameView.spaceFleetLaunchTo(gameId: String) {
    space.targetId = gameId
    space.planetId = null
    space.searchOpen = false
    space.panel = null
    space.autopilot = true
    space.fleetLaunching = true
    space.fleetStartAt = t
    val p = SpaceCatalog.byId(gameId)
    notice = tr("🚀 Fleet flying to ${p?.name(false) ?: gameId}!", "🚀 ફ્લીટ ${p?.name(true) ?: gameId} તરફ જઈ રહ્યું છે!")
    noticeAt = t
    invalidate()
}

/** Opens the full ad panel of one board. */
fun GameView.spaceOpenNativeAd(slot: Int) {
    space.adSlot = slot
    space.panel = "native_ad"
    space.searchOpen = false
    invalidate()
}

fun GameView.spaceCloseNativeAd() {
    ads?.hideNativeDock()
    space.panel = null
    invalidate()
}

/**
 * Landing on an ads station offers a rewarded interstitial: an intro with a skip button, at most
 * once in 15 minutes and only when the coin ad cooldown has passed.
 */
private fun GameView.spaceOfferStationBonus() {
    val wall = System.currentTimeMillis()
    if (ads == null || wall - prof.optLong("coinAdAtMs") < 5 * 60_000L) return
    if (space.offerShownAt != 0L && t - space.offerShownAt < 15 * 60_000L) return
    space.offerShownAt = t
    space.offerLeft = 6f
    space.panel = "station_offer"
}

private fun GameView.drawStationOffer(c: Canvas, dt: Float) {
    hits.clear(); scrollAreas.clear()
    space.offerLeft -= dt
    fillRR(c, RectF(0f, 0f, w, h), 0f, 0xCC040712.toInt())
    val card = RectF(20f * u, h * 0.30f, w - 20f * u, h * 0.30f + 230f * u)
    fillRR(c, card, 22f * u, 0xF80D152C.toInt())
    strokeRR(c, card, 22f * u, SpaceColors.GOLD, 1.8f * u)
    val title = tr("Station bonus: +40 🪙", "સ્ટેશન બોનસ: +40 🪙")
    textC(c, title, card.centerX(), card.top + 36f * u, fit(title, 19f * u, card.width() - 24f * u, true), SpaceColors.GOLD, true)
    val left = kotlin.math.ceil(space.offerLeft).toInt().coerceAtLeast(0)
    val line = tr("A short video ad starts in $left s", "$left સેકન્ડમાં ટૂંકી વિડિયો એડ શરૂ થશે")
    textC(c, line, card.centerX(), card.top + 78f * u, fit(line, 13f * u, card.width() - 24f * u), SpaceColors.TEXT)
    val note = tr("Watch it to the end to get the coins", "સિક્કા મેળવવા છેલ્લે સુધી જુઓ")
    textC(c, note, card.centerX(), card.top + 104f * u, fit(note, 11.5f * u, card.width() - 24f * u), SpaceColors.MUTED)
    button(c, RectF(card.left + 20f * u, card.top + 140f * u, card.right - 20f * u, card.top + 196f * u), tr("No thanks", "ના, આભાર"), SpaceColors.BTN_IDLE, SpaceColors.TEXT, true, 15f * u) { space.panel = null }
    if (space.offerLeft <= 0f) {
        space.panel = null
        space.bonusAd = true
        cmd("request_ad", args("purpose" to "watch_coins"))
        if (adPurpose != "watch_coins") space.bonusAd = false // refused: never reuse the flag later
    }
}

/** Launches a game directly from inside a planet with smooth fade-out / fade-in transition. */
fun GameView.spaceLaunchFromPlanet(id: String, forceDaily: Boolean = false) {
    ads?.hideNativeDock()
    val p = SpaceCatalog.byId(id)
    val label = if (p != null) "${p.icon}  ${p.name(uiPrefs.isGujarati)}" else id.uppercase()
    runFade(label) {
        returnToSpace = id
        space.panel = null
        space.searchOpen = false
        if (forceDaily) {
            launchGame(id)
        } else {
            when (id) {
                "block" -> cmd("new_run", args("mode" to "zen"))
                "2048" -> { cmd("2048_open"); ui = "g2048" }
                "nm" -> { cmd("nm_open"); ui = "nm" }
                "chess" -> chessOpen()
                "aero" -> aeroOpen()
                in TABLE_IDS -> tableOpen(id)
                "bottle" -> bottleOpen()
                "gravity" -> gravOpen()
                "runner" -> runnerOpen()
                "combat" -> combatOpen()
            }
        }
    }
}

/** Opens the real Shop / Loadout / Cosmetics screen for the active game planet! */
fun GameView.spaceOpenShop(id: String) {
    ads?.hideNativeDock()
    runFade(tr("🏢 OFFICE SHOP", "🏢 ઓફિસ શોપ")) {
        returnToSpace = id
        space.panel = null
        when (id) {
            "block" -> { shopTab = 0; ui = "shop" }
            "aero" -> { shopTab = 3; ui = "shop" }
            in TABLE_IDS -> { tableOpen(id); tbl.screen = "cos" }
            "bottle" -> { bottleOpen(); bf.screen = "menu"; bf.tab = 0 }
            "gravity" -> { gravOpen(); gf.screen = "menu"; gf.tab = 0 }
            "runner" -> { runnerOpen(); rn.screen = "menu"; rn.tab = 1 }
            "combat" -> { combatOpen(); cbt.screen = "menu"; cbt.tab = 1 }
            "2048" -> { cmd("2048_open"); ui = "g2048"; g2048.settings = true }
            "nm" -> { cmd("nm_open"); ui = "nm"; nm.settings = true }
            "chess" -> { chessOpen(); chs.screen = "menu"; chs.settings = false }
            else -> { shopTab = 0; ui = "shop" }
        }
    }
}

fun GameView.spaceBack(): Boolean {
    if (space.searchOpen) { space.searchOpen = false; return true }
    if (space.panel == "native_ad") { spaceCloseNativeAd(); return true }
    if (space.panel != null) { space.panel = null; return true }
    if (space.planetId != null) { spaceExitPlanet(); return true }
    ads?.hideNativeDock()
    if (room.active()) { runFade(tr("ROOM LOBBY", "રૂમ લોબી")) { ui = "room"; room.screen = "lobby" } }
    else { goHome() }
    return true
}

// ============================================================================ main draw + physics

fun GameView.drawSpace(c: Canvas) {
    val quality = uiPrefs.spaceQuality
    r3?.show(bannerH.toInt(), quality)

    spaceFleetTick()
    val dt = if (space.lastFrameMs == 0L) 0.016f else ((t - space.lastFrameMs).coerceIn(1L, 50L) / 1000f)
    space.lastFrameMs = t
    space.timeSec += dt
    val aspect = w / max(1f, h + topInset)

    val inRoom = room.active() && room.state == "lobby"
    val isHostShip = inRoom && room.role == 1

    // Broadcast own 3D ship position to friends at ~4 Hz while roaming in Fleet mode
    if (inRoom && t - room.lastFleetSend >= 240L) {
        room.lastFleetSend = t
        val pkt = org.json.JSONObject()
            .put("t", "fpos")
            .put("x", space.shipX.toDouble())
            .put("y", space.shipY.toDouble())
            .put("z", space.shipZ.toDouble())
            .put("yaw", space.shipYaw.toDouble())
            .put("pit", space.shipPitch.toDouble())
            .put("pl", space.planetId ?: "")
        roomSend(pkt)
    }

    val pid = space.planetId
    if (pid == null) {
        stepSolarFlight(dt)
        val (frame, vp) = SpaceScene.buildSolarSystem(
            shipPos = space.shipPos(),
            shipYaw = space.shipYaw,
            shipPitch = space.shipPitch,
            shipRoll = space.shipRoll,
            camYaw = space.camYaw,
            camPitch = space.camPitch,
            speed = space.speed,
            boosting = space.boostHeld,
            targetId = space.targetId,
            timeSec = space.timeSec,
            aspect = aspect,
            quality = quality,
            shieldPulse = space.shieldPulse,
            isHostFlagship = isHostShip,
            fleet = if (inRoom) room.fleet.values else emptyList(),
        )
        space.lastVp = vp
        r3?.submit(frame)
        drawSolarHud(c, vp)
    } else {
        val planet = SpaceCatalog.byId(pid) ?: SpaceCatalog.planets.first()
        stepPlanetLook(dt)
        val parked = if (inRoom) (room.players.count { it.connected } - 1).coerceAtLeast(0) else 0
        val (frame, vp) = SpaceScene.buildPlanetWorld(
            planet = planet,
            camYaw = space.planetYaw,
            camPitch = space.planetPitch,
            timeSec = space.timeSec,
            aspect = aspect,
            quality = quality,
            charX = space.charX,
            charZ = space.charZ,
            charYaw = space.charYaw,
            charWalk = space.charWalk,
            charMoving = space.charMoving,
            isHostFlagship = isHostShip,
            parkedCount = parked,
        )
        space.lastVp = vp
        r3?.submit(frame)
        drawPlanetHud(c, planet, vp, dt)
    }

    // Hyperspace warp streak overlay when teleporting
    val warpAge = t - space.warpAt
    if (space.warpAt > 0L && warpAge in 0L..750L) {
        val f = 1f - warpAge / 750f
        fillP.shader = null
        fillP.color = al(SpaceColors.CYAN, f * 0.28f)
        c.drawRect(0f, 0f, w, h, fillP)
        strokeP.color = al(Color.WHITE, f * 0.72f)
        strokeP.strokeWidth = (2.2f * f + 0.8f) * u
        val cx = w * 0.5f; val cy = h * 0.5f
        for (i in 0 until 20) {
            val a = i * 0.314159f + warpAge * 0.002f
            val r0 = (40f + (1f - f) * 180f) * u
            val r1 = (190f + (1f - f) * 280f) * u
            c.drawLine(cx + cos(a) * r0, cy + sin(a) * r0, cx + cos(a) * r1, cy + sin(a) * r1, strokeP)
        }
    }
}

private fun GameView.stepSolarFlight(dt: Float) {
    val s = space
    if (s.searchOpen || s.panel != null) return

    var steerYaw = -s.joyX
    var steerPitch = -s.joyY

    // Optional autopilot steers smoothly straight toward the locked planet
    if (s.autopilot && s.targetId != null) {
        val p = SpaceCatalog.byId(s.targetId)
        if (p != null) {
            val pp = SpaceCatalog.planetPos(p)
            val dx = pp.x - s.shipX
            val dy = pp.y - s.shipY
            val dz = pp.z - s.shipZ
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            if (!s.fleetLaunching && dist <= p.enterRadius()) {
                spaceEnterPlanet(p.id)
                return
            }
            val wantYaw = atan2(-dx, -dz)
            val wantPitch = atan2(dy, sqrt(dx * dx + dz * dz).coerceAtLeast(0.01f))
            var dyaw = wantYaw - s.shipYaw
            while (dyaw > PI.toFloat()) dyaw -= 2f * PI.toFloat()
            while (dyaw < -PI.toFloat()) dyaw += 2f * PI.toFloat()
            steerYaw = (dyaw * 2.4f).coerceIn(-1f, 1f)
            steerPitch = ((wantPitch - s.shipPitch) * 2.4f).coerceIn(-1f, 1f)
        }
    }

    val wantSpeed = when {
        s.boostHeld -> 44f
        s.brakeHeld -> -10f
        s.fleetLaunching -> 48f
        s.autopilot -> 30f
        s.cruise || abs(s.joyY) > 0.25f || abs(s.joyX) > 0.25f -> 18f
        else -> 0f
    }
    s.speed += (wantSpeed - s.speed) * (dt * 3.8f).coerceAtMost(1f)

    val isDriving = s.cruise || s.boostHeld || s.brakeHeld || s.autopilot || abs(s.joyX) > 0.12f || abs(s.joyY) > 0.12f || abs(s.speed) > 1.8f

    if (isDriving && !s.autopilot && s.lookId != -1) {
        // Steering/cruising while rotating the screen: aircraft smoothly follows the screen direction!
        var dyawCam = s.camYaw - s.shipYaw
        while (dyawCam > PI.toFloat()) dyawCam -= 2f * PI.toFloat()
        while (dyawCam < -PI.toFloat()) dyawCam += 2f * PI.toFloat()
        val dpitchCam = s.camPitch - s.shipPitch
        steerYaw = (dyawCam * 2.4f + steerYaw * 0.45f).coerceIn(-1.2f, 1.2f)
        steerPitch = (dpitchCam * 2.4f + steerPitch * 0.45f).coerceIn(-1.1f, 1.1f)
    }

    // Smooth angular rates + banking roll
    s.shipYaw += steerYaw * 1.65f * dt
    s.shipPitch = (s.shipPitch + steerPitch * 1.15f * dt).coerceIn(-0.95f, 0.95f)
    val wantRoll = (steerYaw * 0.48f).coerceIn(-0.55f, 0.55f)
    s.shipRoll += (wantRoll - s.shipRoll) * (dt * 6f).coerceAtMost(1f)

    // When flying/steering/cruising and NOT dragging camera: smoothly keep camera behind aircraft!
    // When stationary (idle): free 360° look around the ship with zero snapback!
    if (isDriving && s.lookId == -1) {
        var cdy = s.shipYaw - s.camYaw
        while (cdy > PI.toFloat()) cdy -= 2f * PI.toFloat()
        while (cdy < -PI.toFloat()) cdy += 2f * PI.toFloat()
        s.camYaw += cdy * (dt * 5.2f).coerceAtMost(1f)
        val wantPitch = (s.shipPitch - 0.08f).coerceIn(-0.92f, 0.92f)
        s.camPitch += (wantPitch - s.camPitch) * (dt * 4.5f).coerceAtMost(1f)
    }

    val cp = cos(s.shipPitch)
    val fx = -sin(s.shipYaw) * cp
    val fy = sin(s.shipPitch)
    val fz = -cos(s.shipYaw) * cp
    s.shipX += fx * s.speed * dt
    s.shipY += fy * s.speed * dt
    s.shipZ += fz * s.speed * dt

    // Hard Sun exclusion shield: spacecraft can NEVER enter the Sun!
    val sunDist = sqrt(s.shipX * s.shipX + s.shipY * s.shipY + s.shipZ * s.shipZ)
    if (sunDist < SpaceCatalog.SUN_SAFE_RADIUS) {
        val inv = if (sunDist < 0.01f) 1f else 1f / sunDist
        val nx = if (sunDist < 0.01f) 0f else s.shipX * inv
        val ny = if (sunDist < 0.01f) 0.2f else s.shipY * inv
        val nz = if (sunDist < 0.01f) 1f else s.shipZ * inv
        s.shipX = nx * (SpaceCatalog.SUN_SAFE_RADIUS + 0.35f)
        s.shipY = ny * (SpaceCatalog.SUN_SAFE_RADIUS + 0.35f)
        s.shipZ = nz * (SpaceCatalog.SUN_SAFE_RADIUS + 0.35f)
        s.speed = min(s.speed, 4f)
        s.shieldPulse = 1f
        if (t - s.sunBuzzAt > 800L) {
            s.sunBuzzAt = t
            if (haptics) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            notice = tr("Solar Heat Shield! Cannot fly closer to the Sun.", "સૂર્ય રક્ષા કવચ! સૂર્યની વધુ નજીક જઈ શકાતું નથી.")
            noticeAt = t
        }
    } else {
        s.shieldPulse = max(0f, s.shieldPulse - dt * 1.8f)
    }

    val outDist = sqrt(s.shipX * s.shipX + s.shipY * s.shipY + s.shipZ * s.shipZ)
    if (outDist > SpaceCatalog.maxFlightRadius) {
        val k = SpaceCatalog.maxFlightRadius / outDist
        s.shipX *= k; s.shipY *= k; s.shipZ *= k
    }
}

private fun GameView.stepPlanetLook(dt: Float) {
    val s = space
    if (s.panel != null) { s.charMoving = false; return }
    val ty = s.targetYaw
    if (ty != null) {
        var diff = ty - s.planetYaw
        while (diff > PI.toFloat()) diff -= 2f * PI.toFloat()
        while (diff < -PI.toFloat()) diff += 2f * PI.toFloat()
        if (abs(diff) < 0.02f) {
            s.planetYaw = ty
            s.targetYaw = null
        } else {
            s.planetYaw += diff * (dt * 7f).coerceAtMost(1f)
        }
        s.planetVelYaw = 0f
    } else if (s.lookId == -1) {
        s.planetYaw += s.planetVelYaw * dt
        s.planetVelYaw *= (1f - dt * 4.5f).coerceAtLeast(0f)
    }

    // Third-person character walk relative to camera facing!
    val mag = hypot(s.joyX, s.joyY)
    if (mag > 0.14f) {
        val speed = 8.6f * mag.coerceAtMost(1f)
        val sinY = sin(s.planetYaw)
        val cosY = cos(s.planetYaw)
        val fwdX = sinY
        val fwdZ = -cosY
        val rightX = cosY
        val rightZ = sinY
        val mx = fwdX * (-s.joyY) + rightX * s.joyX
        val mz = fwdZ * (-s.joyY) + rightZ * s.joyX
        val ml = hypot(mx, mz).coerceAtLeast(0.001f)
        s.charX += (mx / ml) * speed * dt
        s.charZ += (mz / ml) * speed * dt
        s.charYaw = atan2(mx / ml, mz / ml)
        s.charWalk += dt * (1f + mag * 0.7f)
        s.charMoving = true
        val r = hypot(s.charX, s.charZ)
        if (r > 29f) {
            val k = 29f / r
            s.charX *= k; s.charZ *= k
        }
    } else {
        s.charMoving = false
        s.charWalk += dt * 0.8f
    }
}

// ============================================================================ Ads on the boards

private const val AD_STILL_MS = 600L

/** A board screen in view: its ad slot and projected centre. */
private class AdBoard(val slot: Int, val x: Float, val y: Float)

/**
 * Keeps the native ad on a board while it is in view, following it as the camera moves. It takes
 * clicks only after the player has stood still for a moment with no finger down; otherwise touches
 * pass through to the game. Returns the covered area so nothing tappable is drawn under it.
 */
private fun GameView.spaceBoardAd(boards: List<AdBoard>, minTop: Float): RectF? {
    val s = space
    val allowed = s.panel == null && !s.searchOpen && !exchangeOpen && !overlayBlocking()
    val still = !s.touching && s.joyId == -1 && s.lookId == -1 && s.targetYaw == null && abs(s.planetVelYaw) < 0.02f &&
        (s.planetId != null || (abs(s.speed) < 0.5f && !s.autopilot && !s.cruise && !s.boostHeld))
    // stay on the same board while it is visible, so two ads never flicker
    val board = boards.firstOrNull { it.slot == s.boardSlot } ?: boards.minByOrNull { hypot(it.x - w / 2f, it.y - h / 2f) }
    val aw = ads?.nativeDockWidthPx()?.toFloat() ?: 0f
    val ah = ads?.nativeDockHeightPx()?.toFloat() ?: 0f
    val maxTop = h - 194f * u - ah // above the buttons and joystick
    if (!allowed || board == null || aw <= 0f || maxTop < minTop || ads?.isNativeReady(board.slot) != true) {
        if (allowed && board != null) ads?.preloadNative(board.slot)
        s.boardSlot = -1
        s.stillSince = 0L
        ads?.hideNativeDock()
        return null
    }
    // a newly shown board also waits before taking clicks
    if (!still || board.slot != s.boardSlot) s.stillSince = 0L else if (s.stillSince == 0L) s.stillSince = t
    s.boardSlot = board.slot
    val left = (board.x - aw / 2f).coerceIn(0f, max(0f, w - aw))
    val top = (board.y - ah / 2f).coerceIn(minTop, maxTop)
    val clickable = s.stillSince != 0L && t - s.stillSince >= AD_STILL_MS
    ads?.showNativeDock(board.slot, left.toInt(), (top + topInset).toInt(), clickable)
    return RectF(left, top, left + aw, top + ah)
}

// ============================================================================ Solar System HUD

private fun GameView.drawSolarHud(c: Canvas, vp: FloatArray) {
    val gu = uiPrefs.isGujarati
    val pad = 10f * u
    val shipPos = space.shipPos()
    val inRoom = room.active() && room.state == "lobby"

    // Ad station screens near the parked ship show the native ad
    val boards = ArrayList<AdBoard>()
    for (p in SpaceCatalog.all) {
        if (!p.isStation) continue
        val pos = SpaceCatalog.planetPos(p)
        if (SpaceCatalog.dist(shipPos, pos) > 120f) continue
        val pt = SpaceCatalog.project(V3(pos.x, pos.y + p.radius * 1.95f, pos.z), vp, w, h)
        if (pt.visible && !pt.behind && pt.x in 0f..w && pt.y in 0f..h) boards.add(AdBoard(boards.size % 2, pt.x, pt.y))
    }
    val adRect = spaceBoardAd(boards, if (inRoom) 184f * u else 134f * u)

    // Remote Friends Fleet name badges in 3D space
    if (inRoom) {
        for (fs in room.fleet.values) {
            val pt = SpaceCatalog.project(V3(fs.x, fs.y + (if (fs.id == 0) 3.6f else 2.2f), fs.z), vp, w, h)
            if (!pt.visible || pt.behind) continue
            val sx = pt.x.coerceIn(36f * u, w - 36f * u)
            val sy = pt.y.coerceIn(68f * u, h - 150f * u)
            val nm = (if (fs.id == 0) "👑 FLAGSHIP · " else "🚀 ") + fs.name
            val pw = measure(nm, 9.5f * u, true) + 12f * u
            val tag = RectF(sx - pw / 2f, sy - 10f * u, sx + pw / 2f, sy + 10f * u)
            fillRR(c, tag, 10f * u, 0xCC0A1530.toInt())
            strokeRR(c, tag, 10f * u, if (fs.id == 0) SpaceColors.GOLD else SpaceColors.EMERALD, 1.2f * u)
            textC(c, nm, tag.centerX(), tag.centerY(), 9.5f * u, if (fs.id == 0) SpaceColors.GOLD else SpaceColors.TEXT, true)
        }
    }

    // Projected game planet badges (game icon + name + color ring)
    var nearest: Pair<GamePlanet, Float>? = null
    for (p in SpaceCatalog.all) {
        val pp = SpaceCatalog.planetPos(p)
        val d = SpaceCatalog.dist(shipPos, pp)
        if (nearest == null || d < nearest.second) nearest = p to d

        val pt = SpaceCatalog.project(V3(pp.x, pp.y + p.radius + 1.35f, pp.z), vp, w, h)
        if (!pt.visible || pt.behind) continue
        val isTgt = p.id == space.targetId
        val label = p.name(gu)
        val scale = (36f / d.coerceIn(14f, 120f)).coerceIn(0.68f, 1.15f)
        val pr = (13f * scale) * u
        val px = pt.x.coerceIn(28f * u, w - 28f * u)
        val py = pt.y.coerceIn(66f * u, h - 140f * u)

        if (adRect != null && adRect.intersects(px - pr, py - pr, px + pr, py + pr + 22f * u)) continue

        circle(c, px, py, pr + 2.5f * u, al(p.color or (0xFF shl 24), if (isTgt) 0.9f else 0.55f))
        circle(c, px, py, pr, 0xCC0A1124.toInt())
        textC(c, p.icon, px, py, pr * 1.15f, Color.WHITE)

        val showDetail = isTgt || d < 88f
        if (showDetail) {
            val txt = if (isTgt) "$label · ${d.toInt()}m" else label
            val fs = (if (isTgt) 10.5f else 9.2f) * u
            val pw = measure(txt, fs, isTgt) + 12f * u
            val pill = RectF(px - pw / 2f, py + pr + 2f * u, px + pw / 2f, py + pr + 18f * u)
            fillRR(c, pill, 9f * u, if (isTgt) 0xE60B1A34.toInt() else 0xB8090F22.toInt())
            strokeRR(c, pill, 9f * u, if (isTgt) SpaceColors.CYAN else al(p.accent or (0xFF shl 24), 0.55f), if (isTgt) 1.5f * u else 0.9f * u)
            textC(c, txt, pill.centerX(), pill.centerY(), fs, if (isTgt) SpaceColors.CYAN else SpaceColors.TEXT, isTgt)
        }

        val hitR = RectF(px - max(28f * u, pr + 14f * u), py - 24f * u, px + max(28f * u, pr + 14f * u), py + pr + 22f * u)
        addHit(hitR) {
            if (space.targetId == p.id && d <= p.enterRadius() + 4f) {
                spaceEnterPlanet(p.id)
            } else {
                space.targetId = p.id
                sfx.play("tap")
            }
        }

        if (isTgt && d < 34f) {
            for (mn in p.moons) {
                val mp = SpaceCatalog.moonPos(p, pp, mn, space.timeSec)
                val mpt = SpaceCatalog.project(V3(mp.x, mp.y + mn.size + 0.5f, mp.z), vp, w, h)
                if (!mpt.visible || mpt.behind) continue
                val mx = mpt.x.coerceIn(36f * u, w - 36f * u)
                val my = mpt.y.coerceIn(72f * u, h - 148f * u)
                val mLbl = "${mn.icon} ${if (gu) mn.labelGu else mn.labelEn}"
                val mw = measure(mLbl, 8.8f * u, true) + 12f * u
                val mpill = RectF(mx - mw / 2f, my - 10f * u, mx + mw / 2f, my + 10f * u)
                if (adRect != null && RectF.intersects(adRect, mpill)) continue
                fillRR(c, mpill, 10f * u, 0xCC0A1124.toInt())
                strokeRR(c, mpill, 10f * u, mn.color or (0xFF shl 24), 1.1f * u)
                textC(c, mLbl, mpill.centerX(), mpill.centerY(), 8.8f * u, SpaceColors.TEXT, true)
                addHit(mpill) {
                    spaceEnterPlanet(p.id) { activateLandmark(p, mn.role) }
                }
            }
        }
    }

    // Sun marker
    val sunPt = SpaceCatalog.project(V3(0f, SpaceCatalog.SUN_RADIUS + 2.4f, 0f), vp, w, h)
    if (sunPt.visible && !sunPt.behind) {
        val sx = sunPt.x.coerceIn(32f * u, w - 32f * u)
        val sy = sunPt.y.coerceIn(66f * u, h - 140f * u)
        val sr = RectF(sx - 44f * u, sy - 11f * u, sx + 44f * u, sy + 11f * u)
        fillRR(c, sr, 11f * u, al(0xFF3A1A00.toInt(), 0.72f))
        strokeRR(c, sr, 11f * u, al(SpaceColors.GOLD, 0.7f), 1f * u)
        textC(c, tr("☀ SORA SUN", "☀ સૂર્ય"), sr.centerX(), sr.centerY(), 9.2f * u, SpaceColors.GOLD, true)
    }

    // Top cockpit bar: Back, Search, Wallet
    val back = RectF(pad, pad, pad + 42f * u, pad + 42f * u)
    fillRR(c, back, 14f * u, SpaceColors.CARD)
    strokeRR(c, back, 14f * u, SpaceColors.BORDER, 1.2f * u)
    textC(c, "‹", back.centerX(), back.centerY() - 2f * u, 28f * u, SpaceColors.TEXT, true)
    addHit(back) { spaceBack() }

    val searchR = RectF(back.right + 8f * u, pad, back.right + 148f * u, pad + 42f * u)
    fillRR(c, searchR, 14f * u, SpaceColors.CARD)
    strokeRR(c, searchR, 14f * u, al(SpaceColors.CYAN, 0.7f), 1.3f * u)
    textC(c, tr("🔍 Search planet", "🔍 ગ્રહ શોધો"), searchR.centerX(), searchR.centerY(), fit(tr("🔍 Search planet", "🔍 ગ્રહ શોધો"), 12f * u, searchR.width() - 12f * u, true), SpaceColors.CYAN, true)
    addHit(searchR) { space.searchOpen = true }

    drawWalletAt(c, w - pad, pad + 21f * u)

    // Friends Fleet Control Strip (when inside a Friends Room lobby!)
    var nextTop = back.bottom + 8f * u
    if (inRoom) {
        val fCard = RectF(pad, nextTop, w - pad, nextTop + 44f * u)
        fillRR(c, fCard, 14f * u, 0xE60B1A34.toInt())
        strokeRR(c, fCard, 14f * u, SpaceColors.GOLD, 1.4f * u)
        val gn = ROOM_GAMES.firstOrNull { it.first == room.game }?.second ?: room.game
        val roleLbl = if (room.role == 1) "👑" else "🚀"
        textL(c, "$roleLbl ${room.players.count { it.connected }} · $gn", fCard.left + 10f * u, fCard.centerY(), fit("$roleLbl 8 · $gn", 11f * u, fCard.width() - 170f * u, true), SpaceColors.GOLD, true)
        if (room.role == 1) {
            val bSw = RectF(fCard.right - 156f * u, fCard.centerY() - 14f * u, fCard.right - 88f * u, fCard.centerY() + 14f * u)
            val bGo = RectF(fCard.right - 82f * u, fCard.centerY() - 14f * u, fCard.right - 8f * u, fCard.centerY() + 14f * u)
            button(c, bSw, tr("Switch", "બદલો"), SpaceColors.BTN_IDLE, SpaceColors.TEXT, true, 10f * u) { roomSwitchGameDialog() }
            button(c, bGo, tr("▶ LAUNCH", "▶ શરૂ"), SpaceColors.EMERALD, 0xFF041C11.toInt(), true, 10f * u) {
                roomSend(org.json.JSONObject().put("t", "fleet_go").put("pl", room.game))
                spaceFleetLaunchTo(room.game)
            }
        } else {
            val bJoin = RectF(fCard.right - 102f * u, fCard.centerY() - 14f * u, fCard.right - 8f * u, fCard.centerY() + 14f * u)
            button(c, bJoin, tr("Board Host", "હોસ્ટ પાસે"), SpaceColors.CYAN, SpaceColors.GOLD_DARK, true, 10f * u) {
                val host = room.fleet[0]
                if (host != null) {
                    space.shipX = host.x + 5.5f; space.shipY = host.y; space.shipZ = host.z + 4.5f
                    space.shipYaw = host.yaw; space.camYaw = host.yaw
                    notice = tr("Docked beside Host Flagship!", "હોસ્ટ ફ્લેગશિપ પાસે જોડાયા!")
                    noticeAt = t
                } else spaceTeleport(room.game)
            }
        }
        nextTop = fCard.bottom + 6f * u
    }

    // Locked target radar strip
    val tgt = SpaceCatalog.byId(space.targetId)
    if (tgt != null) {
        val tp = SpaceCatalog.planetPos(tgt)
        val td = SpaceCatalog.dist(shipPos, tp)
        val card = RectF(pad, nextTop, w - pad, nextTop + 62f * u)
        fillRR(c, card, 16f * u, SpaceColors.CARD)
        strokeRR(c, card, 16f * u, al(tgt.accent or (0xFF shl 24), 0.7f), 1.3f * u)

        circle(c, card.left + 26f * u, card.centerY(), 18f * u, al(tgt.color or (0xFF shl 24), 0.35f))
        textC(c, tgt.icon, card.left + 26f * u, card.centerY(), 20f * u, Color.WHITE)
        val tx = card.left + 50f * u
        textL(c, tgt.name(gu), tx, card.top + 19f * u, 13.5f * u, SpaceColors.TEXT, true)
        val sub = "${tgt.loadTier} · ${tr("Orbit", "કક્ષા")} ${String.format(java.util.Locale.US, "%.1f", tgt.periodSec / 3600.0)}${tr("h", " કલાક")} · ${td.toInt()}m"
        textL(c, ellipsize(sub, 9.8f * u, card.width() - 210f * u), tx, card.top + 36f * u, 9.8f * u, SpaceColors.MUTED)
        textL(c, ellipsize(tgt.storageNote(gu), 9.2f * u, card.width() - 210f * u), tx, card.top + 50f * u, 9.2f * u, SpaceColors.GOLD)

        val bAuto = RectF(card.right - 148f * u, card.centerY() - 17f * u, card.right - 80f * u, card.centerY() + 17f * u)
        val bWarp = RectF(card.right - 74f * u, card.centerY() - 17f * u, card.right - 8f * u, card.centerY() + 17f * u)
        button(c, bAuto, if (space.autopilot) tr("STOP", "થોભો") else tr("FLY", "ઉડો"), if (space.autopilot) SpaceColors.CORAL else al(SpaceColors.CYAN, 0.22f), if (space.autopilot) Color.WHITE else SpaceColors.CYAN, true, 10.5f * u) {
            space.autopilot = !space.autopilot
            if (space.autopilot) space.cruise = false
        }
        button(c, bWarp, tr("⚡ WARP", "⚡ જાવ"), SpaceColors.GOLD, SpaceColors.GOLD_DARK, true, 10.5f * u) {
            spaceTeleport(tgt.id)
        }
    }

    // Approach button when near any planet!
    val closePair = nearest?.takeIf { it.second <= it.first.enterRadius() + 5.5f }
    if (closePair != null) {
        val cp = closePair.first
        val ew = min(w - 40f * u, 260f * u)
        val enterR = RectF(w / 2f - ew / 2f, h - 186f * u, w / 2f + ew / 2f, h - 138f * u)
        fillRR(c, RectF(enterR.left - 3f * u, enterR.top - 3f * u, enterR.right + 3f * u, enterR.bottom + 3f * u), 22f * u, al(cp.accent or (0xFF shl 24), 0.35f))
        button(c, enterR, "${cp.icon}  " + tr("ENTER ${cp.name(false).uppercase()}", "${cp.name(true)} માં પ્રવેશ"), SpaceColors.EMERALD, 0xFF041C11.toInt(), true, 13.5f * u) {
            spaceEnterPlanet(cp.id)
        }
    }

    // Sun Shield warning banner
    if (space.shieldPulse > 0.1f) {
        val wr = RectF(w / 2f - 125f * u, h * 0.42f, w / 2f + 125f * u, h * 0.42f + 34f * u)
        fillRR(c, wr, 17f * u, al(0xFF9E1F2A.toInt(), space.shieldPulse * 0.9f))
        textC(c, tr("⚠ SOLAR SHIELD ACTIVE", "⚠ સૂર્ય રક્ષા કવચ સક્રિય"), wr.centerX(), wr.centerY(), 12f * u, Color.WHITE, true)
    }

    // Camera recenter button (for Free Fire / BGMI free look!)
    val camReset = RectF(w - 50f * u, h - 168f * u, w - 12f * u, h - 130f * u)
    fillRR(c, camReset, 19f * u, SpaceColors.CARD)
    strokeRR(c, camReset, 19f * u, SpaceColors.BORDER, 1.2f * u)
    textC(c, "◎", camReset.centerX(), camReset.centerY(), 18f * u, SpaceColors.CYAN, true)
    addHit(camReset) { space.camYaw = space.shipYaw; space.camPitch = space.shipPitch }

    // Left virtual flight joystick indicator
    val jx = 70f * u
    val jy = h - 74f * u
    val jr = 46f * u
    circle(c, jx, jy, jr, al(0xFF0C152B.toInt(), 0.52f))
    strokeP.color = al(SpaceColors.CYAN, 0.42f)
    strokeP.strokeWidth = 1.6f * u
    c.drawCircle(jx, jy, jr, strokeP)
    val knobX = jx + space.joyX * (jr - 16f * u)
    val knobY = jy + space.joyY * (jr - 16f * u)
    circle(c, knobX, knobY, 18f * u, al(SpaceColors.CYAN, if (space.joyId != -1) 0.85f else 0.48f))
    textC(c, tr("STEER", "દિશા"), jx, jy + jr + 11f * u, 9f * u, SpaceColors.MUTED, true)

    // Right cockpit flight controls
    val cruiseR = RectF(w - 150f * u, h - 120f * u, w - 12f * u, h - 86f * u)
    button(c, cruiseR, if (space.cruise) tr("CRUISE: ON", "ક્રૂઝ: ચાલુ") else tr("CRUISE: OFF", "ક્રૂઝ: બંધ"), if (space.cruise) al(SpaceColors.EMERALD, 0.35f) else SpaceColors.CARD_SOFT, if (space.cruise) SpaceColors.EMERALD else SpaceColors.MUTED, true, 10.5f * u) {
        space.cruise = !space.cruise
        if (space.cruise) space.autopilot = false
    }
    space.brakeRect.set(w - 150f * u, h - 78f * u, w - 84f * u, h - 24f * u)
    fillRR(c, space.brakeRect, 18f * u, if (space.brakeHeld) al(SpaceColors.CORAL, 0.72f) else SpaceColors.CARD)
    strokeRR(c, space.brakeRect, 18f * u, al(SpaceColors.CORAL, 0.75f), 1.4f * u)
    textC(c, tr("BRK", "રોકો"), space.brakeRect.centerX(), space.brakeRect.centerY(), 12f * u, SpaceColors.TEXT, true)

    space.boostRect.set(w - 78f * u, h - 78f * u, w - 12f * u, h - 24f * u)
    fillRR(c, space.boostRect, 18f * u, if (space.boostHeld) SpaceColors.GOLD else al(SpaceColors.GOLD, 0.25f))
    strokeRR(c, space.boostRect, 18f * u, SpaceColors.GOLD, 1.5f * u)
    textC(c, tr("BOOST", "બૂસ્ટ"), space.boostRect.centerX(), space.boostRect.centerY(), 11.5f * u, if (space.boostHeld) SpaceColors.GOLD_DARK else SpaceColors.GOLD, true)

    val sunD = SpaceCatalog.dist(shipPos, V3(0f, 0f, 0f)).toInt()
    val flyingNow = space.cruise || space.boostHeld || abs(space.speed) > 1.8f
    val camHint = if (flyingNow) tr("Drag screen to steer", "સ્ક્રીન ફેરવી દિશા બદલો") else tr("Free look 360°", "360° ફ્રી વ્યૂ")
    textC(c, "${abs(space.speed.toInt())} m/s · ☀ ${sunD}m · $camHint", w * 0.5f, h - 18f * u, 9.2f * u, SpaceColors.MUTED, true)

    if (space.searchOpen) drawPlanetSearchModal(c)
    if (space.panel == "native_ad") drawSpaceNativeAdModal(c)
}

// ============================================================================ Planet Search & Teleport modal

private fun GameView.drawPlanetSearchModal(c: Canvas) {
    val gu = uiPrefs.isGujarati
    hits.clear()
    scrollAreas.clear()
    fillRR(c, RectF(0f, 0f, w, h), 0f, 0xBB040712.toInt())
    addHit(RectF(0f, 0f, w, h)) { space.searchOpen = false }

    val card = RectF(14f * u, 28f * u, w - 14f * u, h - 18f * u)
    fillRR(c, card, 22f * u, 0xFA0C1328.toInt())
    strokeRR(c, card, 22f * u, SpaceColors.CYAN, 1.8f * u)
    addHit(card) { }

    textL(c, tr("Planet Scanner · ${SpaceCatalog.planets.size} Games", "ગ્રહ સ્કેનર · ${SpaceCatalog.planets.size} ગેમ્સ"), card.left + 16f * u, card.top + 26f * u, 16.5f * u, SpaceColors.TEXT, true)
    val closeB = RectF(card.right - 44f * u, card.top + 10f * u, card.right - 10f * u, card.top + 42f * u)
    button(c, closeB, "✕", al(Color.WHITE, 0.12f), SpaceColors.TEXT, true, 16f * u) { space.searchOpen = false }

    // Text input bar
    val qR = RectF(card.left + 14f * u, card.top + 50f * u, card.right - 14f * u, card.top + 88f * u)
    fillRR(c, qR, 14f * u, 0xFF070C1A.toInt())
    strokeRR(c, qR, 14f * u, SpaceColors.BORDER, 1.3f * u)
    val qTxt = if (space.searchQuery.isEmpty()) tr("🔍  Tap to search a planet / game…", "🔍  ગ્રહ કે ગેમનું નામ શોધો…") else "🔍  ${space.searchQuery}"
    textL(c, qTxt, qR.left + 12f * u, qR.centerY(), 12.5f * u, if (space.searchQuery.isEmpty()) SpaceColors.MUTED else SpaceColors.TEXT, space.searchQuery.isNotEmpty())
    addHit(qR) { openPlanetSearchDialog() }
    if (space.searchQuery.isNotEmpty()) {
        val clr = RectF(qR.right - 36f * u, qR.top + 4f * u, qR.right - 4f * u, qR.bottom - 4f * u)
        button(c, clr, "✕", al(Color.WHITE, 0.1f), SpaceColors.MUTED, true, 12f * u) { space.searchQuery = "" }
    }

    // Category filter chips
    val filters = listOf(
        tr("All", "બધા"), tr("Light", "હળવા"), tr("Board", "બોર્ડ"), tr("Action", "એક્શન"), tr("3D", "3D")
    )
    val fg = 5f * u
    val fw = (card.width() - 28f * u - fg * 4f) / 5f
    val fy = qR.bottom + 8f * u
    for ((i, fName) in filters.withIndex()) {
        val r = RectF(card.left + 14f * u + i * (fw + fg), fy, card.left + 14f * u + i * (fw + fg) + fw, fy + 28f * u)
        val on = space.searchFilter == i
        fillRR(c, r, 14f * u, if (on) SpaceColors.CYAN else al(Color.WHITE, 0.08f))
        textC(c, fName, r.centerX(), r.centerY(), fit(fName, 10.5f * u, fw - 4f * u, true), if (on) 0xFF06101F.toInt() else SpaceColors.MUTED, true)
        addHit(r) { space.searchFilter = i }
    }

    val q = space.searchQuery.trim().lowercase()
    val filtered = SpaceCatalog.planets.filter { p ->
        val matchF = when (space.searchFilter) {
            1 -> p.loadTier == "LIGHT"
            2 -> p.category == "Board" || p.category == "Strategy"
            3 -> p.category == "Action" || p.category == "Arcade"
            4 -> p.category == "3D"
            else -> true
        }
        val matchQ = q.isEmpty() || p.nameEn.lowercase().contains(q) || p.nameGu.lowercase().contains(q) || p.category.lowercase().contains(q) || p.id.lowercase().contains(q)
        matchF && matchQ
    }

    val vp = RectF(card.left, fy + 36f * u, card.right, card.bottom - 10f * u)
    val rowH = 74f * u
    beginScroll(c, "spSearch", vp, max(rowH, filtered.size * rowH + 8f * u))
    var y = vp.top + 4f * u
    val shipPos = space.shipPos()
    if (filtered.isEmpty()) {
        textC(c, tr("No matching planets found", "કોઈ ગ્રહ મળ્યો નથી"), card.centerX(), y + 40f * u, 13f * u, SpaceColors.MUTED)
    }
    for (p in filtered) {
        val r = RectF(card.left + 12f * u, y, card.right - 12f * u, y + rowH - 8f * u)
        fillRR(c, r, 16f * u, 0xFF121C3A.toInt())
        strokeRR(c, r, 16f * u, al(p.color or (0xFF shl 24), 0.65f), 1.2f * u)

        circle(c, r.left + 28f * u, r.centerY(), 20f * u, al(p.color or (0xFF shl 24), 0.3f))
        strokeP.color = p.accent or (0xFF shl 24); strokeP.strokeWidth = 1.6f * u
        c.drawCircle(r.left + 28f * u, r.centerY(), 20f * u, strokeP)
        textC(c, p.icon, r.left + 28f * u, r.centerY(), 21f * u, Color.WHITE)

        val d = SpaceCatalog.dist(shipPos, SpaceCatalog.planetPos(p)).toInt()
        textL(c, ellipsize(p.name(gu), 13.5f * u, r.width() - 180f * u), r.left + 56f * u, r.top + 19f * u, 13.5f * u, SpaceColors.TEXT, true)
        textL(c, "${p.loadTier} · ${p.orbitRadius.toInt()} AU · ${d}m", r.left + 56f * u, r.top + 37f * u, 9.8f * u, SpaceColors.GOLD)
        textL(c, ellipsize(p.storageNote(gu), 9.2f * u, r.width() - 180f * u), r.left + 56f * u, r.top + 52f * u, 9.2f * u, SpaceColors.MUTED)

        val bLock = RectF(r.right - 122f * u, r.centerY() - 16f * u, r.right - 66f * u, r.centerY() + 16f * u)
        val bWarp = RectF(r.right - 60f * u, r.centerY() - 16f * u, r.right - 6f * u, r.centerY() + 16f * u)
        button(c, bLock, tr("FLY", "ઉડો"), al(SpaceColors.CYAN, 0.2f), SpaceColors.CYAN, true, 10.5f * u) {
            space.targetId = p.id
            space.autopilot = true
            space.cruise = false
            space.searchOpen = false
        }
        button(c, bWarp, tr("⚡ GO", "⚡ જાવ"), SpaceColors.GOLD, 0xFF1A1200.toInt(), true, 10.5f * u) {
            spaceTeleport(p.id)
        }
        y += rowH
    }
    endScroll(c)
}

private fun GameView.openPlanetSearchDialog() {
    post {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hint = tr("Type planet / game name...", "ગ્રહ કે ગેમનું નામ લખો...")
            setText(space.searchQuery)
        }
        AlertDialog.Builder(context)
            .setTitle(tr("Search Planet", "ગ્રહ શોધો"))
            .setView(input)
            .setPositiveButton(tr("Search", "શોધો")) { _, _ ->
                space.searchQuery = input.text.toString().trim()
                invalidate()
            }
            .setNeutralButton(tr("Clear", "સાફ કરો")) { _, _ ->
                space.searchQuery = ""
                invalidate()
            }
            .setNegativeButton(tr("Cancel", "રદ કરો"), null)
            .show()
    }
}

// ============================================================================ Planet Interior HUD (360° Living World)

private fun GameView.drawPlanetHud(c: Canvas, p: GamePlanet, vp: FloatArray, dt: Float) {
    val gu = uiPrefs.isGujarati
    val pad = 10f * u
    val landmarks = SpaceScene.landmarks(p)

    // The two ad boards show the native ad on their own screens
    val boards = ArrayList<AdBoard>()
    for (lm in landmarks) {
        if (!lm.id.startsWith("native_ad")) continue
        val pt = SpaceCatalog.project(lm.pos(), vp, w, h)
        if (pt.visible && !pt.behind && pt.x in 0f..w && pt.y in 0f..h) boards.add(AdBoard(if (lm.id == "native_ad_1") 0 else 1, pt.x, pt.y))
    }
    val adRect = spaceBoardAd(boards, pad + 92f * u)

    // Floating labels on the monuments
    var nearLm: PlanetLandmark? = null
    var nearDist = 999f
    for (lm in landmarks) {
        val lp = lm.pos()
        val dChar = hypot(space.charX - lp.x, space.charZ - lp.z)
        if (dChar < nearDist) { nearDist = dChar; nearLm = lm }
        val pt = SpaceCatalog.project(lp, vp, w, h)
        if (!pt.visible || pt.behind) continue

        val sx = pt.x.coerceIn(48f * u, w - 48f * u)
        val sy = pt.y.coerceIn(88f * u, h - 180f * u)
        val title = "${lm.icon} ${lm.label(gu)}"
        val pw = measure(title, 10.5f * u, true) + 18f * u
        val pill = RectF(sx - pw / 2f, sy - 17f * u, sx + pw / 2f, sy + 17f * u)
        if (adRect != null && RectF.intersects(adRect, pill)) continue
        fillRR(c, pill, 17f * u, 0xE00A1328.toInt())
        strokeRR(c, pill, 17f * u, lm.color or (0xFF shl 24), if (dChar < 11f) 2.1f * u else 1.4f * u)
        textC(c, title, pill.centerX(), pill.centerY(), 10.5f * u, SpaceColors.TEXT, true)
        addHit(pill) { activateLandmark(p, lm.id) }
    }

    // Top bar: Return to Orbit + Wallet
    val back = RectF(pad, pad, pad + 88f * u, pad + 38f * u)
    fillRR(c, back, 14f * u, SpaceColors.CARD)
    strokeRR(c, back, 14f * u, SpaceColors.CYAN, 1.2f * u)
    textC(c, tr("🚀 ORBIT", "🚀 અવકાશ"), back.centerX(), back.centerY(), 11.5f * u, SpaceColors.CYAN, true)
    addHit(back) { spaceExitPlanet() }

    drawWalletAt(c, w - pad, pad + 19f * u)

    // Compact planet title pill
    val headW = min(w - 24f * u, 280f * u)
    val head = RectF(w / 2f - headW / 2f, back.bottom + 6f * u, w / 2f + headW / 2f, back.bottom + 46f * u)
    fillRR(c, head, 16f * u, 0xCC091226.toInt())
    strokeRR(c, head, 16f * u, al(p.accent or (0xFF shl 24), 0.72f), 1.2f * u)
    textC(c, "${p.icon}  ${p.name(gu)}", head.centerX(), head.top + 15f * u, fit("${p.icon}  ${p.name(gu)}", 14.5f * u, head.width() - 18f * u, true), SpaceColors.TEXT, true)
    textC(c, tr("Walk with stick · Drag right side to look 360°", "સ્ટિકથી ચાલો · 360° જોવા જમણે ખેંચો"), head.centerX(), head.top + 32f * u, fit("Walk with stick · Drag right side to look 360°", 9.0f * u, head.width() - 16f * u), SpaceColors.MUTED)

    // Proximity interactive prompt when walking close to a monument!
    if (nearLm != null && nearDist < 12f && space.panel == null) {
        val nw = min(w - 130f * u, 210f * u)
        val nRect = RectF(w / 2f - nw / 2f, h - 182f * u, w / 2f + nw / 2f, h - 140f * u)
        fillRR(c, nRect, 20f * u, al(nearLm.color or (0xFF shl 24), 0.92f))
        textC(c, "${nearLm.icon}  " + tr("OPEN ", "ખોલો ") + nearLm.label(gu), nRect.centerX(), nRect.centerY(), fit("${nearLm.icon} OPEN ${nearLm.label(gu)}", 11.5f * u, nRect.width() - 14f * u, true), SpaceColors.GOLD_DARK, true)
        addHit(nRect) { activateLandmark(p, nearLm.id) }
    }

    // Left virtual WALK joystick (third-person exploration!)
    val jx = 58f * u
    val jy = h - 118f * u
    val jr = 40f * u
    circle(c, jx, jy, jr, al(0xFF0C152B.toInt(), 0.52f))
    strokeP.color = al(SpaceColors.EMERALD, 0.5f)
    strokeP.strokeWidth = 1.5f * u
    c.drawCircle(jx, jy, jr, strokeP)
    circle(c, jx + space.joyX * (jr - 14f * u), jy + space.joyY * (jr - 14f * u), 15f * u, al(SpaceColors.EMERALD, if (space.joyId != -1) 0.9f else 0.52f))
    textC(c, tr("WALK", "ચાલો"), jx, jy + jr + 10f * u, 8.5f * u, SpaceColors.MUTED, true)

    // Quick Play Hero button (right of walk stick)
    if (!p.isStation) {
    val playR = RectF(112f * u, h - 114f * u, w - 12f * u, h - 72f * u)
    fillRR(c, RectF(playR.left - 2f * u, playR.top - 2f * u, playR.right + 2f * u, playR.bottom + 2f * u), 20f * u, al(p.accent or (0xFF shl 24), 0.35f))
    button(c, playR, "${p.icon}  " + tr("PLAY ${p.name(false).uppercase()}", "${p.name(true)} રમો"), SpaceColors.GOLD, SpaceColors.GOLD_DARK, true, fit("${p.icon} PLAY ${p.name(false).uppercase()}", 13.5f * u, playR.width() - 16f * u, true)) {
        spaceLaunchFromPlanet(p.id)
    }
    }

    // Bottom compass bar
    val lms = landmarks
    val gap = 2.5f * u
    val cw = (w - 10f * u - gap * (lms.size - 1)) / lms.size
    val cy = h - 58f * u
    for ((i, lm) in lms.withIndex()) {
        val r = RectF(5f * u + i * (cw + gap), cy, 5f * u + i * (cw + gap) + cw, cy + 48f * u)
        val facing = angleDiffDeg(space.planetYaw * 57.29578f, lm.angleDeg) < 17.9f
        fillRR(c, r, 11f * u, if (facing) al(lm.color or (0xFF shl 24), 0.35f) else 0xC80A1124.toInt())
        strokeRR(c, r, 11f * u, if (facing) lm.color or (0xFF shl 24) else SpaceColors.BORDER_SOFT, if (facing) 1.5f * u else 0.9f * u)
        textC(c, lm.icon, r.centerX(), r.top + 17f * u, 13.5f * u, Color.WHITE)
        val shortLbl = when (lm.id) {
            "play" -> tr("Play", "રમો")
            "native_ad_1" -> tr("Ad 1", "એડ 1")
            "native_ad_2" -> tr("Ad 2", "એડ 2")
            "tools" -> tr("Tools", "ટૂલ્સ")
            "shop" -> tr("Shop", "શોપ")
            "rules" -> tr("Rules", "નિયમ")
            "how" -> tr("How", "શીખો")
            "reward_ad" -> tr("Gift", "ઈનામ")
            "reward_gems" -> tr("Gems", "હીરા")
            else -> tr("Daily", "ડેઇલી")
        }
        textC(c, shortLbl, r.centerX(), r.bottom - 9f * u, fit(shortLbl, 7.8f * u, cw - 2f * u, true), if (facing) SpaceColors.TEXT else SpaceColors.MUTED, true)
        addHit(r) {
            space.targetYaw = lm.angleDeg * 0.017453292f
            if (facing || lm.id != "play") activateLandmark(p, lm.id)
        }
    }

    // Active sky monument modal panel
    when (space.panel) {
        "station_offer" -> drawStationOffer(c, dt)
        "rules" -> { drawPlanetInfoPanel(c, p, tr("📜 Rules · ${p.name(gu)}", "📜 નિયમો · ${p.name(gu)}"), p.rules(gu), SpaceColors.EMERALD) }
        "how" -> { drawPlanetInfoPanel(c, p, tr("🎓 How to Play · ${p.name(gu)}", "🎓 કેવી રીતે રમવું · ${p.name(gu)}"), p.how(gu), SpaceColors.CYAN) }
        "tools" -> { drawPlanetToolsPanel(c, p) }
        "daily" -> { drawPlanetDailyPanel(c, p) }
        "native_ad" -> drawSpaceNativeAdModal(c)
    }
}

private fun GameView.activateLandmark(p: GamePlanet, id: String) {
    when (id) {
        "play" -> spaceLaunchFromPlanet(p.id)
        "shop" -> spaceOpenShop(p.id)
        "native_ad_1" -> spaceOpenNativeAd(0)
        "native_ad_2" -> spaceOpenNativeAd(1)
        "reward_ad" -> cmd("request_ad", args("purpose" to coinAdPurpose(space.planetId)))
        "reward_gems" -> cmd("request_ad", args("purpose" to "watch_diamonds"))
        "rules", "how", "tools", "daily" -> space.panel = id
    }
}

/** Video-capable Native Ad card modal (shown when tapping an Ad Planet or in-planet Billboard). */
private fun GameView.drawSpaceNativeAdModal(c: Canvas) {
    hits.clear(); scrollAreas.clear()
    fillRR(c, RectF(0f, 0f, w, h), 0f, 0xCC040712.toInt())
    addHit(RectF(0f, 0f, w, h)) { spaceCloseNativeAd() }
    val card = RectF(16f * u, h * 0.16f, w - 16f * u, h * 0.84f)
    fillRR(c, card, 22f * u, 0xF80D152C.toInt())
    strokeRR(c, card, 22f * u, SpaceColors.GOLD, 1.8f * u)
    addHit(card) { }

    textL(c, tr("📺  Sponsored Showcase", "📺  પ્રાયોજિત જાહેરાત"), card.left + 16f * u, card.top + 26f * u, 16f * u, SpaceColors.GOLD, true)
    val xBtn = RectF(card.right - 44f * u, card.top + 10f * u, card.right - 10f * u, card.top + 42f * u)
    button(c, xBtn, "✕", SpaceColors.BTN_IDLE, SpaceColors.TEXT, true, 16f * u) { spaceCloseNativeAd() }

    // The ad view sits in this space
    val adH = (ads?.nativeDockHeightPx() ?: 0).toFloat().coerceAtLeast(150f * u)
    val slot = RectF(card.left, card.top + 54f * u, card.right, card.top + 54f * u + adH)
    if (ads?.isNativeReady(space.adSlot) == true && !exchangeOpen && !overlayBlocking()) {
        val adW = ads?.nativeDockWidthPx() ?: 0
        ads?.showNativeDock(space.adSlot, ((w - adW) / 2f).toInt(), (slot.top + topInset).toInt(), true)
    } else {
        ads?.hideNativeDock()
        ads?.preloadNative(space.adSlot)
        textC(c, "📺", slot.centerX(), slot.centerY() - 14f * u, 34f * u, SpaceColors.GOLD)
        val msg = tr("No ad right now. Check your internet.", "હમણાં એડ નથી. ઇન્ટરનેટ તપાસો.")
        textC(c, msg, slot.centerX(), slot.centerY() + 26f * u, fit(msg, 12f * u, slot.width() - 20f * u), SpaceColors.MUTED)
    }

    var by = slot.bottom + 18f * u
    button(c, RectF(card.left + 16f * u, by, card.right - 16f * u, by + 48f * u), tr("🎁 Watch Rewarded Ad  (+Coins)", "🎁 રિવોર્ડ એડ જુઓ  (+સિક્કા)"), SpaceColors.EMERALD, 0xFF041C11.toInt(), true, 13.5f * u) {
        spaceCloseNativeAd()
        cmd("request_ad", args("purpose" to coinAdPurpose(space.planetId)))
    }
    by += 58f * u
    button(c, RectF(card.left + 16f * u, by, card.right - 16f * u, by + 42f * u), tr("Continue Exploring", "અન્વેષણ ચાલુ રાખો"), SpaceColors.BTN_IDLE, SpaceColors.TEXT, true, 13f * u) {
        spaceCloseNativeAd()
    }
}

private fun GameView.drawPlanetInfoPanel(c: Canvas, p: GamePlanet, title: String, lines: List<String>, edgeColor: Int) {
    hits.clear(); scrollAreas.clear()
    fillRR(c, RectF(0f, 0f, w, h), 0f, 0xAA040712.toInt())
    addHit(RectF(0f, 0f, w, h)) { space.panel = null }
    val card = RectF(16f * u, h * 0.16f, w - 16f * u, h * 0.84f)
    fillRR(c, card, 22f * u, 0xF80D152C.toInt())
    strokeRR(c, card, 22f * u, edgeColor, 1.8f * u)
    addHit(card) { }

    textC(c, "${p.icon}  $title", card.centerX(), card.top + 28f * u, fit("${p.icon}  $title", 17f * u, card.width() - 32f * u, true), SpaceColors.TEXT, true)
    val vp = RectF(card.left + 12f * u, card.top + 52f * u, card.right - 12f * u, card.bottom - 66f * u)
    val wrapped = lines.flatMapIndexed { i, ln -> wrapSpaceLines("${i + 1}. $ln", 12.8f * u, vp.width() - 16f * u) + listOf("") }
    beginScroll(c, "spInfo_${p.id}_${space.panel}", vp, wrapped.size * 22f * u + 12f * u)
    var y = vp.top + 12f * u
    for (wl in wrapped) {
        if (wl.isNotEmpty()) textL(c, wl, vp.left + 8f * u, y, 12.8f * u, SpaceColors.TEXT)
        y += 22f * u
    }
    endScroll(c)

    val bPlay = RectF(card.left + 16f * u, card.bottom - 54f * u, card.centerX() - 6f * u, card.bottom - 12f * u)
    val bClose = RectF(card.centerX() + 6f * u, card.bottom - 54f * u, card.right - 16f * u, card.bottom - 12f * u)
    button(c, bPlay, tr("▶ Play now", "▶ હમણાં રમો"), SpaceColors.GOLD, 0xFF1A1200.toInt(), true, 13.5f * u) { spaceLaunchFromPlanet(p.id) }
    button(c, bClose, tr("Close", "બંધ કરો"), al(Color.WHITE, 0.12f), SpaceColors.TEXT, true, 13.5f * u) { space.panel = null }
}

private fun GameView.drawPlanetToolsPanel(c: Canvas, p: GamePlanet) {
    hits.clear(); scrollAreas.clear()
    fillRR(c, RectF(0f, 0f, w, h), 0f, 0xAA040712.toInt())
    addHit(RectF(0f, 0f, w, h)) { space.panel = null }
    val card = RectF(16f * u, h * 0.11f, w - 16f * u, h * 0.89f)
    fillRR(c, card, 22f * u, 0xF80D152C.toInt())
    strokeRR(c, card, 22f * u, SpaceColors.CYAN, 1.8f * u)
    addHit(card) { }

    textC(c, tr("⚙ Tools & Time · ${p.name(false)}", "⚙ ટૂલ્સ અને સમય · ${p.name(true)}"), card.centerX(), card.top + 28f * u, fit(tr("⚙ Tools & Time · ${p.name(false)}", "⚙ ટૂલ્સ અને સમય · ${p.name(true)}"), 16.5f * u, card.width() - 32f * u, true), SpaceColors.TEXT, true)
    val vp = RectF(card.left + 12f * u, card.top + 52f * u, card.right - 12f * u, card.bottom - 62f * u)
    val contentH = 548f * u
    beginScroll(c, "spTools_${p.id}", vp, contentH)
    var y = vp.top + 6f * u

    fun sToggle(label: String, on: Boolean, onTap: () -> Unit) {
        val r = RectF(vp.left, y, vp.right, y + 46f * u)
        fillRR(c, r, 14f * u, 0xFF152040.toInt())
        strokeRR(c, r, 14f * u, SpaceColors.BORDER, 1f * u)
        textL(c, label, r.left + 14f * u, r.centerY(), 13f * u, SpaceColors.TEXT, true)
        val sw = RectF(r.right - 56f * u, r.centerY() - 13f * u, r.right - 12f * u, r.centerY() + 13f * u)
        fillRR(c, sw, 13f * u, if (on) SpaceColors.EMERALD else 0xFF334263.toInt())
        circle(c, if (on) sw.right - 13f * u else sw.left + 13f * u, sw.centerY(), 9.5f * u, Color.WHITE)
        addHit(r, onTap)
        y += 54f * u
    }

    // Per-game Time Control / Mode presets right in the planet sky!
    when (p.id) {
        "chess" -> {
            textL(c, tr("TIME CONTROL", "સમય નિયંત્રણ"), vp.left + 4f * u, y + 10f * u, 10.5f * u, SpaceColors.GOLD, true)
            y += 22f * u
            val picks = listOf(0, 1, 3, 5, 6, 7) // Unlimited, 1+0, 3+0, 5+0, 10+0, 10+5
            val cw = (vp.width() - 12f * u) / 3f
            for ((i, idx) in picks.withIndex()) {
                val rr = RectF(vp.left + (i % 3) * (cw + 6f * u), y + (i / 3) * 38f * u, vp.left + (i % 3) * (cw + 6f * u) + cw, y + (i / 3) * 38f * u + 32f * u)
                val on = chs.tc == idx
                button(c, rr, CH_TC[idx].first, if (on) SpaceColors.GOLD else 0xFF152040.toInt(), if (on) 0xFF1A1200.toInt() else SpaceColors.TEXT, true, 10.5f * u) {
                    chs.tc = idx
                }
            }
            y += 84f * u
        }
        in TABLE_IDS -> {
            val modes = TABLE_MODES[p.id] ?: emptyList()
            if (modes.isNotEmpty()) {
                textL(c, tr("GAME MODE", "ગેમ મોડ"), vp.left + 4f * u, y + 10f * u, 10.5f * u, SpaceColors.GOLD, true)
                y += 22f * u
                val cfg = tbl.cfgs.getOrPut(p.id) { TCfg(p.id) }
                val cw = (vp.width() - 6f * u * (modes.size - 1)) / modes.size
                for ((i, pair) in modes.withIndex()) {
                    val rr = RectF(vp.left + i * (cw + 6f * u), y, vp.left + i * (cw + 6f * u) + cw, y + 34f * u)
                    val on = cfg.mode == pair.first
                    button(c, rr, pair.second, if (on) SpaceColors.GOLD else 0xFF152040.toInt(), if (on) 0xFF1A1200.toInt() else SpaceColors.TEXT, true, 11.5f * u) {
                        cfg.mode = pair.first
                    }
                }
                y += 44f * u
            }
        }
        "runner" -> {
            textL(c, tr("RUNNER MODE", "રનર મોડ"), vp.left + 4f * u, y + 10f * u, 10.5f * u, SpaceColors.GOLD, true)
            y += 22f * u
            val picks = listOf("endless" to "Endless", "time" to "Time 90s", "sprint" to "Sprint 1000m")
            val cw = (vp.width() - 12f * u) / 3f
            for ((i, pair) in picks.withIndex()) {
                val rr = RectF(vp.left + i * (cw + 6f * u), y, vp.left + i * (cw + 6f * u) + cw, y + 34f * u)
                val on = rn.mode == pair.first
                button(c, rr, pair.second, if (on) SpaceColors.GOLD else 0xFF152040.toInt(), if (on) 0xFF1A1200.toInt() else SpaceColors.TEXT, true, 10.5f * u) {
                    rn.mode = pair.first
                }
            }
            y += 44f * u
        }
        "gravity" -> {
            textL(c, tr("GRAVITY MODE", "ગ્રેવિટી મોડ"), vp.left + 4f * u, y + 10f * u, 10.5f * u, SpaceColors.GOLD, true)
            y += 22f * u
            val picks = listOf("endless" to "Endless", "time" to "Time 90s", "coin_rush" to "Coin Rush")
            val cw = (vp.width() - 12f * u) / 3f
            for ((i, pair) in picks.withIndex()) {
                val rr = RectF(vp.left + i * (cw + 6f * u), y, vp.left + i * (cw + 6f * u) + cw, y + 34f * u)
                val on = gf.mode == pair.first
                button(c, rr, pair.second, if (on) SpaceColors.GOLD else 0xFF152040.toInt(), if (on) 0xFF1A1200.toInt() else SpaceColors.TEXT, true, 10.5f * u) {
                    gf.mode = pair.first
                }
            }
            y += 44f * u
        }
    }

    val s = prof.getJSONObject("settings")
    sToggle(tr("Sound Effects", "અવાજ ઇફેક્ટ્સ"), prof.optBoolean("soundEnabled", true)) {
        patch("soundEnabled", !prof.optBoolean("soundEnabled", true))
    }
    sToggle(tr("Music (beat)", "Music (તાલ)"), uiPrefs.musicOn) {
        uiPrefs.musicOn = !uiPrefs.musicOn
    }
    sToggle(tr("Song (tune)", "Song (ધૂન)"), uiPrefs.songOn) {
        uiPrefs.songOn = !uiPrefs.songOn
    }
    sToggle(tr("Haptic Feedback", "વાઇબ્રેશન"), s.optBoolean("hapticsEnabled", true)) {
        patch("hapticsEnabled", !s.optBoolean("hapticsEnabled", true))
    }
    sToggle(tr("Reduced Motion", "ઓછું એનિમેશન"), s.optBoolean("reducedMotion", false)) {
        patch("reducedMotion", !s.optBoolean("reducedMotion", false))
    }
    sToggle(tr("Language: Gujarati (ગુજરાતી)", "ભાષા: ગુજરાતી (Gujarati)"), uiPrefs.isGujarati) {
        uiPrefs.isGujarati = !uiPrefs.isGujarati
        syncRunnerLang()
    }

    // 3D Graphics quality
    val qNames = listOf(tr("Low", "ઓછી"), tr("Balanced", "સંતુલિત"), tr("High", "ઊંચી"))
    val qr = RectF(vp.left, y, vp.right, y + 46f * u)
    fillRR(c, qr, 14f * u, 0xFF152040.toInt())
    strokeRR(c, qr, 14f * u, SpaceColors.BORDER, 1f * u)
    textL(c, tr("3D Space Quality", "3D અવકાશ ક્વોલિટી"), qr.left + 14f * u, qr.centerY(), 13f * u, SpaceColors.TEXT, true)
    textR(c, "${qNames[uiPrefs.spaceQuality]}  ›", qr.right - 14f * u, qr.centerY(), 12.5f * u, SpaceColors.CYAN, true)
    addHit(qr) { uiPrefs.spaceQuality = (uiPrefs.spaceQuality + 1) % 3 }
    y += 54f * u

    val shopR = RectF(vp.left, y, vp.right, y + 42f * u)
    button(c, shopR, tr("🏢 Open Office Shop & Skins", "🏢 ઓફિસ શોપ અને સ્કિન ખોલો"), al(SpaceColors.GOLD, 0.22f), SpaceColors.GOLD, true, 12.5f * u) {
        spaceOpenShop(p.id)
    }

    endScroll(c)

    val close = RectF(card.left + 18f * u, card.bottom - 52f * u, card.right - 18f * u, card.bottom - 12f * u)
    button(c, close, tr("Done", "પૂર્ણ"), SpaceColors.CYAN, 0xFF06101F.toInt(), true, 14f * u) { space.panel = null }
}

private fun GameView.drawPlanetDailyPanel(c: Canvas, p: GamePlanet) {
    hits.clear(); scrollAreas.clear()
    fillRR(c, RectF(0f, 0f, w, h), 0f, 0xAA040712.toInt())
    addHit(RectF(0f, 0f, w, h)) { space.panel = null }
    val card = RectF(16f * u, h * 0.20f, w - 16f * u, h * 0.80f)
    fillRR(c, card, 22f * u, 0xF80D152C.toInt())
    strokeRR(c, card, 22f * u, SpaceColors.VIOLET, 1.8f * u)
    addHit(card) { }

    textC(c, tr("🏆 Daily & Info · ${p.name(false)}", "🏆 ડેઇલી અને માહિતી · ${p.name(true)}"), card.centerX(), card.top + 30f * u, fit(tr("🏆 Daily & Info · ${p.name(false)}", "🏆 ડેઇલી અને માહિતી · ${p.name(true)}"), 17f * u, card.width() - 28f * u, true), SpaceColors.TEXT, true)

    var y = card.top + 64f * u
    val info = listOf(
        tr("Category: ${p.category}", "પ્રકાર: ${p.category}"),
        tr("Orbit Distance: ${p.orbitRadius.toInt()} AU (Load: ${p.loadTier})", "કક્ષાનું અંતર: ${p.orbitRadius.toInt()} AU (લોડ: ${p.loadTier})"),
        p.storageNote(uiPrefs.isGujarati),
        planetStatLine(p.id),
    )
    for (line in info) {
        val row = RectF(card.left + 16f * u, y, card.right - 16f * u, y + 36f * u)
        fillRR(c, row, 12f * u, 0xFF152040.toInt())
        textC(c, line, row.centerX(), row.centerY(), fit(line, 12f * u, row.width() - 16f * u, true), SpaceColors.TEXT, true)
        y += 44f * u
    }

    y += 10f * u
    button(c, RectF(card.left + 16f * u, y, card.right - 16f * u, y + 46f * u), tr("🎯 Play Daily Challenge", "🎯 ડેઇલી ચેલેન્જ રમો"), SpaceColors.GOLD, 0xFF1A1200.toInt(), true, 14f * u) {
        spaceLaunchFromPlanet(p.id, forceDaily = true)
    }
    y += 54f * u
    button(c, RectF(card.left + 16f * u, y, card.right - 16f * u, y + 42f * u), tr("👥 Play with Friends (Wi-Fi Room)", "👥 મિત્રો સાથે રમો (Wi-Fi રૂમ)"), al(SpaceColors.CYAN, 0.2f), SpaceColors.CYAN, true, 13f * u) {
        returnToSpace = p.id
        space.panel = null
        roomOpen()
    }
    y += 50f * u
    button(c, RectF(card.left + 16f * u, y, card.right - 16f * u, y + 40f * u), tr("Close", "બંધ કરો"), al(Color.WHITE, 0.1f), SpaceColors.MUTED, true, 13f * u) {
        space.panel = null
    }
}

private fun GameView.planetStatLine(id: String): String {
    val x = game.state.optJSONObject("x")
    return when (id) {
        "block" -> tr("Best Zen: ${fmt(prof.getLong("bestZenScore"))}", "શ્રેષ્ઠ ઝેન સ્કોર: ${fmt(prof.getLong("bestZenScore"))}")
        "2048" -> tr("Best 2048: ${fmt(game.state.optJSONObject("g2048")?.optLong("best") ?: 0L)}", "શ્રેષ્ઠ 2048: ${fmt(game.state.optJSONObject("g2048")?.optLong("best") ?: 0L)}")
        "nm" -> tr("Best Tile: ${game.state.optJSONObject("nm")?.optString("bestMaxLabel")?.ifEmpty { "0" } ?: "0"}", "શ્રેષ્ઠ ટાઇલ: ${game.state.optJSONObject("nm")?.optString("bestMaxLabel")?.ifEmpty { "0" } ?: "0"}")
        "bottle" -> {
            val b = x?.optJSONObject("bsave")
            tr("Best: ${fmt(b?.optLong("best_score") ?: 0L)} · Runs: ${b?.optInt("runs") ?: 0}", "શ્રેષ્ઠ: ${fmt(b?.optLong("best_score") ?: 0L)} · રન: ${b?.optInt("runs") ?: 0}")
        }
        "gravity" -> {
            val g = x?.optJSONObject("gsave")
            tr("Best: ${fmt(g?.optLong("best_dist") ?: 0L)}m · Runs: ${g?.optInt("runs") ?: 0}", "શ્રેષ્ઠ: ${fmt(g?.optLong("best_dist") ?: 0L)}m · રન: ${g?.optInt("runs") ?: 0}")
        }
        in TABLE_IDS -> {
            val s = tbStats(id)
            tr("Played: ${s[0]} · Won: ${s[1]}", "રમ્યા: ${s[0]} · જીત્યા: ${s[1]}")
        }
        else -> tr("Missions & daily rewards active!", "મિશન અને ડેઇલી ઇનામ ઉપલબ્ધ છે!")
    }
}

private fun angleDiffDeg(a: Float, b: Float): Float {
    var d = (a - b) % 360f
    if (d > 180f) d -= 360f
    if (d < -180f) d += 360f
    return abs(d)
}

// ============================================================================ Multi-touch input handler

fun GameView.spaceTouch(e: MotionEvent): Boolean {
    val s = space
    if (e.y > h && e.actionMasked == MotionEvent.ACTION_DOWN) return true
    s.touching = e.actionMasked != MotionEvent.ACTION_UP && e.actionMasked != MotionEvent.ACTION_CANCEL
    if (e.actionMasked == MotionEvent.ACTION_DOWN) {
        s.stillSince = 0L // the ad stops taking clicks while the player is busy
        invalidate()
    }

    // If a modal overlay (search / info / tools / daily) is open, let GameView handle taps & scrolls normally!
    if (s.searchOpen || s.panel != null || exchangeOpen || overlayBlocking()) {
        // drop every held control, otherwise the finger-up is never seen and the stick stays stuck
        s.joyId = -1; s.joyX = 0f; s.joyY = 0f; s.lookId = -1
        s.boostHeld = false; s.brakeHeld = false; s.boostId = -1; s.brakeId = -1
        return false
    }

    val act = e.actionMasked
    val idx = e.actionIndex
    val pid = e.getPointerId(idx)
    val x = e.getX(idx)
    val y = e.getY(idx)

    if (s.planetId != null) {
        // Inside planet: left joystick walks character, right/open drag freely rotates 3rd-person camera 360°
        when (act) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (hits.any { it.r.contains(x, y) } && act == MotionEvent.ACTION_DOWN) {
                    s.lookId = pid; s.lookLastX = x; s.lookLastY = y; s.lookMoved = false
                    return true
                }
                if (x < w * 0.42f && y > h * 0.56f && s.joyId == -1) {
                    s.joyId = pid; s.joyCx = 58f * u; s.joyCy = h - 118f * u
                    updateJoy(x, y)
                } else if (s.lookId == -1) {
                    s.lookId = pid; s.lookLastX = x; s.lookLastY = y; s.lookMoved = false
                    s.targetYaw = null; s.planetVelYaw = 0f
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val id = e.getPointerId(i)
                    val px = e.getX(i); val py = e.getY(i)
                    if (id == s.joyId) {
                        updateJoy(px, py)
                    } else if (id == s.lookId) {
                        val dx = px - s.lookLastX; val dy = py - s.lookLastY
                        if (hypot(dx, dy) > 8f * u) s.lookMoved = true
                        if (s.lookMoved) {
                            val yawDelta = -dx * 0.0056f
                            s.planetYaw += yawDelta
                            s.planetVelYaw = yawDelta * 30f
                            s.planetPitch = (s.planetPitch + dy * 0.0032f).coerceIn(-0.06f, 0.60f)
                        }
                        s.lookLastX = px; s.lookLastY = py
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (pid == s.joyId) { s.joyId = -1; s.joyX = 0f; s.joyY = 0f }
                if (pid == s.lookId) {
                    if (!s.lookMoved && act != MotionEvent.ACTION_CANCEL && t >= s.lastTapBlockAt) {
                        spaceDispatchTap(x, y)
                    }
                    s.lookId = -1
                }
            }
        }
        invalidate()
        return true
    }

    // ---- Solar System flight multi-touch (independent Free Fire / BGMI free look!) ----
    when (act) {
        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
            if (hits.any { it.r.contains(x, y) } && act == MotionEvent.ACTION_DOWN && !s.boostRect.contains(x, y) && !s.brakeRect.contains(x, y)) {
                s.lookId = pid; s.lookLastX = x; s.lookLastY = y; s.lookMoved = false
                return true
            }
            when {
                s.boostRect.contains(x, y) -> { s.boostHeld = true; s.boostId = pid; s.autopilot = false }
                s.brakeRect.contains(x, y) -> { s.brakeHeld = true; s.brakeId = pid; s.autopilot = false; s.cruise = false }
                x < w * 0.48f && y > h * 0.45f && s.joyId == -1 -> {
                    s.joyId = pid; s.joyCx = 70f * u; s.joyCy = h - 74f * u
                    s.autopilot = false
                    updateJoy(x, y)
                }
                s.lookId == -1 -> {
                    s.lookId = pid; s.lookLastX = x; s.lookLastY = y; s.lookMoved = false
                }
            }
        }
        MotionEvent.ACTION_MOVE -> {
            for (i in 0 until e.pointerCount) {
                val id = e.getPointerId(i)
                val px = e.getX(i); val py = e.getY(i)
                if (id == s.joyId) {
                    updateJoy(px, py)
                } else if (id == s.lookId) {
                    val dx = px - s.lookLastX; val dy = py - s.lookLastY
                    if (hypot(dx, dy) > 8f * u) s.lookMoved = true
                    if (s.lookMoved) {
                        s.camYaw -= dx * 0.0052f
                        s.camPitch = (s.camPitch - dy * 0.0036f).coerceIn(-0.92f, 0.92f)
                    }
                    s.lookLastX = px; s.lookLastY = py
                }
            }
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
            if (pid == s.joyId) { s.joyId = -1; s.joyX = 0f; s.joyY = 0f }
            if (pid == s.lookId) {
                if (!s.lookMoved && act != MotionEvent.ACTION_CANCEL && t >= s.lastTapBlockAt) {
                    spaceDispatchTap(x, y)
                }
                s.lookId = -1
            }
            val all = act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL
            if (pid == s.boostId || all) { s.boostHeld = false; s.boostId = -1 }
            if (pid == s.brakeId || all) { s.brakeHeld = false; s.brakeId = -1 }
        }
    }
    invalidate()
    return true
}

private fun GameView.updateJoy(x: Float, y: Float) {
    val maxR = 42f * u
    val dx = x - space.joyCx
    val dy = y - space.joyCy
    val d = hypot(dx, dy).coerceAtLeast(0.001f)
    val k = min(1f, d / maxR)
    space.joyX = (dx / d) * k
    space.joyY = (dy / d) * k
}

private fun GameView.spaceDispatchTap(x: Float, y: Float) {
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
