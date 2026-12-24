package com.cerniera.kit

import android.appwidget.AppWidgetManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Matrix
import android.net.Uri
import android.os.Binder
import android.text.Layout
import android.util.Log
import android.util.SizeF
import android.widget.RemoteViews
import java.io.File
import java.util.WeakHashMap

/**
 * Cornice, "a frame; the moulding a picture hangs in" (24 Dec 2026): what lets Collaudo check the family's widgets
 * as they really hang on Mechack's home screens, with his own music, diary and weather in them.
 *
 * A Cerniera widget reaches the launcher as a picture, so nothing outside the app that drew it can tell
 * one word in it from another. So the app says: it draws on [canvas], which notes where each word lands, and as it
 * hands the picture to the launcher it [hang]s it. Two things follow.
 *  - The words are kept in the app's own private storage, one small file for each size the launcher may show.
 *  - The picture carries a marker (the Kit's cornice.xml, an empty view no screen reader stops at) naming the
 *    widget and that size, so Collaudo reads which picture is on show and never has to guess.
 *
 * The words can be a diary, so [CorniceProvider] gives them to Collaudo alone, known by its signing certificate.
 * An app takes part by declaring that provider; where it isn't declared (Google Play's versions) nothing is kept.
 */
object Cornice {
    const val COLLAUDO = "com.cerniera.collaudo"
    fun authority(pkg: String) = "$pkg.cornice"

    /** Collaudo's signing certificate, SHA-256 (its key is made and held by its own build). */
    private const val COLLAUDO_CERT = "ea088bfbbbb8b75e285c7a29461535f8a8992a7ab5857ddeafbbf5139bb2d7b4"

    private val noted = WeakHashMap<Bitmap, Noting>()

    /** A canvas on [b] that notes every word drawn on it. Otherwise as any other. */
    fun canvas(b: Bitmap): Canvas = Noting(b).also { synchronized(noted) { noted[b] = it } }

    /**
     * [l] is [s] laid out with an ellipsis at the end of its last line, by Android itself: what each line it cut was
     * made from, so the canvas knows when it is drawn. Returns [l].
     */
    fun <T : Layout> laid(l: T, s: CharSequence): T {
        for (i in 0 until l.lineCount) if (l.getEllipsisCount(i) > 0) {
            val from = l.getLineStart(i); val rest = s.substring(from.coerceAtMost(s.length))
            val kept = rest.take(l.getEllipsisStart(i)).trimEnd() + "…"
            CorniceRules.shortened(s.toString(), kept, mid = CorniceRules.broken(rest, kept))
        }
        return l
    }

    /** The words noted on [b], in its pixels. */
    fun words(b: Bitmap): List<CorniceRules.Word> = synchronized(noted) { noted[b] }?.words?.toList().orEmpty()

    /** [b] as the view named [view] will show it, drawn at [density] px per dp, with its words (or [words], if they were noted elsewhere). */
    fun part(view: String, b: Bitmap, density: Float, fit: CorniceRules.Fit, words: List<CorniceRules.Word> = words(b)) =
        CorniceRules.Part(view, b.width, b.height, density, fit, words)

    /**
     * Widget [id]'s picture [rv], for the size [size] the launcher lists, is about to be handed over: marks it and
     * keeps what its [parts] say. Never throws: a widget matters more than its check.
     */
    fun hang(c: Context, rv: RemoteViews, id: Int, size: SizeF, title: String, vararg parts: CorniceRules.Part) {
        if (!on(c)) return
        runCatching {
            val dir = dir(c)
            sweep(c)
            put(File(dir, "$id-${CorniceRules.key(size.width, size.height)}.txt"), CorniceRules.Said(id, title, System.currentTimeMillis(), parts.toList()))
            rv.setContentDescription(R.id.cornice, CorniceRules.tag(id, size.width, size.height))
        }.onFailure { Log.w("Cerniera", "cornice: widget $id", it) }
    }

    /** The same for row [index] of a widget's scrolling list, a picture of its own. The row's layout includes cornice.xml too. */
    fun row(c: Context, rv: RemoteViews, id: Int, size: SizeF, index: Int, part: CorniceRules.Part) {
        if (!on(c)) return
        runCatching {
            put(File(dir(c), "$id-${CorniceRules.key(size.width, size.height)}-$index.txt"),
                CorniceRules.Said(id, "", System.currentTimeMillis(), listOf(part.copy(view = CorniceRules.inRow(part.view, index)))))
            rv.setContentDescription(R.id.cornice, CorniceRules.tag(id, size.width, size.height, index))
        }.onFailure { Log.w("Cerniera", "cornice: widget $id row $index", it) }
    }

