package com.sorastone.game

import kotlin.math.cos
import kotlin.math.min
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Sora Runner 3D: procedural geometry and matrix math. Pure Kotlin (no android imports) so the whole
 * scene can be built and checked outside the phone. Every model in the game is made here from code.
 * Vertex layout: position(3) normal(3) color(3).
 */

object M4 {
    fun identity() = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }

    /** out = a * b (column major). */
    fun mul(a: FloatArray, b: FloatArray): FloatArray {
        val o = FloatArray(16)
        for (c in 0 until 4) for (r in 0 until 4) {
            o[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1] + a[8 + r] * b[c * 4 + 2] + a[12 + r] * b[c * 4 + 3]
        }
        return o
    }

    fun translate(x: Float, y: Float, z: Float) = identity().also { it[12] = x; it[13] = y; it[14] = z }
    fun scale(x: Float, y: Float, z: Float) = identity().also { it[0] = x; it[5] = y; it[10] = z }
    fun rotX(a: Float) = identity().also { val c = cos(a); val s = sin(a); it[5] = c; it[6] = s; it[9] = -s; it[10] = c }
    fun rotY(a: Float) = identity().also { val c = cos(a); val s = sin(a); it[0] = c; it[2] = -s; it[8] = s; it[10] = c }
    fun rotZ(a: Float) = identity().also { val c = cos(a); val s = sin(a); it[0] = c; it[1] = s; it[4] = -s; it[5] = c }

    fun perspective(fovYDeg: Float, aspect: Float, near: Float, far: Float): FloatArray {
        val f = (1.0 / Math.tan(fovYDeg * Math.PI / 360.0)).toFloat()
        val o = FloatArray(16)
        o[0] = f / aspect; o[5] = f; o[10] = (far + near) / (near - far); o[11] = -1f; o[14] = 2f * far * near / (near - far)
        return o
    }

    fun lookAt(ex: Float, ey: Float, ez: Float, cx: Float, cy: Float, cz: Float): FloatArray {
        var fx = cx - ex; var fy = cy - ey; var fz = cz - ez
        val fl = sqrt(fx * fx + fy * fy + fz * fz); fx /= fl; fy /= fl; fz /= fl
        var sx = -fz; var sz = fx // f x up
        val rawSl = sqrt(sx * sx + sz * sz)
        if (rawSl < 1e-4f) { sx = 1f; sz = 0f } else { sx /= rawSl; sz /= rawSl }
        val ux = -sz * fy; val uy = sz * fx - sx * fz; val uz = sx * fy
        val o = identity()
        o[0] = sx; o[4] = 0f; o[8] = sz
        o[1] = ux; o[5] = uy; o[9] = uz
        o[2] = -fx; o[6] = -fy; o[10] = -fz
        o[12] = -(sx * ex + sz * ez); o[13] = -(ux * ex + uy * ey + uz * ez); o[14] = fx * ex + fy * ey + fz * ez
        return o
    }
}

class Mesh(val data: FloatArray) {
    val count get() = data.size / 9
}

class MeshBuilder {
    private var buf = FloatArray(4096)
    private var n = 0

    private fun put(v: FloatArray, nx: Float, ny: Float, nz: Float, r: Float, g: Float, b: Float) {
        if (n + 9 > buf.size) buf = buf.copyOf(buf.size * 2)
        buf[n++] = v[0]; buf[n++] = v[1]; buf[n++] = v[2]
        buf[n++] = nx; buf[n++] = ny; buf[n++] = nz
        buf[n++] = r; buf[n++] = g; buf[n++] = b
    }

