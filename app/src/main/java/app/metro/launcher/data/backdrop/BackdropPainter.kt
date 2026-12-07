package app.metro.launcher.data.backdrop

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Metro's own backdrops, painted from scratch: no source artwork. Each design is tinted from the accent and seeded by
 * its own constant, so the same accent always gives the same pixels. Pure Kotlin: returns opaque ARGB pixels.
 */
object BackdropPainter {
    const val WIDTH = 960
    const val HEIGHT = 540

    /** Bump when any design changes so cached files are regenerated. */
    const val VERSION = 2

    enum class Design(val id: String, val title: String, val seed: Int) {
        ORBIT("orbit", "Orbit", 0x0B17),
        AURORA("aurora", "Aurora", 0xA402),
        BEAMS("beams", "Beams", 0xBEA5),
        NEBULA("nebula", "Nebula", 0x4EB1),
    }

    fun paint(design: Design, accentArgb: Int, w: Int = WIDTH, h: Int = HEIGHT): IntArray {
        val out = IntArray(w * h)
        val p = Palette(accentArgb)
        val n = Noise(design.seed)
        when (design) {
            Design.ORBIT -> orbit(out, w, h, p, n)
            Design.AURORA -> aurora(out, w, h, p, n)
            Design.BEAMS -> beams(out, w, h, p, n)
            Design.NEBULA -> nebula(out, w, h, p, n)
        }
        return out
    }

    // ---- Orbit: a planet limb with an atmosphere rim, noise clouds and a star field ----

    private fun orbit(out: IntArray, w: Int, h: Int, p: Palette, n: Noise) {
        val stars = Stars(w, h, n, Random(n.seed), density = 0.0016f, bright = 34)
        val cx = w * 0.66f
        val cy = h * 2.9f
        val r = h * 2.45f
        // Light from above and the left, slightly in front: the visible cap is lit, the limb glows.
        val lx = -0.40f; val ly = -0.80f; val lz = 0.45f
        val ocean = p.shade(0.22f)
        val cloud = p.tint(0.30f).also { for (k in 0..2) it[k] *= 0.75f }
        val haze = p.brightTint(0.35f)
        val c = FloatArray(3)
        for (y in 0 until h) for (x in 0 until w) {
            val dx = x - cx
            val dy = y - cy
            val d = sqrt(dx * dx + dy * dy)
            // Space: a faint accent wash fading downwards.
            val wash = 0.07f * (1f - y / h.toFloat())
            c[0] = p.r * wash; c[1] = p.g * wash; c[2] = p.b * wash
            if (d < r) {
                val nx = dx / r
                val ny = dy / r
                val nz = sqrt(max(0f, 1f - nx * nx - ny * ny))
                val lit = max(0f, nx * lx + ny * ly + nz * lz)
                // Sampling the noise at the 3D surface point foreshortens the clouds towards the limb.
                val s = 13f
                val f = n.fbm(nx * s + nz * 0.6f * s, ny * s * 0.45f + nz * 1.6f * s, 6)
                val clouds = smooth(0.52f, 0.80f, f) * 0.55f
                val shade = 0.04f + 0.96f * lit
                for (k in 0..2) c[k] = (ocean[k] * (0.6f + 0.7f * f) * (1f - clouds) + cloud[k] * clouds) * shade
                // Thin bright rim just inside the limb, on the lit side.
                val rim = exp(-(r - d) / (h * 0.010f)) * (0.25f + 0.75f * lit.coerceAtLeast(-ny * 0.9f))
                for (k in 0..2) c[k] += haze[k] * rim * 0.9f
            } else {
                val up = (-dy / d).coerceIn(0f, 1f)
                val litSide = 0.35f + 0.65f * up * (0.6f + 0.4f * (-dx / d).coerceIn(-1f, 1f))
                val near = exp(-(d - r) / (h * 0.022f))
                val halo = exp(-(d - r) / (h * 0.16f))
                for (k in 0..2) c[k] += (haze[k] * near * 0.85f + p.bright[k] * halo * 0.16f) * litSide
                val star = stars.at(x, y) * (1f - min(1f, halo * 1.6f))
                for (k in 0..2) c[k] += star
            }
            put(out, x, y, w, c, n)
        }
    }