    /** The list of widget [id] at [size] is read afresh and will hold [count] rows: what later ones said is thrown away. */
    fun rows(c: Context, id: Int, size: SizeF, count: Int) {
        if (!on(c)) return
        val lead = "$id-${CorniceRules.key(size.width, size.height)}-"
        runCatching { dir(c).listFiles()?.filter { it.name.startsWith(lead) && (it.name.removePrefix(lead).substringBefore('.').toIntOrNull() ?: 0) >= count }?.forEach { it.delete() } }
    }

    /** Written beside and moved into place, so a reader never finds half of it. */
    private fun put(f: File, s: CorniceRules.Said) {
        val tmp = File(f.parentFile, f.name + "." + Thread.currentThread().id)
        tmp.writeText(CorniceRules.write(s))
        if (!tmp.renameTo(f)) tmp.delete()
    }

    /** The part of a picture between [top] and [bottom] px that is shown as a picture of its own: its words, from its own top. */
    fun band(words: List<CorniceRules.Word>, top: Float, bottom: Float): List<CorniceRules.Word> =
        words.filter { (it.t + it.b) / 2 in top..bottom }.map {
            it.copy(t = it.t - top, b = it.b - top, st = maxOf(it.st, top) - top, sb = minOf(it.sb, bottom) - top)
        }

    @Volatile private var declared: Boolean? = null
    private fun on(c: Context): Boolean = declared ?: runCatching { c.packageManager.resolveContentProvider(authority(c.packageName), PackageManager.MATCH_DISABLED_COMPONENTS) != null }
        .getOrDefault(false).also { declared = it }

    private fun dir(c: Context) = File(c.noBackupFilesDir, "cornice").apply { mkdirs() }

    /** What widget [id] said at [size], its list's rows after it. */
    internal fun said(c: Context, id: Int, size: String): String? {
        if (!Regex("""\d+x\d+""").matches(size)) return null
        val whole = runCatching { File(dir(c), "$id-$size.txt").takeIf { it.exists() }?.readText() }.getOrNull()?.let { CorniceRules.read(it) } ?: return null
        val rows = dir(c).listFiles()?.filter { it.name.startsWith("$id-$size-") && it.name.endsWith(".txt") }.orEmpty()
            .mapNotNull { f -> runCatching { CorniceRules.read(f.readText()) }.getOrNull() }.flatMap { it.parts }
        return CorniceRules.write(whole.copy(parts = whole.parts + rows))
    }

    /** Every widget of this app a launcher holds: its id and the name it has in the picker. */
    internal fun placed(c: Context): List<Pair<Int, String>> {
        val m = AppWidgetManager.getInstance(c) ?: return emptyList()
        return m.getInstalledProvidersForPackage(c.packageName, null).flatMap { info ->
            val name = runCatching { info.loadLabel(c.packageManager) }.getOrNull() ?: "Widget"
            m.getAppWidgetIds(info.provider).map { it to name }
        }
    }

    private var swept = false
    /** Once a run: the words of widgets since taken off the home screen are thrown away. */
    @Synchronized private fun sweep(c: Context) {
        if (swept) return
        swept = true
        val here = placed(c).map { it.first }.toSet()
        dir(c).listFiles()?.filter { it.name.substringBefore('-').toIntOrNull() !in here }?.forEach { it.delete() }
    }

