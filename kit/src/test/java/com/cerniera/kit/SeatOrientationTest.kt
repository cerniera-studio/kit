package com.cerniera.kit

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A seat measured with the phone one way up is never read with it another (24 Dec 2026). */
class SeatOrientationTest {
    private class Store : SharedPreferences {
        val m = HashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = HashMap(m)
        override fun getString(k: String, d: String?) = m[k] as? String ?: d
        @Suppress("UNCHECKED_CAST") override fun getStringSet(k: String, d: MutableSet<String>?) = m[k] as? MutableSet<String> ?: d
        override fun getInt(k: String, d: Int) = m[k] as? Int ?: d
        override fun getLong(k: String, d: Long) = m[k] as? Long ?: d
        override fun getFloat(k: String, d: Float) = m[k] as? Float ?: d
        override fun getBoolean(k: String, d: Boolean) = m[k] as? Boolean ?: d
        override fun contains(k: String) = k in m
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit() = object : SharedPreferences.Editor {
            fun set(k: String, v: Any?) = apply { m[k] = v }
            override fun putString(k: String, v: String?) = set(k, v)
            override fun putStringSet(k: String, v: MutableSet<String>?) = set(k, v)
            override fun putInt(k: String, v: Int) = set(k, v)
            override fun putLong(k: String, v: Long) = set(k, v)
            override fun putFloat(k: String, v: Float) = set(k, v)
            override fun putBoolean(k: String, v: Boolean) = set(k, v)
            override fun remove(k: String) = apply { m.remove(k) }
            override fun clear() = apply { m.clear() }
            override fun commit() = true
            override fun apply() {}
        }
    }

    private val screens = listOf(1080 to 2520, 2520 to 1080, 1968 to 2184, 2184 to 1968)
    private fun seat(x: Float, s: Pair<Int, Int>) = Backdrop.Seat(x, x, 400f, 300f, s.first, s.second, true, 150f, 110f)

    @Test fun fourPoses() = assertEquals(Pose.entries.toList(), screens.map { Pose.of(it.first, it.second) })

    @Test fun oneOrientationNeverSeatsAnother() {
        val st = Store()
        Backdrop.seat(st, 7)
        Backdrop.put(st.edit(), 7, seat(10f, screens[0])).apply()
        assertEquals(10f, Backdrop.seatOn(st, 7, 1080, 2520)!!.left, 0f)
        for ((w, h) in screens.drop(1)) assertNull(Backdrop.seatOn(st, 7, w, h))
        screens.forEachIndexed { i, s -> Backdrop.put(st.edit(), 7, seat(10f * (i + 1), s)).apply() }
        screens.forEachIndexed { i, (w, h) -> assertEquals(10f * (i + 1), Backdrop.seatOn(st, 7, w, h)!!.left, 0f) }
        assertEquals(Pose.entries.toSet(), Backdrop.poses(st, 7))
        assertNull("another widget", Backdrop.seatOn(st, 70, 1080, 2520))
        Backdrop.forget(st, 7)
        for ((w, h) in screens) assertNull(Backdrop.seatOn(st, 7, w, h))
        assertTrue(st.m.keys.none { it.startsWith("seat_7") })
    }

    @Test fun aPictureOfTheScreenTurnedIsKnown() {
        // Solco's stills are 1080 px on the longest side
        assertTrue(SeatRules.turned(463, 1080, 2520, 1080)); assertTrue(SeatRules.turned(1080, 463, 1080, 2520))
        assertTrue(SeatRules.turned(973, 1080, 2184, 1968)); assertTrue(SeatRules.turned(1080, 973, 1968, 2184))
        assertFalse(SeatRules.turned(463, 1080, 1080, 2520)); assertFalse(SeatRules.turned(973, 1080, 1968, 2184))
        // A photograph is only cropped to the screen, whichever way up
        assertFalse(SeatRules.turned(1080, 1440, 2520, 1080)); assertFalse(SeatRules.turned(1000, 1000, 1080, 2520))
    }

    @Test fun boundsFromBeforeTheTurnAreRefused() {
        assertTrue(SeatRules.onScreen(40, 200, 500, 900, 1080, 2520))
        assertFalse(SeatRules.onScreen(40, 1400, 500, 2100, 2520, 1080))
    }
}
