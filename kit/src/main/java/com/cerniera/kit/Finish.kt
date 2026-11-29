package com.cerniera.kit

import android.graphics.Color

/**
 * The finishes (moved from Fold Widgets into the Kit, 14 Nov 2026, so every widget in the family
 * wears them the same way: Fold Widgets' and Nodo's). All but Visconti, Paper, Goccia and Ottone come from Fold Taskbar and read what is behind them,
 * zone by zone, exactly as the bar does: dark over light, light over dark, with a trace of the
 * colour underneath. Vetro is new for the widgets: real glass, the wallpaper behind the widget
 * blurred and veiled.
 */
enum class Finish(val label: String, val fill: Int, val ink: Int, val edge: Int, val indicator: Int, val adaptive: Boolean = false) {
    /**
     * Vetro (31 Oct 2026): frosted glass, tinted by what it sits on. The wallpaper behind the
     * widget, heavily blurred, under a veil that takes the ground's own colour, deepened over dark
     * ground (ivory ink) and lifted over light (iron ink), so green wallpaper makes green glass.
     * A lit bevel all round, strongest at the upper left.
     */
    VETRO("Vetro frost (adaptive)", 0x66101412, 0xFFF4F1EA.toInt(), 0x33FFFFFF, 0xFFD3B27C.toInt(), adaptive = true),
    /**
     * Cristallo (31 Oct 2026): clear glass, a slab rather than a veil. The wallpaper behind it barely
     * softened, bent inwards at the rim as a curved edge bends light, with a faint colour fringe at
     * the very edge. A light veil only, so the wallpaper stays the subject.
     */
    CRISTALLO("Cristallo clear (adaptive)", 0x30101412, 0xFFF4F1EA.toInt(), 0x66FFFFFF, 0xFFD3B27C.toInt(), adaptive = true),
    /**
     * Goccia (15 Nov 2026): a drop of clear water rather than a slab. Thick glass, domed: the middle
     * magnifies the wallpaper a touch, and the wide, rounded rim draws in what lies beyond the edge,
     * so the picture visibly bends as it nears the border. Light runs right round the rim, brightest
     * at the upper left, and comes back faintly at the lower right where it leaves the drop. The
     * lightest veil of the glass finishes; legibility thickens it only as far as the type needs.
     * Still, as every widget is: a widget is a picture, so the drop cannot ripple.
     */
    GOCCIA("Goccia liquid (adaptive)", 0x24101412, 0xFFF4F1EA.toInt(), 0x80FFFFFF.toInt(), 0xFFD3B27C.toInt(), adaptive = true),
    /**
     * Smoked glass (31 Oct): always dark and sombre, translucent, thicker and darker towards its
     * edges as real smoked glass is where the light passes through more of it. Adapts its depth.
     */
    SMOKE("Smoked glass (adaptive)", 0xDB121614.toInt(), 0xFFE6E8E2.toInt(), 0x14FFFFFF, 0xFFD3B27C.toInt(), adaptive = true),
    MEMBRANE("Membrane (adaptive)", 0xC8141816.toInt(), 0xFFEDEAE2.toInt(), 0x1AFFFFFF, 0xFFD3B27C.toInt(), adaptive = true),
    ROSSO("Rosso lacquer (adaptive)", 0xF0861018.toInt(), 0xFFF6F1E6.toInt(), 0x40D9BB86, 0xFFD9BB86.toInt(), adaptive = true),
    AVORIO("Avorio (adaptive)", 0xF0F3ECDD.toInt(), 0xFF2A211A.toInt(), 0x22000000, 0xFF9E1B22.toInt(), adaptive = true),
    CARBONIO("Carbonio (adaptive)", 0xF216181A.toInt(), 0xFFE9E6DF.toInt(), 0x14FFFFFF, 0xFFD3B27C.toInt(), adaptive = true),
    CERAMICA("Ceramica (adaptive)", 0xF2264E8C.toInt(), 0xFFF4F1EA.toInt(), 0x40FFFFFF, 0xFFE9CF9E.toInt(), adaptive = true),
    VISCONTI("Visconti", 0xF01A3F31.toInt(), 0xFFEFE6D3.toInt(), 0x73D3B27C, 0xFFD3B27C.toInt()),
    PAPER("Paper", 0xF2F6F4EE.toInt(), 0xFF1D2620.toInt(), 0x14000000, 0xFF1F4A3A.toInt()),
    /**
     * Ottone (20 Nov 2026): brushed brass, the family's first metal. The pack had glass, lacquer,
     * glaze and paper; nothing struck from metal. Brass carries the champagne of the settings' own
     * light, so the twelfth tile completes the grid in the family's colour. A fine grain drawn
     * straight across, as a brushed watch case is, so it reads apart from the diagonal finishes;
     * light falls across the grain in soft bands, keeps the time of day, and lights the chamfer at
     * the upper left. Always brass, always dark umber ink: what adapts is a trace of the ground and
     * its depth (bright over dark ground, a shade antiqued over light). The bands only ever lighten
     * the metal, so the legibility rule, which judges the plain brass, holds over the whole face.
     */
    OTTONE("Ottone (adaptive)", 0xF8D2B47C.toInt(), 0xFF241A0E.toInt(), 0x59FFF1CC, 0xFF6A4512.toInt(), adaptive = true);

