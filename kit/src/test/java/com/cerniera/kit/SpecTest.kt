package com.cerniera.kit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One size class and one margin for every widget of every app (23 Dec 2026, in the Kit since the 24th). */
class SpecTest {
    @Test fun eachSizeHasItsClass() {
        fun of(w: Int, h: Int) = SizeClass.of(w.toFloat(), h.toFloat())
        assertEquals(SizeClass.MICRO, of(86, 86)); assertEquals(SizeClass.MICRO, of(110, 110))
        assertEquals(SizeClass.STRIP_NARROW, of(177, 86)); assertEquals(SizeClass.STRIP_NARROW, of(255, 86))
        assertEquals(SizeClass.STRIP_WIDE, of(300, 120)); assertEquals(SizeClass.STRIP_WIDE, of(480, 120))
        assertEquals(SizeClass.TALL_COLUMN, of(196, 472)); assertEquals(SizeClass.TALL_COLUMN, of(177, 620))
        assertEquals(SizeClass.CANVAS_SPLIT, of(420, 260)); assertEquals(SizeClass.CANVAS_SPLIT, of(560, 300))
        assertEquals(SizeClass.CANVAS_STACKED, of(255, 267)); assertEquals(SizeClass.CANVAS_STACKED, of(385, 480))
        assertEquals(SizeClass.SQUARE, of(192, 164)); assertEquals(SizeClass.SQUARE, of(255, 164)); assertEquals(SizeClass.SQUARE, of(177, 226))
    }

    /** The cover on its side: one column, whatever its height, is never taken for a wider shape (24 Dec 2026). */
    @Test fun oneColumnIsASliver() {
        for (w in 60..144) for (h in 145..700 step 5) assertEquals("$w x $h", SizeClass.TALL_SLIVER, SizeClass.of(w.toFloat(), h.toFloat()))
        assertEquals(8f, Spec(72f, 360f).pad, 0.01f); assertEquals(8.64f, Spec(96f, 380f).pad, 0.01f); assertEquals(11f, Spec(140f, 380f).pad, 0.01f)
        // A sliver opens evenly to its foot, and never past it
        for (room in 120..500 step 7) {
            val used = { f: Float -> 60f * f + 30f }
            val (f, side) = Sliver.open(used, room.toFloat(), 2, 1.45f, 9f, 18f)
            assertTrue(f in 1f..1.45f && side >= 9f && used(f) + 4 * side <= room + 0.5f || room < 126)
        }
    }

    @Test fun oneMargin() {
        assertEquals(10f, Spec(86f, 86f).pad, 0.01f)
        assertEquals(16.6f, Spec(255f, 267f).pad, 0.1f)
        assertEquals(20f, Spec(480f, 560f).pad, 0.01f)
        // On a canvas drawn half as large again, the same margin on the glass
        assertEquals(20f, Spec(480f, 560f, 1.5f).pad * 1.5f, 0.01f)
    }

    /** A title's line is never taller than the room it is given. */
    @Test fun aTitleKeepsToItsRoom() {
        assertTrue(Grammar.stands(14.5f, 14.5f * Grammar.LEAD)); assertTrue(!Grammar.stands(32f, 20f))
        for (n in 1..5) for (k in 100..150) { val z = 14.5f * k / 100f; assertEquals(n, Grammar.rows(z, n * 14.5f * (k / 100f) * Grammar.LEAD)) }
    }

    /** The Kit's grammar gives every follower the same margin. */
    @Test fun theGrammarsInsetIsTheSame() {
        for (w in 60..600 step 9) for (h in 60..600 step 9) assertEquals(Spec.inset(w.toFloat(), h.toFloat()), Grammar.inset(w.toFloat(), h.toFloat()), 0f)
    }

    /** The last line rests 23 dp from the edge in every card and column, however large; strips and tiles keep their height. */
    @Test fun theDotsAreClear() {
        for ((w, h) in listOf(256f to 190f, 340f to 170f, 72f to 360f, 196f to 472f, 430f to 536f, 536f to 330f))
            assertEquals("$w x $h", 23f, Spec.inset(w, h) + Spec.dots(w, h), 0.01f)
        for ((w, h) in listOf(110f to 110f, 300f to 120f, 200f to 90f)) assertEquals(0f, Spec.dots(w, h), 0f)
    }
}
