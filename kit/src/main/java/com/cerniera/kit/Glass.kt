package com.cerniera.kit

import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The squircle: corners that ease into the straight edges instead of meeting them at a circle's
 * sudden change of curvature. The references' slabs, and every widget's outline here.
 */
object Shapes {
    /** A continuous-corner rectangle whose corners take about the same room as a circle of [radius]. */
    fun squircle(r: RectF, radius: Float): Path {
        val s = (radius * 1.3f).coerceAtMost(min(r.width(), r.height()) / 2f)
        val k = 0.26f * s  // handles close to the corner: a long, gentle run into each edge
        return Path().apply {
            moveTo(r.left + s, r.top)
            lineTo(r.right - s, r.top)
            cubicTo(r.right - k, r.top, r.right, r.top + k, r.right, r.top + s)
            lineTo(r.right, r.bottom - s)
            cubicTo(r.right, r.bottom - k, r.right - k, r.bottom, r.right - s, r.bottom)
            lineTo(r.left + s, r.bottom)
            cubicTo(r.left + k, r.bottom, r.left, r.bottom - k, r.left, r.bottom - s)
            lineTo(r.left, r.top + s)
            cubicTo(r.left, r.top + k, r.left + k, r.top, r.left + s, r.top)
            close()
        }
    }
}

/**
 * Cristallo's lens. A slab of glass is flat in the middle and curves away at its rim, and a curved
 * rim bends light: looking into it near an edge you see what lies just beyond that edge, drawn
 * inwards and compressed. So each pixel within the bevel takes its colour from further out, more
 * strongly the closer it is to the edge.
 *
 * The force that put it there is refraction. Real glass also splits colour at the rim; that fringe
 * is left out on purpose, because it reads as glitter (the lesson of Frame of Light).
 */
