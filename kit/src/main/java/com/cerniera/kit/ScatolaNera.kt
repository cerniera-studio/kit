package com.cerniera.kit

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ComponentCallbacks
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.util.Log
import java.io.File

/**
 * Scatola nera, "the black box" (1 Jan 2027): every app records how it last closed when it shouldn't have, and
 * Officina shows it on the rack.
 *
 * [Crash] keeps a crash's stack and shows it when the app is next opened. It can't see a freeze or a native fault,
 * because nothing of the app is running by then, and a widget, a wallpaper or a service may crash for days without
 * anyone opening the app. Android does see them, and tells an app how its own past runs ended. But it remembers only
 * the last sixteen exits of any kind, most of them ordinary, so what matters is copied out each time the app starts.
 *
 *  - **While it runs**, each process leaves a note with Android: its build, and how the phone is held. Android hands
 *    the note back with the exit, so even a freeze says which build froze and on which screen.
 *  - **As it crashes**, the stack is written down.
 *  - **As it next starts**, and whenever Officina asks, Android's record is read for anything new ([sweep]).
 *
 * [ScatolaProvider] starts it before the app's own code runs, in the builds Officina installs (the Kit's debug
 * manifest). Records stay in the app's private storage and are handed to Officina alone, by its signing certificate:
 * an error's message can hold a name or an address. Nothing leaves the phone until he copies it.
 */
object ScatolaNera {
    const val OFFICINA = "com.cerniera.officina"
    fun authority(pkg: String) = "$pkg.scatola"

    /** Officina's signing certificate, SHA-256. If its key ever changes, this changes with it. */
    private const val OFFICINA_CERT = "09d73cc98543142337df0c6fea5d89a3e6503beaabee4c67181e80bb6af9ba8d"

    private var started = false

