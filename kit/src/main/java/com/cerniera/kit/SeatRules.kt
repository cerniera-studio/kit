package com.cerniera.kit

/**
 * The four ways a widget can be seen on a Fold (24 Dec 2026): each screen, upright and turned. Seats are kept
 * by the screen's exact size, which tells these apart and also a change of resolution; this names them.
 */
enum class Pose(val label: String) {
    COVER_PORTRAIT("cover upright"), COVER_LANDSCAPE("cover turned"), MAIN_PORTRAIT("main upright"), MAIN_LANDSCAPE("main turned");

    companion object {
        /** The cover screen is tall and narrow; the main one is close to square. */
        fun of(w: Int, h: Int): Pose = if (maxOf(w, h) > minOf(w, h) * 1.6f) (if (h >= w) COVER_PORTRAIT else COVER_LANDSCAPE)
            else (if (h >= w) MAIN_PORTRAIT else MAIN_LANDSCAPE)
    }
}

/**
 * Whether a measured rectangle can be trusted as a widget's true seat (28 Nov 2026).
 *
 * Smart Launcher's stacks turn every 8 seconds, sliding and scaling each card in and out. A tap
 * or a Live mode screenshot caught during that turn measured a card part-way through it: on
 * Mechack's cover screen the music widget was kept at 182x214 dp and the agenda at 235x249 dp,
 * 129 dp to the right, while their stack's real box was 256x268 at the launcher's word (the
 * weather card, measured at rest, matched it exactly). Each was then drawn at that wrong size.
 *
 * A card sliding through a turn can be full size but in the wrong place, so size alone can't tell.
 * So a reading is taken only when it is seen twice: it matches the seat already kept, or a candidate
 * held from an earlier reading. Until then the widget is drawn at the launcher's reported size,
 * which on this launcher is within a few percent. A card in motion is never in the same place twice.
 * Anything more than [FAR] from the reported size is refused outright.
 */
object SeatRules {
    /** How far apart two readings of one resting widget can be, in px. */
    const val SAME_PX = 3f
    /** Beyond this, a rectangle is never the widget, seen twice or not. */
    const val FAR = 0.3f

    enum class Verdict { TAKE, HOLD, REFUSE }

    /** [rect], [kept] and [candidate] are left, top, width, height in px; [repW] x [repH] the launcher's report in dp. */
    fun judge(rect: FloatArray, repW: Float, repH: Float, d: Float, kept: FloatArray?, candidate: FloatArray?): Verdict {
        if (rect[2] <= 0f || rect[3] <= 0f) return Verdict.REFUSE
        if (repW > 0f && repH > 0f) {
            val fx = rect[2] / (repW * d) - 1f; val fy = rect[3] / (repH * d) - 1f
            if (Math.abs(fx) > FAR || Math.abs(fy) > FAR) return Verdict.REFUSE
        }
        return if ((kept != null && same(rect, kept)) || (candidate != null && same(rect, candidate))) Verdict.TAKE else Verdict.HOLD
    }

    /** Whether a rectangle lies on a screen of [w] x [h] px, but for a launcher's rounding. */
    fun onScreen(left: Int, top: Int, right: Int, bottom: Int, w: Int, h: Int) = left >= -EDGE && top >= -EDGE && right <= w + EDGE && bottom <= h + EDGE
    private const val EDGE = 3

    /** Whether a picture of a whole screen ([pw] x [ph]) was taken with the phone the other way up from [w] x [h]. */
    fun turned(pw: Int, ph: Int, w: Int, h: Int): Boolean {
        if (pw <= 0 || ph <= 0 || w <= 0 || h <= 0 || w == h) return false
        val p = pw.toFloat() / ph
        val same = Math.abs(p * h / w - 1f); val other = Math.abs(p * w / h - 1f)
        return other < 0.02f && other < same
    }

    fun same(a: FloatArray, b: FloatArray) = a.size == 4 && b.size == 4 && (0..3).all { Math.abs(a[it] - b[it]) <= SAME_PX }

    fun encode(r: FloatArray) = r.joinToString(",")
    fun decode(s: String?): FloatArray? = s?.split(",")?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 4 }?.toFloatArray()
}
