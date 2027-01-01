package com.cerniera.kit

/**
 * Scatola nera, the black box (1 Jan 2027): what counts as closing when it shouldn't have, what is kept of it, and
 * how it is said in a line. Plain Kotlin, tested by ScatolaRulesTest. Officina reads records with the same rules.
 */
object ScatolaRules {
    enum class Kind(val title: String) {
        CRASH("Crashed"), FREEZE("Froze"), FAULT("Native fault"), START("Couldn't start"),
        HEAVY("Used too much"), MEMORY("Ran out of memory"),
    }

    /**
     * One closing. [build] is null when it isn't known (Android's own record of a time before the black box);
     * [screen] is how the phone was held, "main upright"; [words] are Android's own; [trace] is the part worth reading.
     */
    data class Closing(val kind: Kind, val at: Long, val pid: Int, val build: Long?, val screen: String?, val process: String,
                       val words: String, val trace: String)

    /** How many closings each app keeps. */
    const val KEPT = 6
    /** A record crosses to Officina whole: this keeps every one of them well inside what Android will carry. */
    const val MOST = 24_000

    // ---- What counts -----------------------------------------------------------------------------------

    /** Signals that are a fault in the app's native code; 9 (killed) is Android or Samsung making room. */
    private val FAULTS = setOf(4, 5, 6, 7, 8, 11, 31)

    /**
     * Android's reason for an exit (ApplicationExitInfo.REASON_…) as a closing, or null for an ordinary one: swiped
     * away, updated, stopped by hand, or let go in the background to make room. Running out of memory counts only
     * while the app was in use ([importance] of a foreground service or nearer).
     */
    fun kind(reason: Int, status: Int, importance: Int): Kind? = when (reason) {
        4 -> Kind.CRASH
        5 -> Kind.FAULT
        6 -> Kind.FREEZE
        7 -> Kind.START
        9 -> Kind.HEAVY
        2 -> if (status in FAULTS) Kind.FAULT else null
        3 -> if (importance in 1..125) Kind.MEMORY else null
        else -> null
    }

    /** The same closing, written by the app as it crashed and again by Android. */
    fun same(a: Closing, pid: Int, at: Long) = a.pid == pid && Math.abs(a.at - at) < 60_000

    // ---- The note each process leaves with Android while it runs --------------------------------------------

    /** At most 128 bytes, which is all Android keeps. */
    fun note(build: Long, screen: String) = "$build|$screen".take(120)
    fun noted(s: String?): Pair<Long?, String?> = s?.split('|')?.let { it[0].toLongOrNull() to it.getOrNull(1)?.takeIf { w -> w.isNotBlank() } } ?: (null to null)

    // ---- Kept as plain text -----------------------------------------------------------------------------------

    fun write(c: Closing): String = buildString {
        append("kind=").append(c.kind.name).append("\nat=").append(c.at).append("\npid=").append(c.pid)
        append("\nbuild=").append(c.build ?: "").append("\nscreen=").append(c.screen.orEmpty())
        append("\nprocess=").append(c.process).append("\nwords=").append(c.words.replace(Regex("\\s*\\n\\s*"), " ").take(600)).append("\n\n")
        append(c.trace.take(MOST))
    }

    fun read(s: String): Closing? = runCatching {
        val cut = s.indexOf("\n\n")
        val m = (if (cut < 0) s else s.substring(0, cut)).lines().associate { it.substringBefore('=') to it.substringAfter('=', "") }
        Closing(Kind.valueOf(m.getValue("kind")), m.getValue("at").toLong(), m.getValue("pid").toInt(), m["build"]?.toLongOrNull(),
            m["screen"]?.ifBlank { null }, m["process"].orEmpty(), m["words"].orEmpty(), if (cut < 0) "" else s.substring(cut + 2))
    }.getOrNull()

    // ---- What is worth reading ----------------------------------------------------------------------------------

