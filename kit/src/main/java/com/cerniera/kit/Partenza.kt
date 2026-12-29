package com.cerniera.kit

import android.Manifest
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.provider.CalendarContract
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Partenza (24 Nov 2026), step 1: a live "leave by" for the next diary event that has a place.
 *
 * Reads the next timed event with a place you'd drive to ([PartenzaRules.eligible]), finds the place
 * (the phone's own Geocoder first, TomTom's search if it can't), takes where the phone is (coarse is
 * enough), and asks TomTom's Routing API for the drive by car in today's traffic. Leave by = start,
 * less the drive, less the buffer. Re-checks run as one-shot jobs from two hours before, tighter
 * near the end ([PartenzaRules.CHECKS]), and whenever the calendar changes.
 *
 * Everything it decides goes to a log (files/partenza.log), to live with against a week of the real
 * diary before anything is drawn. One app hosts it (Fold Widgets) and shares the estimate through
 * [PartenzaProvider] at [URI]; any app reads it with [read], as Senso does.
 *
 * The TomTom key is entered in the host app's Settings and kept on the phone, never in the code.
 */
object Partenza {
    /** The shared estimate: one row, or none. */
    const val AUTHORITY = "com.cerniera.partenza"
    val URI: Uri = Uri.parse("content://$AUTHORITY/next")

    /** Sent to the host app's own package when the estimate changes (Momento redraws on it). */
    const val CHANGED = "com.cerniera.PARTENZA_CHANGED"

    val COLUMNS = arrayOf("title", "starts_at", "place", "leave_by", "drive_s", "delay_s", "length_m", "buffer_min", "checked_at", "from_place")

    /**
     * Approdo (10 Dec 2026): the next event with a place, and where that place is, shared as soon as
     * Partenza sees the event (hours before any route is asked for), so Cielo can show the weather
     * there at the event's time. One row, or none.
     */
    val LANDING_URI: Uri = Uri.parse("content://$AUTHORITY/landing")
    val LANDING_COLUMNS = arrayOf("title", "starts_at", "place", "lat", "lon")

    /**
     * Trasferta (29 Dec 2026): the next outing, there and back, for Riserva. Its own row, because the landing is
     * whichever event comes next, a match on television included, and ends as the event starts. This one leaves out
     * calendars only followed ([PartenzaRules.followed]) and stays until you'd be home. One row, or none.
     */
    val TRIP_URI: Uri = Uri.parse("content://$AUTHORITY/trip")
    val TRIP_COLUMNS = arrayOf("title", "starts_at", "ends_at", "place", "leave_by", "drive_s", "checked_at")

    private const val JOB_CHECK = 0x50410001
    private const val JOB_CALENDAR = 0x50410002
    private const val MIN = 60_000L

    private val zone: ZoneId get() = ZoneId.systemDefault()
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("cerniera_partenza", Context.MODE_PRIVATE)

    // ---- Settings -------------------------------------------------------------------------

    fun key(c: Context): String? = clean(prefs(c).getString("tomtom_key", null))
    /** A pasted key, without spaces, line breaks or the invisible characters a copy can carry. */
    fun clean(k: String?): String? = k?.replace(Regex("[\\s\\p{C}\\p{Z}]"), "")?.ifEmpty { null }

    fun setKey(c: Context, raw: String?) {
        val k = clean(raw)
        prefs(c).edit().apply { if (k == null) remove("tomtom_key") else putString("tomtom_key", k) }.apply()
        log(c, if (k == null) "TomTom key removed: Partenza off" else "TomTom key set (${k.length} characters, ending ${k.takeLast(4)})")
        schedule(c, now = true)
    }

    fun buffer(c: Context): Int = prefs(c).getInt("buffer_min", PartenzaRules.BUFFER_MIN)
    fun setBuffer(c: Context, m: Int) {
        prefs(c).edit().putInt("buffer_min", m.coerceIn(0, 60)).apply()
        log(c, "Buffer set to $m min")
        schedule(c, now = true)
    }

