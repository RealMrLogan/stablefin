package io.github.realmrlogan.stablefin.stream

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MediaSourceEventListener
import java.io.IOException

/** Tells [auto] how long each piece takes, and [stop]s the conversion that a change of quality leaves behind. */
@OptIn(UnstableApi::class)
class LoadTimes(private val stream: Stream, private val auto: AutoQuality, private val stop: (List<String>) -> Unit) : MediaSourceEventListener {
    private var loading: Int? = null

    override fun onLoadStarted(windowIndex: Int, period: MediaSource.MediaPeriodId?, load: LoadEventInfo, data: MediaLoadData, retryCount: Int) {
        val bitrate = data.variant() ?: return
        val old = loading
        loading = bitrate
        if (old != null && old != bitrate) stream.session(old)?.let { stop(listOf(it)) }
    }

    override fun onLoadCompleted(windowIndex: Int, period: MediaSource.MediaPeriodId?, load: LoadEventInfo, data: MediaLoadData) {
        val bitrate = data.variant() ?: return
        auto.loaded(bitrate, data.mediaEndTimeMs - data.mediaStartTimeMs, load.loadDurationMs)
    }

    override fun onLoadError(windowIndex: Int, period: MediaSource.MediaPeriodId?, load: LoadEventInfo, data: MediaLoadData, error: IOException, wasCanceled: Boolean) {
        if (!wasCanceled) auto.interrupted()
    }

    /** The bitrate of a piece of video, or null for anything else. */
    private fun MediaLoadData.variant(): Int? = trackFormat?.bitrate.takeIf { dataType == C.DATA_TYPE_MEDIA && it in stream.qualities.map(StreamQuality::bitrate) }
}