    /** A crash's stack: its head, and the head of every cause beneath it, which is where the answer usually is. */
    fun stack(s: String): String {
        val out = ArrayList<String>(); var left = 40
        for (l in s.lines()) {
            if (l.startsWith("Caused by:")) left = 25
            if (left == 0) { out += "\t…"; left = -1 }
            if (left > 0) { out += l.take(600); left-- }
        }
        return out.joinToString("\n").trimEnd().let { if (it.length <= MOST) it else it.take(MOST) }
    }

    /**
     * From everything Android writes when an app freezes (every thread, often a megabyte): why, what the main thread was
     * doing, and the thread it was waiting for, if it was waiting for one.
     */
    fun freeze(s: String): String {
        val lines = s.lines()
        fun block(from: Int): String = lines.drop(from).takeWhile { it.isNotBlank() }
            .filter { !it.startsWith("  | ") }.take(60).joinToString("\n") { it.take(400) }
        val main = lines.indexOfFirst { it.startsWith("\"main\"") }
        val doing = if (main < 0) null else block(main)
        val holder = doing?.let { Regex("held by thread (\\d+)").find(it) }?.groupValues?.get(1)
            ?.let { id -> lines.indexOfFirst { it.startsWith("\"") && Regex("\\btid=$id\\b").containsMatchIn(it) } }?.takeIf { it >= 0 && it != main }?.let { block(it) }
        return listOfNotNull(lines.firstOrNull { it.startsWith("Subject:") }?.take(600), doing, holder?.let { "It was waiting for:\n$it" }).joinToString("\n\n").take(MOST)
    }

    // ---- A native fault's tombstone -------------------------------------------------------------------------------

    /** Reads one protobuf message's fields in order: number to either a Long or a ByteArray. */
    private fun fields(b: ByteArray): List<Pair<Int, Any>> {
        val out = ArrayList<Pair<Int, Any>>(); var i = 0
        fun varint(): Long { var r = 0L; var sh = 0; while (true) { val x = b[i++].toInt(); r = r or ((x and 0x7f).toLong() shl sh); if (x and 0x80 == 0) return r; sh += 7 } }
        while (i < b.size) {
            val key = varint().toInt()
            when (key and 7) {
                0 -> out += (key ushr 3) to varint()
                1 -> i += 8
                2 -> { val n = varint().toInt(); require(n >= 0 && i + n <= b.size); out += (key ushr 3) to b.copyOfRange(i, i + n); i += n }
                5 -> i += 4
                else -> error("not a tombstone")
            }
        }
        return out
    }
    private fun List<Pair<Int, Any>>.text(n: Int) = (firstOrNull { it.first == n }?.second as? ByteArray)?.toString(Charsets.UTF_8).orEmpty()
    private fun List<Pair<Int, Any>>.num(n: Int) = firstOrNull { it.first == n }?.second as? Long ?: 0L
    private fun List<Pair<Int, Any>>.parts(n: Int) = filter { it.first == n }.mapNotNull { it.second as? ByteArray }

    /** Android's tombstone (tombstone.proto) as the few lines that matter; "" when it can't be read. */
    fun tombstone(b: ByteArray): String = runCatching {
        val t = fields(b)
        val sig = t.parts(10).firstOrNull()?.let { fields(it) }
        val tid = t.num(6)
        val thread = t.parts(16).map { fields(it) }.firstOrNull { it.num(1) == tid }?.parts(2)?.firstOrNull()?.let { fields(it) }
        buildString {
            if (sig != null) {
                append(sig.text(2).ifBlank { "Signal ${sig.num(1)}" })
                sig.text(4).takeIf { it.isNotBlank() }?.let { append(" (").append(it).append(')') }
                if (sig.num(8) != 0L) append(", fault address 0x").append(java.lang.Long.toHexString(sig.num(9)))
                append('\n')
            }
            t.text(14).takeIf { it.isNotBlank() }?.let { append("Abort message: ").append(it.take(600)).append('\n') }
            t.parts(15).forEach { c -> fields(c).text(1).takeIf { it.isNotBlank() }?.let { append("Cause: ").append(it.take(300)).append('\n') } }
            if (thread != null) {
                append("Thread: ").append(thread.text(2)).append('\n')
                thread.parts(4).take(40).forEachIndexed { n, f ->
                    val x = fields(f)
                    append("  #%02d pc %s  %s".format(n, java.lang.Long.toHexString(x.num(1)), x.text(6)))
                    x.text(4).takeIf { it.isNotBlank() }?.let { append(" (").append(it.take(300)).append('+').append(x.num(5)).append(')') }
                    append('\n')
                }
            }
        }.trimEnd().take(MOST)
    }.getOrDefault("")