    val short get() = label.substringBefore(" (")

    /** One line on what the finish is and whether it adapts, under its tile in the pickers (28 Nov 2026). */
    val about: String get() = "$look · ${if (adaptive) "Adaptive" else "Not adaptive"}"

    private val look: String get() = when (this) {
        VETRO -> "Frosted glass, tinted by your wallpaper"
        CRISTALLO -> "Clear glass, the wallpaper barely softened"
        GOCCIA -> "A domed drop of water that bends the wallpaper"
        SMOKE -> "Dark translucent glass, deepest at its edges"
        MEMBRANE -> "A thin translucent skin in your wallpaper's colour"
        ROSSO -> "Deep red lacquer with ivory type"
        AVORIO -> "Warm ivory with dark type"
        CARBONIO -> "Near-black with pale type"
        CERAMICA -> "A glaze in your wallpaper's own hue"
        VISCONTI -> "Deep green with ivory type and a champagne edge"
        PAPER -> "Bright off-white with dark type"
        OTTONE -> "Brushed brass with dark type"
    }

    companion object {
        /** Every finish by name, A to Z, as the pickers show them (28 Nov 2026). */
        fun alphabetical(): List<Finish> = entries.sortedBy { it.short.lowercase() }
    }
}

/** One face of a finish: the glass, its ink, its edge and its light, and how opaque its muted ink must be. */
data class Face(val fill: Int, val ink: Int, val edge: Int, val glow: Int, val mutedAlpha: Int = 0x9E)

/**
 * How [finish] looks over a stretch of ground whose colour is [colour], when it should be the
 * light one ([light], over dark ground) or the dark one. The same definitions as Fold Taskbar's,
 * so a widget and the bar wearing the same finish match.
 */