    /** Flat shaded triangle; the normal is turned away from `inside`. */
    fun tri(a: FloatArray, b: FloatArray, c: FloatArray, color: Int, inside: FloatArray? = null) {
        val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]
        val vx = c[0] - a[0]; val vy = c[1] - a[1]; val vz = c[2] - a[2]
        var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
        val l = sqrt(nx * nx + ny * ny + nz * nz)
        if (l < 1e-7f) return
        nx /= l; ny /= l; nz /= l
        if (inside != null && nx * (a[0] - inside[0]) + ny * (a[1] - inside[1]) + nz * (a[2] - inside[2]) < 0f) {
            nx = -nx; ny = -ny; nz = -nz
        }
        val r = ((color shr 16) and 255) / 255f
        val g = ((color shr 8) and 255) / 255f
        val bl = (color and 255) / 255f
        put(a, nx, ny, nz, r, g, bl); put(b, nx, ny, nz, r, g, bl); put(c, nx, ny, nz, r, g, bl)
    }

    private fun quad(a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, color: Int, inside: FloatArray) {
        tri(a, b, c, color, inside); tri(a, c, d, color, inside)
    }

    /** Box centred at (cx,cy,cz). */
    fun box(cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float, color: Int): MeshBuilder {
        val x0 = cx - sx / 2; val x1 = cx + sx / 2; val y0 = cy - sy / 2; val y1 = cy + sy / 2; val z0 = cz - sz / 2; val z1 = cz + sz / 2
        fun p(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)
        val c = p(cx, cy, cz)
        quad(p(x0, y1, z0), p(x1, y1, z0), p(x1, y1, z1), p(x0, y1, z1), color, c)
        quad(p(x0, y0, z0), p(x1, y0, z0), p(x1, y0, z1), p(x0, y0, z1), color, c)
        quad(p(x0, y0, z1), p(x1, y0, z1), p(x1, y1, z1), p(x0, y1, z1), color, c)
        quad(p(x0, y0, z0), p(x1, y0, z0), p(x1, y1, z0), p(x0, y1, z0), color, c)
        quad(p(x0, y0, z0), p(x0, y0, z1), p(x0, y1, z1), p(x0, y1, z0), color, c)
        quad(p(x1, y0, z0), p(x1, y0, z1), p(x1, y1, z1), p(x1, y1, z0), color, c)
        return this
    }

    /** Tapered cylinder between two points (cone when r1 = 0). */
    fun tube(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, r0: Float, r1: Float, sides: Int, color: Int, caps: Boolean = true): MeshBuilder {
        var dx = bx - ax; var dy = by - ay; var dz = bz - az
        val l = sqrt(dx * dx + dy * dy + dz * dz)
        if (l < 1e-6f) return this
        dx /= l; dy /= l; dz /= l
        // two unit vectors orthogonal to the axis
        var ux: Float; var uy: Float; var uz: Float
        if (kotlin.math.abs(dy) < 0.9f) { ux = -dz; uy = 0f; uz = dx } else { ux = 1f; uy = 0f; uz = 0f }
        val dot = ux * dx + uy * dy + uz * dz
        ux -= dot * dx; uy -= dot * dy; uz -= dot * dz
        val ul = sqrt(ux * ux + uy * uy + uz * uz); ux /= ul; uy /= ul; uz /= ul
        val vx = dy * uz - dz * uy; val vy = dz * ux - dx * uz; val vz = dx * uy - dy * ux
        fun ring(px: Float, py: Float, pz: Float, r: Float, i: Int): FloatArray {
            val a = i * 6.2831855f / sides
            val c = cos(a) * r; val s = sin(a) * r
            return floatArrayOf(px + ux * c + vx * s, py + uy * c + vy * s, pz + uz * c + vz * s)
        }
        val mid = floatArrayOf((ax + bx) / 2, (ay + by) / 2, (az + bz) / 2)
        val a0 = floatArrayOf(ax, ay, az); val b0 = floatArrayOf(bx, by, bz)
        for (i in 0 until sides) {
            val p = ring(ax, ay, az, r0, i); val q = ring(ax, ay, az, r0, i + 1)
            val s = ring(bx, by, bz, r1, i + 1); val t = ring(bx, by, bz, r1, i)
            tri(p, q, s, color, mid); tri(p, s, t, color, mid)
            if (caps) { tri(a0, p, q, color, mid); tri(b0, t, s, color, mid) }
        }
        return this
    }

    /** Low poly ellipsoid. */
    fun ball(cx: Float, cy: Float, cz: Float, rx: Float, ry: Float, rz: Float, color: Int, lat: Int = 5, lon: Int = 8): MeshBuilder {
        val c = floatArrayOf(cx, cy, cz)
        fun p(i: Int, j: Int): FloatArray {
            val a = 3.1415927f * i / lat - 1.5707964f
            val b = 6.2831855f * j / lon
            return floatArrayOf(cx + cos(a) * cos(b) * rx, cy + sin(a) * ry, cz + cos(a) * sin(b) * rz)
        }
        for (i in 0 until lat) for (j in 0 until lon) {
            tri(p(i, j), p(i, j + 1), p(i + 1, j + 1), color, c)
            tri(p(i, j), p(i + 1, j + 1), p(i + 1, j), color, c)
        }
        return this
    }

    /**
     * Smooth shaded surface of revolution around +y: each ring is (y, rx, rz).
     * Shared normals hide the polygon edges, which is what makes the hero look less blocky.
     */
    fun lathe(rings: List<FloatArray>, color: Int, sides: Int = 14): MeshBuilder {
        val r = ((color shr 16) and 255) / 255f
        val g = ((color shr 8) and 255) / 255f
        val b = (color and 255) / 255f
        fun point(i: Int, j: Int): FloatArray {
            val a = 6.2831855f * j / sides
            return floatArrayOf(cos(a) * rings[i][1], rings[i][0], sin(a) * rings[i][2])
        }
        fun normal(i: Int, j: Int): FloatArray {
            val up = point(min(i + 1, rings.size - 1), j)
            val down = point(max(i - 1, 0), j)
            val a = 6.2831855f * j / sides
            val dy = up[1] - down[1]
            val radial = (up[0] - down[0]) * cos(a) + (up[2] - down[2]) * sin(a)
            var nx = cos(a) * dy; var ny = -radial; var nz = sin(a) * dy
            var l = sqrt(nx * nx + ny * ny + nz * nz)
            if (l < 1e-6f) { nx = 0f; ny = if (i == 0) -1f else 1f; nz = 0f; l = 1f }
            return floatArrayOf(nx / l, ny / l, nz / l)
        }
        fun emit(i: Int, j: Int) {
            val nm = normal(i, j)
            put(point(i, j), nm[0], nm[1], nm[2], r, g, b)
        }
        for (i in 0 until rings.size - 1) for (j in 0 until sides) {
            emit(i, j); emit(i, j + 1); emit(i + 1, j + 1)
            emit(i, j); emit(i + 1, j + 1); emit(i + 1, j)
        }
        return this
    }

    fun build() = Mesh(buf.copyOf(n))
}

