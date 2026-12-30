package io.github.realmrlogan.stablefin.stream

/**
 * Chooses the bitrate of each piece of a stream, so that pieces keep arriving faster than they play.
 *
 * It judges by how long whole pieces take. That includes the time the server needs to convert them, which on a server
 * without a graphics chip is often the slower part. A higher bitrate that turned out too slow is left alone for some
 * minutes, and longer each time, so that the quality does not go up and down.
 */
class AutoQuality(private val bitrates: List<Int>, start: Int, private val now: () -> Long) {
    init {
        require(bitrates.isNotEmpty() && bitrates == bitrates.sortedDescending()) { "Best first" }
    }

    /** The place in the list of bitrates to load from next. Read by the screen from another thread. */
    @Volatile
    var chosen: Int = bitrates.indexOfFirst { it <= start }.takeIf { it >= 0 } ?: bitrates.lastIndex
        private set

    /** The bitrate before the last change, or null if there has been none. */
    @Volatile
    var before: Int? = null
        private set

    /** Seconds of video for each second of loading, since the last change. */
    private val speeds = ArrayDeque<Double>()
    private var changedAt = now()
    private var fresh = true

    /** When the piece that loads now last lost its connection, or null if it has not. */
    private var interruptedAt: Long? = null
    private val blockedUntil = LongArray(bitrates.size)
    private val failures = IntArray(bitrates.size)

    /** After a jump the server starts converting from another place, so the next piece says little about its speed. */
    fun jumped() {
        fresh = true
    }

    /** The connection went away. That says nothing about the speed of the server or of the next connection. */
    fun interrupted() {
        interruptedAt = now()
        fresh = true
    }

    fun loaded(bitrate: Int, mediaMs: Long, loadMs: Long) {
        if (interruptedAt != null) {
            interruptedAt = null
            return
        }
        if (bitrate != bitrates[chosen] || mediaMs <= 0) return
        val speed = mediaMs.toDouble() / loadMs.coerceAtLeast(1)
        val wasFresh = fresh
        fresh = false
        if (wasFresh && speed >= 0.5) return
        speeds.addLast(speed)
        if (speeds.size > 3) speeds.removeFirst()
    }

    /** [bufferedMs] is how much video is ready to play. */
    fun choose(bufferedMs: Long): Int {
        val last = speeds.lastOrNull() ?: return chosen
        if (last < 1 && (bufferedMs < COMFORTABLE_MS || speeds.takeLast(2).count { it < 1 } == 2)) {
            lower(last)
        } else if (speeds.size == 3 && bufferedMs >= COMFORTABLE_MS && now() - changedAt >= SETTLE_MS) {
            (0..<chosen).firstOrNull(::bears)?.let(::change)
        }
        return chosen
    }

    /** Whether to drop the piece that is loading now, because playback would stop before it is here. */
    fun givesUp(sinceMs: Long, loadedBytes: Long, mediaMs: Long, bufferedMs: Long): Boolean {
        val loadingMs = minOf(sinceMs, interruptedAt?.let { now() - it } ?: sinceMs)
        if (chosen == bitrates.lastIndex || bufferedMs > TIGHT_MS || loadingMs < if (fresh) 10_000 else 3_000) return false
        val expected = bitrates[chosen].toDouble() * mediaMs / 8_000
        val wholeMs = if (loadedBytes > 0) loadingMs * maxOf(expected / loadedBytes, 1.0) else loadingMs * 4.0
        if (wholeMs - loadingMs < bufferedMs) return false
        lower(mediaMs / wholeMs)
        return true
    }

    /** Whether pieces at a [higher] bitrate should arrive fast enough, with room to spare. */
    private fun bears(higher: Int): Boolean {
        val needed = 1.5 * bitrates[higher] / bitrates[chosen]
        return now() >= blockedUntil[higher] && speeds.all { it >= needed }
    }

    private fun lower(speed: Double) {
        if (chosen == bitrates.lastIndex) return
        blockedUntil[chosen] = now() + BLOCK_MS * (1L shl failures[chosen].coerceAtMost(4))
        failures[chosen]++
        val bearable = bitrates[chosen] * speed * 0.8
        change((chosen + 1..bitrates.lastIndex).firstOrNull { bitrates[it] <= bearable } ?: bitrates.lastIndex)
    }

    private fun change(to: Int) {
        before = bitrates[chosen]
        chosen = to
        changedAt = now()
        fresh = true
        speeds.clear()
    }

    private companion object {
        const val COMFORTABLE_MS = 20_000L
        const val TIGHT_MS = 12_000L
        const val SETTLE_MS = 20_000L
        const val BLOCK_MS = 300_000L
    }
}

/** Notices that a file streamed as it is arrives too slowly, before playback stops where that is possible. */
class SlowStream {
    private val levels = ArrayDeque<Long>()
    private var stalledFor = 0

    /** Call once a second. [bufferedMs] is how much is ready to play, and [stalled] means that playback waits for more. */
    fun isTooSlow(bufferedMs: Long, playing: Boolean, stalled: Boolean, complete: Boolean): Boolean {
        stalledFor = if (stalled) stalledFor + 1 else 0
        if (complete || (!playing && !stalled)) {
            levels.clear()
            return false
        }
        if (playing) levels.addLast(bufferedMs)
        if (levels.size > WATCHED_SECONDS) levels.removeFirst()
        val shrinking = levels.size == WATCHED_SECONDS && levels.last() < levels.first() - WATCHED_SECONDS * 200
        return stalledFor >= MOST_STALLED_SECONDS || (shrinking && bufferedMs < 25_000)
    }

    fun jumped() {
        levels.clear()
        // The first seconds after a jump are always slow.
        stalledFor = -MOST_STALLED_SECONDS
    }

    private companion object {
        const val WATCHED_SECONDS = 8
        const val MOST_STALLED_SECONDS = 4
    }
}
