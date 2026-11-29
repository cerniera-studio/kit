package com.cerniera.kit

/**
 * One order for every Cerniera settings screen (29 Nov 2026), taken from Fold Widgets.
 *
 * Mechack's rule: wherever it applies, every app's settings follow the same hierarchy, so a
 * setting is found in the same place in every app. Under the app's name and its one line:
 *
 * 1. [ACCESS]: what the app needs from Android. Each permission shows its state and only asks
 *    when something is missing.
 * 2. [APP]: what the app does, its own options, the most used first.
 * 3. [FAMILY]: family features the app hosts or joins (Partenza, Copertina, Spia, Dittico,
 *    Fluido, Riserva's lamp, Cronografo…).
 * 4. [LOOK]: how it looks (style, finish, corners, glass, icons), and how it moves (motion,
 *    haptics), in that order.
 * 5. [TECHNICAL]: readings, diagnostics, sizes, confidence figures. Technical information
 *    belongs here, never on a user-facing surface (26 Nov 2026).
 * 6. [NOTES]: how it works, the doctrine and its "In this app" notes, folded at the foot.
 *
 * An app leaves out any tier it has nothing for; it never puts one back above another.
 */
enum class Tier { ACCESS, APP, FAMILY, LOOK, TECHNICAL, NOTES }

object SettingsOrder {
    /** True when [tiers] never step back up the hierarchy. Repeats are fine (several App sections). */
    fun inOrder(tiers: List<Tier>): Boolean = tiers.zipWithNext().all { (a, b) -> b >= a }

    /** The first section that steps back, as "title (TIER) after TIER", or null when all is in order. */
    fun firstStepBack(sections: List<Pair<String, Tier>>): String? =
        sections.zipWithNext().firstOrNull { (a, b) -> b.second < a.second }
            ?.let { (a, b) -> "${b.first} (${b.second}) after ${a.first} (${a.second})" }

    /**
     * Follows one settings screen as it is built. In a debug build a section placed above an
     * earlier tier stops the build at once, so the emulator walk catches it before it ships;
     * a release build only notes it.
     */
    class Check(private val strict: Boolean) {
        private val seen = mutableListOf<Pair<String, Tier>>()

        /** Starts again, for a screen that rebuilds itself on every resume. */
        fun reset() = seen.clear()

        fun at(title: String, tier: Tier) {
            seen += title to tier
            val wrong = firstStepBack(seen.takeLast(2)) ?: return
            if (strict) throw IllegalStateException("Settings out of order: $wrong")
            android.util.Log.w("Cerniera", "Settings out of order: $wrong")
        }

        companion object {
            fun of(c: android.content.Context) =
                Check((c.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
        }
    }
}
