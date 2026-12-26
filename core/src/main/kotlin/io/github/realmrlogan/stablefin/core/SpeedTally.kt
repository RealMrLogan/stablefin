package io.github.realmrlogan.stablefin.core

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Adds up what all workers have fetched. */
internal class SpeedTally(
    private val durations: List<Double>,
    private val nanoTime: () -> Long,
    private val onProgress: suspend (DownloadProgress) -> Unit,
) {
    private val lock = Mutex()
    private val total = durations.sum()
    private val startedAt = nanoTime()
    private var bytes = 0L
    private var seconds = 0.0
    private val fetched = MutableStateFlow(0.0)
    private val recent = ArrayDeque(listOf(Arrival(startedAt, 0.0)))
    private val waitingNs = AtomicLong()
    private val receivingNs = AtomicLong()
    val conversions = AtomicInteger()

    /** Notes how long one piece took to make and to arrive. */
    fun timed(waiting: Long, receiving: Long) {
        waitingNs.addAndGet(waiting)
        receivingNs.addAndGet(receiving)
    }

    /** Seconds of video fetched per second from now on, over at least [ms] and a few pieces of each worker. */
    suspend fun measure(ms: Long, workers: Int, shares: PieceShares): Double {
        val before = fetched.value
        val from = nanoTime()
        delay(ms)
        fetched.first { it - before >= workers * MEASURED_SECONDS || shares.isDone }
        return (fetched.value - before) / ((nanoTime() - from) / 1e9)
    }

    suspend fun addSaved(indices: List<Int>, size: Long) {
        if (indices.isEmpty()) return
        bytes = size
        seconds = indices.sumOf { durations[it] }
        onProgress(DownloadProgress(bytes, (seconds / total).toFloat()))
    }

    suspend fun add(index: Int, size: Long) = lock.withLock {
        bytes += size
        seconds += durations[index]
        fetched.value += durations[index]
        val speed = recentSpeed()
        onProgress(
            DownloadProgress(
                bytes = bytes,
                fraction = (seconds / total).toFloat(),
                speed = speed?.toFloat(),
                remainingMs = speed?.let { ((total - seconds) / it * 1000).toLong() },
                conversions = conversions.get(),
                isNetworkSlow = receivingNs.get() > waitingNs.get(),
            ),
        )
    }

    /** An average since the start would hide for a long time that the download became faster or slower. */
    private fun recentSpeed(): Double? {
        val now = nanoTime()
        recent.addLast(Arrival(now, fetched.value))
        while (recent.size > 2 && now - recent[1].at >= RECENT_NS) recent.removeFirst()
        val since = recent.first()
        return if (now > since.at) (fetched.value - since.fetched) / ((now - since.at) / 1e9) else null
    }

    /** How much had been [fetched] when a piece arrived. */
    private class Arrival(val at: Long, val fetched: Double)

    private companion object {
        /** For each worker. Few enough that a slow server also gets to full speed soon. */
        const val MEASURED_SECONDS = 20.0

        const val RECENT_NS = 60_000_000_000L
    }
}
