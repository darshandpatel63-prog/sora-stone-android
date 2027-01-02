package com.sorastone.game

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Sky/world landmark anchor inside a planet's living atmosphere. */
class PlanetLandmark(
    val id: String, // play | tools | shop | rules | how | daily
    val angleDeg: Float,
    val dist: Float,
    val height: Float,
    val color: Int,
    val icon: String,
    val labelEn: String,
    val labelGu: String,
) {
    fun pos(): V3 {
        val a = angleDeg * 0.017453292f
        return V3(sin(a) * dist, height, -cos(a) * dist)
    }
    fun label(gu: Boolean): String = if (gu) labelGu else labelEn
}

/**
 * Pure Kotlin 3D scene builder for both:
 * 1) The Sora Stone Solar System (Sun, barrier, tilted non-aligned orbits, 13 planets, moons, ship)
 * 2) Each planet's living 3D interior atmosphere (game-themed ground + 360° sky monuments)
 */
object SpaceScene {
    private val GAME_LANDMARKS: List<PlanetLandmark> = listOf(
        PlanetLandmark("play", 0f, 24f, 6.2f, 0xFFD166, "▶", "PLAY GAME", "ગેમ શરૂ કરો"),
        PlanetLandmark("native_ad_1", 36f, 25f, 6.6f, 0xFFB830, "📺", "AD BOARD 1", "જાહેરાત બોર્ડ 1"),
        PlanetLandmark("tools", 72f, 23f, 8.8f, 0x56DCFF, "⚙", "TOOLS & TIME", "ટૂલ્સ અને સમય"),
        PlanetLandmark("shop", 108f, 28f, 11.2f, 0xFF9F43, "🏢", "OFFICE SHOP", "ઓફિસ શોપ"),
        PlanetLandmark("rules", 144f, 23f, 7.6f, 0x39E09B, "📜", "RULES", "નિયમો"),
        PlanetLandmark("how", 180f, 23f, 7.6f, 0x62EFFF, "🎓", "HOW TO PLAY", "કેવી રીતે રમવું"),
        PlanetLandmark("reward_ad", 216f, 22f, 6.4f, 0x39E09B, "🎁", "COINS PILLAR", "સિક્કા પિલર"),
        PlanetLandmark("daily", 252f, 24f, 8.0f, 0xAE7BFF, "🏆", "DAILY & STATS", "ડેઇલી અને સ્ટેટ્સ"),
        PlanetLandmark("reward_gems", 288f, 22f, 6.4f, 0x56DCFF, "💎", "GEM PILLAR", "ડાયમંડ પિલર"),
        PlanetLandmark("native_ad_2", 324f, 25f, 6.6f, 0x56DCFF, "📺", "AD BOARD 2", "જાહેરાત બોર્ડ 2"),
    )

    private val STATION_LANDMARKS: List<PlanetLandmark> = listOf(
        PlanetLandmark("native_ad_1", 330f, 20f, 6.6f, 0xFFB830, "📺", "AD BOARD 1", "જાહેરાત બોર્ડ 1"),
        PlanetLandmark("native_ad_2", 30f, 20f, 6.6f, 0x56DCFF, "📺", "AD BOARD 2", "જાહેરાત બોર્ડ 2"),
        PlanetLandmark("reward_ad", 100f, 20f, 6.4f, 0x39E09B, "🎁", "COINS PILLAR", "સિક્કા પિલર"),
        PlanetLandmark("reward_gems", 260f, 20f, 6.4f, 0x56DCFF, "💎", "GEM PILLAR", "ડાયમંડ પિલર"),
    )

    /** Monuments on one planet: at least two ad boards and two reward pillars everywhere. */
    fun landmarks(planet: GamePlanet): List<PlanetLandmark> = if (planet.isStation) STATION_LANDMARKS else GAME_LANDMARKS

    private class DrawList {
        val solid = ArrayList<R3Draw>(320)
        val glass = ArrayList<R3Draw>(110)
        fun add(mesh: String, m: FloatArray, color: Int, emis: Float = 0f, alpha: Float = 1f) {
            (if (alpha < 1f) glass else solid).add(R3Draw(mesh, m, color, alpha, emis))
        }
    }

    private fun trs(x: Float, y: Float, z: Float, rx: Float = 0f, ry: Float = 0f, rz: Float = 0f, sx: Float = 1f, sy: Float = sx, sz: Float = sx): FloatArray {
        var m = M4.translate(x, y, z)
        if (ry != 0f) m = M4.mul(m, M4.rotY(ry))
        if (rx != 0f) m = M4.mul(m, M4.rotX(rx))
        if (rz != 0f) m = M4.mul(m, M4.rotZ(rz))
        if (sx != 1f || sy != 1f || sz != 1f) m = M4.mul(m, M4.scale(sx, sy, sz))
        return m
    }

    private fun spHash(i: Int, k: Int): Float {
        var h = i * 374761393 + k * 668265263
        h = (h xor (h shr 13)) * 1274126177
        return ((h xor (h shr 16)) and 0x7fffffff) / 2147483647f
    }

    private fun addStarDome(d: DrawList, cx: Float, cy: Float, cz: Float, count: Int, minR: Float, maxR: Float) {
        for (i in 0 until count) {
            val u1 = spHash(i, 1) * 6.2831855f
            val u2 = spHash(i, 2) * 2f - 1f
            val rad = minR + spHash(i, 3) * (maxR - minR)
            val root = sqrt(max(0f, 1f - u2 * u2))
            val x = cx + cos(u1) * root * rad
            val y = cy + u2 * rad
            val z = cz + sin(u1) * root * rad
            val sz = 0.35f + spHash(i, 4) * 0.65f
            val col = when (i % 6) {
                0 -> 0xB8E6FF
                1 -> 0xFFE9A8
                2 -> 0xE6C2FF
                else -> 0xFFFFFF
            }
            d.add("box", trs(x, y, z, sz * 2f, sz * 3f, 0f, sz), col, emis = 1f)
        }
    }