    /** Once for the whole process. Never throws: an app matters more than its black box. */
    @Synchronized internal fun start(c: Context) {
        if (started) return
        started = true
        val app = c.applicationContext ?: c
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { crashed(app, t, e) }
            previous?.uncaughtException(t, e)
        }
        runCatching {
            note(app, app.resources.configuration)
            app.registerComponentCallbacks(object : ComponentCallbacks {
                override fun onConfigurationChanged(n: Configuration) { runCatching { note(app, n) } }
                @Deprecated("Deprecated in Java") override fun onLowMemory() {}
            })
        }
        // After the app has opened, so it is never slower for this
        Thread({ runCatching { Thread.sleep(4000); sweep(app) } }, "scatola nera").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    private fun build(c: Context): Long? = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode }.getOrNull()

    private fun screen(k: Configuration) = (if (k.smallestScreenWidthDp >= 600) "main" else "cover") +
        if (k.orientation == Configuration.ORIENTATION_LANDSCAPE) " turned" else " upright"

    private fun note(c: Context, k: Configuration) =
        c.getSystemService(ActivityManager::class.java).setProcessStateSummary(ScatolaRules.note(build(c) ?: 0L, screen(k)).toByteArray())

    private fun dir(c: Context) = File(c.noBackupFilesDir, "scatola").apply { mkdirs() }

    private fun crashed(c: Context, t: Thread, e: Throwable) = keep(c, ScatolaRules.Closing(ScatolaRules.Kind.CRASH, System.currentTimeMillis(),
        android.os.Process.myPid(), build(c), runCatching { screen(c.resources.configuration) }.getOrNull(), Application.getProcessName(),
        "On thread ${t.name}", ScatolaRules.stack(e.stackTraceToString())))

    /** Written beside and moved into place, so a reader never finds half of it. Only the newest [ScatolaRules.KEPT] stay. */
    private fun keep(c: Context, r: ScatolaRules.Closing) {
        val d = dir(c)
        val tmp = File(d, "${r.at}-${r.pid}.part")
        tmp.writeText(ScatolaRules.write(r))
        if (!tmp.renameTo(File(d, "${r.at}-${r.pid}.txt"))) tmp.delete()
        files(d).drop(ScatolaRules.KEPT).forEach { it.delete() }
    }

    private fun files(d: File) = d.listFiles()?.filter { it.name.endsWith(".txt") }.orEmpty().sortedByDescending { it.name.substringBefore('-').toLongOrNull() ?: 0L }

    /** What is kept, newest first. */
    internal fun kept(c: Context): List<ScatolaRules.Closing> = files(dir(c)).mapNotNull { f -> runCatching { ScatolaRules.read(f.readText()) }.getOrNull() }

    /** Copies out of Android's record of this app's exits whatever is new and shouldn't have happened. */
    @Synchronized internal fun sweep(c: Context) {
        val read = File(dir(c), "read")
        val since = runCatching { read.readText().trim().toLong() }.getOrDefault(0L)
        val exits = c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(c.packageName, 0, 0).filter { it.timestamp > since }
        if (exits.isEmpty()) return
        val have = kept(c)
        for (x in exits) {
            val kind = ScatolaRules.kind(x.reason, x.status, x.importance) ?: continue
            if (have.any { ScatolaRules.same(it, x.pid, x.timestamp) }) continue
            val (build, screen) = ScatolaRules.noted(x.processStateSummary?.toString(Charsets.UTF_8))
            keep(c, ScatolaRules.Closing(kind, x.timestamp, x.pid, build?.takeIf { it > 0 }, screen, x.processName, x.description.orEmpty(), trace(x, kind)))
        }
        read.writeText(exits.maxOf { it.timestamp }.toString())
    }

    /** What Android kept of a freeze (words) or a native fault (a tombstone); "" when there is none. */
    private fun trace(x: ApplicationExitInfo, kind: ScatolaRules.Kind): String = runCatching {
        if (kind != ScatolaRules.Kind.FREEZE && kind != ScatolaRules.Kind.FAULT) return ""
        val b = x.traceInputStream?.use { s ->
            val out = java.io.ByteArrayOutputStream(); val part = ByteArray(64 * 1024)
            while (out.size() < 8_000_000) { val n = s.read(part); if (n < 0) break; out.write(part, 0, n) }
            out.toByteArray()
        } ?: return ""
        if (kind == ScatolaRules.Kind.FREEZE) ScatolaRules.freeze(b.toString(Charsets.UTF_8)) else ScatolaRules.tombstone(b)
    }.onFailure { Log.w("Cerniera", "scatola nera: a trace wasn't read", it) }.getOrDefault("")

    internal fun allowed(c: Context, caller: String?, uid: Int): Boolean = caller == c.packageName || (caller == OFFICINA &&
        c.packageManager.hasSigningCertificate(uid, OFFICINA_CERT.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), PackageManager.CERT_INPUT_SHA256))
}

/** `/closings`: one row for each closing kept, newest first (`said`, read by [ScatolaRules.read]). For Officina and no other app. */
class ScatolaProvider : ContentProvider() {
    /** Android makes an app's providers before its Application's onCreate, so a crash there is recorded too. */
    override fun onCreate(): Boolean { context?.let { c -> runCatching { ScatolaNera.start(c) } }; return true }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val c = context ?: return null
        if (!ScatolaNera.allowed(c, callingPackage, Binder.getCallingUid())) throw SecurityException("Shared only with Officina")
        if (uri.pathSegments.firstOrNull() != "closings") return null
        // From here on as this app itself: Android answers about exits by who is asking
        val who = Binder.clearCallingIdentity()
        try {
            runCatching { ScatolaNera.sweep(c) }.onFailure { Log.w("Cerniera", "scatola nera: Android's record wasn't read", it) }
            return MatrixCursor(arrayOf("said")).apply { ScatolaNera.kept(c).forEach { addRow(arrayOf<Any>(ScatolaRules.write(it))) } }
        } finally { Binder.restoreCallingIdentity(who) }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
