package com.cerniera.kit

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.res.Configuration
import android.database.Cursor
import android.graphics.Rect
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.webkit.WebView
import android.widget.AbsListView
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import java.util.WeakHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The app's side of Singhiozzo (see [Singhiozzo]): times this app's own frames for Collaudo, known by its signing
 * certificate, and answers no one else. Until Collaudo asks, it only remembers which page is in front.
 *
 * The glide is done here, not by Collaudo from outside: a scroll through the accessibility service interrupts the very
 * thread being timed, and a real swipe could press or drag something on its way.
 */
class SinghiozzoProvider : ContentProvider(), Application.ActivityLifecycleCallbacks {
    private val main = Handler(Looper.getMainLooper())
    /** Frames are noted off the main thread, so noting them costs the app nothing it is being timed on. */
    private val noting by lazy { Handler(HandlerThread("singhiozzo").apply { start() }.looper) }

    // Main thread only
    private val pages = WeakHashMap<Activity, Boolean>()
    private val heard = WeakHashMap<Activity, Window.OnFrameMetricsAvailableListener>()
    private var front: Activity? = null
    private var armed = false

    private val lock = Any()
    private val frames = ArrayDeque<LongArray>()
    private val changes = ArrayDeque<Long>()

    override fun onCreate(): Boolean {
        (context?.applicationContext as? Application)?.registerActivityLifecycleCallbacks(this)
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val c = context ?: return null
        if (!Cornice.allowed(c, callingPackage, Binder.getCallingUid())) throw SecurityException("Shared only with Collaudo")
        return when (method) {
            Singhiozzo.ARM -> { onMain { arm() }; Bundle() }
            Singhiozzo.STOP -> { onMain { disarm() }; Bundle() }
            Singhiozzo.READ -> {
                val from = extras?.getLong(Singhiozzo.FROM) ?: 0L; val to = extras?.getLong(Singhiozzo.TO) ?: Long.MAX_VALUE
                Bundle().apply {
                    putLongArray(Singhiozzo.FRAMES, between(from, to))
                    putLongArray(Singhiozzo.CHANGES, synchronized(lock) { changes.filter { it in from..to }.toLongArray() })
                }
            }
            Singhiozzo.GLIDE -> glide()
            else -> null
        }
    }

    /** Runs [block] on the main thread and waits for it, though never for long: the app may be busy. */
    private fun onMain(block: () -> Unit) {
        val done = CountDownLatch(1)
        main.post { try { block() } catch (e: Exception) { Log.w("Cerniera", "singhiozzo", e) } finally { done.countDown() } }
        done.await(5, TimeUnit.SECONDS)
    }

    // ---- Noting frames --------------------------------------------------------------------------

    private val rest = Runnable { disarm() }

    private fun arm() {
        armed = true
        main.removeCallbacks(rest); main.postDelayed(rest, Singhiozzo.ARMED_MS)
        pages.keys.toList().forEach { hear(it) }
    }

    private fun disarm() {
        armed = false
        main.removeCallbacks(rest)
        heard.entries.toList().forEach { (a, l) -> runCatching { a.window.removeOnFrameMetricsAvailableListener(l) } }
        heard.clear()
        synchronized(lock) { frames.clear(); changes.clear() }
    }