    // ---- Aurora: soft curtains along sine ribbons ----

    private fun aurora(out: IntArray, w: Int, h: Int, p: Palette, n: Noise) {
        val stars = Stars(w, h, n, Random(n.seed), density = 0.0009f, bright = 14)
        val rnd = Random(n.seed + 7)
        val colors = arrayOf(p.bright, p.hueBright(40f), p.hueBright(-35f))
        class Ribbon(val base: Float, val a1: Float, val k1: Float, val p1: Float, val a2: Float, val k2: Float, val p2: Float,
                     val up: Float, val down: Float, val gain: Float, val col: FloatArray)
        val ribbons = List(3) { i ->
            Ribbon(
                base = h * (0.38f + 0.19f * i), a1 = h * (0.06f + rnd.nextFloat() * 0.05f), k1 = (1.1f + rnd.nextFloat()) * 2f * PI.toFloat() / w,
                p1 = rnd.nextFloat() * 6.28f, a2 = h * 0.025f, k2 = (3f + rnd.nextFloat() * 2f) * 2f * PI.toFloat() / w, p2 = rnd.nextFloat() * 6.28f,
                up = h * (0.15f - 0.03f * i), down = h * 0.018f, gain = 0.62f - 0.16f * i, col = colors[i],
            )
        }
        val c = FloatArray(3)
        for (y in 0 until h) for (x in 0 until w) {
            val t = y / h.toFloat()
            val sky = 0.05f * (1f - t) + 0.02f
            c[0] = p.r * sky * 0.6f; c[1] = p.g * sky * 0.6f; c[2] = p.b * sky * 0.6f
            var e0 = 0f; var e1 = 0f; var e2 = 0f
            for (rb in ribbons) {
                val yc = rb.base + rb.a1 * sin(x * rb.k1 + rb.p1) + rb.a2 * sin(x * rb.k2 + rb.p2)
                val dy = y - yc
                // A bright lower hem with faint rays rising from it: the curtain shape.
                val hem = exp(-(dy / (if (dy > 0) rb.down else rb.down * 3f)).let { it * it })
                val rays = if (dy < 0) exp(dy / rb.up) else 0f
                if (hem + rays < 0.002f) continue
                val streak = n.fbm(x * 0.07f + rb.p1, y * 0.004f, 3)
                val along = 0.25f + 0.75f * n.fbm(x * 0.004f + rb.p2 * 3f, rb.base * 0.01f, 3)
                val v = (hem * (0.7f + 0.3f * streak) + rays * 1.1f * streak * sqrt(streak)) * along * rb.gain
                e0 += rb.col[0] * v; e1 += rb.col[1] * v; e2 += rb.col[2] * v
            }
            // Soft-clip the additive glow so overlaps stay in range.
            c[0] += 1f - exp(-e0 * 0.9f); c[1] += 1f - exp(-e1 * 0.9f); c[2] += 1f - exp(-e2 * 0.9f)
            val star = stars.at(x, y) * (1f - min(1f, (e0 + e1 + e2) * 1.5f))
            for (k in 0..2) c[k] += star
            put(out, x, y, w, c, n)
        }
    }

    // ---- Beams: diagonal accent bands at 4-12% ----

    private fun beams(out: IntArray, w: Int, h: Int, p: Palette, n: Noise) {
        val rnd = Random(n.seed)
        val angle = 30f * PI.toFloat() / 180f
        val sa = sin(angle)
        val ca = cos(angle)
        val span = w * sa + h * ca
        class Band(val centre: Float, val half: Float, val soft: Float, val alpha: Float, val col: FloatArray)
        val bands = List(11) {
            Band(
                centre = rnd.nextFloat() * span,
                half = 6f + rnd.nextFloat() * rnd.nextFloat() * 110f,
                // Mostly crisp edges, a few blurred into light shafts.
                soft = 1.2f + rnd.nextFloat().let { it * it * it } * 45f,
                alpha = 0.04f + rnd.nextFloat() * 0.08f,
                col = p.brightTint(rnd.nextFloat() * 0.35f),
            )
        }
        val c = FloatArray(3)
        for (y in 0 until h) for (x in 0 until w) {
            // Near-black base with the accent pooling at the top right.
            val gx = x / w.toFloat()
            val gy = y / h.toFloat()
            val pool = 0.09f * exp(-((1f - gx) * (1f - gx) * 2.2f + gy * gy * 3f))
            for (k in 0..2) c[k] = p.c[k] * 0.03f + p.bright[k] * pool
            val u = x * sa + y * ca
            // Bands fade out towards the lower left.
            val along = (0.25f + 0.75f * (x * ca - y * sa + h * sa) / (w * ca + h * sa)).coerceIn(0f, 1f)
            for (b in bands) {
                val edge = smooth(b.half + b.soft, b.half - b.soft, abs(u - b.centre))
                if (edge <= 0f) continue
                val a = b.alpha * edge * along
                for (k in 0..2) c[k] += (b.col[k] - c[k]) * a
            }
            put(out, x, y, w, c, n)
        }
    }