private fun mesh(f: MeshBuilder.() -> Unit): Mesh = MeshBuilder().apply(f).build()

/** All prefabs, baked once. Names are the draw keys used by the scene. */
object R3Lib {
    private const val W = 0xFFFFFF

    val meshes: Map<String, Mesh> by lazy { build() }

    private fun build(): Map<String, Mesh> {
        val m = HashMap<String, Mesh>()
        // ---- unit shapes (tinted per draw)
        m["box"] = mesh { box(0f, 0f, 0f, 1f, 1f, 1f, W) }
        m["ball"] = mesh { ball(0f, 0f, 0f, 0.5f, 0.5f, 0.5f, W, 6, 9) }
        // limb: hangs from the origin down to y = -1
        m["limb"] = mesh { tube(0f, 0f, 0f, 0f, -1f, 0f, 0.5f, 0.36f, 7, W) }
        m["cone"] = mesh { tube(0f, 0f, 0f, 0f, 1f, 0f, 0.5f, 0f, 9, W) }
        m["disc"] = mesh { tube(0f, 0f, 0f, 0f, 0.02f, 0f, 0.5f, 0.5f, 12, W) }
        m["coin"] = mesh {
            tube(0f, 0f, -0.05f, 0f, 0f, 0.05f, 0.27f, 0.27f, 10, 0xFFC93C)
            tube(0f, 0f, -0.07f, 0f, 0f, 0.07f, 0.14f, 0.14f, 8, 0xFFF1A8)
        }
        m["ring"] = mesh {
            for (i in 0 until 14) {
                val a = i * 6.2831855f / 14; val b = (i + 1) * 6.2831855f / 14
                tube(cos(a) * 0.55f, sin(a) * 0.55f, 0f, cos(b) * 0.55f, sin(b) * 0.55f, 0f, 0.06f, 0.06f, 5, W, false)
            }
        }
        // ---- people (smooth)
        fun ring(y: Float, rx: Float, rz: Float = rx) = floatArrayOf(y, rx, rz)
        m["sball"] = mesh {
            lathe((0..10).map { val a = 3.1415927f * it / 10 - 1.5707964f; ring(sin(a) * 0.5f, cos(a) * 0.5f) }, W)
        }
        // Athletic tapered muscle limb: hangs from origin to y = -1 with smooth rounded joints
        m["slimb"] = mesh {
            lathe(listOf(
                ring(-1.04f, 0f), ring(-1.00f, 0.22f, 0.23f), ring(-0.86f, 0.25f, 0.27f),
                ring(-0.58f, 0.34f, 0.37f), ring(-0.34f, 0.44f, 0.48f),
                ring(-0.14f, 0.48f, 0.50f), ring(0.02f, 0.34f, 0.36f), ring(0.07f, 0f)
            ), W, 14)
        }
        // Natural athletic torso: hips (y = 0) -> tapered waist -> ribcage -> broad chest/shoulders -> neck base
        m["torso"] = mesh {
            lathe(listOf(
                ring(-0.04f, 0f), ring(0f, 0.34f, 0.25f), ring(0.14f, 0.36f, 0.26f),
                ring(0.32f, 0.31f, 0.23f), ring(0.50f, 0.39f, 0.27f),
                ring(0.70f, 0.48f, 0.29f), ring(0.84f, 0.50f, 0.28f),
                ring(0.95f, 0.36f, 0.23f), ring(1.02f, 0.14f, 0.13f), ring(1.04f, 0f)
            ), W, 18)
        }
        // Natural human skull & tapered jawline
        m["head"] = mesh {
            lathe(listOf(
                ring(-0.50f, 0f), ring(-0.46f, 0.16f, 0.20f), ring(-0.34f, 0.29f, 0.33f),
                ring(-0.16f, 0.38f, 0.42f), ring(0.08f, 0.41f, 0.45f),
                ring(0.28f, 0.39f, 0.43f), ring(0.43f, 0.28f, 0.31f), ring(0.51f, 0f)
            ), W, 18)
        }
        // Sculpted athletic running sneaker (points toward -Z)
        m["shoe"] = mesh {
            box(0f, -0.05f, -0.09f, 0.24f, 0.08f, 0.48f, 0xF4F7FF) // white midsole
            box(0f, 0.02f, -0.04f, 0.22f, 0.12f, 0.36f, W) // upper body
            box(0f, -0.01f, -0.25f, 0.20f, 0.08f, 0.16f, W) // rounded toe box
            box(0f, 0.07f, 0.10f, 0.22f, 0.14f, 0.12f, W) // heel collar
        }
        // ---- mountain, sea, space, underwater
        m["peak"] = mesh { tube(0f, 0f, 0f, 0f, 7f, 0f, 4.2f, 0f, 7, 0x7C7F8C); tube(0f, 4.6f, 0f, 0f, 7.05f, 0f, 1.45f, 0f, 7, 0xF2F6FF) }
        m["palm"] = mesh {
            tube(0f, 0f, 0f, 0.5f, 3.6f, 0f, 0.2f, 0.13f, 7, 0x8B6A3E)
            for (i in 0 until 6) { val a = i * 1.047f; tube(0.5f, 3.6f, 0f, 0.5f + cos(a) * 1.7f, 3.1f, sin(a) * 1.7f, 0.2f, 0.02f, 4, 0x2F9E5A) }
        }
        m["boat"] = mesh {
            box(0f, 0.25f, 0f, 1.1f, 0.5f, 2.6f, 0x8A4B2A); tube(0f, 0.5f, 0f, 0f, 3f, 0f, 0.06f, 0.05f, 5, 0x5B3D22)
            tube(0f, 1f, 0.1f, 0f, 3f, 0.1f, 0.9f, 0f, 3, 0xF4F1EA)
        }
        m["pylon"] = mesh {
            box(0f, 2.4f, 0f, 0.5f, 4.8f, 0.5f, 0x8C93A8); box(0f, 4.8f, 0f, 1.6f, 0.14f, 0.3f, 0x8C93A8)
            box(0f, 2.6f, 0.27f, 0.1f, 3.6f, 0.04f, 0x3DE0FF)
        }
        m["coral"] = mesh {
            tube(0f, 0f, 0f, 0f, 1.1f, 0f, 0.2f, 0.12f, 6, 0xFF6F91); tube(0f, 0.5f, 0f, 0.6f, 1.2f, 0f, 0.12f, 0.08f, 5, 0xFF6F91)
            tube(0f, 0.3f, 0f, -0.55f, 0.9f, 0.1f, 0.12f, 0.08f, 5, 0xFF9671); ball(0.7f, 0.25f, 0.3f, 0.4f, 0.3f, 0.4f, 0xB05CD6)
        }
        m["weed"] = mesh {
            for (k in 0..2) { var x = k * 0.25f - 0.25f; for (i in 0..4) { val nx = x + (if (i % 2 == 0) 0.18f else -0.18f); tube(x, i * 0.55f, k * 0.1f, nx, (i + 1) * 0.55f, k * 0.1f, 0.09f, 0.06f, 4, 0x2E9E6B); x = nx } }
        }
        m["fish"] = mesh { ball(0f, 0f, 0f, 0.4f, 0.24f, 0.14f, 0xFFB43C); tube(-0.3f, 0f, 0f, -0.65f, 0f, 0f, 0.02f, 0.24f, 4, 0xFF7A3C); ball(0.25f, 0.07f, 0.12f, 0.05f, 0.05f, 0.04f, 0x10141F) }

        // ---- jungle
        for (v in 0..2) m["tree$v"] = mesh {
            val h = 4.2f + v * 1.1f
            tube(0f, 0f, 0f, 0.15f * (v - 1), h, 0f, 0.42f, 0.24f, 7, 0x6B4A2B)
            tube(0f, h * 0.55f, 0f, 1.3f, h * 0.75f, 0.2f, 0.14f, 0.07f, 5, 0x6B4A2B)
            tube(0f, h * 0.45f, 0f, -1.1f, h * 0.68f, -0.4f, 0.13f, 0.06f, 5, 0x6B4A2B)
            for (k in 0..3) tube(0f, 0.5f, 0f, cos(k * 1.6f) * 0.8f, 0f, sin(k * 1.6f) * 0.8f, 0.16f, 0.05f, 5, 0x5B3D22)
            ball(0.1f, h + 0.2f, 0f, 1.7f, 1.1f, 1.7f, 0x2F8F46)
            ball(1.35f, h * 0.78f, 0.25f, 0.85f, 0.6f, 0.85f, 0x3DAA52)
            ball(-1.15f, h * 0.71f, -0.4f, 0.8f, 0.55f, 0.8f, 0x25743A)
            ball(-0.5f, h + 0.95f, 0.3f, 1.0f, 0.75f, 1.0f, 0x4CBB5C)
            tube(1.3f, h * 0.72f, 0.2f, 1.3f, h * 0.35f, 0.2f, 0.03f, 0.02f, 4, 0x3E7D32)
        }
        m["bush"] = mesh {
            ball(0f, 0.3f, 0f, 0.6f, 0.45f, 0.6f, 0x2E8B45); ball(0.45f, 0.22f, 0.1f, 0.4f, 0.3f, 0.4f, 0x45A857)
            ball(-0.4f, 0.2f, -0.1f, 0.38f, 0.28f, 0.38f, 0x256E38); ball(0.1f, 0.68f, 0.2f, 0.09f, 0.09f, 0.09f, 0xFF6B9A)
        }
        m["rock"] = mesh { ball(0f, 0.35f, 0f, 0.8f, 0.55f, 0.65f, 0x8A8F96, 4, 6); ball(0.5f, 0.18f, 0.3f, 0.4f, 0.3f, 0.35f, 0x767B82, 3, 5) }
        // ---- village road
        for (v in 0..2) m["house$v"] = mesh {
            val wall = intArrayOf(0xE8C39E, 0xB7D3E0, 0xE7A6A1)[v]
            val h = 2.4f + v * 0.9f
            box(0f, h / 2, 0f, 3.2f, h, 3.2f, wall)
            tube(0f, h, 0f, 0f, h + 1.3f, 0f, 2.6f, 0f, 4, 0xB4503C)
            for (k in -1..1 step 2) box(k * 0.75f, h * 0.62f, 1.62f, 0.7f, 0.7f, 0.06f, 0x35516B)
            box(0f, 0.55f, 1.62f, 0.75f, 1.1f, 0.06f, 0x6A4326)
        }
        m["lamp"] = mesh { tube(0f, 0f, 0f, 0f, 3.4f, 0f, 0.09f, 0.06f, 6, 0x39414D); box(0f, 3.45f, 0f, 0.6f, 0.14f, 0.3f, 0x39414D); box(0f, 3.34f, 0f, 0.42f, 0.1f, 0.22f, 0xFFE9A6) }
        // ---- desert
        m["cactus"] = mesh {
            tube(0f, 0f, 0f, 0f, 2.3f, 0f, 0.28f, 0.24f, 7, 0x3F8F5A); ball(0f, 2.3f, 0f, 0.24f, 0.24f, 0.24f, 0x3F8F5A)
            tube(0f, 1.0f, 0f, 0.75f, 1.0f, 0f, 0.15f, 0.15f, 6, 0x3F8F5A); tube(0.75f, 1.0f, 0f, 0.75f, 1.75f, 0f, 0.15f, 0.13f, 6, 0x3F8F5A)
            tube(0f, 1.45f, 0f, -0.6f, 1.45f, 0f, 0.13f, 0.13f, 6, 0x3F8F5A); tube(-0.6f, 1.45f, 0f, -0.6f, 1.95f, 0f, 0.13f, 0.11f, 6, 0x3F8F5A)
        }
        m["mesa"] = mesh { tube(0f, 0f, 0f, 0f, 3f, 0f, 3.2f, 2.3f, 7, 0xC2743F); tube(0f, 3f, 0f, 0f, 5f, 0f, 2.0f, 1.3f, 7, 0xD98F52) }
        // ---- snow
        m["pine"] = mesh {
            tube(0f, 0f, 0f, 0f, 1f, 0f, 0.2f, 0.17f, 6, 0x5B3D22)
            for (k in 0..2) {
                val y = 0.8f + k * 0.95f; val r = 1.35f - k * 0.3f
                tube(0f, y, 0f, 0f, y + 1.35f, 0f, r, 0f, 8, 0x2C6E5A)
                tube(0f, y + 0.8f, 0f, 0f, y + 1.38f, 0f, r * 0.42f, 0f, 8, 0xF2F8FF)
            }
        }
        m["ice"] = mesh { tube(0f, 0f, 0f, 0.1f, 2.6f, 0f, 0.55f, 0f, 5, 0xBFE8FF); tube(0.55f, 0f, 0.2f, 0.9f, 1.5f, 0.2f, 0.35f, 0f, 5, 0x9FD6F7) }
        // ---- moon / space
        m["crater"] = mesh {
            for (i in 0 until 10) {
                val a = i * 0.6283f
                ball(cos(a) * 1.2f, 0.05f, sin(a) * 1.2f, 0.45f, 0.24f, 0.45f, 0x9A9CA8, 3, 5)
            }
        }
        m["dish"] = mesh {
            tube(0f, 0f, 0f, 0f, 1.8f, 0f, 0.14f, 0.1f, 6, 0xC9CDD8); tube(0f, 1.8f, 0f, 0.35f, 2.35f, 0f, 0.1f, 0.95f, 10, 0xE4E7EF)
            ball(0.55f, 2.65f, 0f, 0.14f, 0.14f, 0.14f, 0xFF5A5A); box(-1.1f, 0.6f, 0f, 1.3f, 0.06f, 0.8f, 0x2B4C9B)
        }
        // ---- obstacles (origin on the ground, ~1.6 wide)
        m["log"] = mesh { tube(-0.8f, 0.3f, 0f, 0.8f, 0.3f, 0f, 0.3f, 0.3f, 9, 0x8B5A2B); ball(0.3f, 0.6f, 0f, 0.14f, 0.1f, 0.14f, 0x4CBB5C) }
        m["barrier"] = mesh {
            box(-0.72f, 0.3f, 0f, 0.12f, 0.6f, 0.3f, 0x39414D); box(0.72f, 0.3f, 0f, 0.12f, 0.6f, 0.3f, 0x39414D)
            for (i in 0 until 6) box(-0.625f + i * 0.25f, 0.44f, 0f, 0.25f, 0.28f, 0.14f, if (i % 2 == 0) 0xFF5A36 else 0xFFF3E0)
        }
        m["snowpile"] = mesh { ball(0f, 0.12f, 0f, 0.85f, 0.45f, 0.5f, 0xF4FAFF); ball(0.4f, 0.3f, 0f, 0.35f, 0.28f, 0.35f, 0xDDEEFF) }
        m["moonrock"] = mesh { ball(0f, 0.25f, 0f, 0.8f, 0.38f, 0.5f, 0x777A88, 3, 6) }
        m["highbranch"] = mesh {
            tube(-1.05f, 0f, 0f, -0.9f, 2.0f, 0f, 0.13f, 0.1f, 6, 0x6B4A2B)
            tube(-1.0f, 1.6f, 0f, 0.95f, 1.45f, 0f, 0.22f, 0.15f, 7, 0x6B4A2B)
            for (i in 0..3) ball(-0.6f + i * 0.45f, 1.75f, 0f, 0.3f, 0.24f, 0.3f, if (i % 2 == 0) 0x2F8F46 else 0x4CBB5C)
        }
        m["gate"] = mesh {
            box(-0.95f, 1f, 0f, 0.14f, 2f, 0.14f, 0x39414D); box(0.95f, 1f, 0f, 0.14f, 2f, 0.14f, 0x39414D)
            box(0f, 1.55f, 0f, 1.9f, 0.6f, 0.14f, 0x2F6FD0); box(0f, 1.55f, 0.08f, 1.5f, 0.14f, 0.02f, 0xFFFFFF)
        }
        m["icearch"] = mesh {
            tube(-0.95f, 0f, 0f, -0.8f, 1.6f, 0f, 0.18f, 0.14f, 6, 0xBFE8FF); tube(0.95f, 0f, 0f, 0.8f, 1.6f, 0f, 0.18f, 0.14f, 6, 0xBFE8FF)
            box(0f, 1.6f, 0f, 1.8f, 0.4f, 0.3f, 0x9FD6F7)
            for (i in 0..4) tube(-0.6f + i * 0.3f, 1.42f, 0f, -0.6f + i * 0.3f, 1.1f, 0f, 0.09f, 0f, 5, 0xE6F7FF)
        }
        m["laser"] = mesh {
            box(-0.95f, 0.85f, 0f, 0.2f, 1.7f, 0.3f, 0xC9CDD8); box(0.95f, 0.85f, 0f, 0.2f, 1.7f, 0.3f, 0xC9CDD8)
            box(0f, 1.4f, 0f, 1.7f, 0.12f, 0.08f, 0xFF3D7F); box(0f, 1.65f, 0f, 1.7f, 0.06f, 0.06f, 0x3DE0FF)
        }
        m["trunk"] = mesh {
            tube(0f, 0f, 0f, 0.1f, 3.4f, 0f, 0.72f, 0.5f, 9, 0x6B4A2B); ball(0.1f, 3.6f, 0f, 1.0f, 0.65f, 1.0f, 0x2F8F46)
            tube(0f, 0.9f, 0.6f, 0f, 1.7f, 0.66f, 0.16f, 0.1f, 6, 0x3B2714)
        }
        m["car"] = mesh {
            box(0f, 0.55f, 0f, 1.5f, 0.55f, 2.4f, 0xE8473F); box(0f, 1.08f, 0.15f, 1.3f, 0.5f, 1.25f, 0xF26A5F)
            box(0f, 1.1f, 0.79f, 1.1f, 0.36f, 0.04f, 0xAEE3FF)
            for (sx in -1..1 step 2) for (sz in -1..1 step 2) tube(sx * 0.7f, 0.3f, sz * 0.75f, sx * 0.86f, 0.3f, sz * 0.75f, 0.3f, 0.3f, 9, 0x1D2027)
            box(-0.45f, 0.62f, 1.22f, 0.3f, 0.14f, 0.03f, 0xFF2D2D); box(0.45f, 0.62f, 1.22f, 0.3f, 0.14f, 0.03f, 0xFF2D2D)
        }
        m["boulder"] = mesh { ball(0f, 0.8f, 0f, 0.82f, 0.82f, 0.82f, 0xB0693A, 5, 7); ball(0.3f, 1.35f, 0.4f, 0.25f, 0.2f, 0.25f, 0xC9854F, 3, 5) }
        m["icepillar"] = mesh { tube(0f, 0f, 0f, 0f, 2.6f, 0f, 0.7f, 0.35f, 6, 0xA8DBF5); tube(0f, 2.6f, 0f, 0f, 3.3f, 0f, 0.35f, 0f, 6, 0xE6F7FF) }
        m["crate"] = mesh {
            box(0f, 0.7f, 0f, 1.4f, 1.4f, 1.0f, 0x8F95A8); box(0f, 0.7f, 0.52f, 1.2f, 0.14f, 0.02f, 0xFFB02E)
            box(0f, 1.6f, 0f, 0.8f, 0.4f, 0.7f, 0x6F7589); ball(0f, 1.9f, 0f, 0.14f, 0.14f, 0.14f, 0x3DE0FF)
        }
        m["pit"] = mesh {
            tube(0f, -0.02f, 0f, 0f, 0.04f, 0f, 0.85f, 0.85f, 12, 0x14100C)
            for (i in 0 until 9) { val a = i * 0.698f; ball(cos(a) * 0.86f, 0.04f, sin(a) * 0.86f, 0.17f, 0.11f, 0.17f, 0x8A6A45, 3, 5) }
        }
        m["whirl"] = mesh {
            for (i in 0 until 26) {
                val a = i * 0.55f; val r = 0.85f - i * 0.03f
                ball(cos(a) * r, 0.08f, sin(a) * r, 0.13f, 0.06f, 0.13f, if (i % 2 == 0) 0xEAFBFF else 0x1D6FA5, 3, 5)
            }
        }
        // ---- branch traversal
        m["anchor"] = mesh {
            tube(-0.85f, 0f, 0f, 0.85f, 0f, 0f, 0.15f, 0.13f, 8, W)
            tube(-0.85f, 0f, 0f, -1.5f, 0.55f, 0f, 0.13f, 0.08f, 6, W)
        }
        m["leaves"] = mesh {
            ball(-1.4f, 0.75f, 0f, 0.5f, 0.35f, 0.5f, 0x2F8F46); ball(0.95f, 0.15f, 0f, 0.3f, 0.22f, 0.3f, 0x4CBB5C)
            tube(-0.4f, 0f, 0f, -0.4f, 3.5f, 0f, 0.035f, 0.035f, 4, 0x3E7D32, false)
            tube(0.55f, 0f, 0f, 0.55f, 3.5f, 0f, 0.035f, 0.035f, 4, 0x3E7D32, false)
        }
        // ---- power-ups
        m["p_magnet"] = mesh {
            tube(-0.22f, -0.2f, 0f, -0.22f, 0.15f, 0f, 0.1f, 0.1f, 7, 0xFF3D5A); tube(0.22f, -0.2f, 0f, 0.22f, 0.15f, 0f, 0.1f, 0.1f, 7, 0xFF3D5A)
            tube(-0.22f, 0.15f, 0f, 0f, 0.34f, 0f, 0.1f, 0.1f, 7, 0xFF3D5A); tube(0f, 0.34f, 0f, 0.22f, 0.15f, 0f, 0.1f, 0.1f, 7, 0xFF3D5A)
            box(-0.22f, -0.26f, 0f, 0.2f, 0.12f, 0.2f, 0xF2F4FA); box(0.22f, -0.26f, 0f, 0.2f, 0.12f, 0.2f, 0xF2F4FA)
        }
        m["p_shield"] = mesh { tube(0f, 0.05f, 0f, 0f, 0.35f, 0f, 0.32f, 0.3f, 6, 0x3DC8FF); tube(0f, 0.05f, 0f, 0f, -0.4f, 0f, 0.32f, 0f, 6, 0x3DC8FF); ball(0f, 0.05f, 0f, 0.16f, 0.16f, 0.34f, 0xFFFFFF) }
        m["p_board"] = mesh { box(0f, 0f, 0f, 0.75f, 0.08f, 0.3f, 0x8B5CFF); box(0.42f, 0.07f, 0f, 0.16f, 0.07f, 0.3f, 0xB99BFF); ball(-0.25f, -0.09f, 0f, 0.08f, 0.08f, 0.2f, 0xFFFFFF); ball(0.25f, -0.09f, 0f, 0.08f, 0.08f, 0.2f, 0xFFFFFF) }
        m["p_double"] = mesh { ball(0f, 0f, 0f, 0.3f, 0.38f, 0.3f, 0xFFD23D, 4, 4); ball(0f, 0f, 0f, 0.42f, 0.08f, 0.42f, 0xFF9F1C, 3, 8) }
        // ---- rides (under the hero's feet)
        m["board"] = mesh { box(0f, 0f, 0f, 0.7f, 0.09f, 1.7f, W); tube(0f, 0f, -0.85f, 0f, 0.12f, -1.15f, 0.3f, 0.05f, 6, W) }
        m["raft"] = mesh { for (i in -2..2) tube(i * 0.3f, 0f, -0.9f, i * 0.3f, 0f, 0.9f, 0.15f, 0.15f, 7, W) }
        SpaceMeshes.addInto(m)
        return m
    }
}

