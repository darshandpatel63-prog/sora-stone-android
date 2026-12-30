package com.sorastone.game

import kotlin.math.cos
import kotlin.math.sin

/**
 * Procedural 3D meshes for the Sora Stone Solar System, player spacecraft,
 * planetary rings, orbital paths, and living planet atmosphere landmarks.
 * Added directly into R3Lib so everything runs on the existing OpenGL ES 2.0 renderer.
 */
object SpaceMeshes {
    private const val W = 0xFFFFFF

    private fun make(f: MeshBuilder.() -> Unit): Mesh = MeshBuilder().apply(f).build()

    fun addInto(m: MutableMap<String, Mesh>) {
        // High-smooth spheres for sun, planets, moons
        m["sp_sun"] = make {
            lathe((0..14).map {
                val a = 3.1415927f * it / 14f - 1.5707964f
                floatArrayOf(sin(a) * 0.5f, cos(a) * 0.5f, cos(a) * 0.5f)
            }, W, 20)
        }
        m["sp_planet"] = make {
            lathe((0..12).map {
                val a = 3.1415927f * it / 12f - 1.5707964f
                floatArrayOf(sin(a) * 0.5f, cos(a) * 0.5f, cos(a) * 0.5f)
            }, W, 18)
        }

        // Thin wide orbital path ring (radius 1.0 in XZ plane)
        m["sp_orbit"] = make {
            val segs = 72
            for (i in 0 until segs) {
                val a = i * 6.2831855f / segs
                val b = (i + 1) * 6.2831855f / segs
                tube(cos(a), 0f, sin(a), cos(b), 0f, sin(b), 0.008f, 0.008f, 4, W, false)
            }
        }

        // Thick planetary ring (radius ~0.72..1.0 in XZ plane)
        m["sp_ring"] = make {
            val segs = 32
            for (i in 0 until segs) {
                val a = i * 6.2831855f / segs
                val b = (i + 1) * 6.2831855f / segs
                tube(cos(a) * 0.86f, 0f, sin(a) * 0.86f, cos(b) * 0.86f, 0f, sin(b) * 0.86f, 0.06f, 0.06f, 4, W, false)
            }
        }

        // Sleek player spacecraft (points forward along -Z)
        m["sp_ship"] = make {
            // Main fuselage spine
            tube(0f, 0f, 0.9f, 0f, -0.02f, -1.65f, 0.34f, 0.04f, 8, 0xE8F1FF)
            // Nose accent band
            tube(0f, 0.02f, -0.75f, 0f, 0f, -1.55f, 0.21f, 0.05f, 8, 0x3DE0FF)
            // Cockpit canopy
            ball(0f, 0.22f, -0.2f, 0.22f, 0.16f, 0.56f, 0x1E65B8, 6, 10)
            // Swept delta wings (left & right)
            tri(floatArrayOf(-0.24f, 0f, -0.45f), floatArrayOf(-1.65f, -0.06f, 0.65f), floatArrayOf(-0.22f, 0f, 0.72f), 0xCFD8EE, floatArrayOf(0f, -0.5f, 0.2f))
            tri(floatArrayOf(-0.24f, -0.08f, -0.45f), floatArrayOf(-0.22f, -0.08f, 0.72f), floatArrayOf(-1.65f, -0.10f, 0.65f), 0x7A8BA8, floatArrayOf(0f, 0.5f, 0.2f))
            tri(floatArrayOf(0.24f, 0f, -0.45f), floatArrayOf(0.22f, 0f, 0.72f), floatArrayOf(1.65f, -0.06f, 0.65f), 0xCFD8EE, floatArrayOf(0f, -0.5f, 0.2f))
            tri(floatArrayOf(0.24f, -0.08f, -0.45f), floatArrayOf(1.65f, -0.10f, 0.65f), floatArrayOf(0.22f, -0.08f, 0.72f), 0x7A8BA8, floatArrayOf(0f, 0.5f, 0.2f))
            // Wingtip vertical fins + nav lights
            box(-1.62f, 0.10f, 0.58f, 0.08f, 0.36f, 0.42f, 0xFF5A5A)
            box(1.62f, 0.10f, 0.58f, 0.08f, 0.36f, 0.42f, 0x39E09B)
            // Center dorsal tail fin
            box(0f, 0.42f, 0.62f, 0.09f, 0.58f, 0.65f, 0xFFCA4B)
            // Twin engine nacelles
            tube(-0.46f, -0.06f, 0.25f, -0.46f, -0.06f, 1.05f, 0.18f, 0.22f, 8, 0x3A4560)
            tube(0.46f, -0.06f, 0.25f, 0.46f, -0.06f, 1.05f, 0.18f, 0.22f, 8, 0x3A4560)
            // Glowing thruster cores
            ball(-0.46f, -0.06f, 1.06f, 0.15f, 0.15f, 0.1f, 0x62EFFF, 4, 6)
            ball(0.46f, -0.06f, 1.06f, 0.15f, 0.15f, 0.1f, 0x62EFFF, 4, 6)
        }

        // Giant Office / Shop architectural tower in each planet atmosphere
        m["sp_office"] = make {
            // Wide stepped plaza
            box(0f, 0.5f, 0f, 9.6f, 1.0f, 7.6f, 0x26314A)
            box(0f, 1.25f, 0f, 8.2f, 0.5f, 6.4f, 0x3B4B6E)
            // Grand main lobby + glass tower
            box(0f, 4.8f, -0.2f, 6.6f, 6.6f, 4.8f, 0xE6EEF8)
            box(0f, 5.2f, 2.25f, 5.2f, 4.8f, 0.15f, 0x3377BB)
            // Illuminated horizontal signage bands
            box(0f, 8.4f, -0.2f, 7.1f, 0.7f, 5.2f, 0xFFCA4B)
            box(0f, 2.2f, 2.38f, 2.6f, 1.8f, 0.12f, 0x56DCFF)
            // Upper executive deck
            box(0f, 10.6f, -0.4f, 4.8f, 3.8f, 3.8f, 0xDCE6F5)
            box(0f, 10.9f, 1.55f, 3.6f, 2.2f, 0.14f, 0x26629E)
            // Rooftop crown & antenna beacon
            box(0f, 12.8f, -0.4f, 5.2f, 0.45f, 4.2f, 0xFFCA4B)
            tube(0f, 13.0f, -0.4f, 0f, 16.4f, -0.4f, 0.18f, 0.06f, 6, 0xC4D0E8)
            ball(0f, 16.7f, -0.4f, 0.42f, 0.42f, 0.42f, 0x56DCFF, 5, 8)
            // Side columns
            for (sx in -1..1 step 2) {
                box(sx * 3.8f, 4.5f, 2.1f, 0.65f, 6.2f, 0.65f, 0x99A9C9)
            }
        }

        // Rules / How-to-Play monument obelisk
        m["sp_monolith"] = make {
            box(0f, 0.6f, 0f, 5.4f, 1.2f, 2.2f, 0x232F4A)
            box(0f, 5.2f, 0f, 4.2f, 8.2f, 0.85f, 0x16223D)
            box(0f, 5.2f, 0.48f, 3.5f, 7.0f, 0.1f, W)
            box(0f, 9.7f, 0f, 4.8f, 0.6f, 1.2f, 0xFFCA4B)
        }

        // Giant Play Stargate Portal
        m["sp_portal"] = make {
            box(0f, 0.55f, 0f, 9.5f, 1.1f, 3.6f, 0x27324F)
            val segs = 22
            for (i in 0 until segs) {
                val a = i * 6.2831855f / segs
                val b = (i + 1) * 6.2831855f / segs
                val rx = 4.2f
                val ry = 4.2f
                val cy = 5.4f
                tube(cos(a) * rx, cy + sin(a) * ry, 0f, cos(b) * rx, cy + sin(b) * ry, 0f, 0.36f, 0.36f, 6, W, false)
            }
            box(-4.6f, 2.8f, 0f, 1.1f, 4.2f, 1.4f, 0x4E5E82)
            box(4.6f, 2.8f, 0f, 1.1f, 4.2f, 1.4f, 0x4E5E82)
        }

        // Floating Tools & Settings orbital station
        m["sp_station"] = make {
            ball(0f, 0f, 0f, 1.5f, 1.1f, 1.5f, 0xDCE5FA, 6, 10)
            val segs = 20
            for (i in 0 until segs) {
                val a = i * 6.2831855f / segs
                val b = (i + 1) * 6.2831855f / segs
                tube(cos(a) * 3.1f, 0f, sin(a) * 3.1f, cos(b) * 3.1f, 0f, sin(b) * 3.1f, 0.22f, 0.22f, 5, W, false)
            }
            tube(-3.1f, 0f, 0f, 3.1f, 0f, 0f, 0.14f, 0.14f, 5, 0x7A8BA8)
            tube(0f, 0f, -3.1f, 0f, 0f, 3.1f, 0.14f, 0.14f, 5, 0x7A8BA8)
            tube(0f, 1.1f, 0f, 0f, 2.8f, 0f, 0.1f, 0.04f, 5, 0xFFCA4B)
        }

        // Game-specific props for living planet terrains
        m["sp_block"] = make {
            box(0f, 0f, 0f, 1f, 1f, 1f, W)
            box(0f, 0.52f, 0f, 0.84f, 0.06f, 0.84f, 0xF5FAFF)
        }
        m["sp_pawn"] = make {
            tube(0f, 0f, 0f, 0f, 0.45f, 0f, 0.8f, 0.65f, 10, W)
            tube(0f, 0.45f, 0f, 0f, 1.9f, 0f, 0.45f, 0.28f, 10, W)
            tube(0f, 1.9f, 0f, 0f, 2.05f, 0f, 0.48f, 0.48f, 10, W)
            ball(0f, 2.55f, 0f, 0.44f, 0.44f, 0.44f, W, 6, 9)
        }
        m["sp_bottle"] = make {
            tube(0f, 0f, 0f, 0f, 2.1f, 0f, 0.62f, 0.56f, 10, W)
            tube(0f, 2.1f, 0f, 0f, 2.9f, 0f, 0.56f, 0.22f, 10, W)
            tube(0f, 2.9f, 0f, 0f, 3.6f, 0f, 0.22f, 0.22f, 8, 0xFFFFFF)
            tube(0f, 3.6f, 0f, 0f, 3.85f, 0f, 0.25f, 0.25f, 8, 0xFFCA4B)
        }
        m["sp_ladder"] = make {
            tube(-0.55f, 0f, 0f, -0.55f, 6.2f, 0f, 0.1f, 0.1f, 6, 0xFFCA4B)
            tube(0.55f, 0f, 0f, 0.55f, 6.2f, 0f, 0.1f, 0.1f, 6, 0xFFCA4B)
            for (k in 0..7) {
                val ry = 0.6f + k * 0.72f
                tube(-0.55f, ry, 0f, 0.55f, ry, 0f, 0.06f, 0.06f, 5, 0xFFE38A)
            }
        }

        // Grand Host Mothership / Flagship (for Friends Room host!)
        m["sp_flagship"] = make {
            // Long armored hull
            box(0f, 0f, 0f, 2.2f, 0.9f, 5.4f, 0xDCE6F5)
            // Tapered command prow
            tube(0f, 0f, -2.6f, 0f, -0.05f, -4.6f, 1.1f, 0.25f, 8, 0x56DCFF)
            // Elevated golden command bridge
            box(0f, 0.85f, -0.6f, 1.25f, 0.9f, 1.9f, 0x1A2C4E)
            box(0f, 1.38f, -0.6f, 1.4f, 0.16f, 2.05f, 0xFFCA4B)
            // Twin side hangar wings
            box(-2.45f, -0.08f, 0.6f, 2.7f, 0.36f, 2.6f, 0x9BB0D4)
            box(2.45f, -0.08f, 0.6f, 2.7f, 0.36f, 2.6f, 0x9BB0D4)
            box(-3.65f, 0.12f, 1.3f, 0.35f, 0.9f, 1.8f, 0xFFCA4B)
            box(3.65f, 0.12f, 1.3f, 0.35f, 0.9f, 1.8f, 0xFFCA4B)
            // Triple rear engine cores
            for (ex in floatArrayOf(-1.25f, 0f, 1.25f)) {
                tube(ex, -0.08f, 2.4f, ex, -0.08f, 3.2f, 0.42f, 0.48f, 8, 0x33405E)
                ball(ex, -0.08f, 3.25f, 0.36f, 0.36f, 0.22f, 0x56DCFF, 5, 8)
            }
        }

        // Large 16:9 Native / Video Ad Billboard pedestal
        m["sp_adbill"] = make {
            box(0f, 0.45f, 0f, 8.2f, 0.9f, 2.4f, 0x1D2842)
            box(-3.2f, 3.0f, 0f, 0.48f, 5.2f, 0.55f, 0x6A7A9E)
            box(3.2f, 3.0f, 0f, 0.48f, 5.2f, 0.55f, 0x6A7A9E)
            // 16:9 glowing video display frame (dark backing so live NativeAd or animated showcase blends cleanly)
            box(0f, 6.2f, 0f, 9.8f, 5.6f, 0.65f, 0x0E162B)
            box(0f, 6.2f, 0.38f, 9.0f, 4.9f, 0.08f, 0x0B152B)
            box(0f, 9.25f, 0f, 10.2f, 0.42f, 0.9f, 0xFFCA4B)
        }

        // Rewarded Ad Kiosk (+coins / +gem)
        m["sp_kiosk"] = make {
            box(0f, 0.4f, 0f, 4.4f, 0.8f, 4.4f, 0x1B2742)
            box(0f, 2.9f, 0f, 2.6f, 4.4f, 1.4f, 0x263B66)
            box(0f, 3.2f, 0.78f, 2.0f, 2.8f, 0.1f, 0xFFCA4B)
            box(0f, 5.45f, 0f, 3.2f, 0.55f, 1.9f, 0x39E09B)
            ball(0f, 6.9f, 0f, 0.75f, 0.75f, 0.75f, 0xFFD166, 6, 9)
        }
    }
}