    // ---- Nebula: domain-warped fractal noise through a dark palette, with stars ----

    private fun nebula(out: IntArray, w: Int, h: Int, p: Palette, n: Noise) {
        val stars = Stars(w, h, n, Random(n.seed), density = 0.0014f, bright = 26)
        val deep = p.shade(0.12f)
        val mid = p.hue(-28f).also { for (k in 0..2) it[k] *= 0.55f }
        val alt = p.hue(64f).also { for (k in 0..2) it[k] *= 0.5f }
        val peak = p.tint(0.35f)
        val c = FloatArray(3)
        val aspect = w / h.toFloat()
        for (y in 0 until h) for (x in 0 until w) {
            val px = x / w.toFloat() * 2.6f * aspect / 2.34f
            val py = y / h.toFloat() * 1.15f
            val qx = n.fbm(px, py, 4)
            val qy = n.fbm(px + 5.2f, py + 1.3f, 4)
            val v = n.fbm(px + 3.5f * qx, py + 3.5f * qy, 5)
            val dens = smooth(0.32f, 0.86f, v).pow(1.4f)
            val mixAlt = smooth(0.35f, 0.7f, qx)
            for (k in 0..2) {
                val body = mid[k] + (alt[k] - mid[k]) * mixAlt
                var col = deep[k] * smooth(0f, 0.3f, dens)
                col += (body - col) * smooth(0.15f, 0.7f, dens)
                col += (peak[k] - col) * smooth(0.75f, 1f, dens) * 0.6f
                c[k] = col * 0.9f
            }
            val star = stars.at(x, y) * (1f - dens * 0.7f)
            for (k in 0..2) c[k] += star
            put(out, x, y, w, c, n)
        }
    }

    // ---- shared pieces ----