    internal fun allowed(c: Context, caller: String?, uid: Int): Boolean = caller == c.packageName || (caller == COLLAUDO &&
        c.packageManager.hasSigningCertificate(uid, COLLAUDO_CERT.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), PackageManager.CERT_INPUT_SHA256))

    /** Notes where each word's ink lands and how much of it the clip lets through, in the picture's pixels. */
    private class Noting(private val bmp: Bitmap) : Canvas(bmp) {
        val words = ArrayList<CorniceRules.Word>()
        private val ink = Rect(); private val clip = Rect()

        private fun note(said: String, x: Float, y: Float, p: Paint) {
            // Android fills the room its own ellipsis leaves with a character of no width
            val text = said.replace("\uFEFF", "").trimEnd()
            if (text.isBlank() || p.alpha < 13) return
            p.getTextBounds(text, 0, text.length, ink)
            if (ink.isEmpty) return
            val dx = when (p.textAlign) { Paint.Align.CENTER -> p.measureText(text) / 2; Paint.Align.RIGHT -> p.measureText(text); else -> 0f }
            @Suppress("DEPRECATION") val m = matrix
            val r = RectF(ink).apply { offset(x - dx, y) }.also { m.mapRect(it) }
            val s = let(RectF(r), m)
            val was = CorniceRules.before(text)
            CorniceRules.add(words, CorniceRules.Word(text, r.left, r.top, r.right, r.bottom, s.left, s.top, s.right, s.bottom, was?.first, was?.second ?: false), 2.5f)
        }

        /** As much of [r], in the picture's pixels, as the clip and the picture's edge let through. */
        private fun let(r: RectF, m: Matrix): RectF {
            val through = RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()); val l = r.left; val t = r.top
            val some = getClipBounds(clip) && through.intersect(RectF(clip).also { m.mapRect(it) }) && r.intersect(through)
            if (!some) r.set(l, t, l, t)
            return r
        }

        /** A picture with words of its own (a book's jacket), drawn whole into [to]: its words come with it. */
        private fun carry(b: Bitmap, to: RectF) {
            val own = Cornice.words(b)
            if (own.isEmpty() || b === bmp) return
            @Suppress("DEPRECATION") val m = matrix
            val kx = to.width() / b.width; val ky = to.height() / b.height
            fun put(l: Float, t: Float, r: Float, bt: Float) = RectF(to.left + l * kx, to.top + t * ky, to.left + r * kx, to.top + bt * ky).also { m.mapRect(it) }
            for (w in own) {
                val r = put(w.l, w.t, w.r, w.b); val s = let(put(w.sl, w.st, w.sr, w.sb), m)
                CorniceRules.add(words, w.copy(l = r.left, t = r.top, r = r.right, b = r.bottom, sl = s.left, st = s.top, sr = s.right, sb = s.bottom, art = true), 2.5f)
            }
        }

        override fun drawBitmap(bitmap: Bitmap, src: Rect?, dst: RectF, paint: Paint?) { if (src == null) carry(bitmap, dst); super.drawBitmap(bitmap, src, dst, paint) }
        override fun drawBitmap(bitmap: Bitmap, src: Rect?, dst: Rect, paint: Paint?) { if (src == null) carry(bitmap, RectF(dst)); super.drawBitmap(bitmap, src, dst, paint) }
        override fun drawBitmap(bitmap: Bitmap, left: Float, top: Float, paint: Paint?) {
            carry(bitmap, RectF(left, top, left + bitmap.width, top + bitmap.height)); super.drawBitmap(bitmap, left, top, paint)
        }

        override fun drawText(text: String, x: Float, y: Float, paint: Paint) { note(text, x, y, paint); super.drawText(text, x, y, paint) }
        override fun drawText(text: String, start: Int, end: Int, x: Float, y: Float, paint: Paint) { note(text.substring(start, end), x, y, paint); super.drawText(text, start, end, x, y, paint) }
        override fun drawText(text: CharSequence, start: Int, end: Int, x: Float, y: Float, paint: Paint) { note(text.subSequence(start, end).toString(), x, y, paint); super.drawText(text, start, end, x, y, paint) }
        override fun drawText(text: CharArray, index: Int, count: Int, x: Float, y: Float, paint: Paint) { note(String(text, index, count), x, y, paint); super.drawText(text, index, count, x, y, paint) }
        override fun drawTextRun(text: CharSequence, start: Int, end: Int, contextStart: Int, contextEnd: Int, x: Float, y: Float, isRtl: Boolean, paint: Paint) {
            note(text.subSequence(start, end).toString(), x, y, paint); super.drawTextRun(text, start, end, contextStart, contextEnd, x, y, isRtl, paint)
        }
        override fun drawTextRun(text: CharArray, index: Int, count: Int, contextIndex: Int, contextCount: Int, x: Float, y: Float, isRtl: Boolean, paint: Paint) {
            note(String(text, index, count), x, y, paint); super.drawTextRun(text, index, count, contextIndex, contextCount, x, y, isRtl, paint)
        }
    }
}

/**
 * Hands a widget's words to Collaudo, and to no other app. Declared by each app with a widget, as
 * `<applicationId>.cornice`.
 *  - `/placed`: the widgets a launcher holds (`id`, `title`).
 *  - `/words/<id>/<width>x<height>`: what one says at one size (`said`, read by [CorniceRules.read]).
 */
class CorniceProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val c = context ?: return null
        if (!Cornice.allowed(c, callingPackage, Binder.getCallingUid())) throw SecurityException("Shared only with Collaudo")
        val seg = uri.pathSegments
        // From here on as this app itself: AppWidgetManager answers by who is asking
        val who = Binder.clearCallingIdentity()
        try {
            return when (seg.firstOrNull()) {
                "placed" -> MatrixCursor(arrayOf("id", "title")).apply { Cornice.placed(c).forEach { addRow(arrayOf<Any>(it.first, it.second)) } }
                "words" -> MatrixCursor(arrayOf("said")).apply { Cornice.said(c, seg.getOrNull(1)?.toIntOrNull() ?: -1, seg.getOrNull(2) ?: "")?.let { addRow(arrayOf<Any>(it)) } }
                else -> null
            }
        } finally { Binder.restoreCallingIdentity(who) }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