    fun on(c: Context) = key(c) != null

    fun calendarAllowed(c: Context) = c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    fun locationAllowed(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    /** Without it, re-checks in the background start from the last place the phone was seen. */
    fun backgroundAllowed(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    // ---- The estimate ---------------------------------------------------------------------

    /** This app's own last estimate (the host's). */
    fun stored(c: Context): Departure? = prefs(c).getString("departure", null)?.let(::fromJson)

    /** The shared estimate, from whichever app hosts Partenza; null if none, or none is hosted. */
    fun read(c: Context): Departure? = runCatching {
        if (c.packageManager.resolveContentProvider(AUTHORITY, 0) == null) return null
        c.contentResolver.query(URI, null, null, null, null)?.use { cur ->
            if (!cur.moveToFirst()) null
            else Departure(
                cur.getString(0) ?: "Event", cur.getLong(1), cur.getString(2).orEmpty(), cur.getLong(3), cur.getInt(4), cur.getInt(5),
                cur.getInt(6), cur.getInt(7), cur.getLong(8), cur.getString(9).orEmpty(),
            )
        }
    }.getOrNull()

    // ---- Approdo: where the next event is -------------------------------------------------------

    /** This app's own record of the next event's place (the host's). */
    fun storedLanding(c: Context): Landing? = prefs(c).getString("landing", null)?.let { s ->
        runCatching {
            val o = JSONObject(s)
            Landing(o.getString("title"), o.getLong("start"), o.getString("where"), o.getDouble("lat"), o.getDouble("lon"))
        }.getOrNull()
    }

    /** The next event's place, from whichever app hosts Partenza; null if none, or none is hosted. */
    fun landing(c: Context): Landing? = runCatching {
        if (c.packageManager.resolveContentProvider(AUTHORITY, 0) == null) return null
        c.contentResolver.query(LANDING_URI, null, null, null, null)?.use { cur ->
            if (!cur.moveToFirst()) null
            else Landing(cur.getString(0) ?: "Event", cur.getLong(1), cur.getString(2).orEmpty(), cur.getDouble(3), cur.getDouble(4))
        }
    }.getOrNull()

    private fun saveLanding(c: Context, l: Landing?) {
        val before = prefs(c).getString("landing", null)
        val after = l?.let {
            JSONObject().put("title", it.title).put("start", it.start).put("where", it.where).put("lat", it.lat).put("lon", it.lon).toString()
        }
        prefs(c).edit().apply { if (after == null) remove("landing") else putString("landing", after) }.apply()
        if (before != after) runCatching { c.contentResolver.notifyChange(LANDING_URI, null) }
    }

    /** Finds the event's place (cached after the first time) and shares it. Never routes. */
    private fun land(c: Context, key: String, e: SensoEvent) {
        val where = e.where?.trim().orEmpty()
        val near = lastFix(c)
        val at = place(c, key, where, near)
        if (at == null) { saveLanding(c, null); return }
        val l = Landing(e.title, e.start, where, at.first, at.second)
        if (storedLanding(c) != l) log(c, "Approdo: ${e.title} ${PartenzaRules.clock(e.start, zone)} · $where shared for the weather there")
        saveLanding(c, l)
    }

    // ---- Trasferta: the outing, there and back ----------------------------------------------------

    /** This app's own record of the outing (the host's). */
    fun storedTrip(c: Context): Trip? = prefs(c).getString("trip", null)?.let { s ->
        runCatching {
            val o = JSONObject(s)
            Trip(o.getString("title"), o.getLong("start"), o.getLong("end"), o.getString("where"), o.getLong("leaveBy"), o.getInt("driveS"), o.getLong("checkedAt"))
        }.getOrNull()
    }

    /** The outing, from whichever app hosts Partenza; null if there is none. Throws where it can't be read, so a caller can keep what it had. */
    fun trip(c: Context): Trip? {
        if (c.packageManager.resolveContentProvider(AUTHORITY, 0) == null) return null
        val cur = c.contentResolver.query(TRIP_URI, null, null, null, null) ?: error("Partenza didn't answer")
        return cur.use {
            // A host older than this answers with its leave-by row: not an outing
            if (it.getColumnIndex("ends_at") < 0 || !it.moveToFirst()) null
            else Trip(it.getString(0) ?: "Event", it.getLong(1), it.getLong(2), it.getString(3).orEmpty(), it.getLong(4), it.getInt(5), it.getLong(6))
        }
    }

    private fun saveTrip(c: Context, t: Trip?) {
        val before = prefs(c).getString("trip", null)
        val after = t?.let {
            JSONObject().put("title", it.title).put("start", it.start).put("end", it.end).put("where", it.where)
                .put("leaveBy", it.leaveBy).put("driveS", it.driveS).put("checkedAt", it.checkedAt).toString()
        }
        prefs(c).edit().apply { if (after == null) remove("trip") else putString("trip", after) }.apply()
        if (before != after) runCatching { c.contentResolver.notifyChange(TRIP_URI, null) }
    }

    /**
     * Keeps the outing up to date. The drive is asked for as soon as the event is seen, so the warning can come
     * hours ahead, and once more three hours before it; where Partenza has just routed the same event ([dep]) its
     * answer is used and nothing is asked. Returns when to look again, or null when Partenza's own times will do.
     */
    private fun travel(c: Context, key: String, seen: List<Seen>, dep: Departure?, buffer: Int, now: Long): Long? {
        prefs(c).edit().putLong("trip_looked", now).apply()
        val attended = seen.filter { !it.followed }.map { it.event }
        val had = storedTrip(c)
        if (had != null && PartenzaRules.running(had, now)) {
            // Out already: the diary can still lengthen it, shorten it or call it off, until it has ended
            val e = attended.firstOrNull { it.start == had.start && it.where?.trim() == had.where }
            when {
                e != null -> saveTrip(c, had.copy(title = e.title, end = PartenzaRules.runsOn(e, attended, had.driveS, zone)))
                now < had.end && attended.none { it.start in had.start..now && it.end > now } -> { log(c, "Trasferta: ${had.title} is no longer in the diary"); saveTrip(c, null); return now + MIN }
            }
            return storedTrip(c)?.let { it.back + MIN }
        }
        val e = PartenzaRules.outing(attended, now, zone)
        seen.filter { it.followed && PartenzaRules.eligible(it.event, now) }.minByOrNull { it.event.start }?.event?.let {
            if (prefs(c).getLong("noted_followed", 0L) != it.start) log(c, "Trasferta leaves out ${it.title} ${PartenzaRules.clock(it.start, zone)}: its calendar is one you follow")
            prefs(c).edit().putLong("noted_followed", it.start).apply()
        }
        if (e == null) { saveTrip(c, null); return null }
        fun keep(driveS: Int, leaveBy: Long, at: Long) {
            val t = Trip(e.title, e.start, PartenzaRules.runsOn(e, attended, driveS, zone), e.where!!.trim(), leaveBy, driveS, at)
            if (had?.copy(checkedAt = 0) != t.copy(checkedAt = 0)) log(c, "Trasferta: ${e.title}, out ${PartenzaRules.clock(t.leaveBy, zone)}, back about ${PartenzaRules.clock(t.back, zone)}")
            saveTrip(c, t)
        }
        if (dep != null && dep.start == e.start && dep.where == e.where?.trim()) { keep(dep.driveS, dep.leaveBy, dep.checkedAt); return null }
        val again = (e.start - PartenzaRules.TRIP_AGAIN).takeIf { it > now }
        if (PartenzaRules.tripHolds(had, e, now)) { keep(had!!.driveS, PartenzaRules.leaveBy(e.start, had.driveS, buffer), had.checkedAt); return again }
        return runCatching { route(c, key, e, buffer, PartenzaRules.mode(now, e.start, null, buffer), now) }.fold(
            onSuccess = { keep(it.driveS, it.leaveBy, now); again },
            onFailure = {
                log(c, "Trasferta, ${e.title}: ${it.message ?: it.javaClass.simpleName}")
                // An earlier answer for this event still stands; one for another doesn't
                if (had == null || had.start != e.start || had.where != e.where?.trim()) saveTrip(c, null)
                (now + 60 * MIN).takeIf { t -> t < e.start }
            },
        )
    }

    private fun lastFix(c: Context): Fix? = prefs(c).getString("last_fix", null)?.split(",")?.let {
        runCatching { Fix(it[0].toDouble(), it[1].toDouble(), "last known place") }.getOrNull()
    }

    private fun save(c: Context, d: Departure?) {
        val before = prefs(c).getString("departure", null)
        val after = d?.let(::toJson)
        prefs(c).edit().apply { if (after == null) remove("departure") else putString("departure", after) }.apply()
        if (before != after) {
            runCatching { c.contentResolver.notifyChange(URI, null) }
            runCatching { c.sendBroadcast(Intent(CHANGED).setPackage(c.packageName)) }
        }
    }

    private fun toJson(d: Departure) = JSONObject().apply {
        put("title", d.title); put("start", d.start); put("where", d.where); put("leaveBy", d.leaveBy); put("driveS", d.driveS)
        put("delayS", d.delayS); put("lengthM", d.lengthM); put("bufferMin", d.bufferMin); put("checkedAt", d.checkedAt); put("from", d.from)
    }.toString()

    private fun fromJson(s: String) = runCatching {
        val o = JSONObject(s)
        Departure(o.getString("title"), o.getLong("start"), o.getString("where"), o.getLong("leaveBy"), o.getInt("driveS"), o.getInt("delayS"),
            o.getInt("lengthM"), o.getInt("bufferMin"), o.getLong("checkedAt"), o.getString("from"))
    }.getOrNull()

    // ---- The log ----------------------------------------------------------------------------

    private const val LOG_LINES = 400

    fun log(c: Context, line: String) = synchronized(this) {
        runCatching {
            val f = File(c.filesDir, "partenza.log")
            val stamp = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM HH:mm").format(Instant.now().atZone(zone))
            val lines = (if (f.exists()) f.readLines() else emptyList()) + "$stamp  $line"
            f.writeText(lines.takeLast(LOG_LINES).joinToString("\n") + "\n")
        }
    }

    /** Newest first. */
    fun logLines(c: Context): List<String> = runCatching { File(c.filesDir, "partenza.log").readLines().asReversed() }.getOrDefault(emptyList())

    fun logFile(c: Context) = File(c.filesDir, "partenza.log")

    // ---- Scheduling ---------------------------------------------------------------------------

    /**
     * Arms the re-check and the calendar watch. [now]: check straight away (Settings, a fresh key).
     * Host apps call this when opened and after boot.
     */
    fun schedule(c: Context, now: Boolean = false) {
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        if (!on(c)) { js.cancel(JOB_CHECK); js.cancel(JOB_CALENDAR); save(c, null); saveTrip(c, null); return }
        watchCalendar(c)
        // The first time this version runs, the outing is looked for straight away (Trasferta), not at the next look already booked
        if (now || !prefs(c).contains("trip_looked")) at(c, System.currentTimeMillis())
        else if (js.getPendingJob(JOB_CHECK) == null) at(c, prefs(c).getLong("next_check", System.currentTimeMillis()))
    }

    private fun at(c: Context, t: Long) {
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        prefs(c).edit().putLong("next_check", t).apply()
        val delay = (t - System.currentTimeMillis()).coerceAtLeast(0L)
        js.schedule(JobInfo.Builder(JOB_CHECK, ComponentName(c, PartenzaJob::class.java))
            .setMinimumLatency(delay)
            .setOverrideDeadline(delay + 2 * MIN)
            // Survives a restart where the app may (Fold Widgets can: it already starts at boot)
            .setPersisted(c.checkSelfPermission(Manifest.permission.RECEIVE_BOOT_COMPLETED) == PackageManager.PERMISSION_GRANTED)
            .build())
    }

    /**
     * Any change to the calendar: look again (a new event, a moved one, a place added). A content
     * job fires once, so it is set again every time, unconditionally: a running job still counts as
     * pending, and checking for it first left the watch lapsed after its first change (25 Nov 2026).
     */
    private fun watchCalendar(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        if (!calendarAllowed(c)) return
        js.schedule(JobInfo.Builder(JOB_CALENDAR, ComponentName(c, PartenzaJob::class.java))
            .addTriggerContentUri(JobInfo.TriggerContentUri(CalendarContract.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
            .setTriggerContentUpdateDelay(10_000L)
            .setTriggerContentMaxDelay(60_000L)
            .build())
    }

    internal fun ran(c: Context, jobId: Int) {
        check(c, if (jobId == JOB_CALENDAR) "calendar changed" else "re-check")
        // Set again once the check is done (setting it while it runs would stop it)
        if (jobId == JOB_CALENDAR) watchCalendar(c)
    }

    /**
     * The calendar changed, as seen by the host app's own watch (Fold Widgets' agenda job, which
     * One UI already lets run). Checked unless a check ran in the last minute, so one change is
     * never routed twice.
     */
    fun calendarChanged(c: Context) {
        if (!on(c)) return
        if (System.currentTimeMillis() - prefs(c).getLong("last_check", 0L) < MIN) return
        check(c, "calendar changed")
    }

    // ---- One check -----------------------------------------------------------------------------

    /** Reads, routes, logs and saves. Blocking: call off the main thread. */
    fun check(c: Context, why: String) = synchronized(this) {
        val now = System.currentTimeMillis()
        val key = key(c) ?: return
        prefs(c).edit().putLong("last_check", now).apply()
        log(c, "Checking ($why)")
        val buffer = buffer(c)
        if (!calendarAllowed(c)) { log(c, "No calendar access"); save(c, null); saveLanding(c, null); saveTrip(c, null); at(c, now + 6 * 60 * MIN); return }
        val seen = events(c, now)
        val (next, dep) = leave(c, key, seen.map { it.event }, buffer, now, why)
        // Trasferta goes second and on its own: whatever it meets, leave-by has already been worked out and its next look is set
        val again = runCatching { travel(c, key, seen, dep, buffer, now) }.onFailure { log(c, "Trasferta: ${it.message ?: it.javaClass.simpleName}") }.getOrNull()
        at(c, if (again != null) minOf(next, again) else next)
    }

    /** Leave-by for the next event with a place: when to look again, and the estimate where one was made now. */
    private fun leave(c: Context, key: String, events: List<SensoEvent>, buffer: Int, now: Long, why: String): Pair<Long, Departure?> {
        val event = PartenzaRules.next(events, now)
        if (event == null) {
            if (stored(c) != null || prefs(c).getString("last_none", null) != today(now)) log(c, "No event with a place in the next 24 h ($why)")
            prefs(c).edit().putString("last_none", today(now)).apply()
            save(c, null)
            saveLanding(c, null)
            return now + 6 * 60 * MIN to null
        }
        // Approdo: the place is shared from the first sight of the event, long before any route
        runCatching { land(c, key, event) }.onFailure { saveLanding(c, null) }
        val last = stored(c)?.takeIf { it.start == event.start }
        val from = PartenzaRules.watchFrom(event.start, last?.driveS, buffer)
        if (now < from && last == null) {
            // Too early to route: a first look three hours out, then watch from two hours (sooner for a long drive)
            val first = event.start - 3 * 60 * MIN
            if (now < first) {
                if (prefs(c).getLong("noted_start", 0L) != event.start) log(c, "Next: ${event.title} ${PartenzaRules.clock(event.start, zone)} · ${event.where} ($why). First look at ${PartenzaRules.clock(first, zone)}")
                prefs(c).edit().putLong("noted_start", event.start).apply()
                return first to null
            }
        }
        val mode = PartenzaRules.mode(now, event.start, last, buffer)
        val d = runCatching { route(c, key, event, buffer, mode, now) }
        d.onFailure { e ->
            log(c, "${event.title} ${PartenzaRules.clock(event.start, zone)}: ${e.message ?: e.javaClass.simpleName} ($why)")
            // Keep the last good estimate until it goes stale; try again in ten minutes
            return minOf(now + 10 * MIN, event.start) to null
        }
        val dep = d.getOrThrow()
        val moved = last?.let { (dep.leaveBy - it.leaveBy) / MIN }
        log(c, PartenzaRules.logLine(dep, mode, zone) + (moved?.takeIf { it != 0L }?.let { " · ${if (it > 0) "+" else ""}$it min on last" } ?: "") + " ($why)")
        save(c, dep)
        return (PartenzaRules.nextCheck(now, event.start, dep.leaveBy, dep.driveS, buffer) ?: (event.start + MIN)) to dep
    }

    private fun today(now: Long) = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()

    /** An event, and whether its calendar is one only followed (Trasferta, 29 Dec 2026). */
    private class Seen(val event: SensoEvent, val followed: Boolean)

    /** Timed events in the next 24 hours, declined ones left out. */
    private fun events(c: Context, now: Long): List<Seen> {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(now.toString()).appendPath((now + PartenzaRules.LOOKAHEAD).toString()).build()
        val cols = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.SELF_ATTENDEE_STATUS,
            CalendarContract.Instances.CALENDAR_ID, CalendarContract.Instances.CALENDAR_ACCESS_LEVEL, CalendarContract.Instances.AVAILABILITY)
        val out = mutableListOf<Seen>()
        val known = HashMap<Long, Boolean>()
        c.contentResolver.query(uri, cols, null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { cur ->
            while (cur.moveToNext()) {
                if (cur.getInt(5) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                val e = SensoEvent(cur.getString(0) ?: "Event", cur.getLong(1), cur.getLong(2), cur.getString(3), cur.getInt(4) == 1)
                val canWrite = cur.getInt(7) >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR
                val free = cur.getInt(8) == CalendarContract.Events.AVAILABILITY_FREE
                // A busy event settles its calendar at once; only a free one with a place needs the rest looked at
                val followed = if (e.allDay || !Rules.physical(e.where)) false
                    else if (!canWrite) true else if (!free) false
                    else known.getOrPut(cur.getLong(6)) { PartenzaRules.followed(true, timedAreFree(c, cur.getLong(6), now)) }
                out += Seen(e, followed)
            }
        }
        return out
    }

    /** Whether each timed event in calendar [id] is marked free, from a month back to two ahead. */
    private fun timedAreFree(c: Context, id: Long, now: Long): List<Boolean> {
        val day = 24 * 60 * MIN
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().appendPath((now - 30 * day).toString()).appendPath((now + 60 * day).toString()).build()
        val out = ArrayList<Boolean>()
        c.contentResolver.query(uri, arrayOf(CalendarContract.Instances.AVAILABILITY),
            "${CalendarContract.Instances.CALENDAR_ID} = ? AND ${CalendarContract.Instances.ALL_DAY} = 0", arrayOf(id.toString()), null)?.use { cur ->
            while (cur.moveToNext()) out += cur.getInt(0) == CalendarContract.Events.AVAILABILITY_FREE
        }
        return out
    }

    // ---- The route -----------------------------------------------------------------------------

    private val fixer = Executors.newSingleThreadExecutor()

    private class Fix(val lat: Double, val lon: Double, val label: String)

    private fun route(c: Context, key: String, e: SensoEvent, buffer: Int, mode: PartenzaRules.Mode, now: Long): Departure {
        val where = e.where!!.trim()
        val origin = origin(c, now) ?: error("No position: allow location for Partenza in Settings")
        val dest = place(c, key, where, origin) ?: error("Couldn't find \"$where\" on the map")
        val time = when (mode) {
            PartenzaRules.Mode.ARRIVE_AT -> "&arriveAt=" + enc(PartenzaRules.iso(PartenzaRules.arriveAt(e.start, buffer), zone))
            PartenzaRules.Mode.DRIVE_NOW -> "&departAt=now"
        }
        val url = "https://api.tomtom.com/routing/1/calculateRoute/${origin.lat},${origin.lon}:${dest.first},${dest.second}/json" +
            "?key=${enc(key)}&travelMode=car&traffic=true&routeType=fastest&routeRepresentation=summaryOnly$time"
        val o = JSONObject(get(url, "route"))
        val s = o.getJSONArray("routes").getJSONObject(0).getJSONObject("summary")
        val drive = s.getInt("travelTimeInSeconds")
        return Departure(
            title = e.title, start = e.start, where = where,
            leaveBy = PartenzaRules.leaveBy(e.start, drive, buffer),
            driveS = drive, delayS = s.optInt("trafficDelayInSeconds", 0), lengthM = s.optInt("lengthInMeters", 0),
            bufferMin = buffer, checkedAt = now, from = origin.label,
        )
    }

    /** Where the phone is (coarse is enough), or the last place it was seen. */
    @Suppress("MissingPermission")
    private fun origin(c: Context, now: Long): Fix? {
        val p = prefs(c)
        if (locationAllowed(c)) {
            val lm = c.getSystemService(LocationManager::class.java)
            val fresh: Location? = runCatching {
                val f = CompletableFuture<Location?>()
                lm.getCurrentLocation(LocationManager.FUSED_PROVIDER, null, fixer) { f.complete(it) }
                f.get(20, TimeUnit.SECONDS)
            }.getOrNull() ?: runCatching { lm.getLastKnownLocation(LocationManager.FUSED_PROVIDER) }.getOrNull()
                ?: runCatching { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()
            if (fresh != null) {
                p.edit().putString("last_fix", "${fresh.latitude},${fresh.longitude},${fresh.time}").apply()
                val age = (now - fresh.time) / MIN
                return Fix(fresh.latitude, fresh.longitude, if (age <= 15) "here" else "here, $age min ago")
            }
        }
        val last = p.getString("last_fix", null)?.split(",") ?: return null
        val age = (now - (last.getOrNull(2)?.toLongOrNull() ?: now)) / MIN
        val ago = if (age < 90) "$age min" else "${age / 60} h"
        return Fix(last[0].toDouble(), last[1].toDouble(), "last known place, $ago ago")
    }

    /** The event's place: cached, then the phone's Geocoder, then TomTom's search near [near]. */
    private fun place(c: Context, key: String, where: String, near: Fix?): Pair<Double, Double>? {
        val p = prefs(c)
        val k = "geo_" + where.lowercase()
        p.getString(k, null)?.split(",")?.let { return it[0].toDouble() to it[1].toDouble() }
        val found = runCatching {
            if (!Geocoder.isPresent()) null
            else @Suppress("DEPRECATION") Geocoder(c, java.util.Locale.UK).getFromLocationName(where, 1)?.firstOrNull()?.let { it.latitude to it.longitude }
        }.getOrNull()?.also { log(c, "Found \"$where\" with the phone's geocoder") }
            ?: runCatching {
                val url = "https://api.tomtom.com/search/2/search/${enc(where).replace("+", "%20")}.json?key=${enc(key)}&limit=1&countrySet=GB" + (near?.let { "&lat=${it.lat}&lon=${it.lon}" } ?: "")
                val r = JSONObject(get(url, "search")).getJSONArray("results")
                if (r.length() == 0) null else r.getJSONObject(0).getJSONObject("position").let { it.getDouble("lat") to it.getDouble("lon") }
            }.getOrNull()?.also { log(c, "Found \"$where\" with TomTom search") }
        found?.let { p.edit().putString(k, "${it.first},${it.second}").apply() }
        return found
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(url: String, what: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000; conn.readTimeout = 15_000
        try {
            val code = conn.responseCode
            if (code == 200) return conn.inputStream.bufferedReader().use { it.readText() }
            val body = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull().orEmpty()
            val detail = runCatching { JSONObject(body).getJSONObject("detailedError").getString("message") }.getOrNull()
            error(when (code) {
                401 -> "TomTom didn't accept the key (401): copy it again from developer.tomtom.com → Keys, and check the Routing API is on for it"
                403 -> "TomTom refused the key (403): check it in Settings"
                429 -> "TomTom's daily allowance is used up (429)"
                400 -> "TomTom $what: ${detail ?: "no route between here and there"} (400)"
                else -> "TomTom $what: HTTP $code" + (detail?.let { ", $it" } ?: "")
            })
        } finally { conn.disconnect() }
    }
}

/** The next event with a place, and where that place is on the map (Approdo). */
data class Landing(val title: String, val start: Long, val where: String, val lat: Double, val lon: Double)

/** Partenza's re-checks and its calendar watch. Declared in the Kit's manifest, so every host has it. */
class PartenzaJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            try { Partenza.ran(applicationContext, params.jobId) }
            catch (e: Exception) { Partenza.log(applicationContext, "Check failed: ${e.message ?: e.javaClass.simpleName}") }
            finally { jobFinished(params, false) }
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}

/**
 * The estimate, shared read-only with the family's own apps. Declared only by the host app (Fold
 * Widgets), at [Partenza.AUTHORITY]. Only the apps in [READERS] may read it: it carries a diary event.
 */
class PartenzaProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val c = context ?: return null
        val caller = callingPackage
        if (caller != c.packageName && caller !in READERS) throw SecurityException("Partenza is shared only with Cerniera's apps")
        if (uri.lastPathSegment == "landing") {
            val out = MatrixCursor(Partenza.LANDING_COLUMNS)
            Partenza.storedLanding(c)?.takeIf { System.currentTimeMillis() < it.start }?.let { l ->
                out.addRow(arrayOf<Any>(l.title, l.start, l.where, l.lat, l.lon))
            }
            out.setNotificationUri(c.contentResolver, Partenza.LANDING_URI)
            return out
        }
        if (uri.lastPathSegment == "trip") {
            val out = MatrixCursor(Partenza.TRIP_COLUMNS)
            Partenza.storedTrip(c)?.takeIf { System.currentTimeMillis() < it.back }?.let { t ->
                out.addRow(arrayOf<Any>(t.title, t.start, t.end, t.where, t.leaveBy, t.driveS, t.checkedAt))
            }
            out.setNotificationUri(c.contentResolver, Partenza.TRIP_URI)
            return out
        }
        val out = MatrixCursor(Partenza.COLUMNS)
        val now = System.currentTimeMillis()
        Partenza.stored(c)?.takeIf { now < it.start && now - it.checkedAt <= PartenzaRules.STALE }?.let { d ->
            out.addRow(arrayOf<Any>(d.title, d.start, d.where, d.leaveBy, d.driveS, d.delayS, d.lengthM, d.bufferMin, d.checkedAt, d.from))
        }
        out.setNotificationUri(c.contentResolver, Partenza.URI)
        return out
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.cerniera.partenza"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        /**
         * Cielo reads only the landing (Approdo, 10 Dec 2026): the weather at the next event's place.
         * Cielo goes by two names: com.fergusonconsultancy.cielo from Officina, com.cerniera.cielo
         * from Google Play (Mechack's choice, 25 Dec 2026: the Play version alone takes the new name).
         * Riserva reads only the trip (Trasferta, 29 Dec 2026).
         */
        val READERS = setOf("com.fergusonconsultancy.foldtaskbar", "com.fergusonconsultancy.foldwidgets", "com.fergusonconsultancy.cielo", "com.cerniera.cielo", "com.cerniera.riserva")
    }
}
