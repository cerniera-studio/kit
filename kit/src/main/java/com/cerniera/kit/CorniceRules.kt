package com.cerniera.kit

/**
 * Cornice's plain part (24 Dec 2026), tested on the JVM: what a widget says about its words, how that is
 * written down and read back, and how a title that was cut is told from one that merely ends early. See [Cornice].
 */
object CorniceRules {

    /** How a picture is laid in the view that shows it, as the view's scaleType does it. */
    enum class Fit {
        /** Scaled evenly to fit, in the middle (fitCenter). */
        CENTER,
        /** Stretched to the view's own shape (fitXY). */
        STRETCH,
        /** Scaled evenly to fit, from the top left (fitStart). */
        START,
        /** Shown at its own size from the top left (matrix). */
        EXACT
    }

    /**
     * One run of words as it was drawn, in the picture's own pixels. [l] to [b] is the ink itself, not the line's
     * height. [sl] to [sb] is the part of it the canvas let through: smaller where a clip or the picture's edge cut it.
     * [full] is what the words were before they were shortened to fit, and [mid] whether that broke a word. [art]: on
     * something pictured in the widget (the title on a book's jacket), where words may be laid over one another by design.
     */
    data class Word(val text: String, val l: Float, val t: Float, val r: Float, val b: Float,
                    val sl: Float = l, val st: Float = t, val sr: Float = r, val sb: Float = b,
                    val full: String? = null, val mid: Boolean = false, val art: Boolean = false)

    /** One picture of a widget: the name of the view showing it, its size in px, the px it was drawn at per dp, and its words. */
    data class Part(val view: String, val w: Int, val h: Int, val density: Float, val fit: Fit, val words: List<Word>)

    /** All a widget says of itself at one of the sizes its launcher may show. */
    data class Said(val id: Int, val title: String, val at: Long, val parts: List<Part>)

    /** What the picture's marker carries, so the size on show is known and never guessed: "42 255x164". */
    fun tag(id: Int, w: Float, h: Float) = "$id ${key(w, h)}"
    fun key(w: Float, h: Float) = "${Math.round(w)}x${Math.round(h)}"
    /** A row of a scrolling list is a picture of its own, marked with its place in the list: "42 255x164 #3". */
    fun tag(id: Int, w: Float, h: Float, row: Int) = "${tag(id, w, h)} #$row"

    data class Tag(val id: Int, val size: String, val row: Int = -1)
    private val TAG = Regex("""(\d+) (\d+x\d+)(?: #(\d+))?""")
    fun untag(s: String?): Tag? = s?.let { TAG.matchEntire(it) }?.let { m ->
        m.groupValues[1].toIntOrNull()?.let { Tag(it, m.groupValues[2], m.groupValues[3].toIntOrNull() ?: -1) }
    }
    /** What a row's part is called, so each row of a list is told from the next: "row_face#3". */
    fun inRow(view: String, row: Int) = if (row < 0) view else "$view#$row"