    private fun addExplorerCharacter(d: DrawList, x: Float, z: Float, yaw: Float, walkPhase: Float, moving: Boolean) {
        val base = M4.mul(M4.translate(x, 0.04f, z), M4.rotY(yaw))
        val swing = if (moving) sin(walkPhase * 9f) * 0.55f else 0f
        val bob = if (moving) kotlin.math.abs(sin(walkPhase * 9f)) * 0.08f else sin(walkPhase * 2f) * 0.025f
        val suit = 0x56DCFF
        val dark = 0x1A2540
        val skin = 0xF1C29B
        val accent = 0xFFCA4B

        // Legs (thigh + shin feel)
        for (side in -1..1 step 2) {
            val legA = if (side < 0) swing else -swing
            var lm = M4.mul(base, M4.translate(side * 0.16f, 0.88f + bob, 0f))
            lm = M4.mul(lm, M4.rotX(legA))
            d.add("box", M4.mul(lm, M4.mul(M4.translate(0f, -0.44f, 0f), M4.scale(0.18f, 0.84f, 0.2f))), dark, emis = 0.08f)
            d.add("box", M4.mul(lm, M4.mul(M4.translate(0f, -0.84f, 0.05f), M4.scale(0.2f, 0.14f, 0.34f))), accent, emis = 0.14f)
        }
        // Torso + jetpack
        d.add("box", M4.mul(base, M4.mul(M4.translate(0f, 1.24f + bob, 0f), M4.scale(0.56f, 0.68f, 0.34f))), suit, emis = 0.22f)
        d.add("box", M4.mul(base, M4.mul(M4.translate(0f, 1.28f + bob, -0.22f), M4.scale(0.36f, 0.44f, 0.16f))), dark, emis = 0.12f)
        // Arms
        for (side in -1..1 step 2) {
            val armA = if (side < 0) -swing * 0.8f else swing * 0.8f
            var am = M4.mul(base, M4.translate(side * 0.38f, 1.5f + bob, 0f))
            am = M4.mul(am, M4.rotX(armA))
            d.add("box", M4.mul(am, M4.mul(M4.translate(0f, -0.32f, 0f), M4.scale(0.16f, 0.62f, 0.16f))), 0xDCE6F5, emis = 0.1f)
            d.add("ball", M4.mul(am, M4.mul(M4.translate(0f, -0.66f, 0f), M4.scale(0.16f, 0.16f, 0.16f))), skin, emis = 0.05f)
        }
        // Neck + head + visor
        d.add("ball", M4.mul(base, M4.mul(M4.translate(0f, 1.78f + bob, 0f), M4.scale(0.42f, 0.46f, 0.42f))), skin, emis = 0.08f)
        d.add("box", M4.mul(base, M4.mul(M4.translate(0f, 1.84f + bob, 0.17f), M4.scale(0.34f, 0.14f, 0.1f))), 0x0C1A36, emis = 0.5f)
        // Helmet / hair cap
        d.add("ball", M4.mul(base, M4.mul(M4.translate(0f, 1.92f + bob, -0.02f), M4.scale(0.46f, 0.28f, 0.46f))), 0x1E2F5A, emis = 0.15f)
    }

