package com.cerniera.kit

/**
 * Singhiozzo, "a hiccup" (1 Jan 2027): each app times its own frames when Collaudo asks, because Android lets no app
 * see another's. These are only the names the two sides share. The timer itself (SinghiozzoProvider) is in the Kit's
 * debug half, the one Officina's builds carry, so nothing of it reaches Google Play's versions. An app takes part by
 * being on this Kit; it declares nothing.
 *
 * What the frames mean is Collaudo's to say, so a change of mind there needs no new Kit. Times are in ns on the clock
 * of System.nanoTime, the same in every app.
 */
object Singhiozzo {
    fun authority(pkg: String) = "$pkg.singhiozzo"

    /** Starts noting every frame the app draws. Stops by itself after [ARMED_MS] without another request. */
    const val ARM = "arm"
    const val STOP = "stop"
    /** Frames and redraws between [FROM] and [TO]. */
    const val READ = "read"
    /** Glides each list in front down and back, and gives the frames it drew. Takes a few seconds. */
    const val GLIDE = "glide"

    const val FROM = "from"
    const val TO = "to"
    /** LongArray, three to a frame: when it was due to start, how long it took, how long it was allowed. */
    const val FRAMES = "frames"
    /** LongArray: when the app was told of a new shape, or made its page afresh. */
    const val CHANGES = "changes"
    /** A Bundle for each list glided, "0", "1"…, up to [COUNT]. */
    const val COUNT = "count"
    /** IntArray, left, top, right, bottom on screen in px. */
    const val BOX = "box"
    const val SIDEWAYS = "sideways"
    /** LongArray, two to a step of the glide: when, and how far down in px. */
    const val WHERE = "where"
    const val HZ = "hz"
    /** The glide was cut short: the page changed, or left the front. */
    const val CUT = "cut"

    const val ARMED_MS = 12 * 60_000L
}
