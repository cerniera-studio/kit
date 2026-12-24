package com.cerniera.kit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CorniceRulesTest {
    private fun word(t: String, l: Float = 0f, r: Float = 10f) = CorniceRules.Word(t, l, 0f, r, 5f)

    @Test fun `what a widget says is read back as it was said`() {
        val s = CorniceRules.Said(42, "Agenda · List", 1_234L, listOf(
            CorniceRules.Part("head", 300, 80, 2.625f, CorniceRules.Fit.EXACT, listOf(word("Thursday"), CorniceRules.Word("Arsenal vs…", 1.5f, 2f, 90f, 14f, 1.5f, 2f, 60f, 14f, "Arsenal vs Bournemouth", false))),
            CorniceRules.Part("face", 300, 400, 2.625f, CorniceRules.Fit.CENTER, emptyList())))
        assertEquals(s, CorniceRules.read(CorniceRules.write(s)))
    }

    @Test fun `a word broken on a book's jacket is both`() {
        for (mid in listOf(true, false)) for (art in listOf(true, false)) {
            val s = CorniceRules.Said(1, "Dorso", 0L, listOf(CorniceRules.Part("face", 1, 1, 1f, CorniceRules.Fit.CENTER, listOf(word("a").copy(mid = mid, art = art)))))
            assertEquals(s, CorniceRules.read(CorniceRules.write(s)))
        }
    }

    @Test fun `a title's own shadow is no second title`() {
        val l = ArrayList<CorniceRules.Word>()
        CorniceRules.add(l, CorniceRules.Word("LUNA", 0f, 0f, 200f, 60f), 2f); CorniceRules.add(l, CorniceRules.Word("LUNA", 9f, 7f, 209f, 67f), 2f)
        assertEquals(1, l.size)
    }

    @Test fun `tabs, new lines and slashes in a title survive`() {
        val s = CorniceRules.Said(1, "a\tb", 0L, listOf(CorniceRules.Part("face", 1, 1, 1f, CorniceRules.Fit.START, listOf(word("one\ttwo\nthree \\t four").copy(full = "-")))))
        assertEquals(s, CorniceRules.read(CorniceRules.write(s)))
    }

    @Test fun `nonsense is not a widget, and a line from a later build is passed over`() {
        assertNull(CorniceRules.read("")); assertNull(CorniceRules.read("hello"))
        assertEquals(7, CorniceRules.read("widget\t7\t0\tNodo\nshade\t1\t2\npart\tface\t10\t10\t1.0\tCENTER\nword\tbad\n")!!.id)
    }

    @Test fun `the marker names the widget and the size on show`() {
        assertEquals("42 255x164", CorniceRules.tag(42, 255.4f, 163.6f))
        assertEquals(CorniceRules.Tag(42, "255x164"), CorniceRules.untag("42 255x164"))
        assertEquals(CorniceRules.Tag(42, "255x164", 3), CorniceRules.untag(CorniceRules.tag(42, 255f, 164f, 3)))
        assertEquals("row_face#3", CorniceRules.inRow("row_face", 3)); assertEquals("face", CorniceRules.inRow("face", -1))
        for (s in listOf(null, "", "Weather", "Nodo. Pay the gas bill, Today 18:00.", "42", "42 255x")) assertNull(CorniceRules.untag(s))
    }

    @Test fun `a broken word is told from a title that ends early`() {
        assertTrue(CorniceRules.broken("Meeting with Sam", "Meeting wi…"))
        assertFalse(CorniceRules.broken("Meeting with Sam", "Meeting with…"))
        assertFalse(CorniceRules.broken("Meeting with Sam", "Meeting with …"))
        assertFalse(CorniceRules.broken("Tea, then cake", "Tea…"))
        assertTrue(CorniceRules.broken("Tea", "…"))
        assertFalse(CorniceRules.broken("To be continued…", "To be continued…"))
    }

    @Test fun `what a title was is known when it is drawn`() {
        CorniceRules.shortened("Pay the gas bill", "Pay the g…")
        assertEquals("Pay the gas bill" to true, CorniceRules.before("Pay the g…"))
        // A title whose own last mark is an ellipsis was never shortened
        CorniceRules.shortened("And then…", "And then…")
        assertNull(CorniceRules.before("And then…"))
    }

    @Test fun `words painted twice in one place are one word, showing where either pass shows`() {
        val l = ArrayList<CorniceRules.Word>()
        CorniceRules.add(l, word("80%", 0f, 40f).copy(sr = 15f), 2f)
        CorniceRules.add(l, word("80%", 1f, 41f).copy(sl = 15f), 2f)
        assertEquals(1, l.size); assertEquals(0f, l[0].sl); assertEquals(41f, l[0].sr)
        CorniceRules.add(l, word("80%", 60f, 100f), 2f)
        assertEquals(2, l.size)
    }

    @Test fun `a pass that shows nothing neither hides nor widens the one that does`() {
        val l = ArrayList<CorniceRules.Word>()
        CorniceRules.add(l, word("Rain", 5f, 40f).copy(sl = 5f, sr = 5f), 2f)
        CorniceRules.add(l, word("Rain", 5f, 40f), 2f)
        CorniceRules.add(l, word("Rain", 5f, 40f).copy(sl = 5f, sr = 5f), 2f)
        assertEquals(listOf(word("Rain", 5f, 40f)), l)
    }
}