    private fun smooth(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Packs with a ±1 LSB dither so the x2 upscale shows no banding in the dark gradients. */
    private fun put(out: IntArray, x: Int, y: Int, w: Int, c: FloatArray, n: Noise) {
        val d = n.hash(x * 3 + 11, y * 5 + 7) - 0.5f
        fun ch(v: Float) = (v * 255f + d).let { if (it < 0f) 0 else if (it > 255f) 255 else it.toInt() }
        out[y * w + x] = (0xFF shl 24) or (ch(c[0]) shl 16) or (ch(c[1]) shl 8) or ch(c[2])
    }

    /** The accent and colours derived from it, as 0..1 RGB. */
    private class Palette(argb: Int) {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val c = floatArrayOf(r, g, b)

        fun shade(f: Float) = floatArrayOf(r * f, g * f, b * f)
        fun tint(f: Float) = floatArrayOf(r + (1f - r) * f, g + (1f - g) * f, b + (1f - b) * f)

        /** The accent raised to full value (dark accents would otherwise glow dimly). */
        val bright: FloatArray = max(r, max(g, b)).let { m -> if (m < 1e-4f) floatArrayOf(1f, 1f, 1f) else floatArrayOf(r / m, g / m, b / m) }

        fun brightTint(f: Float) = FloatArray(3) { bright[it] + (1f - bright[it]) * f }

        fun hueBright(deg: Float): FloatArray {
            val h = hue(deg)
            val m = max(h[0], max(h[1], h[2]))
            return if (m < 1e-4f) bright.copyOf() else FloatArray(3) { h[it] / m }
        }

        /** The accent with its hue turned by [deg], same saturation and value. */
        fun hue(deg: Float): FloatArray {
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            val delta = mx - mn
            if (delta < 1e-4f) return c.copyOf()
            var hDeg = when (mx) {
                r -> 60f * (((g - b) / delta) % 6f)
                g -> 60f * ((b - r) / delta + 2f)
                else -> 60f * ((r - g) / delta + 4f)
            } + deg
            hDeg = ((hDeg % 360f) + 360f) % 360f
            val s = delta / mx
            val cc = mx * s
            val xx = cc * (1f - abs((hDeg / 60f) % 2f - 1f))
            val m = mx - cc
            val (rr, gg, bb) = when ((hDeg / 60f).toInt()) {
                0 -> Triple(cc, xx, 0f)
                1 -> Triple(xx, cc, 0f)
                2 -> Triple(0f, cc, xx)
                3 -> Triple(0f, xx, cc)
                4 -> Triple(xx, 0f, cc)
                else -> Triple(cc, 0f, xx)
            }
            return floatArrayOf(rr + m, gg + m, bb + m)
        }
    }

    /** Seeded value noise and fractal sums of it. */
    private class Noise(val seed: Int) {
        fun hash(x: Int, y: Int): Float {
            // Murmur3 finaliser: low-quality mixing showed up as faint stripes in the dither.
            var v = x * 0x27D4EB2D + y * 0x165667B1 + seed * -0x61C88647
            v = (v xor (v ushr 15)) * -0x7A143595
            v = (v xor (v ushr 13)) * -0x3D4D51CB
            v = v xor (v ushr 16)
            return (v ushr 8) / 16_777_215f
        }

        fun value(x: Float, y: Float): Float {
            val xf = floor(x)
            val yf = floor(y)
            val xi = xf.toInt()
            val yi = yf.toInt()
            val tx = x - xf
            val ty = y - yf
            val sx = tx * tx * (3f - 2f * tx)
            val sy = ty * ty * (3f - 2f * ty)
            val a = hash(xi, yi)
            val b = hash(xi + 1, yi)
            val c = hash(xi, yi + 1)
            val d = hash(xi + 1, yi + 1)
            val top = a + (b - a) * sx
            val bottom = c + (d - c) * sx
            return top + (bottom - top) * sy
        }

        /** Normalised to 0..1. */
        fun fbm(x: Float, y: Float, octaves: Int): Float {
            var sum = 0f
            var amp = 0.5f
            var norm = 0f
            var fx = x
            var fy = y
            repeat(octaves) { i ->
                sum += amp * value(fx + i * 17.3f, fy - i * 9.1f)
                norm += amp
                fx *= 2.03f
                fy *= 2.03f
                amp *= 0.5f
            }
            return sum / norm
        }
    }

    /** Faint single-pixel stars by hash threshold, plus [bright] larger soft ones placed by [rnd]. */
    private class Stars(w: Int, h: Int, private val n: Noise, rnd: Random, private val density: Float, bright: Int) {
        private val glow = FloatArray(w * h)
        private val w = w

        init {
            repeat(bright) {
                val sx = rnd.nextFloat() * w
                val sy = rnd.nextFloat() * h
                val rad = 0.7f + rnd.nextFloat() * 1.3f
                val peak = 0.45f + rnd.nextFloat() * 0.5f
                val reach = (rad * 3f).toInt() + 1
                for (y in max(0, sy.toInt() - reach)..min(h - 1, sy.toInt() + reach)) {
                    for (x in max(0, sx.toInt() - reach)..min(w - 1, sx.toInt() + reach)) {
                        val dx = x + 0.5f - sx
                        val dy = y + 0.5f - sy
                        glow[y * w + x] += peak * exp(-(dx * dx + dy * dy) / (rad * rad))
                    }
                }
            }
        }

        fun at(x: Int, y: Int): Float {
            val r = n.hash(x * 7 + 1, y * 13 + 3)
            val dot = if (r > 1f - density) 0.15f + 0.6f * ((r - (1f - density)) / density).let { it * it } else 0f
            return dot + glow[y * w + x]
        }
    }
}
