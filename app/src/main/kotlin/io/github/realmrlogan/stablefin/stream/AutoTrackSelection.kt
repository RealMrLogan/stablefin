package io.github.realmrlogan.stablefin.stream

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.chunk.Chunk
import androidx.media3.exoplayer.source.chunk.MediaChunk
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator
import androidx.media3.exoplayer.trackselection.BaseTrackSelection
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.FixedTrackSelection
import androidx.media3.exoplayer.upstream.BandwidthMeter

/** Lets [AutoQuality] pick among the variants of a stream. ExoPlayer's own choice knows nothing of slow conversions. */
@OptIn(UnstableApi::class)
class AutoTrackSelection(group: TrackGroup, tracks: IntArray, private val auto: AutoQuality) : BaseTrackSelection(group, *tracks) {
    private var selected = place(auto.chosen)
    private var reason = C.SELECTION_REASON_INITIAL
    private var loading: Chunk? = null
    private var loadingSince = 0L

    /** Both lists start with the highest bitrate. */
    private fun place(chosen: Int) = chosen.coerceAtMost(length - 1)

    override fun getSelectedIndex() = selected

    override fun getSelectionReason() = reason

    override fun getSelectionData(): Any? = null

    override fun updateSelectedTrack(
        playbackPositionUs: Long,
        bufferedDurationUs: Long,
        availableDurationUs: Long,
        queue: List<MediaChunk>,
        mediaChunkIterators: Array<out MediaChunkIterator>,
    ) {
        val next = place(auto.choose(bufferedDurationUs / 1_000))
        if (next == selected) return
        selected = next
        reason = C.SELECTION_REASON_ADAPTIVE
    }

    override fun shouldCancelChunkLoad(playbackPositionUs: Long, loadingChunk: Chunk, queue: List<MediaChunk>): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (loadingChunk !== loading) {
            loading = loadingChunk
            loadingSince = now
        }
        return loadingChunk is MediaChunk && auto.givesUp(
            loadingMs = now - loadingSince,
            loadedBytes = loadingChunk.bytesLoaded(),
            mediaMs = (loadingChunk.endTimeUs - loadingChunk.startTimeUs) / 1_000,
            bufferedMs = (loadingChunk.startTimeUs - playbackPositionUs) / 1_000,
        )
    }

    /** [auto] gives the rules for the stream that plays, or null while that has only one quality. */
    class Factory(private val auto: () -> AutoQuality?) : ExoTrackSelection.Factory {
        override fun createTrackSelections(
            definitions: Array<out ExoTrackSelection.Definition?>,
            bandwidthMeter: BandwidthMeter,
            mediaPeriodId: MediaSource.MediaPeriodId,
            timeline: Timeline,
        ): Array<ExoTrackSelection?> = definitions.map { definition ->
            val rules = auto()
            when {
                definition == null || definition.tracks.isEmpty() -> null
                definition.tracks.size > 1 && rules != null -> AutoTrackSelection(definition.group, definition.tracks, rules)
                else -> FixedTrackSelection(definition.group, definition.tracks[0], definition.type)
            }
        }.toTypedArray()
    }
}