    /**
     * Builds the full 3D Solar System frame with Free Fire / BGMI-style independent camera orbit.
     * Supports Host Flagship, Friends Fleet ships, and holographic Ad Planets!
     */
    fun buildSolarSystem(
        shipPos: V3,
        shipYaw: Float,
        shipPitch: Float,
        shipRoll: Float,
        camYaw: Float,
        camPitch: Float,
        speed: Float,
        boosting: Boolean,
        targetId: String?,
        timeSec: Float,
        aspect: Float,
        quality: Int,
        shieldPulse: Float,
        isHostFlagship: Boolean = false,
        fleet: Collection<FleetShip> = emptyList(),
    ): Pair<R3Frame, FloatArray> {
        val d = DrawList()

        // Completely independent 360° Free Fire / BGMI-style orbit camera around ship!
        val cPitch = camPitch.coerceIn(-0.95f, 0.95f)
        val ccp = cos(cPitch)
        val cfx = -sin(camYaw) * ccp
        val cfy = sin(cPitch)
        val cfz = -cos(camYaw) * ccp
        val baseDist = if (isHostFlagship) 15.5f else 9.2f
        val chaseDist = if (boosting) baseDist + 2.2f else baseDist
        val ex = shipPos.x - cfx * chaseDist
        val ey = shipPos.y - cfy * chaseDist + (if (isHostFlagship) 3.8f else 2.5f)
        val ez = shipPos.z - cfz * chaseDist
        val lx = shipPos.x + cfx * 10f
        val ly = shipPos.y + cfy * 10f + 0.5f
        val lz = shipPos.z + cfz * 10f

        val fov = if (boosting) 70f else 60f
        val proj = M4.perspective(fov, max(0.45f, aspect), 0.35f, 460f)
        val view = M4.lookAt(ex, ey, ez, lx, ly, lz)
        val vp = M4.mul(proj, view)

        // Deep space stars surrounding the system
        val starCount = intArrayOf(75, 130, 190)[quality.coerceIn(0, 2)]
        addStarDome(d, shipPos.x * 0.25f, shipPos.y * 0.25f, shipPos.z * 0.25f, starCount, 185f, 290f)

        // Central Sun with layered pulsing corona + exclusion barrier ring
        val pulse = 1f + 0.04f * sin(timeSec * 2.4f)
        d.add("sp_sun", trs(0f, 0f, 0f, 0f, timeSec * 0.12f, 0f, SpaceCatalog.SUN_RADIUS * 2f), 0xFFB830, emis = 1f)
        d.add("sp_sun", trs(0f, 0f, 0f, 0f, -timeSec * 0.18f, 0.3f, SpaceCatalog.SUN_RADIUS * 2.38f * pulse), 0xFF7B1F, emis = 1f, alpha = 0.26f)
        d.add("sp_sun", trs(0f, 0f, 0f, 0.2f, timeSec * 0.09f, 0f, SpaceCatalog.SUN_RADIUS * 2.95f * pulse), 0xFFE38A, emis = 1f, alpha = 0.12f)
        val barrierCol = if (shieldPulse > 0.05f) 0xFF3E4D else 0xFFAA44
        val barrierAlpha = 0.20f + 0.45f * shieldPulse
        d.add("sp_orbit", trs(0f, 0f, 0f, 0f, 0f, 0f, SpaceCatalog.SUN_SAFE_RADIUS), barrierCol, emis = 1f, alpha = barrierAlpha)
        d.add("sp_orbit", trs(0f, 0f, 0f, 0.45f, 0.7f, 0f, SpaceCatalog.SUN_SAFE_RADIUS), barrierCol, emis = 1f, alpha = barrierAlpha * 0.65f)

        // Subtle asteroid belt
        val beltCount = intArrayOf(18, 34, 52)[quality.coerceIn(0, 2)]
        for (i in 0 until beltCount) {
            val a = i * 6.2831855f / beltCount + timeSec * 0.015f
            val r = SpaceCatalog.beltRadius + (spHash(i, 7) - 0.5f) * 2f
            val y = (spHash(i, 8) - 0.5f) * 7f
            val s = 0.45f + spHash(i, 9) * 0.85f
            d.add("rock", trs(cos(a) * r, y, sin(a) * r, timeSec * 0.2f + i, a, 0f, s), 0x7A8299, emis = 0.15f)
        }

        // Game planets and ad stations on inclined orbital tracks, game planets with 4 moons
        for (p in SpaceCatalog.all) {
            val inc = p.inclinationDeg * 0.017453292f
            val asc = p.ascNodeDeg * 0.017453292f
            val isTarget = p.id == targetId
            val orbitM = M4.mul(M4.mul(M4.rotY(asc), M4.rotX(inc)), M4.scale(p.orbitRadius, 1f, p.orbitRadius))
            d.add("sp_orbit", orbitM, if (isTarget) 0x56DCFF else p.color, emis = if (isTarget) 1f else 0.75f, alpha = if (isTarget) 0.55f else 0.22f)

            val pp = SpaceCatalog.planetPos(p)
            val spin = timeSec * (0.28f + 0.01f * (100 - p.loadScore) / 20f)
            d.add("sp_planet", trs(pp.x, pp.y, pp.z, 0.18f, spin, 0.08f, p.radius * 2f), p.color, emis = 0.26f)
            d.add("sp_planet", trs(pp.x, pp.y, pp.z, 0f, -spin * 0.4f, 0f, p.radius * 2.38f), p.accent, emis = 0.9f, alpha = if (isTarget) 0.30f else 0.14f)
            if (p.hasRing) {
                d.add("sp_ring", trs(pp.x, pp.y, pp.z, 0.38f, 0.25f, 0.15f, p.radius * 2.15f), p.ringColor, emis = 0.45f, alpha = 0.68f)
            }
            if (isTarget) {
                d.add("sp_ring", trs(pp.x, pp.y, pp.z, timeSec * 1.1f, timeSec * 0.7f, 0f, p.radius * 2.75f), 0x56DCFF, emis = 1f, alpha = 0.62f)
            }
            if (p.isStation) {
                // framed screen above the station, where the board ad appears
                val scY = pp.y + p.radius * 1.95f
                val yaw = atan2(shipPos.x - pp.x, shipPos.z - pp.z)
                d.add("box", trs(pp.x, scY, pp.z, 0f, yaw, 0f, 5.2f, 3.1f, 0.24f), 0x0E162B, emis = 0.25f)
                d.add("box", trs(pp.x, scY, pp.z, 0f, yaw, 0f, 5.5f, 3.4f, 0.14f), p.color, emis = 0.9f, alpha = 0.55f)
            }
            for (mn in p.moons) {
                val mp = SpaceCatalog.moonPos(p, pp, mn, timeSec)
                d.add("sp_planet", trs(mp.x, mp.y, mp.z, 0f, timeSec * 0.8f, 0f, mn.size * 2f), mn.color, emis = 0.55f)
            }
        }

        // Guiding energy line from aircraft toward targeted planet
        val tgt = SpaceCatalog.byId(targetId)
        if (tgt != null) {
            val tp = SpaceCatalog.planetPos(tgt)
            val dx = tp.x - shipPos.x
            val dy = tp.y - shipPos.y
            val dz = tp.z - shipPos.z
            val totalD = sqrt(dx * dx + dy * dy + dz * dz)
            if (totalD > tgt.radius + 3f) {
                val steps = 8
                for (k in 1..steps) {
                    val f = (k * 0.08f + ((timeSec * 0.45f) % 0.08f)).coerceIn(0.05f, 0.92f)
                    d.add("ball", trs(shipPos.x + dx * f, shipPos.y + dy * f, shipPos.z + dz * f, 0f, 0f, 0f, 0.34f), 0x56DCFF, emis = 1f, alpha = 0.65f)
                }
            }
        }

        // Remote Friends Fleet ships (Host = sp_flagship, Guests = sp_ship)
        val fleetCols = intArrayOf(0xFFCA4B, 0x39E09B, 0xAE7BFF, 0xFF6B7A, 0x56DCFF, 0xFF9F43)
        for (fs in fleet) {
            val fm = M4.mul(M4.mul(M4.translate(fs.x, fs.y, fs.z), M4.rotY(fs.yaw)), M4.rotX(fs.pitch))
            if (fs.id == 0) {
                d.add("sp_flagship", fm, 0xFFFFFF, emis = 0.35f)
            } else {
                d.add("sp_ship", fm, fleetCols[fs.id % fleetCols.size], emis = 0.32f)
            }
        }

        // Player's flyable spacecraft (Flagship when hosting a friends room!)
        var shipM = M4.translate(shipPos.x, shipPos.y, shipPos.z)
        shipM = M4.mul(shipM, M4.rotY(shipYaw))
        shipM = M4.mul(shipM, M4.rotX(shipPitch))
        shipM = M4.mul(shipM, M4.rotZ(shipRoll))
        d.add(if (isHostFlagship) "sp_flagship" else "sp_ship", shipM, 0xFFFFFF, emis = 0.28f)
        val plumeLen = (0.45f + (speed / 30f) * 1.4f + (if (boosting) 1.3f else 0f)) * (0.9f + 0.14f * sin(timeSec * 28f))
        val plumeCol = if (boosting) 0xFFCA4B else 0x56DCFF
        if (isHostFlagship) {
            for (sx in floatArrayOf(-1.25f, 0f, 1.25f)) {
                val pm = M4.mul(shipM, M4.mul(M4.translate(sx, -0.08f, 3.25f + plumeLen * 0.8f), M4.mul(M4.rotX(1.5707964f), M4.scale(0.65f, plumeLen * 1.8f, 0.65f))))
                d.add("cone", pm, plumeCol, emis = 1f, alpha = 0.85f)
            }
        } else {
            for (sx in -1..1 step 2) {
                val pm = M4.mul(shipM, M4.mul(M4.translate(sx * 0.46f, -0.06f, 1.05f + plumeLen * 0.5f), M4.mul(M4.rotX(1.5707964f), M4.scale(0.32f, plumeLen, 0.32f))))
                d.add("cone", pm, plumeCol, emis = 1f, alpha = 0.85f)
            }
        }

        if (shieldPulse > 0.05f) {
            d.add("sp_planet", trs(shipPos.x, shipPos.y, shipPos.z, 0f, 0f, 0f, 4.6f), 0xFF5566, emis = 1f, alpha = shieldPulse * 0.38f)
        }

        val frame = R3Frame(
            viewProj = vp,
            skyTop = 0x040713,
            skyBottom = 0x0B1530,
            fogNear = 145f,
            fogFar = 400f,
            sun = 0.9f,
            solid = d.solid,
            glass = d.glass,
        )
        return frame to vp
    }

