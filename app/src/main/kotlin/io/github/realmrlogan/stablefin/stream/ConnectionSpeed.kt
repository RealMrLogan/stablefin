package io.github.realmrlogan.stablefin.stream

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Measures how fast video arrives. ExoPlayer's own meter waits for the end of a request, and an original file is one
 * request that lasts for the whole video.
 */
@OptIn(UnstableApi::class)
class ConnectionSpeed(private val now: () -> Long = SystemClock::elapsedRealtime) : TransferListener {
    /** In bits per second, or zero while it is unknown. */
    @Volatile
    var bitsPerSecond: Long = 0
        private set

    private var bytes = 0L
    private var busyMs = 0L
    private var last = 0L

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    @Synchronized
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        last = now()
    }

    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (isNetwork) arrived(bytesTransferred)
    }

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    @Synchronized
    internal fun arrived(count: Int) {
        val time = now()
        // A longer gap means that enough is loaded, and not that the connection is slow.
        busyMs += (time - last).coerceIn(0, LONGEST_GAP_MS)
        last = time
        bytes += count
        if (busyMs < SAMPLE_MS) return
        val sample = bytes * 8_000 / busyMs
        bitsPerSecond = if (bitsPerSecond == 0L) sample else (bitsPerSecond + sample) / 2
        bytes = 0
        busyMs = 0
    }

    private companion object {
        const val SAMPLE_MS = 300L
        const val LONGEST_GAP_MS = 500L
    }
}
