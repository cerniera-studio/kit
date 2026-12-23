package com.cerniera.kit

/**
 * The shapes a widget is composed for, by its size alone (Fold Widgets, 23 Dec 2026; the family's since 24 Dec).
 * Every painter asks this, and nothing else, what it is.
 */
enum class SizeClass {
    /** 1x1: the one thing it is about. */
    MICRO,
    /** 2x1 and 3x1. */
    STRIP_NARROW,
    /** 4x1 to 6x1. */
    STRIP_WIDE,
    /** One column, two rows or more: the cover screen turned on its side, and 1xN. Nothing stands side by side. */
    TALL_SLIVER,
    /** Two columns, three rows or more. */
    TALL_COLUMN,
    /** Wide and tall enough for two columns side by side. */
    CANVAS_SPLIT,
    /** Large: everything down the one column. */
    CANVAS_STACKED,
    /** The medium tiles: 2x2, 3x2, 4x2. */
    SQUARE;

    companion object {
        fun of(w: Float, h: Float): SizeClass = when {
            w < 140f && h < 140f -> MICRO
            h < 125f && w < 290f -> STRIP_NARROW
            h < 145f && w >= 290f && w / h >= 2f -> STRIP_WIDE
            w < 145f && h >= 140f -> TALL_SLIVER
            w < 245f && h >= 260f -> TALL_COLUMN
            w >= 400f && h >= 210f && w / h >= 1.25f -> CANVAS_SPLIT
            w >= 245f && h >= 220f -> CANVAS_STACKED
            else -> SQUARE
        }
    }
}

/**
 * What every painter of every app knows of the widget it fills (23 Dec 2026): its [size] class, and [pad], the one
 * margin on all four sides. Each painter had worked out its own, from its own breakpoints, so two
 * widgets of the same size side by side began their content at different distances from the glass.
 *
 * [w] and [h] are the widget's true size in dp. A painter whose canvas is scaled by [k] (the agenda
 * on a large widget) works in units [k] times larger, and [pad] is given in those.
 */
class Spec(val w: Float, val h: Float, private val k: Float = 1f) {
    val size = SizeClass.of(w, h)
    val pad = inset(w, h) / k
    val strip get() = size == SizeClass.STRIP_NARROW || size == SizeClass.STRIP_WIDE

    companion object {
        /** A sliver's margin is its own, taken from its width: every dp across counts there. */
        fun inset(w: Float, h: Float) = if (SizeClass.of(w, h) == SizeClass.TALL_SLIVER) (w * 0.09f).coerceIn(8f, 11f)
            else (minOf(w, h) * 0.065f).coerceIn(10f, 20f)
        /** For a surface already measured in units [k] times larger. */
        fun of(s: Surface, k: Float = 1f) = Spec(s.w * k, s.h * k, k)
    }
}
