package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.core.Quality
import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.core.TranscodeSpec
import io.github.realmrlogan.stablefin.data.Connection
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.SettingsStore
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.download.Decoders
import io.github.realmrlogan.stablefin.download.DeviceDecoders
import io.github.realmrlogan.stablefin.download.DownloadChoice
import io.github.realmrlogan.stablefin.download.Downloads
import io.github.realmrlogan.stablefin.download.Limits
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.download.Volumes
import io.github.realmrlogan.stablefin.download.canCopy
import io.github.realmrlogan.stablefin.download.choose
import io.github.realmrlogan.stablefin.download.conversionSizes
import io.github.realmrlogan.stablefin.download.defaultAudio
import io.github.realmrlogan.stablefin.download.limits
import io.github.realmrlogan.stablefin.download.subtitleIn
import io.github.realmrlogan.stablefin.download.usualBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class ChooseState(
    val item: ItemEntity,
    /** The size asked for. [size] is what comes of it. */
    val bytes: Long,
    /** Null fits the resolution to the size. */
    val keep: Resolution?,
    val audio: Track?,
    val subtitle: Track?,
    val volume: Volume,
    val keepFreeBytes: Long,
    val decoders: Decoders,
    /** Whether a finished download has to make way for this one. */
    val replaces: Boolean = false,
) {
    val limits: Limits get() = decoders.limits(item)

    private val original: Long? get() = item.sourceBytes?.takeIf { item.canCopy(decoders, keep, audio, subtitle) }

    /** Nothing larger than the original makes sense where that can be used as it is. */
    private val conversions: LongRange get() = item.conversionSizes.let { it.first..minOf(it.last, original ?: it.last) }

    /** The slider ends at the original file, or else at the best conversion. */
    val range: LongRange get() = conversions.first..(original ?: conversions.last)

    /** Nothing lies between the largest conversion and the original. */
    val size: Long get() = if (bytes > conversions.last) range.last else bytes.coerceIn(range)

    val smaller: Long get() = minOf(size - sizeStep(size - 1), conversions.last).coerceIn(range)
    val larger: Long get() = (size + sizeStep(size)).coerceIn(range)

    val choice: DownloadChoice get() = item.choose(size, keep, audio, subtitle, volume.isCard, decoders)
    val expectedBytes: Long get() = choice.expectedBytes(item)
    val freeAfter: Long get() = volume.freeBytes - expectedBytes
    val fits: Boolean get() = freeAfter >= keepFreeBytes
}

internal fun resolutionLabel(keep: Resolution?) = if (keep == null) "Automatic" else keep.label

/** What the person gives up with this resolution at this size, or null if there is nothing to say. */
internal fun trade(spec: TranscodeSpec, kept: Boolean): String? = when {
    !kept -> null
    Quality.strain(spec) >= 2 -> "Low quality at this file size. Increase the size."
    Quality.strain(spec) == 1 -> "Reduced quality at this file size."
    else -> null
}

/** The size control moves in steps a person would think in. */
internal fun sizeStep(bytes: Long): Long = when {
    bytes >= 1_000_000_000 -> 100_000_000
    bytes >= 300_000_000 -> 50_000_000
    else -> 10_000_000
}

internal fun chooseState(item: ItemEntity, rules: Settings, volume: Volume, decoders: Decoders): ChooseState {
    val limits = decoders.limits(item)
    return ChooseState(
        item = item,
        bytes = rules.usualBytes(item.runtimeTicks),
        keep = limits.keep(rules.keepResolution),
        audio = item.defaultAudio(rules.audioLanguage),
        subtitle = item.subtitleIn(rules.subtitleLanguage),
        volume = volume,
        keepFreeBytes = rules.keepFreeGigabytes * 1_000_000_000L,
        decoders = decoders,
    )
}

class ChooseModel(
    id: String,
    library: Library,
    private val downloads: Downloads,
    connection: Connection,
    settings: SettingsStore,
    volumes: Volumes,
    private val appScope: CoroutineScope,
) : ViewModel() {
    private val _state = MutableStateFlow<ChooseState?>(null)
    val state: StateFlow<ChooseState?> = _state

    init {
        viewModelScope.launch {
            val saved = library.get(id)
            // Items saved by an older version have no frame rate yet.
            if (saved?.sourceBytes == null || saved.sourceFrameRate == null) connection.attempt { library.refreshItem(id) }
            val item = library.observe(id).first { it != null }!!
            val rules = settings.settings.value
            _state.value = chooseState(item, rules, volumes.pick(rules.saveToCard), DeviceDecoders).copy(replaces = downloads.finished(id) != null)
        }
    }

    fun change(edit: (ChooseState) -> ChooseState) {
        _state.value = _state.value?.let(edit)
    }

    /** Runs beyond this screen, so leaving right away does not lose the download. */
    fun download(onDone: () -> Unit) {
        val state = _state.value ?: return
        val queued = appScope.launch { downloads.enqueue(listOf(state.item to state.choice)) }
        viewModelScope.launch {
            queued.join()
            onDone()
        }
    }
}