object Lens {
    /**
     * [src] reaches [margin] px beyond the widget on every side; the result is the widget's own
     * area as seen through the slab. [radius] is the corner radius in [src]'s px.
     */
    fun refract(src: Bitmap, margin: Int, radius: Float): Bitmap {
        val sw = src.width; val sh = src.height
        val w = (sw - 2 * margin).coerceAtLeast(1); val h = (sh - 2 * margin).coerceAtLeast(1)
        val px = IntArray(sw * sh).also { src.getPixels(it, 0, sw, 0, 0, sw, sh) }
        val out = IntArray(w * h)
        val bevel = 0.15f * min(w, h)
        val reach = (margin - 1.5f).coerceAtLeast(0f)   // the furthest the rim looks out
        val r = radius.coerceIn(0f, min(w, h) / 2f)
        val hw = w / 2f; val hh = h / 2f

        /** The colour at a point between pixels, bilinear, clamped to the picture. */
        fun sample(x: Float, y: Float): Int {
            val fx = x.coerceIn(0f, sw - 1.001f); val fy = y.coerceIn(0f, sh - 1.001f)
            val x0 = fx.toInt(); val y0 = fy.toInt(); val tx = fx - x0; val ty = fy - y0
            val i = y0 * sw + x0
            fun mix(shift: Int): Int {
                fun c(p: Int) = (p shr shift) and 255
                val top = c(px[i]) * (1 - tx) + c(px[i + 1]) * tx
                val bottom = c(px[i + sw]) * (1 - tx) + c(px[i + sw + 1]) * tx
                return (top * (1 - ty) + bottom * ty).toInt().coerceIn(0, 255)
            }
            return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
        }

        for (y in 0 until h) for (x in 0 until w) {
            val cx = x + 0.5f - hw; val cy = y + 0.5f - hh
            // Signed distance to the rounded edge, negative inside
            val qx = abs(cx) - (hw - r); val qy = abs(cy) - (hh - r)
            val ox = max(qx, 0f); val oy = max(qy, 0f)
            val outside = sqrt(ox * ox + oy * oy)
            val inside = -(outside + min(max(qx, qy), 0f) - r)
            val sx = x + margin + 0.5f; val sy = y + margin + 0.5f
            if (inside >= bevel) { out[y * w + x] = px[(y + margin) * sw + x + margin]; continue }
            // The outward normal of the nearest stretch of edge
            var nx: Float; var ny: Float
            if (outside > 1e-3f) { nx = ox / outside; ny = oy / outside } else if (qx > qy) { nx = 1f; ny = 0f } else { nx = 0f; ny = 1f }
            if (cx < 0) nx = -nx
            if (cy < 0) ny = -ny
            val t = 1f - (inside / bevel).coerceIn(0f, 1f)
            val push = reach * t * t * sqrt(t)
            out[y * w + x] = sample(sx + nx * push, sy + ny * push)
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }
}

/**
 * Goccia's lens (15 Nov 2026; Prisma, 13 Dec 2026). A drop is domed, not a slab with a bevel: its
 * surface curves all the way from the middle to the rim. So the middle magnifies a little, as any
 * convex glass does, and across a wide rim each pixel looks further out, until at the very edge it
 * sees what lies [margin] beyond it, drawn in and compressed.
 *
 * Prisma, after a liquid-glass clip Mechack shared on 13 Dec ("how much clarity in execution it
 * brings"):
 * - **A lens edge.** The bend is a gentle dome across the whole rim (35%) plus a short, steep
 *   shoulder in its outer third (65%). So the middle stays true for longer and the edge rolls
 *   away crisply, rather than the whole rim swimming.
 * - **No crease.** The bend's direction and strength come from the distance field softened over
 *   a share of the rim. Before, the direction flipped along each corner's diagonal, and lines
 *   crossing the rim kinked there. Along straight sides the softened field is unchanged.
 * - **Dispersion.** Real glass bends blue more than red, so at the rim the colours part into thin,
 *   smooth spectral edges wherever the wallpaper has an edge, as in the clip. It grows with the
 *   shoulder's steepness, so the middle and the inner rim stay clean, and it is drawn per channel
 *   with smooth sampling: bands, never speckle (the glitter lesson of Frame of Light still holds).
 *   Blue, bent most, just reaches the margin, so nothing is sampled from beyond the slice.
 *
 * Where the glass is thickest at the rim it gathers light, so the bent picture there is a touch
 * lighter.
 */
fun Lens.drop(src: Bitmap, margin: Int, radius: Float): Bitmap {
    val sw = src.width; val sh = src.height
    val w = (sw - 2 * margin).coerceAtLeast(1); val h = (sh - 2 * margin).coerceAtLeast(1)
    val px = IntArray(sw * sh).also { src.getPixels(it, 0, sw, 0, 0, sw, sh) }
    val out = IntArray(w * h)
    val rimW = 0.26f * min(w, h)                     // how far in from the edge the dome falls
    val reach = (margin - 1.5f).coerceAtLeast(0f)
    val r = radius.coerceIn(0f, min(w, h) / 2f)
    val hw = w / 2f; val hh = h / 2f
    val mag = 1.05f                                   // the middle's magnification
    val edge = 0.34f                                  // the outer share of the rim that is the steep shoulder
    val disp = 0.3f                                   // how far red and blue part at the very edge, of the bend
    val field = Prisma.field(w, h, r, rimW)

    /** One channel ([shift]) at a point between pixels, bilinear, clamped to the picture. */
    fun channel(x: Float, y: Float, shift: Int): Float {
        val fx = x.coerceIn(0f, sw - 1.001f); val fy = y.coerceIn(0f, sh - 1.001f)
        val x0 = fx.toInt(); val y0 = fy.toInt(); val tx = fx - x0; val ty = fy - y0
        val i = y0 * sw + x0
        fun c(p: Int) = (p shr shift) and 255
        val top = c(px[i]) * (1 - tx) + c(px[i + 1]) * tx
        val bottom = c(px[i + sw]) * (1 - tx) + c(px[i + sw + 1]) * tx
        return top * (1 - ty) + bottom * ty
    }

    for (y in 0 until h) for (x in 0 until w) {
        val i = y * w + x
        val cx = x + 0.5f - hw; val cy = y + 0.5f - hh
        val inside = field.inside[i]
        // The middle, magnified about the centre
        val bx = margin + hw + cx / mag; val by = margin + hh + cy / mag
        if (inside >= rimW) {
            out[i] = (0xFF shl 24) or (channel(bx, by, 16).toInt() shl 16) or (channel(bx, by, 8).toInt() shl 8) or channel(bx, by, 0).toInt()
            continue
        }
        val t = 1f - (inside / rimW).coerceIn(0f, 1f)          // 0 where the rim starts, 1 at the edge
        val dome = 1f - sqrt((1f - t * t).coerceAtLeast(0f))  // a quarter circle, steepening outwards
        val u = ((t - (1f - edge)) / edge).coerceIn(0f, 1f)
        val shoulder = Math.pow(u.toDouble(), 2.6).toFloat()  // the lens edge, steep and short
        val bend = 0.35f * dome + 0.65f * shoulder
        // From the magnified middle out to 1:1 at the edge, smoothly
        val mx = bx + (margin + hw + cx - bx) * t; val my = by + (margin + hh + cy - by) * t
        val nx = field.nx[i]; val ny = field.ny[i]
        val spread = disp * shoulder
        val base = reach * bend / (1f + disp)
        fun at(k: Float, shift: Int): Float { val p = base * (1f + k * spread); return channel(mx + nx * p, my + ny * p, shift) }
        val lift = 0.10f * dome + 0.10f * shoulder
        fun up(v: Float) = (v + (255f - v) * lift).toInt().coerceIn(0, 255)
        // Red bends least, blue most
        out[i] = (0xFF shl 24) or (up(at(-1f, 16)) shl 16) or (up(at(0f, 8)) shl 8) or up(at(1f, 0))
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

/** Goccia's softened distance field (Prisma, 13 Dec 2026). */
internal object Prisma {
    class Field(val inside: FloatArray, val nx: FloatArray, val ny: FloatArray)

    /**
     * Distance in from the rounded outline of a [w] x [h] widget with corner [r], measured past its
     * edge too, then softened by three box passes (close to a Gaussian) over 22% of [rimW]. Along
     * straight sides the field is a ramp and stays exactly as it was; at corners its contours round
     * off, so the bend turns the corner smoothly. The outward normal is where the field falls.
     */
    fun field(w: Int, h: Int, r: Float, rimW: Float): Field {
        val k = max(1, Math.round(rimW * 0.22f)); val pad = 3 * k + 2
        val fw = w + 2 * pad; val fh = h + 2 * pad
        var f = FloatArray(fw * fh)
        val hw = w / 2f; val hh = h / 2f
        for (y in 0 until fh) for (x in 0 until fw) {
            val cx = x + 0.5f - fw / 2f; val cy = y + 0.5f - fh / 2f
            val qx = abs(cx) - (hw - r); val qy = abs(cy) - (hh - r)
            val ox = max(qx, 0f); val oy = max(qy, 0f)
            f[y * fw + x] = -(sqrt(ox * ox + oy * oy) + min(max(qx, qy), 0f) - r)
        }
        repeat(3) { f = box(f, fw, fh, k) }
        val inside = FloatArray(w * h); val nx = FloatArray(w * h); val ny = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val X = x + pad; val Y = y + pad; val j = Y * fw + X
            val gx = (f[j + 1] - f[j - 1]) / 2f; val gy = (f[j + fw] - f[j - fw]) / 2f
            val n = sqrt(gx * gx + gy * gy) + 1e-6f
            val i = y * w + x
            inside[i] = f[j]; nx[i] = -gx / n; ny[i] = -gy / n
        }
        return Field(inside, nx, ny)
    }

    /** A box blur of radius [k], rows then columns, edges held. */
    private fun box(src: FloatArray, w: Int, h: Int, k: Int): FloatArray {
        val n = 2 * k + 1
        val tmp = FloatArray(w * h); val dst = FloatArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (d in -k..k) sum += src[row + d.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                tmp[row + x] = sum / n
                sum += src[row + (x + k + 1).coerceAtMost(w - 1)] - src[row + (x - k).coerceAtLeast(0)]
            }
        }
        for (x in 0 until w) {
            var sum = 0f
            for (d in -k..k) sum += tmp[d.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                dst[y * w + x] = sum / n
                sum += tmp[(y + k + 1).coerceAtMost(h - 1) * w + x] - tmp[(y - k).coerceAtLeast(0) * w + x]
            }
        }
        return dst
    }
}

/**
 * Light that keeps the time of day (the charter, 19 Oct): cooler and brighter by day, warmer and
 * dimmer at night, which also spares the eyes. It colours the glass's one highlight and the sheen
 * where light enters the slab. The widgets are redrawn on the hour so it follows the day.
 */
object Daylight {
    /** 1 in full day, 0 in full night, easing through dawn (6 to 8) and dusk (18 to 21). */
    fun level(hour: Float = java.util.Calendar.getInstance().let { it.get(java.util.Calendar.HOUR_OF_DAY) + it.get(java.util.Calendar.MINUTE) / 60f }): Float = when {
        hour < 6f || hour >= 21f -> 0f
        hour < 8f -> (hour - 6f) / 2f
        hour < 18f -> 1f
        else -> 1f - (hour - 18f) / 3f
    }

    /** The highlight's colour with [alpha]: a cool ivory by day, a warm amber at night. */
    fun light(alpha: Int, day: Float = level()): Int {
        fun lerp(a: Int, b: Int) = (a + (b - a) * day).toInt()
        val a = (alpha * (0.62f + 0.38f * day)).toInt().coerceIn(0, 255)
        return (a shl 24) or (lerp(0xFF, 0xF4) shl 16) or (lerp(0xD9, 0xF6) shl 8) or lerp(0xA8, 0xFF)
    }
}