    /**
     * Builds the living 3D atmosphere interior of a game planet with:
     * - Third-person walking explorer character emerging from the parked spacecraft
     * - Host & friends' parked aircraft around the landing pad
     * - 8 interactive 360° sky monuments (including 16:9 Native Ad Billboard + Rewarded Ad Kiosk!)
     */
    fun buildPlanetWorld(
        planet: GamePlanet,
        camYaw: Float,
        camPitch: Float,
        timeSec: Float,
        aspect: Float,
        quality: Int,
        charX: Float = 0f,
        charZ: Float = 2f,
        charYaw: Float = 0f,
        charWalk: Float = 0f,
        charMoving: Boolean = false,
        isHostFlagship: Boolean = false,
        parkedCount: Int = 0,
    ): Pair<R3Frame, FloatArray> {
        val d = DrawList()

        // Third-person camera orbiting freely 360° around the walking character
        // Positive pitch = looking UP into the sky; negative pitch = looking DOWN toward ground
        val pitch = camPitch.coerceIn(-0.24f, 0.58f)
        val cp = cos(pitch)
        val fx = sin(camYaw) * cp
        val fy = sin(pitch)
        val fz = -cos(camYaw) * cp
        val camDist = 6.6f
        val targetY = 1.65f
        val ex = charX - fx * camDist
        val ey = (targetY + 1.15f - fy * camDist * 0.42f).coerceAtLeast(0.85f)
        val ez = charZ - fz * camDist
        val proj = M4.perspective(62f, max(0.45f, aspect), 0.35f, 260f)
        val view = M4.lookAt(ex, ey, ez, charX + fx * 12f, targetY + fy * 12f, charZ + fz * 12f)
        val vp = M4.mul(proj, view)

        // Stars high in the planet sky
        val stars = intArrayOf(28, 52, 76)[quality.coerceIn(0, 2)]
        for (i in 0 until stars) {
            val a = spHash(i, 11) * 6.2831855f
            val h = 28f + spHash(i, 12) * 55f
            val r = 90f + spHash(i, 13) * 40f
            d.add("box", trs(cos(a) * r, h, sin(a) * r, 0f, a, 0f, 0.55f + spHash(i, 14) * 0.5f), 0xE6F2FF, emis = 1f)
        }

        // Base terrain ground plane (CRITICAL: sy = 1f! The disc mesh has 0.02 height, so uniform 150f created a 3m slab burying the character!)
        d.add("disc", trs(0f, -0.02f, 0f, 0f, 0f, 0f, 150f, 1f, 150f), planet.groundColor, emis = 0.08f)
        d.add("disc", trs(0f, 0.005f, 4.5f, 0f, 0f, 0f, 14f, 1f, 14f), 0x1D2842, emis = 0.14f)
        d.add("sp_ring", trs(0f, 0.08f, 4.5f, 0f, 0f, 0f, 8.2f), planet.accent, emis = 0.7f, alpha = 0.65f)

        // Player's parked ship positioned clearly beside the plaza (never blocking spawn camera!)
        d.add(
            if (isHostFlagship) "sp_flagship" else "sp_ship",
            trs(
                if (isHostFlagship) -7.4f else -5.8f,
                if (isHostFlagship) 1.35f else 0.78f,
                if (isHostFlagship) 7.2f else 6.4f,
                0f, 0.58f, 0f,
                if (isHostFlagship) 0.72f else 1.15f
            ),
            0xFFFFFF,
            emis = 0.25f
        )
        // Friends' parked ships arranged neatly around the far sides of the landing pad!
        val shipCols = intArrayOf(0x39E09B, 0xFFCA4B, 0xAE7BFF, 0xFF6B7A, 0x56DCFF)
        for (i in 0 until parkedCount.coerceAtMost(6)) {
            val side = if (i % 2 == 0) 1f else -1f
            val slot = (i / 2) + 1
            d.add(
                "sp_ship",
                trs(side * (6.2f + slot * 2.4f), 0.74f, 6.2f + slot * 2.8f, 0f, -side * 0.52f, 0f, 1.0f),
                shipCols[i % shipCols.size],
                emis = 0.25f
            )
        }

        // Third-person walking human explorer standing cleanly on top of the plaza!
        addExplorerCharacter(d, charX, charZ, charYaw, charWalk, charMoving)

        // ---- Living game-themed terrain & animated world props ----
        val detail = intArrayOf(1, 2, 3)[quality.coerceIn(0, 2)]
        buildPlanetTerrain(d, planet, timeSec, detail)
        buildWater(d, planet, timeSec)

        // ---- 9 monumental 360° sky & horizon landmarks (including 2 live Native Ad Billboards!) ----
        for (lm in landmarks(planet)) {
            val p = lm.pos()
            val faceAngle = atan2(-p.x, -p.z) // orient front toward center player
            val bob = sin(timeSec * 1.4f + lm.angleDeg * 0.05f) * 0.45f
            when (lm.id) {
                "play" -> {
                    d.add("sp_portal", trs(p.x, 0f, p.z, 0f, faceAngle, 0f, 1.15f), planet.accent, emis = 0.55f)
                    d.add("sp_planet", trs(p.x, 6.2f, p.z, 0f, timeSec * 1.2f, 0f, 4.2f), lm.color, emis = 0.9f, alpha = 0.25f)
                    d.add("ring", trs(p.x, 6.2f, p.z, 0f, faceAngle, timeSec * 1.5f, 7.6f), lm.color, emis = 1f)
                }
                "shop" -> {
                    d.add("sp_office", trs(p.x, 0f, p.z, 0f, faceAngle, 0f, 1.05f), 0xFFFFFF, emis = 0.14f)
                    d.add("sp_ring", trs(p.x, 12.8f + bob * 0.4f, p.z, 0f, timeSec * 0.5f, 0f, 9.8f), planet.accent, emis = 0.9f, alpha = 0.42f)
                }
                "native_ad_1" -> {
                    d.add("sp_adbill", trs(p.x, 0f, p.z, 0f, faceAngle, 0f, 1.05f), 0x16223D, emis = 0.25f)
                }
                "native_ad_2" -> {
                    d.add("sp_adbill", trs(p.x, 0f, p.z, 0f, faceAngle, 0f, 1.05f), 0x132645, emis = 0.25f)
                }
                "reward_ad", "reward_gems" -> {
                    d.add("sp_kiosk", trs(p.x, 0f, p.z, 0f, faceAngle, 0f, 1.05f), 0xFFFFFF, emis = 0.35f)
                    d.add("sp_ring", trs(p.x, 6.9f + bob * 0.5f, p.z, 0f, timeSec * 1.2f, 0f, 3.8f), lm.color, emis = 1f, alpha = 0.65f)
                    d.add("cone", trs(p.x, 0f, p.z, 0f, 0f, 0f, 1.4f, 5.5f, 1.4f), lm.color, emis = 0.6f, alpha = 0.3f)
                }
                "tools" -> {
                    d.add("sp_station", trs(p.x, 8.8f + bob, p.z, 0.2f, timeSec * 0.5f, 0.08f, 1.3f), lm.color, emis = 0.35f)
                    d.add("cone", trs(p.x, 0f, p.z, 0f, 0f, 0f, 1.6f, 6.5f, 1.6f), lm.color, emis = 0.35f, alpha = 0.26f)
                }
                "rules", "how" -> {
                    d.add("sp_monolith", trs(p.x, 0f, p.z, 0f, faceAngle, 0f, 1.08f), lm.color, emis = 0.45f)
                    d.add("ball", trs(p.x, 11.4f + bob * 0.6f, p.z, 0f, 0f, 0f, 1.25f), lm.color, emis = 1f, alpha = 0.72f)
                }
                "daily" -> {
                    d.add("sp_monolith", trs(p.x, 0f, p.z, 0f, faceAngle, 0f, 1.0f), lm.color, emis = 0.48f)
                    d.add("coin", trs(p.x, 11.8f + bob * 0.6f, p.z, 0f, timeSec * 1.8f, 0f, 4.6f), 0xFFD166, emis = 0.9f)
                }
            }
        }

        // Visible moons orbiting overhead in the planet's sky
        for ((i, mn) in planet.moons.withIndex()) {
            val a = timeSec * (0.14f + i * 0.03f) + i * 1.57f
            val r = 46f + i * 9f
            val y = 26f + sin(a * 0.8f + i) * 4.5f
            d.add("sp_planet", trs(cos(a) * r, y, sin(a) * r, 0f, timeSec * 0.5f, 0f, 3.6f + mn.size * 2.5f), mn.color, emis = 0.7f)
        }

        // Central distant sun glow above horizon
        d.add("sp_sun", trs(-28f, 44f, -88f, 0f, 0f, 0f, 16f), 0xFFE38A, emis = 1f)
        d.add("sp_sun", trs(-28f, 44f, -88f, 0f, 0f, 0f, 22f), 0xFF9F43, emis = 1f, alpha = 0.24f)

        val frame = R3Frame(
            viewProj = vp,
            skyTop = planet.skyTop,
            skyBottom = planet.skyBottom,
            fogNear = 52f,
            fogFar = 152f,
            sun = 0.95f,
            solid = d.solid,
            glass = d.glass,
        )
        return frame to vp
    }