    // ---- Written down ------------------------------------------------------------------------

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", " ")
    private fun unesc(s: String): String {
        val out = StringBuilder(); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) { out.append(when (s[i + 1]) { 't' -> '\t'; 'n' -> '\n'; else -> s[i + 1] }); i += 2 } else { out.append(c); i++ }
        }
        return out.toString()
    }

    /** One line a fact, its fields between tabs: plain enough to read by eye. A line this build doesn't know is passed over. */
    fun write(s: Said): String = buildString {
        append("widget\t${s.id}\t${s.at}\t${esc(s.title)}\n")
        for (p in s.parts) {
            append("part\t${esc(p.view)}\t${p.w}\t${p.h}\t${p.density}\t${p.fit.name}\n")
            for (w in p.words) append("word\t${w.l}\t${w.t}\t${w.r}\t${w.b}\t${w.sl}\t${w.st}\t${w.sr}\t${w.sb}\t${(if (w.mid) 1 else 0) + (if (w.art) 2 else 0)}\t${esc(w.text)}\t${if (w.full == null) "-" else "+" + esc(w.full)}\n")
        }
    }

    fun read(text: String): Said? {
        var id = -1; var at = 0L; var title = ""
        class Open(val view: String, val w: Int, val h: Int, val d: Float, val fit: Fit, val words: ArrayList<Word> = ArrayList())
        val parts = ArrayList<Open>()
        for (line in text.split('\n')) {
            val f = line.split('\t')
            runCatching {
                when (f[0]) {
                    "widget" -> { id = f[1].toInt(); at = f[2].toLong(); title = unesc(f[3]) }
                    "part" -> parts += Open(unesc(f[1]), f[2].toInt(), f[3].toInt(), f[4].toFloat(), Fit.valueOf(f[5]))
                    "word" -> parts.lastOrNull()?.words?.add(Word(unesc(f[10]), f[1].toFloat(), f[2].toFloat(), f[3].toFloat(), f[4].toFloat(),
                        f[5].toFloat(), f[6].toFloat(), f[7].toFloat(), f[8].toFloat(), f[11].takeIf { it.startsWith("+") }?.let { unesc(it.drop(1)) }, f[9].toInt() and 1 != 0, f[9].toInt() and 2 != 0))
                }
            }
        }
        return if (id < 0) null else Said(id, title, at, parts.map { Part(it.view, it.w, it.h, it.d, it.fit, it.words) })
    }

    // ---- Shortened ---------------------------------------------------------------------------

    /** Whether [cut] (with its ellipsis) leaves off part way through a word of [full], which it was made from the start of. */
    fun broken(full: String, cut: String): Boolean {
        val kept = cut.trimEnd('…')
        if (kept.isEmpty()) return true
        if (!full.startsWith(kept) || kept.length >= full.length) return false
        return kept.last().isLetterOrDigit() && full[kept.length].isLetterOrDigit()
    }

    private class Short(val full: String, val mid: Boolean)
    /** The last few hundred titles shortened, so the canvas they are drawn on a moment later knows what they were. */
    private val shorts = object : LinkedHashMap<String, Short>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Short>?) = size > 400
    }

    /** [out] is about to be drawn in place of [full]. Whether a word was broken is worked out unless the caller knows. */
    fun shortened(full: String, out: String, mid: Boolean = broken(full, out)) {
        if (full == out) return
        synchronized(shorts) { shorts[out] = Short(full, mid) }
    }

    /** What [text] was before it was shortened, and whether a word was broken; null when it was never shortened. */
    fun before(text: String): Pair<String, Boolean>? = synchronized(shorts) { shorts[text] }?.let { it.full to it.mid }

    // ---- Drawn more than once ----------------------------------------------------------------

    /**
     * Adds [w] to [words]. The same words laid over themselves (a relief's second pass, or one word painted in two
     * colours through two clips) are one word, showing wherever either pass shows.
     */
    fun add(words: MutableList<Word>, w: Word, near: Float) {
        fun over(o: Word): Boolean {
            val x = minOf(o.r, w.r) - maxOf(o.l, w.l); val y = minOf(o.b, w.b) - maxOf(o.t, w.t)
            return x > 0 && y > 0 && x * y > 0.6f * minOf((o.r - o.l) * (o.b - o.t), (w.r - w.l) * (w.b - w.t))
        }
        // A shadow or a relief may stand a few pixels off, so mostly over itself is enough
        val i = words.indexOfLast { it.text == w.text && (over(it) || Math.abs(it.l - w.l) <= near && Math.abs(it.t - w.t) <= near && Math.abs(it.r - w.r) <= near && Math.abs(it.b - w.b) <= near) }
        if (i < 0) { words += w; return }
        val o = words[i]
        val none = o.sr <= o.sl || o.sb <= o.st
        val also = w.sr > w.sl && w.sb > w.st
        words[i] = when {
            !also -> o
            none -> o.copy(sl = w.sl, st = w.st, sr = w.sr, sb = w.sb)
            else -> o.copy(sl = minOf(o.sl, w.sl), st = minOf(o.st, w.st), sr = maxOf(o.sr, w.sr), sb = maxOf(o.sb, w.sb))
        }
    }
}