    private fun hear(a: Activity) {
        // Asking a window for its frames makes its decor, which must not happen before the page has made its own
        if (!armed || a in heard || a.window?.peekDecorView() == null) return
        val l = Window.OnFrameMetricsAvailableListener { _, m, _ ->
            // The same FrameMetrics is filled again for the next frame: what is wanted is taken now
            val f = longArrayOf(m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP), m.getMetric(FrameMetrics.TOTAL_DURATION), m.getMetric(FrameMetrics.DEADLINE))
            synchronized(lock) { frames.addLast(f); while (frames.size > KEPT) frames.removeFirst() }
        }
        runCatching { a.window.addOnFrameMetricsAvailableListener(l, noting); heard[a] = l }.onFailure { Log.w("Cerniera", "singhiozzo: no frames to hear", it) }
    }

    /** Frames due to start between two times. */
    private fun between(from: Long, to: Long): LongArray = synchronized(lock) { frames.filter { it[0] in from..to } }.flatMap { it.asList() }.toLongArray()

    private fun changed() { if (armed) synchronized(lock) { changes.addLast(System.nanoTime()); while (changes.size > 64) changes.removeFirst() } }

    // Android tells every provider of a new shape, as it does the app itself, before the page is laid out again
    override fun onConfigurationChanged(c: Configuration) = changed()
    override fun onActivityPreCreated(a: Activity, saved: Bundle?) = changed()
    override fun onActivityCreated(a: Activity, saved: Bundle?) {}
    override fun onActivityPostCreated(a: Activity, saved: Bundle?) { pages[a] = true; hear(a) }
    override fun onActivityStarted(a: Activity) {}
    override fun onActivityResumed(a: Activity) { front = a }
    override fun onActivityPostResumed(a: Activity) { hear(a) }
    override fun onActivityPaused(a: Activity) {}
    override fun onActivityStopped(a: Activity) { if (front === a) front = null }
    override fun onActivitySaveInstanceState(a: Activity, out: Bundle) {}
    override fun onActivityDestroyed(a: Activity) { pages.remove(a); heard.remove(a); if (front === a) front = null }

    // ---- The glide ------------------------------------------------------------------------------

    private fun glide(): Bundle {
        var lists: List<View> = emptyList(); var page: Activity? = null
        onMain { arm(); page = front; lists = page?.window?.peekDecorView()?.let { scrollers(it) }.orEmpty() }
        val out = Bundle()
        var n = 0
        for (v in lists) {
            val g = Glide(page!!, v)
            val done = CountDownLatch(1)
            main.post { g.start { done.countDown() } }
            if (!done.await(GLIDE_MAX_S, TimeUnit.SECONDS)) { main.post { g.stop(cut = true) }; g.cut = true }
            // The last frames are reported a moment after they are drawn
            Thread.sleep(250)
            out.putBundle("${n++}", g.said())
        }
        return out.apply { putInt(Singhiozzo.COUNT, n) }
    }

    /**
     * The lists worth gliding: those that scroll down, the largest first, two at most (a list beside what it opens);
     * with none, the largest strip that scrolls sideways. Only kinds known to do nothing but scroll when told to:
     * a number wheel, for one, would change its number.
     */
    private fun scrollers(root: View): List<View> {
        val down = ArrayList<Pair<View, Int>>(); val across = ArrayList<Pair<View, Int>>()
        fun visit(v: View, inside: Boolean) {
            if (v.visibility != View.VISIBLE || v.alpha == 0f) return
            val r = Rect()
            val seen = v.width > 0 && v.height > 0 && v.getGlobalVisibleRect(r)
            val known = seen && known(v)
            val tall = known && !inside && (v.canScrollVertically(1) || v.canScrollVertically(-1))
            if (tall) down += v to r.width() * r.height()
            else if (known && v is HorizontalScrollView && (v.canScrollHorizontally(1) || v.canScrollHorizontally(-1))) across += v to r.width() * r.height()
            if (v is ViewGroup) for (i in 0 until v.childCount) visit(v.getChildAt(i), inside || tall)
        }
        visit(root, false)
        return if (down.isNotEmpty()) down.sortedByDescending { it.second }.take(2).map { it.first } else across.sortedByDescending { it.second }.take(1).map { it.first }
    }

    private fun known(v: View) = v is ScrollView || v is HorizontalScrollView || v is AbsListView || v is WebView ||
        generateSequence<Class<*>>(v.javaClass) { it.superclass }.any { it.name.startsWith("androidx.") && (it.simpleName == "RecyclerView" || it.simpleName == "NestedScrollView") }

    /**
     * One list, down and back at the pace of a brisk flick, and again until there is a second of it to judge. Where it
     * should be follows the clock, so a late frame is followed by a jump, as it is under a finger.
     */
    private inner class Glide(private val page: Activity, private val v: View) : Choreographer.FrameCallback {
        private val sideways = v is HorizontalScrollView
        private val steps = generateSequence<Class<*>>(v.javaClass) { it.superclass }.any { it.simpleName == "RecyclerView" }
        private val x0 = v.scrollX; private val y0 = v.scrollY
        private val w = v.width; private val h = v.height
        private val speed = PACE_DP * v.resources.displayMetrics.density
        private val where = ArrayList<Long>()
        private var ended: (() -> Unit)? = null
        private var begun = 0L; private var legAt = 0L; private var last = 0L
        private var at = 0; private var turnAt = 0; private var back = false
        @Volatile var cut = false

        fun start(done: () -> Unit) { ended = done; Choreographer.getInstance().postFrameCallback(this) }

        private fun more(way: Int) = if (sideways) v.canScrollHorizontally(way) else v.canScrollVertically(way)
        private fun move(d: Int) { if (d != 0) when { sideways -> v.scrollBy(d, 0); v is AbsListView -> v.scrollListBy(d); else -> v.scrollBy(0, d) } }

        override fun doFrame(now: Long) {
            if (ended == null) return
            if (begun == 0L) { begun = now; legAt = now }
            if (!v.isAttachedToWindow || v.width != w || v.height != h || front !== page) return stop(cut = true)
            last = now
            val gone = ((now - legAt) / 1e9f * speed).toInt()
            if (!back) {
                val to = gone
                move(to - at); at = to
                if (!more(1) || now - legAt > LEG_NS) { back = true; legAt = now; turnAt = at }
            } else {
                val to = (turnAt - gone).coerceAtLeast(0)
                move(to - at); at = to
                if (at == 0 || !more(-1)) {
                    if (now - begun >= ENOUGH_NS || !more(1)) return stop(cut = false)
                    back = false; legAt = now; at = 0
                }
            }
            where += now; where += at.toLong()
            Choreographer.getInstance().postFrameCallback(this)
        }

        /** Ends it with the list back where it was found. */
        fun stop(cut: Boolean) {
            val done = ended ?: return
            ended = null; this.cut = cut
            Choreographer.getInstance().removeFrameCallback(this)
            runCatching {
                // A list that counts its own way (ListView, RecyclerView) has no scroll position to set, only steps
                if (v is AbsListView || steps) move(-at) else v.scrollTo(x0, y0)
            }
            done()
        }

        fun said() = Bundle().apply {
            val p = IntArray(2).also { v.getLocationOnScreen(it) }
            putIntArray(Singhiozzo.BOX, intArrayOf(p[0], p[1], p[0] + w, p[1] + h))
            putBoolean(Singhiozzo.SIDEWAYS, sideways)
            putLongArray(Singhiozzo.FRAMES, if (begun == 0L) LongArray(0) else between(begun, last))
            putLongArray(Singhiozzo.WHERE, where.toLongArray())
            putFloat(Singhiozzo.HZ, runCatching { page.display?.refreshRate }.getOrNull() ?: 0f)
            putBoolean(Singhiozzo.CUT, cut)
        }
    }

    private companion object {
        /** About two minutes of frames at 60 a second. */
        const val KEPT = 7200
        const val PACE_DP = 3000f
        const val LEG_NS = 2_000_000_000L
        const val ENOUGH_NS = 1_000_000_000L
        const val GLIDE_MAX_S = 12L
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