    private fun buildPlanetTerrain(d: DrawList, planet: GamePlanet, timeSec: Float, detail: Int) {
        if (planet.isStation) {
            buildStation(d, planet, timeSec)
            return
        }
        when (planet.id) {
            "block" -> {
                // Entire living terrain built out of colorful beveled puzzle blocks + drifting petals!
                val blockPalette = intArrayOf(0xE07A5F, 0x3D9970, 0xF2CC8F, 0x5B8CFF, 0x81B29A, 0xD96B98)
                val grid = if (detail >= 2) 4 else 3
                for (gx in -grid..grid) for (gz in -grid..grid) {
                    if (gx * gx + gz * gz < 2) continue
                    val x = gx * 4.4f
                    val z = gz * 4.4f
                    val h = 0.55f + 0.9f * spHash(gx + 10, gz + 10) + 0.25f * sin(timeSec * 1.1f + gx * 0.7f + gz * 0.5f)
                    val col = blockPalette[(kotlin.math.abs(gx * 3 + gz * 5)) % blockPalette.size]
                    d.add("sp_block", trs(x, h * 0.5f, z, 0f, 0f, 0f, 3.6f, h, 3.6f), col, emis = 0.1f)
                }
                // Floating stone clusters drifting overhead
                for (i in 0 until 8) {
                    val a = i * 0.785f + timeSec * 0.14f
                    val r = 13f + (i % 3) * 4f
                    val y = 9.5f + sin(timeSec * 1.2f + i) * 1.8f
                    d.add("sp_block", trs(cos(a) * r, y, sin(a) * r, timeSec * 0.3f, timeSec * 0.5f, 0f, 1.5f), blockPalette[i % blockPalette.size], emis = 0.3f)
                }
            }
            "2048" -> {
                val pal = intArrayOf(0xEEE4DA, 0xF2B179, 0xF67C5F, 0xF65E3B, 0xEDCF72, 0xEDC22E)
                for (gx in -3..3) for (gz in -3..3) {
                    if (gx * gx + gz * gz < 2) continue
                    val h = 0.5f + ((kotlin.math.abs(gx * 2 + gz)) % 5) * 0.65f + 0.18f * sin(timeSec * 1.5f + gx + gz)
                    val col = pal[(kotlin.math.abs(gx + gz * 2)) % pal.size]
                    d.add("sp_block", trs(gx * 5.1f, h * 0.5f, gz * 5.1f, 0f, 0f, 0f, 4.1f, h, 4.1f), col, emis = 0.15f)
                }
            }
            "nm" -> {
                val pal = intArrayOf(0x6C8CFF, 0x3DF0C0, 0xFF8A4C, 0xFF4FA0, 0xB26BFF)
                for (gx in -3..3) for (gz in -3..3) {
                    if (gx * gx + gz * gz < 2) continue
                    val x = gx * 5.2f
                    val z = gz * 5.2f
                    val lift = 0.35f + 0.3f * sin(timeSec * 1.8f + gx * 0.9f + gz)
                    d.add("sp_block", trs(x, lift, z, 0f, 0f, 0f, 3.8f, 0.7f, 3.8f), pal[(kotlin.math.abs(gx * 2 + gz * 3)) % pal.size], emis = 0.45f)
                }
            }
            "chess" -> {
                // Giant marble checkerboard floor flush with ground + towering pawn monuments
                for (gx in -3..3) for (gz in -3..3) {
                    val col = if ((gx + gz) and 1 == 0) 0xEFECE6 else 0x222633
                    d.add("box", trs(gx * 5.2f, 0.01f, gz * 5.2f, 0f, 0f, 0f, 5.1f, 0.06f, 5.1f), col, emis = 0.08f)
                }
                for (i in 0 until 8) {
                    val a = i * 0.785f + 0.39f
                    val r = 15.5f
                    val col = if (i % 2 == 0) 0xF5F2EA else 0x2A2F40
                    d.add("sp_pawn", trs(cos(a) * r, 0.04f, sin(a) * r, 0f, 0f, 0f, 1.85f), col, emis = 0.1f)
                }
            }
            "aero" -> {
                // Pipe pillars + soaring circling 3D bird flock
                val pipeCols = intArrayOf(0x3FA34D, 0x2E7D37, 0x45B557)
                for (i in 0 until 10) {
                    val a = i * 0.628f
                    val r = 16f + (i % 2) * 5.5f
                    val h = 4f + (i % 4) * 2.2f
                    d.add("cone", trs(cos(a) * r, 0f, sin(a) * r, 0f, 0f, 0f, 2.2f, h, 2.2f), pipeCols[i % 3], emis = 0.06f)
                    d.add("box", trs(cos(a) * r, h * 0.45f, sin(a) * r, 0f, 0f, 0f, 1.8f, h * 0.9f, 1.8f), 0x3FA34D, emis = 0.05f)
                }
                // Animated circling birds + gold coins
                for (i in 0 until 10) {
                    val a = timeSec * 0.65f + i * 0.628f
                    val r = 12f + (i % 3) * 4.5f
                    val y = 11f + sin(timeSec * 2.2f + i) * 2.2f
                    val col = if (i % 2 == 0) 0xFFD166 else 0xFFFFFF
                    d.add("box", trs(cos(a) * r, y, sin(a) * r, 0f, -a, sin(timeSec * 12f + i) * 0.4f, 1.5f, 0.25f, 0.6f), col, emis = 0.6f)
                    d.add("coin", trs(cos(a + 0.3f) * r, y - 3f, sin(a + 0.3f) * r, 0f, timeSec * 2f, 0f, 1.8f), 0xFFD166, emis = 0.85f)
                }
            }
            "runner" -> {
                // Jungle/temple runner lane rings + pines + palms + floating coins
                for (i in -3..3) {
                    d.add("box", trs(0f, 0.01f, i * 6.5f, 0f, 0f, 0f, 7.2f, 0.05f, 6.2f), 0x8F7F6B, emis = 0.05f)
                }
                for (i in 0 until 12) {
                    val a = i * 0.523f + 0.15f
                    val r = 16.5f + (i % 3) * 4.5f
                    val mesh = when (i % 3) { 0 -> "tree0"; 1 -> "pine"; else -> "palm" }
                    d.add(mesh, trs(cos(a) * r, 0f, sin(a) * r, 0f, a, 0f, 1.35f), 0xFFFFFF, emis = 0.04f)
                }
                for (i in 0 until 6) {
                    val a = i * 1.047f + timeSec * 0.4f
                    d.add("coin", trs(cos(a) * 11f, 3.2f + sin(timeSec * 2f + i) * 0.6f, sin(a) * 11f, 0f, timeSec * 3f, 0f, 2.2f), 0xFFD166, emis = 0.9f)
                }
            }
            "combat" -> {
                // Tactical battle deck, glowing cover barricades & beacon rings
                for (i in 0 until 10) {
                    val a = i * 0.628f
                    val r = 14.5f + (i % 2) * 5.2f
                    d.add("crate", trs(cos(a) * r, 0f, sin(a) * r, 0f, a, 0f, 1.85f), 0x99A3B8, emis = 0.08f)
                    if (i % 2 == 0) {
                        d.add("barrier", trs(cos(a + 0.25f) * 11f, 0f, sin(a + 0.25f) * 11f, 0f, -a, 0f, 1.5f), 0xFFFFFF, emis = 0.15f)
                    }
                }
                d.add("sp_orbit", trs(0f, 0.25f, 0f, 0f, 0f, 0f, 16f), 0xFF6B3D, emis = 1f, alpha = 0.45f)
                d.add("sp_orbit", trs(0f, 15f + sin(timeSec) * 0.5f, 0f, 0f, 0f, 0f, 24f), 0xFFD166, emis = 1f, alpha = 0.24f)
            }
            "ludo" -> {
                val cols = intArrayOf(0xE53935, 0x43A047, 0xFBC02D, 0x1E88E5)
                for (i in 0 until 4) {
                    val a = i * 1.5707964f + 0.785f
                    val x = cos(a) * 11f
                    val z = sin(a) * 11f
                    d.add("box", trs(x, 0.3f, z, 0f, 0f, 0f, 8.2f, 0.6f, 8.2f), cols[i], emis = 0.14f)
                    d.add("sp_pawn", trs(x, 0.6f, z, 0f, 0f, 0f, 2.0f), cols[i], emis = 0.2f)
                }
                d.add("box", trs(0f, 3.8f + sin(timeSec * 1.6f) * 0.5f, -14f, timeSec * 0.7f, timeSec * 0.9f, 0f, 2.4f), 0xFFFFFF, emis = 0.25f)
            }
            "isto" -> {
                for (gx in -2..2) for (gz in -2..2) {
                    val safe = (kotlin.math.abs(gx) == 2 && gz == 0) || (gx == 0 && kotlin.math.abs(gz) == 2) || (gx == 0 && gz == 0)
                    val col = if (safe) 0xE8B96A else 0xB88456
                    d.add("box", trs(gx * 5.2f, 0.18f, gz * 5.2f, 0f, 0f, 0f, 4.7f, 0.36f, 4.7f), col, emis = if (safe) 0.25f else 0.05f)
                }
                for (i in 0 until 4) {
                    val a = i * 1.57f + timeSec * 0.35f
                    d.add("ball", trs(cos(a) * 9.5f, 3.2f + sin(timeSec * 2f + i) * 0.5f, sin(a) * 9.5f, 0f, a, 0f, 1.8f, 1.1f, 1.2f), 0xFFF3E2, emis = 0.4f)
                }
            }
            "snl" -> {
                for (i in 0 until 6) {
                    val a = i * 1.047f + 0.3f
                    val r = 15f
                    d.add("sp_ladder", trs(cos(a) * r, 0f, sin(a) * r, 0.18f, -a, 0f, 1.45f), 0xFFCA4B, emis = 0.25f)
                }
                for (k in 0 until 14) {
                    val a = k * 0.35f + timeSec * 0.45f
                    val r = 12f + sin(k * 0.8f) * 2.5f
                    val y = 1.2f + (k % 5) * 0.8f
                    d.add("ball", trs(cos(a) * r, y, sin(a) * r, 0f, 0f, 0f, 1.45f), if (k % 2 == 0) 0x76E05E else 0x2F9E44, emis = 0.28f)
                }
            }
            "uno" -> {
                val cols = intArrayOf(0xE84B5A, 0x3D8BFD, 0x35C97B, 0xFFD166)
                for (i in 0 until 12) {
                    val a = i * 0.523f + timeSec * 0.16f
                    val r = 13.5f + (i % 2) * 3.8f
                    val y = 3.5f + sin(timeSec * 1.7f + i) * 1.2f
                    d.add("box", trs(cos(a) * r, y, sin(a) * r, 0.2f, -a, 0.12f, 2.4f, 3.6f, 0.22f), cols[i % 4], emis = 0.35f)
                }
            }
            "gomoku" -> {
                for (i in -3..3) {
                    d.add("box", trs(i * 3.6f, 0.08f, 0f, 0f, 0f, 0f, 0.18f, 0.16f, 22f), 0x6B4A22)
                    d.add("box", trs(0f, 0.08f, i * 3.6f, 0f, 0f, 0f, 22f, 0.16f, 0.18f), 0x6B4A22)
                }
                for (i in 0 until 14) {
                    val gx = (spHash(i, 3) * 7f).toInt() - 3
                    val gz = (spHash(i, 9) * 7f).toInt() - 3
                    d.add("ball", trs(gx * 3.6f, 0.7f, gz * 3.6f, 0f, 0f, 0f, 2.6f, 1.3f, 2.6f), if (i % 2 == 0) 0x24242C else 0xF4F1E8, emis = 0.15f)
                }
            }
            "dots" -> {
                for (gx in -2..2) for (gz in -2..2) d.add("ball", trs(gx * 5f, 0.5f, gz * 5f, 0f, 0f, 0f, 1.3f), 0xF4F1E8, emis = 0.35f)
                for (i in 0 until 8) {
                    val gx = (spHash(i, 2) * 4f).toInt() - 2
                    val gz = (spHash(i, 5) * 4f).toInt() - 2
                    d.add("box", trs(gx * 5f + 2.5f, 0.3f, gz * 5f, 0f, 0f, 0f, 4f, 0.35f, 0.4f), if (i % 2 == 0) 0xE53935 else 0x1E88E5, emis = 0.45f)
                }
            }
            "memory" -> {
                for (i in 0 until 16) {
                    val x = (i % 4 - 1.5f) * 6f
                    val z = (i / 4 - 1.5f) * 6f
                    val flip = if (i % 3 == 0) sin(timeSec * 1.4f + i) * 1.2f else 0f
                    d.add("box", trs(x, 0.9f, z, flip, 0f, 0f, 3.8f, 0.3f, 4.8f), if (i % 2 == 0) 0x7E57C2 else 0x26A69A, emis = 0.2f)
                }
            }
            "checkers" -> {
                for (gx in -4..3) for (gz in -4..3) {
                    d.add("box", trs(gx * 3.6f + 1.8f, 0.12f, gz * 3.6f + 1.8f, 0f, 0f, 0f, 3.6f, 0.24f, 3.6f), if ((gx + gz) % 2 == 0) 0xEBD3A8 else 0x6D4330)
                }
                for (i in 0 until 8) {
                    val a = i * 0.785f + timeSec * 0.15f
                    d.add("ball", trs(cos(a) * 9f, 0.9f, sin(a) * 9f, 0f, 0f, 0f, 3f, 1f, 3f), if (i % 2 == 0) 0xD32F2F else 0x202028, emis = 0.2f)
                }
            }
            "mancala" -> {
                for (side in -1..1 step 2) for (i in 0 until 6) {
                    d.add("disc", trs((i - 2.5f) * 4.6f, 0.15f, side * 4f, 0f, 0f, 0f, 2f, 1f, 2f), 0x5D3A1E)
                    for (s in 0 until 3) d.add("ball", trs((i - 2.5f) * 4.6f + cos(s * 2.1f) * 0.7f, 0.6f, side * 4f + sin(s * 2.1f) * 0.7f, 0f, 0f, 0f, 0.9f), if ((i + s) % 2 == 0) 0xFFE0A3 else 0xE76F51, emis = 0.3f)
                }
                d.add("disc", trs(-16f, 0.15f, 0f, 0f, 0f, 0f, 3f, 1f, 6f), 0x5D3A1E)
                d.add("disc", trs(16f, 0.15f, 0f, 0f, 0f, 0f, 3f, 1f, 6f), 0x5D3A1E)
            }
            "sudoku" -> {
                for (gx in -4..4) for (gz in -4..4) {
                    val dark = ((gx + 4) / 3 + (gz + 4) / 3) % 2 == 0
                    d.add("box", trs(gx * 3f, 0.15f, gz * 3f, 0f, 0f, 0f, 2.8f, 0.3f, 2.8f), if (dark) 0xE8F1FF else 0xA9C4EC)
                }
                for (i in 0 until 12) {
                    val gx = (spHash(i, 3) * 9f).toInt() - 4
                    val gz = (spHash(i, 7) * 9f).toInt() - 4
                    val bob = sin(timeSec * 1.6f + i) * 0.4f
                    d.add("ball", trs(gx * 3f, 1.5f + bob, gz * 3f, 0f, 0f, 0f, 1.5f), if (i % 3 == 0) 0x42A5F5 else 0x5C6BC0, emis = 0.45f)
                }
            }
            "wordsearch" -> {
                for (gx in -4..4) for (gz in -4..4) {
                    val found = gz == -1 || gx == gz
                    val bob = if (found) sin(timeSec * 2f + gx) * 0.25f + 0.25f else 0f
                    d.add("box", trs(gx * 3f, 0.3f + bob, gz * 3f, 0f, 0f, 0f, 2.6f, 0.6f, 2.6f), if (found) 0xFFCA28 else 0x2E7D6B, emis = if (found) 0.45f else 0.15f)
                }
            }
            "carrom" -> {
                d.add("box", trs(0f, 0.2f, 0f, 0f, 0f, 0f, 26f, 0.4f, 26f), 0xD9B077)
                for (sx in -1..1 step 2) {
                    d.add("box", trs(sx * 13.6f, 0.7f, 0f, 0f, 0f, 0f, 1.6f, 1.4f, 28.8f), 0x4E2F1B)
                    d.add("box", trs(0f, 0.7f, sx * 13.6f, 0f, 0f, 0f, 25.6f, 1.4f, 1.6f), 0x4E2F1B)
                    for (sz in -1..1 step 2) d.add("disc", trs(sx * 11.4f, 0.45f, sz * 11.4f, 0f, 0f, 0f, 1.4f, 1f, 1.4f), 0x140C08)
                }
                for (i in 0 until 12) {
                    val a = i * 0.524f + timeSec * 0.2f
                    val far = if (i % 2 == 0) 3.4f else 6f
                    d.add("disc", trs(cos(a) * far, 0.55f, sin(a) * far, 0f, 0f, 0f, 1.3f, 1f, 1.3f), if (i % 3 == 0) 0xF4EBDA else 0x26211E, emis = 0.15f)
                }
                d.add("disc", trs(0f, 0.6f, 0f, 0f, 0f, 0f, 1.5f, 1f, 1.5f), 0xD32F2F, emis = 0.4f)
            }
            "hockey" -> {
                d.add("box", trs(0f, 0.2f, 0f, 0f, 0f, 0f, 18f, 0.4f, 28f), 0xE9F4FF)
                for (sx in -1..1 step 2) {
                    d.add("box", trs(sx * 9.6f, 0.8f, 0f, 0f, 0f, 0f, 1.2f, 1.6f, 29.6f), 0x1E3A8A)
                    for (sz in -1..1 step 2) d.add("box", trs(sx * 6.4f, 0.8f, sz * 14.4f, 0f, 0f, 0f, 5.2f, 1.6f, 1.2f), 0x1E3A8A)
                }
                d.add("box", trs(0f, 0.45f, 0f, 0f, 0f, 0f, 18f, 0.12f, 0.35f), 0xE53935, emis = 0.5f)
                d.add("disc", trs(0f, 0.6f, 8f, 0f, 0f, 0f, 2.2f, 2f, 2.2f), 0xE53935, emis = 0.2f)
                d.add("disc", trs(0f, 0.6f, -8f, 0f, 0f, 0f, 2.2f, 2f, 2.2f), 0x1E88E5, emis = 0.2f)
                d.add("disc", trs(sin(timeSec * 1.7f) * 6f, 0.7f, cos(timeSec * 1.1f) * 10f, 0f, 0f, 0f, 1.4f, 1f, 1.4f), 0x151515, emis = 0.4f)
            }
            "pool" -> {
                d.add("box", trs(0f, 0.2f, 0f, 0f, 0f, 0f, 16f, 0.4f, 30f), 0x0F6E8C)
                for (sx in -1..1 step 2) {
                    d.add("box", trs(sx * 8.6f, 0.8f, 0f, 0f, 0f, 0f, 1.4f, 1.6f, 32.8f), 0x4E2F1B)
                    d.add("box", trs(0f, 0.8f, sx * 15.7f, 0f, 0f, 0f, 15.8f, 1.6f, 1.4f), 0x4E2F1B)
                    for (sz in -1..1) d.add("disc", trs(sx * 7.2f, 0.45f, sz * 13.8f, 0f, 0f, 0f, 1.2f, 1f, 1.2f), 0x07070A)
                }
                for (row in 0 until 5) for (k in 0..row) {
                    d.add("disc", trs((k - row / 2f) * 1.5f, 0.9f, -5f - row * 1.3f, 0f, 0f, 0f, 0.7f, 2f, 0.7f), intArrayOf(0xF9C613, 0x1E58C8, 0xD6332B, 0x6A2FA0, 0x141414)[(row + k) % 5], emis = 0.25f)
                }
                val slide = 3f + 2.5f * sin(timeSec * 1.6f)
                d.add("disc", trs(0f, 0.9f, 5f, 0f, 0f, 0f, 0.7f, 2f, 0.7f), 0xFDFBF3, emis = 0.35f)
                d.add("box", trs(0f, 1.2f, 11f + slide, 0f, 0f, 0f, 0.5f, 0.5f, 10f), 0xD7A86E, emis = 0.2f)
            }
            "sumo" -> {
                d.add("disc", trs(0f, 0f, 0f, 0f, 0f, 0f, 14f, 1.4f, 14f), 0x8B4A1F)
                d.add("disc", trs(0f, 0.8f, 0f, 0f, 0f, 0f, 12.5f, 1f, 12.5f), 0xD9B382)
                for (k in 0 until 16) {
                    val a = k * 0.3927f
                    d.add("box", trs(cos(a) * 12.8f, 1.2f, sin(a) * 12.8f, 0f, -a, 0f, 0.6f, 0.8f, 3.6f), 0xF5F0E0, emis = 0.2f)
                }
                val push = 2.2f * sin(timeSec * 1.8f)
                for (side in -1..1 step 2) {
                    val x = side * 4.2f + push
                    val col = if (side < 0) 0xE53935 else 0x1E88E5
                    d.add("disc", trs(x, 2.6f, 0f, 0f, 0f, 0f, 3f, 3f, 3f), col, emis = 0.25f)
                    d.add("disc", trs(x, 5.2f, 0f, 0f, 0f, 0f, 1.6f, 2.2f, 1.6f), 0xF2C9A0)
                    d.add("disc", trs(x, 6.7f, 0f, 0f, 0f, 0f, 0.7f, 1f, 0.7f), 0x161616)
                }
            }
            "sumocarrom" -> {
                d.add("box", trs(0f, 0f, 0f, 0f, 0f, 0f, 24f, 1.4f, 24f), 0x1A1030)
                val s = 20f - 3f * (0.5f + 0.5f * sin(timeSec * 0.9f))
                d.add("box", trs(0f, 1f, 0f, 0f, 0f, 0f, s, 1f, s), 0xE9C893)
                for (k in 0 until 8) {
                    val a = k * 0.785f + timeSec * 0.3f
                    val r = 3.5f + (k % 2) * 2.5f
                    d.add("disc", trs(cos(a) * r, 2f, sin(a) * r, 0f, 0f, 0f, 1.5f, 0.9f, 1.5f), if (k % 2 == 0) 0xFFF4E0 else 0x2D2522, emis = 0.2f)
                }
                d.add("disc", trs(0f, 2.2f, 7f - 5f * (timeSec % 1.4f), 0f, 0f, 0f, 2f, 1f, 2f), 0x4FC3F7, emis = 0.5f)
            }
            "golf" -> {
                d.add("disc", trs(0f, 0f, 0f, 0f, 0f, 0f, 13f, 1f, 13f), 0x14233F)
                d.add("disc", trs(-4.5f, 3f, -2f, 0f, 0f, 0f, 3.4f, 4f, 3.4f), 0x7E57C2, emis = 0.25f)
                d.add("disc", trs(4.5f, 2f, 3.5f, 0f, 0f, 0f, 2.4f, 3f, 2.4f), 0xFF8A65, emis = 0.25f)
                d.add("box", trs(5f, 3.5f, -5f, 0f, 0f, 0f, 0.3f, 6f, 0.3f), 0xF5F5F5)
                d.add("box", trs(6.2f, 5.6f, -5f, 0f, 0f, 0f, 2.4f, 1.4f, 0.2f), 0xE53935, emis = 0.4f)
                val a = timeSec * 1.1f
                d.add("disc", trs(-4.5f + cos(a) * 6f, 3.5f, -2f + sin(a) * 6f, 0f, 0f, 0f, 0.9f, 1.4f, 0.9f), 0xFFFFFF, emis = 0.7f)
            }
            "bottle" -> {
                // Tabletop stadium pads & giant spinning bottles
                for (i in 0 until 8) {
                    val a = i * 0.785f
                    val r = 14.5f
                    d.add("box", trs(cos(a) * r, 0.8f, sin(a) * r, 0f, -a, 0f, 4.2f, 1.6f, 4.2f), if (i % 2 == 0) 0xE6D3B3 else 0xB8E0D2, emis = 0.08f)
                    val flip = if (i % 2 == 0) timeSec * 1.6f + i else 0f
                    d.add("sp_bottle", trs(cos(a) * r, 1.6f + absSin(timeSec * 1.6f + i) * 2.2f, sin(a) * r, flip, a, 0f, 0.95f), 0x32C48D, emis = 0.35f)
                }
            }
            "gravity" -> {
                // Floor + thin glowing floating ceiling ring + energy hoops!
                d.add("disc", trs(0f, 22f, 0f, 0f, 0f, 0f, 95f, 1f, 95f), 0x182552, emis = 0.25f, alpha = 0.48f)
                for (i in 0 until 8) {
                    val a = i * 0.785f + timeSec * 0.2f
                    val r = 16.5f
                    d.add("sp_ring", trs(cos(a) * r, 10.5f + sin(timeSec * 2f + i) * 1.8f, sin(a) * r, 1.57f, -a, 0f, 4.2f), if (i % 2 == 0) 0x56DCFF else 0xAE7BFF, emis = 0.95f, alpha = 0.65f)
                }
            }
            else -> {
                // Until a new game gets its own scenery: blocks and floating gems in its colours.
                for (i in 0 until 10) {
                    val a = i * 0.628f
                    d.add("sp_block", trs(cos(a) * 15f, 1.1f, sin(a) * 15f, 0f, -a, 0f, 2.2f), planet.color, emis = 0.15f)
                    d.add("ball", trs(cos(a + 0.3f) * 12f, 6f + sin(timeSec * 2f + i), sin(a + 0.3f) * 12f, 0f, 0f, 0f, 1.1f), planet.accent, emis = 0.8f)
                }
            }
        }
    }