/** GLSL ES 1.00 shaders (OpenGL ES 2.0, available on every supported phone). */
object R3Shaders {
    const val VERT = """
uniform mat4 uViewProj;
uniform mat4 uModel;
uniform vec3 uTint;
uniform float uEmis;
uniform float uSun;
uniform vec2 uFog;
attribute vec3 aPos;
attribute vec3 aNormal;
attribute vec3 aColor;
varying vec3 vColor;
varying float vFog;
void main() {
    vec4 world = uModel * vec4(aPos, 1.0);
    vec3 n = normalize(mat3(uModel[0].xyz, uModel[1].xyz, uModel[2].xyz) * aNormal);
    float key = max(dot(n, vec3(0.37, 0.84, 0.40)), 0.0);
    float rim = max(dot(n, vec3(-0.60, 0.20, -0.77)), 0.0);
    vec3 light = (vec3(0.52, 0.55, 0.66) + vec3(0.62, 0.55, 0.42) * key) * (0.45 + 0.55 * uSun) + vec3(0.10, 0.20, 0.30) * rim;
    vColor = aColor * uTint * mix(light, vec3(1.0), uEmis);
    gl_Position = uViewProj * world;
    vFog = clamp((gl_Position.w - uFog.x) / (uFog.y - uFog.x), 0.0, 1.0);
}
"""
    const val FRAG = """
precision mediump float;
uniform vec3 uFogColor;
uniform float uAlpha;
varying vec3 vColor;
varying float vFog;
void main() {
    gl_FragColor = vec4(mix(vColor, uFogColor, vFog), uAlpha);
}
"""
    const val SKY_VERT = """
attribute vec2 aXy;
varying float vY;
void main() {
    vY = aXy.y;
    gl_Position = vec4(aXy, 0.999, 1.0);
}
"""
    const val SKY_FRAG = """
precision mediump float;
uniform vec3 uTop;
uniform vec3 uBottom;
varying float vY;
void main() {
    gl_FragColor = vec4(mix(uBottom, uTop, smoothstep(0.25, 0.95, vY)), 1.0);
}
"""
}
