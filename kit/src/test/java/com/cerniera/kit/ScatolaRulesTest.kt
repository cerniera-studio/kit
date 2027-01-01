package com.cerniera.kit

import com.cerniera.kit.ScatolaRules.Closing
import com.cerniera.kit.ScatolaRules.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class ScatolaRulesTest {
    private fun c(kind: Kind, trace: String = "", words: String = "") = Closing(kind, 1_000_000L, 42, 117, "main upright", "com.cerniera.sveglia", words, trace)

    @Test fun onlyClosingsThatShouldNotHaveHappenedCount() {
        assertEquals(Kind.CRASH, ScatolaRules.kind(4, 0, 100))
        assertEquals(Kind.FAULT, ScatolaRules.kind(5, 11, 100))
        assertEquals(Kind.FREEZE, ScatolaRules.kind(6, 0, 400))
        assertEquals(Kind.START, ScatolaRules.kind(7, 0, 100))
        assertEquals(Kind.HEAVY, ScatolaRules.kind(9, 0, 400))
        assertEquals("a fault Android saw only as a signal", Kind.FAULT, ScatolaRules.kind(2, 11, 100))
        assertNull("killed to make room", ScatolaRules.kind(2, 9, 400))
        assertEquals("out of memory in use", Kind.MEMORY, ScatolaRules.kind(3, 0, 100))
        assertNull("let go in the background", ScatolaRules.kind(3, 0, 400))
        // Ended itself, a permission changed, swiped away, stopped, a neighbour died, other, frozen in the background, switched off, updated
        listOf(0, 1, 8, 10, 11, 12, 13, 14, 15, 16, 99).forEach { assertNull("reason $it", ScatolaRules.kind(it, 0, 100)) }
    }

    @Test fun aRecordComesBackAsItWent() {
        val one = c(Kind.CRASH, "java.lang.IllegalStateException: a = b\n\n\tat x", "On thread main")
        assertEquals(one, ScatolaRules.read(ScatolaRules.write(one)))
        val bare = Closing(Kind.FREEZE, 5L, 7, null, null, "p", "", "")
        assertEquals(bare, ScatolaRules.read(ScatolaRules.write(bare)))
        assertNull(ScatolaRules.read("nonsense"))
        assertTrue(ScatolaRules.write(c(Kind.FREEZE, "x".repeat(90_000))).length < ScatolaRules.MOST + 1000)
    }

    @Test fun theNoteSurvivesAndAStrangersIsNoHarm() {
        assertEquals(117L to "cover turned", ScatolaRules.noted(ScatolaRules.note(117, "cover turned")))
        assertEquals(null to null, ScatolaRules.noted(null))
        assertEquals(null to null, ScatolaRules.noted("something else"))
    }

    @Test fun writtenTwiceIsOneClosing() {
        assertTrue(ScatolaRules.same(c(Kind.CRASH), 42, 1_004_000L))
        assertFalse("another process", ScatolaRules.same(c(Kind.CRASH), 43, 1_004_000L))
        assertFalse("the same number, another day", ScatolaRules.same(c(Kind.CRASH), 42, 90_000_000L))
    }

    @Test fun aCrashNamesTheDeepestCauseAndOurOwnLine() {
        val t = "java.lang.RuntimeException: Unable to start activity ComponentInfo{x}: java.lang.NullPointerException\n" +
            "\tat android.app.ActivityThread.performLaunchActivity(ActivityThread.java:3782)\n" +
            "Caused by: java.lang.NullPointerException: lateinit property page has not been initialized\n" +
            "\tat com.cerniera.kit.Screen.add(Controls.kt:70)\n" +
            "\tat com.cerniera.sveglia.MainActivity.render(MainActivity.kt:210)\n"
        assertEquals("NullPointerException: lateinit property page has not been initialized, at MainActivity.kt:210", ScatolaRules.why(c(Kind.CRASH, t)))
        assertEquals("No stack was kept", ScatolaRules.why(c(Kind.CRASH)))
        assertEquals("StackOverflowError", ScatolaRules.why(c(Kind.CRASH, "java.lang.StackOverflowError")))
    }

    @Test fun aLongStackKeepsItsCauses() {
        val s = ScatolaRules.stack("E: x\n" + (1..900).joinToString("\n") { "\tat a.b$it" } + "\nCaused by: F: y\n\tat c.d")
        assertTrue(s.lines().size < 50)
        assertTrue(s.contains("Caused by: F: y\n\tat c.d"))
    }

    private val frozen = """
        Subject: Input dispatching timed out (com.cerniera.nodo/com.cerniera.nodo.MainActivity is not responding. Waited 5001ms for MotionEvent).

        ----- pid 9 at 2026-12-31 -----
        DALVIK THREADS (3):
        "Signal Catcher" daemon prio=10 tid=3 Runnable
          at nothing

        "main" prio=5 tid=1 Blocked
          | group="main" sCount=1
          at com.cerniera.nodo.Store.read(Store.kt:31)
          - waiting to lock <0x01> (a java.lang.Object) held by thread 12
          at com.cerniera.nodo.MainActivity.render(MainActivity.kt:88)

        "io" prio=5 tid=12 Sleeping
          at java.lang.Thread.sleep(Native method)
          at com.cerniera.nodo.Store.write(Store.kt:55)

        "other" prio=5 tid=13 Waiting
          at a.b.c(D.java:1)
    """.trimIndent()

    @Test fun aFreezeKeepsTheMainThreadAndWhatItWaitedFor() {
        val t = ScatolaRules.freeze(frozen)
        assertTrue(t.startsWith("Subject: Input dispatching"))
        assertTrue(t.contains("\"main\" prio=5") && t.contains("It was waiting for:\n\"io\""))
        assertFalse(t.contains("Signal Catcher") || t.contains("\"other\"") || t.contains("sCount"))
        assertEquals("Didn't answer a touch in time, at Store.kt:31", ScatolaRules.why(c(Kind.FREEZE, t)))
        assertEquals("nothing kept", "", ScatolaRules.freeze(""))
        assertEquals("A service took too long to start or stop", ScatolaRules.why(c(Kind.FREEZE, words = "executing service com.x/.Y")))
        assertEquals("Stopped answering", ScatolaRules.why(c(Kind.FREEZE)))
    }

    // ---- A tombstone made by hand, field by field as tombstone.proto numbers them
    private fun varint(o: ByteArrayOutputStream, v: Long) { var x = v; while (true) { val b = (x and 0x7f).toInt(); x = x ushr 7; if (x == 0L) { o.write(b); return }; o.write(b or 0x80) } }
    private fun msg(vararg f: Pair<Int, Any>) = ByteArrayOutputStream().also { o ->
        f.forEach { (n, v) ->
            if (v is Long) { varint(o, (n shl 3).toLong()); varint(o, v) }
            else { val b = if (v is String) v.toByteArray() else v as ByteArray; varint(o, ((n shl 3) or 2).toLong()); varint(o, b.size.toLong()); o.write(b) }
        }
    }.toByteArray()

    @Test fun aTombstoneIsReadDownToTheThreadThatFell() {
        fun frame(pc: Long, fn: String, file: String) = msg(1 to pc, 4 to fn, 5 to 12L, 6 to file)
        val b = msg(5 to 900L, 6 to 901L, 10 to msg(1 to 11L, 2 to "SIGSEGV", 4 to "SEGV_MAPERR", 8 to 1L, 9 to 16L), 14 to "said before it fell",
            15 to msg(1 to "null pointer dereference"),
            16 to msg(1 to 900L, 2 to msg(1 to 900L, 2 to "main")),
            16 to msg(1 to 901L, 2 to msg(1 to 901L, 2 to "RenderThread", 4 to frame(0x10, "abort", "/apex/lib64/libc.so"), 4 to frame(0x20, "draw", "/system/lib64/libhwui.so"))))
        val t = ScatolaRules.tombstone(b)
        assertEquals("SIGSEGV (SEGV_MAPERR), fault address 0x10", t.lines().first())
        assertTrue(t.contains("Cause: null pointer dereference") && t.contains("Thread: RenderThread"))
        assertTrue(t.contains("  #01 pc 20  /system/lib64/libhwui.so (draw+12)"))
        assertEquals("SIGSEGV in libhwui.so: said before it fell", ScatolaRules.why(c(Kind.FAULT, t)))
        assertEquals("unreadable is nothing, never a second failure", "", ScatolaRules.tombstone(byteArrayOf(15, 15, 15)))
        assertEquals("A fault in native code", ScatolaRules.why(c(Kind.FAULT)))
    }

    @Test fun theRestSayWhatHappened() {
        assertEquals("The phone ran out of memory while it was in use", ScatolaRules.why(c(Kind.MEMORY)))
        assertEquals("Android closed it for using too much: cpu", ScatolaRules.why(c(Kind.HEAVY, words = "cpu")))
    }
}