    /** Themed ponds between the props; each game sets its own [GamePlanet.waterColor]. */
    private fun buildWater(d: DrawList, planet: GamePlanet, timeSec: Float) {
        for (i in 0 until 5) {
            val a = i * 1.2566371f + 0.55f
            val r = 20.5f
            val x = cos(a) * r
            val z = sin(a) * r
            val size = 5.5f + (i % 3) * 1.2f
            d.add("disc", trs(x, 0.012f, z, 0f, 0f, 0f, size, 1f, size), planet.waterColor, emis = 0.4f)
            val ripple = size * (0.45f + 0.4f * ((timeSec * 0.3f + i * 0.21f) % 1f))
            d.add("sp_orbit", trs(x, 0.05f, z, 0f, 0f, 0f, ripple / 2f), 0xFFFFFF, emis = 0.8f, alpha = 0.25f)
        }
    }

    /** Station decoration only: birds towing blank banners and ground signs. No ad SDK content is drawn in 3D. */
    private fun buildStation(d: DrawList, planet: GamePlanet, timeSec: Float) {
        val cols = intArrayOf(0xFFB830, 0x56DCFF, 0xAE7BFF, 0x39E09B)
        for (i in 0 until 6) {
            val a = timeSec * 0.35f + i * 1.0472f
            val r = 13f + (i % 3) * 3f
            val y = 8.5f + sin(timeSec * 1.8f + i) * 1.2f
            d.add("box", trs(cos(a) * r, y, sin(a) * r, 0f, -a, sin(timeSec * 9f + i) * 0.35f, 1.6f, 0.24f, 0.6f), 0xFFFFFF, emis = 0.5f)
            d.add("box", trs(cos(a - 0.2f) * r, y - 0.5f, sin(a - 0.2f) * r, 0f, -a, 0f, 0.1f, 1.1f, 2.6f), cols[i % 4], emis = 0.6f)
        }
        for (i in 0 until 8) {
            val a = i * 0.785f + 0.39f
            d.add("box", trs(cos(a) * 12f, 0.06f, sin(a) * 12f, 0f, -a, 0f, 2.6f, 0.1f, 4.2f), cols[i % 4], emis = 0.45f)
            d.add("sp_block", trs(cos(a) * 25f, 1.2f, sin(a) * 25f, 0f, -a, 0f, 2.4f), planet.color, emis = 0.3f)
        }
    }

    private fun absSin(x: Float): Float {
        val s = sin(x)
        return if (s < 0f) -s else s
    }
}