    // ---- Said in a line ----------------------------------------------------------------------------------------------

    private val OURS = Regex("""\bat (com\.(?:cerniera|fergusonconsultancy)\.[\w.$]+)[^(\n]*\(([\w$]+\.(?:kt|java)):(\d+)\)""")

    /** The first line of the studio's own code in [s], as "Row.kt:42"; an app's own before the Kit's. */
    fun place(s: String): String? {
        val all = OURS.findAll(s).toList()
        return (all.firstOrNull { !it.groupValues[1].startsWith("com.cerniera.kit.") } ?: all.firstOrNull())?.let { "${it.groupValues[2]}:${it.groupValues[3]}" }
    }

    private fun waited(words: String): String = when {
        "Input dispatching" in words || "input event" in words -> "Didn't answer a touch in time"
        "startForeground" in words -> "A service began but never showed its notice"
        "Broadcast of" in words -> "Took too long over a message from Android"
        "xecuting service" in words -> "A service took too long to start or stop"
        "ontent" in words && "rovider" in words -> "Took too long to answer another app"
        "onStartJob" in words || "onStopJob" in words || "JobService" in words || "JobScheduler" in words -> "A background job took too long to begin or end"
        else -> "Stopped answering"
    }

    /** Why, in one line. */
    fun why(c: Closing): String = when (c.kind) {
        Kind.CRASH -> {
            val lines = c.trace.lines()
            val from = lines.indexOfLast { it.startsWith("Caused by:") }.coerceAtLeast(0)
            val head = lines.getOrNull(from)?.removePrefix("Caused by:")?.trim().orEmpty().ifBlank { c.words }
            val name = head.substringBefore(':').substringAfterLast('.').substringAfterLast('$')
            val said = head.substringAfter(':', "").trim()
            (if (head.isBlank()) "No stack was kept" else name + if (said.isBlank()) "" else ": $said") +
                ((place(lines.drop(from).joinToString("\n")) ?: place(c.trace))?.let { ", at $it" } ?: "")
        }
        Kind.FREEZE -> waited(c.words + "\n" + c.trace.lineSequence().firstOrNull { it.startsWith("Subject:") }.orEmpty()) + (place(c.trace)?.let { ", at $it" } ?: "")
        Kind.FAULT -> {
            val sig = Regex("^(SIG\\w+|Signal \\d+)", RegexOption.MULTILINE).find(c.trace)?.value
            val lib = Regex("""^ +#\d+ pc \S+ +(\S+)""", RegexOption.MULTILINE).findAll(c.trace).map { it.groupValues[1].substringAfterLast('/') }
                .let { all -> all.firstOrNull { it !in LOW } ?: all.firstOrNull() }
            val abort = Regex("^Abort message: (.*)", RegexOption.MULTILINE).find(c.trace)?.groupValues?.get(1)
            listOfNotNull((sig ?: "A fault") + if (lib != null) " in $lib" else " in native code", abort).joinToString(": ")
        }
        Kind.START -> "Closed before it could open" + if (c.words.isBlank()) "" else ": ${c.words}"
        Kind.HEAVY -> "Android closed it for using too much" + if (c.words.isBlank()) "" else ": ${c.words}"
        Kind.MEMORY -> "The phone ran out of memory while it was in use"
    }

    /** Where every abort passes through, so never the answer by itself. */
    private val LOW = setOf("libc.so", "linker64", "linker", "[vdso]", "libart.so")
}
