package com.cerniera.kit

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

    fun same(a: FloatArray, b: FloatArray) = a.size == 4 && b.size == 4 && (0..3).all { Math.abs(a[it] - b[it]) <= SAME_PX }

    fun encode(r: FloatArray) = r.joinToString(",")
    fun decode(s: String?): FloatArray? = s?.split(",")?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 4 }?.toFloatArray()
}