fun faceFor(finish: Finish, colour: Int, light: Boolean): Face {
    fun mixWith(base: Int, tint: Float, shift: Int) = ((((base shr shift) and 255) * (1 - tint)) + (((colour shr shift) and 255) * tint)).toInt()
    fun tinted(base: Int, tint: Float, alpha: Int) = (alpha shl 24) or (mixWith(base, tint, 16) shl 16) or (mixWith(base, tint, 8) shl 8) or mixWith(base, tint, 0)
    return when (finish) {
        // Vetro's fill is the veil laid over the blurred wallpaper, not a solid
        // Over dark ground the glass deepens so ivory reads; over light it frosts so iron reads.
        // Either way it carries a good share of the ground's own colour.
        Finish.VETRO -> if (light) Face(tinted(0x121614, 0.40f, 0x6E), 0xFFF7F4EE.toInt(), 0x4DFFFFFF, 0xFFE2C48E.toInt())
            else Face(tinted(0xF6F2EA, 0.32f, 0x9E), 0xFF15191A.toInt(), 0x80FFFFFF.toInt(), 0xFF7A5A28.toInt())
        // Enough veil that type reads without a shadow, little enough that the wallpaper stays the subject
        Finish.CRISTALLO -> if (light) Face(tinted(0x0A0D0C, 0.22f, 0x54), 0xFFF7F4EE.toInt(), 0x66FFFFFF, 0xFFE2C48E.toInt())
            else Face(tinted(0xFFFFFF, 0.18f, 0x61), 0xFF111415.toInt(), 0x80FFFFFF.toInt(), 0xFF7A5A28.toInt())
        // Goccia: the faintest veil, so the drop stays water-clear; the legibility rule thickens it where it must
        Finish.GOCCIA -> if (light) Face(tinted(0x0A0D0C, 0.18f, 0x48), 0xFFF7F4EE.toInt(), 0x80FFFFFF.toInt(), 0xFFE2C48E.toInt())
            else Face(tinted(0xFFFFFF, 0.14f, 0x52), 0xFF111415.toInt(), 0x99FFFFFF.toInt(), 0xFF7A5A28.toInt())
        Finish.MEMBRANE -> if (light) Face(tinted(0xF2EEE6, 0.42f, 0xC4), 0xFF141A16.toInt(), 0x26000000, 0xFF7A5A28.toInt())
            else Face(tinted(0x0E1210, 0.45f, 0xB8), 0xFFF4F1EA.toInt(), 0x24FFFFFF, 0xFFE2C48E.toInt())
        Finish.ROSSO -> if (light) Face(tinted(0xB8141E, 0.06f, 0xF0), 0xFFF6F1E6.toInt(), 0x55F6D9A8, 0xFFE9CF9E.toInt())
            else Face(tinted(0x6E0A12, 0.05f, 0xF2), 0xFFF6F1E6.toInt(), 0x40D9BB86, 0xFFE9CF9E.toInt())
        Finish.AVORIO -> if (light) Face(tinted(0xF3ECDD, 0.06f, 0xF0), 0xFF2A211A.toInt(), 0x22000000, 0xFF9E1B22.toInt())
            else Face(tinted(0xCFC3AE, 0.08f, 0xF2), 0xFF231B14.toInt(), 0x33000000, 0xFF8E1820.toInt())
        Finish.CARBONIO -> if (light) Face(tinted(0x2C2F31, 0.06f, 0xF0), 0xFFF1EEE7.toInt(), 0x40FFFFFF, 0xFFE2C48E.toInt())
            else Face(tinted(0x16181A, 0.04f, 0xF2), 0xFFE9E6DF.toInt(), 0x14FFFFFF, 0xFFD3B27C.toInt())
        Finish.CERAMICA -> {
            val hsv = FloatArray(3).also { Color.colorToHSV(colour, it) }
            val grey = hsv[1] < 0.08f
            val h = if (grey) 215f else hsv[0]
            val s = if (grey) 0.62f else hsv[1].coerceIn(0.45f, 0.72f)
            val glaze = Color.HSVToColor(0xF2, floatArrayOf(h, if (light) s * 0.55f else s, if (light) 0.86f else 0.34f))
            if (light) Face(glaze, 0xFF14181A.toInt(), 0x66FFFFFF, 0xFF6E4A16.toInt())
            else Face(glaze, 0xFFF4F1EA.toInt(), 0x40FFFFFF, 0xFFE9CF9E.toInt())
        }
        // Ottone is always brass with umber ink: bright over dark ground, a shade antiqued over light
        Finish.OTTONE -> if (light) Face(tinted(0xD2B47C, 0.04f, 0xF8), 0xFF241A0E.toInt(), 0x66FFF1CC, 0xFF6A4512.toInt())
            else Face(tinted(0xCDAE76, 0.05f, 0xF8), 0xFF1E160B.toInt(), 0x4DFFF1CC, 0xFF5E3D10.toInt())
        // Smoke is always the dark one (31 Oct): sombre over everything. What adapts is its depth and
        // its trace of colour: deepest over dark ground, a shade denser over light so ivory still reads
        Finish.SMOKE -> if (light) Face(tinted(0x080A09, 0.14f, 0xCC), 0xFFEDEAE2.toInt(), 0x14FFFFFF, 0xFFD3B27C.toInt())
            else Face(tinted(0x0E1110, 0.07f, 0xE8), 0xFFEDEAE2.toInt(), 0x1FFFFFFF, 0xFFD3B27C.toInt())
        else -> Face(finish.fill, finish.ink, finish.edge, finish.indicator)
    }
}

/**
 * Whether a finish should show its "light" face, the one for dark ground, over ground of
 * luminance [lum]. Static images never flicker, so one threshold is enough.
 */
fun lightOver(lum: Float): Boolean = lum < 0.45f

/**
 * Legibility is the finish's first duty (1 Nov 2026, Membrane over a vivid purple wallpaper: the
 * face was chosen by the ground's mean brightness alone, the wallpaper's bright lines showed through
 * the translucent glass behind the type, and the words went grey on lilac).
 *
 * So every adaptive face is now proven, not assumed. The type sits on the glass laid over the
 * ground, and the ground is judged at its lightest and darkest tenth, not its mean. Measured as
 * WCAG contrast:
 * - ink must reach 7:1 over both (AAA), so the muted ink beneath it can still reach 4.5:1;
 * - the ink is chosen once for the whole widget, never zone by zone (see [legibleFaces]);
 * - if neither can, the glass thickens and sheds the ground's tint, step by step, only as far as
 *   it must, so a finish keeps as much of its character as legibility allows;
 * - the finish's light (day headings) is drawn towards the ink until it reaches 4.5:1;
 * - the muted ink's opacity rises until it reaches 4.5:1.
 * [throughBlur]: Vetro shows the ground blurred, so its detail is gone and the mean is what lies
 * behind the type.
 */
