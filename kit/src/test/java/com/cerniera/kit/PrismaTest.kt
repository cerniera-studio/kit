package com.cerniera.kit

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.PI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Goccia's softened field (Prisma, 13 Dec 2026). A 4 x 2 widget on the main screen: 520 x 260 px
 * (Backdrop.INNER_WIDTH), Soft corners (14 dp, 360 dp across). Expected values come from the numpy
 * prototype the lens was designed on (OpenCV box blur, numpy gradient), run on 13 Dec 2026.
 */
class PrismaTest {
    private val w = 520; private val h = 260
    private val r = 14f * 1.3f * 520f / 360f
    private val rimW = 0.26f * h
    private val f = Prisma.field(w, h, r, rimW)
    private fun at(x: Int, y: Int) = y * w + x

    @Test fun straightSidesKeepTheTrueDistance() {
        assertEquals(0.5f, f.inside[at(260, 0)], 0.02f)
        assertEquals(30.5f, f.inside[at(260, 30)], 0.02f)
        assertEquals(0.5f, f.inside[at(0, 130)], 0.02f)
        assertEquals(0.5f, f.inside[at(519, 130)], 0.02f)
    }

    @Test fun normalsPointOut() {
        assertEquals(-1f, f.ny[at(260, 0)], 1e-3f); assertEquals(0f, f.nx[at(260, 0)], 1e-3f)
        assertEquals(-1f, f.nx[at(0, 130)], 1e-3f)
        assertEquals(1f, f.nx[at(519, 130)], 1e-3f)
        // Into the corner, along its diagonal
        assertEquals(-0.7071f, f.nx[at(20, 20)], 1e-3f); assertEquals(-0.7071f, f.ny[at(20, 20)], 1e-3f)
        assertEquals(10.644f, f.inside[at(20, 20)], 0.05f)
        assertEquals(-0.1303f, f.nx[at(40, 10)], 2e-3f); assertEquals(-0.9915f, f.ny[at(40, 10)], 2e-3f)
    }

    /**
     * The crease: before Prisma the bend's direction flipped by 90° along each corner's diagonal, so
     * lines crossing the rim kinked there. Within the rim, neighbouring pixels' directions may now
     * differ by at most 3° (the prototype measured 2.0°).
     */
    @Test fun noCreaseAnywhereInTheRim() {
        fun angle(i: Int) = atan2(f.ny[i], f.nx[i])
        fun step(a: Float, b: Float): Float { var d = abs(a - b); if (d > PI) d = (2 * PI).toFloat() - d; return d * 180f / PI.toFloat() }
        var worst = 0f
        for (y in 0 until h) for (x in 0 until w) {
            val i = at(x, y); if (f.inside[i] >= rimW) continue
            if (x + 1 < w && f.inside[i + 1] < rimW) worst = maxOf(worst, step(angle(i), angle(i + 1)))
            if (y + 1 < h && f.inside[i + w] < rimW) worst = maxOf(worst, step(angle(i), angle(i + w)))
        }
        assertTrue("largest step between neighbours ${worst}°", worst <= 3f)
    }
}
