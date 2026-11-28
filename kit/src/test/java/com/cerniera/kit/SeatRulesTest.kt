package com.cerniera.kit

import com.cerniera.kit.SeatRules.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

class SeatRulesTest {
    private val d = 2.625f
    private fun px(l: Float, t: Float, w: Float, h: Float) = floatArrayOf(l * d, t * d, w * d, h * d)
    private val rest = px(13f, 58f, 256f, 268f)

    @Test fun aFirstReadingIsHeld() = assertEquals(Verdict.HOLD, SeatRules.judge(rest, 256f, 268f, d, null, null))

    @Test fun seenTwiceAtRestIsTaken() = assertEquals(Verdict.TAKE, SeatRules.judge(rest, 256f, 268f, d, null, rest))

    @Test fun matchingTheKeptSeatIsTaken() = assertEquals(Verdict.TAKE, SeatRules.judge(rest, 256f, 268f, d, rest, null))

    @Test fun cardsMidTurnNeverConfirm() {
        // Mechack's cover, 28 Nov: music caught at 182x214, agenda at 235x249 off to the right
        assertEquals(Verdict.HOLD, SeatRules.judge(px(13f, 58f, 182f, 214f), 256f, 268f, d, rest, null))
        assertEquals(Verdict.HOLD, SeatRules.judge(px(142f, 67f, 235f, 249f), 256f, 268f, d, rest, px(13f, 58f, 182f, 214f)))
        // Full size but slid sideways
        assertEquals(Verdict.HOLD, SeatRules.judge(px(60f, 58f, 256f, 268f), 256f, 268f, d, rest, null))
    }

    @Test fun aSliverIsRefused() =
        assertEquals(Verdict.REFUSE, SeatRules.judge(px(28f, 333f, 60f, 288f), 192f, 268f, d, null, px(28f, 333f, 60f, 288f)))
}