fun legibleFace(finish: Finish, mean: Int, hi: Int, lo: Int, light: Boolean): Pair<Face, Int> {
    fun over(fill: Int, g: Int) = blendOpaque(g, fill or 0xFF000000.toInt(), Color.alpha(fill) / 255f)
    fun score(f: Face) = minOf(contrast(f.ink, over(f.fill, hi)), contrast(f.ink, over(f.fill, lo)))
    if (!finish.adaptive) return finishFace(Face(finish.fill, finish.ink, finish.edge, finish.indicator), hi, lo, ::over) to 0
    var face = faceFor(finish, mean, light)
    var step = 0
    while (score(face) < INK_MIN && step < 18) {
        // Thicken the glass and draw it towards its own pole: ivory under dark ink, iron under light
        val pole = if (lum(face.ink) < 0.5f) 0xF6F3EC else 0x0E1110
        val a = (Color.alpha(face.fill) + 10).coerceAtMost(0xF8)
        face = face.copy(fill = (a shl 24) or (blendOpaque(face.fill or 0xFF000000.toInt(), pole or 0xFF000000.toInt(), 0.14f) and 0xFFFFFF))
        step++
    }
    return finishFace(face, hi, lo, ::over) to (if (score(face) < INK_MIN) 1000 else step)
}

/**
 * The faces of one widget (2 Nov 2026). The first rule judged each zone alone, so a widget over a
 * hard light stripe turned dark-inked in one zone and light-inked in the next, and a line of type
 * running across both went dark on dark for half its length (the music title over a wallpaper
 * with a pale band). Type runs across zones; the ink cannot change under it.
 *
 * So: one ink for the whole widget, the one that costs the glass least; and every zone is judged
 * against the lightest and darkest the ground reaches anywhere behind the widget, not only under
 * itself, because the launcher may scroll the wallpaper a little from where it was read. Each
 * zone's glass then thickens only as far as that one ink needs. The widget reads as one piece of
 * glass with one ink, as the taskbar does.
 */
fun legibleFaces(finish: Finish, ground: Ground, throughBlur: Boolean): Array<Face> {
    val zones = ground.zones
    val hi = (if (throughBlur) zones else ground.bright).maxBy { relLum(it) }
    val lo = (if (throughBlur) zones else ground.dark).minBy { relLum(it) }
    val avg = blendAll(zones)
    val usual = lightOver(lum(avg))
    val a = zones.map { legibleFace(finish, it, hi, lo, usual) }
    val b = zones.map { legibleFace(finish, it, hi, lo, !usual) }
    // Over a live wallpaper no app can see, the ink never leaves the wallpaper's side (Ground.unseen)
    val pick = if (!ground.unseen && b.sumOf { it.second } < a.sumOf { it.second }) b else a
    return pick.map { it.first }.toTypedArray()
}

private fun blendAll(cs: IntArray): Int = Color.rgb(cs.sumOf { Color.red(it) } / cs.size, cs.sumOf { Color.green(it) } / cs.size, cs.sumOf { Color.blue(it) } / cs.size)

private const val INK_MIN = 7f
private const val SECONDARY_MIN = 4.5f

/** The light and the muted ink, brought up to [SECONDARY_MIN] over the face's worst ground. */
private fun finishFace(face: Face, hi: Int, lo: Int, over: (Int, Int) -> Int): Face {
    val grounds = listOf(over(face.fill, hi), over(face.fill, lo))
    fun worst(colour: Int) = grounds.minOf { contrast(colour, it) }
    var glow = face.glow
    var k = 0
    while (worst(glow) < SECONDARY_MIN && k < 10) { glow = blendOpaque(glow, face.ink, 0.15f); k++ }
    var a = 0x9E
    while (a < 0xFF && grounds.minOf { contrast(blendOpaque(it, face.ink, a / 255f), it) } < SECONDARY_MIN) a = minOf(0xFF, a + 8)
    return face.copy(glow = glow, mutedAlpha = a)
}

/** [a] laid over [b] at opacity [t]: b + (a - b) * t, per channel, opaque. */
/** Unlike [blend], always opaque: the finishes judge type against solid colours. */
fun blendOpaque(b: Int, a: Int, t: Float): Int = Color.rgb(
    (Color.red(b) + (Color.red(a) - Color.red(b)) * t).toInt().coerceIn(0, 255),
    (Color.green(b) + (Color.green(a) - Color.green(b)) * t).toInt().coerceIn(0, 255),
    (Color.blue(b) + (Color.blue(a) - Color.blue(b)) * t).toInt().coerceIn(0, 255))

/** WCAG relative luminance, linearised sRGB. */
fun relLum(c: Int): Float {
    fun ch(v: Int): Float { val s = v / 255f; return if (s <= 0.03928f) s / 12.92f else Math.pow(((s + 0.055f) / 1.055f).toDouble(), 2.4).toFloat() }
    return 0.2126f * ch(Color.red(c)) + 0.7152f * ch(Color.green(c)) + 0.0722f * ch(Color.blue(c))
}

/** WCAG contrast ratio between two opaque colours, 1 to 21. */
fun contrast(a: Int, b: Int): Float { val x = relLum(a); val y = relLum(b); return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f) }

/** Relative luminance of a colour, 0 to 1. */
fun lum(c: Int): Float = (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f

