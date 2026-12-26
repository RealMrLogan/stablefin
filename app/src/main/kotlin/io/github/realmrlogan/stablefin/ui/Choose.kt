package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.Graph
import io.github.realmrlogan.stablefin.core.Quality
import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.core.TranscodeSpec
import io.github.realmrlogan.stablefin.core.VideoCodec
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.download.Decoders
import io.github.realmrlogan.stablefin.download.DeviceDecoders
import io.github.realmrlogan.stablefin.download.DownloadChoice
import io.github.realmrlogan.stablefin.download.Limits
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.download.audioTracks
import io.github.realmrlogan.stablefin.download.canCopy
import io.github.realmrlogan.stablefin.download.choose
import io.github.realmrlogan.stablefin.download.defaultAudio
import io.github.realmrlogan.stablefin.download.label
import io.github.realmrlogan.stablefin.download.limits
import io.github.realmrlogan.stablefin.download.subtitleIn
import io.github.realmrlogan.stablefin.download.subtitleTracks
import io.github.realmrlogan.stablefin.download.usualBytes
import java.io.IOException
import kotlin.math.exp
import kotlin.math.ln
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
    val codec: VideoCodec,
    val audio: Track?,
    val subtitle: Track?,
    val volume: Volume?,
    val keepFreeBytes: Long,
    val decoders: Decoders,
    val error: String? = null,
) {
    val limits: Limits get() = decoders.limits(item)

    private val conversions: LongRange get() = Quality.sizeRange(item.runtimeTicks, item.sourceBytes)

    /** The slider ends at the original file where that can be used as it is. */
    val range: LongRange
        get() = if (item.canCopy(decoders, keep, audio, subtitle)) {
            conversions.first..maxOf(conversions.last, item.sourceBytes ?: 0)
        } else {
            conversions
        }

    /** Nothing lies between the largest conversion and the original. */
    val size: Long get() = if (bytes > conversions.last) range.last else bytes.coerceIn(range)

    val smaller: Long get() = minOf(size - sizeStep(size - 1), conversions.last).coerceIn(range)
    val larger: Long get() = (size + sizeStep(size)).coerceIn(range)

    val choice: DownloadChoice get() = item.choose(size, keep, codec, audio, subtitle, volume?.isCard ?: false, decoders)
    val expectedBytes: Long get() = choice.expectedBytes(item)
    val freeAfter: Long get() = (volume?.freeBytes ?: 0) - expectedBytes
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

internal fun chooseState(item: ItemEntity, rules: Settings, volume: Volume?, decoders: Decoders): ChooseState {
    val limits = decoders.limits(item)
    return ChooseState(
        item = item,
        bytes = rules.usualBytes(item.runtimeTicks),
        keep = limits.keep(rules.keepResolution),
        codec = limits.codec(rules.codec),
        audio = item.defaultAudio(rules.audioLanguage),
        subtitle = item.subtitleIn(rules.subtitleLanguage),
        volume = volume,
        keepFreeBytes = rules.keepFreeGigabytes * 1_000_000_000L,
        decoders = decoders,
    )
}

class ChooseModel(private val graph: Graph, id: String) : ViewModel() {
    private val _state = MutableStateFlow<ChooseState?>(null)
    val state: StateFlow<ChooseState?> = _state

    init {
        viewModelScope.launch {
            val saved = graph.db.items().get(id)
            // Items saved by an older version have no frame rate yet.
            if (saved?.sourceBytes == null || saved.sourceFrameRate == null) graph.tryOnline { graph.library.refreshItem(id) }
            val item = graph.db.items().observe(id).first { it != null }!!
            _state.value = starting(item)
        }
    }

    private fun starting(item: ItemEntity): ChooseState {
        val rules = graph.settings.settings.value
        return chooseState(item, rules, graph.volumes.pick(rules.saveToCard), DeviceDecoders)
    }

    fun change(edit: (ChooseState) -> ChooseState) {
        _state.value = _state.value?.let(edit)
    }

    /** Runs beyond this screen, so leaving right away does not lose the download. */
    fun download(onDone: () -> Unit) {
        val state = _state.value ?: return
        graph.scope.launch {
            try {
                graph.downloads.enqueue(listOf(state.item to state.choice))
                viewModelScope.launch { onDone() }
            } catch (e: IOException) {
                change { it.copy(error = e.message) }
            }
        }
    }

}

@Composable
fun ChooseScreen(model: ChooseModel, onClose: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    state?.let { ChooseContent(it, model::change, { model.download(onClose) }, onClose) }
}

@Composable
fun ChooseContent(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit, onDownload: () -> Unit, onClose: () -> Unit) {
    val window = currentWindow()
    if (window.isWide) {
        Row(Modifier.fillMaxSize()) {
            if (!window.isShort) Source(state.item)
            Column(
                Modifier.weight(1f).fillMaxHeight().statusBarsPadding().navigationBarsPadding()
                    .verticalScroll(rememberScrollState()).padding(36.dp, if (window.isShort) 16.dp else 22.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Top(state.item, onClose)
                FileSize(state, onChange)
                Fields(state, onChange)
                Footer(state, onDownload)
            }
        }
        return
    }
    WithFooter(
        Modifier.statusBarsPadding().padding(window.margin, window.top),
        spacing = 20.dp,
        footer = { Footer(state, onDownload, Modifier.background(Tide.Hull).navigationBarsPadding().padding(window.margin, 14.dp)) },
    ) {
        Top(state.item, onClose)
        FileSize(state, onChange)
        Fields(state, onChange)
    }
}

@Composable
private fun Top(item: ItemEntity, onClose: () -> Unit) {
    val window = currentWindow()
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Words("Download", if (window.isPhone) Type.PhoneScreen else Type.Screen)
            if (!window.isWide || window.isShort) Words(item.fullTitle, Type.Label, color = Tide.Mist, maxLines = 2)
        }
        IconAction(Icons.Close, "Close", onClose)
    }
}

@Composable
private fun Footer(state: ChooseState, onDownload: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val volume = state.volume
        val space = when {
            volume == null -> "No storage available"
            state.fits -> "${volume.label}: ${Format.size(state.freeAfter)} free after download"
            else -> "Not enough space on the ${volume.label.replaceFirstChar(Char::lowercase)}"
        }
        Words(space, Type.Body, color = if (state.fits) Tide.Mist else Tide.Flare)
        state.error?.let { Words(it, Type.Body, color = Tide.Flare) }
        ActionButton("Download", onDownload, Modifier.fillMaxWidth(), Emphasis.Main, Icons.Download, enabled = state.fits, height = Tide.MainActionHeight)
    }
}

@Composable
private fun Source(item: ItemEntity) {
    Column(
        Modifier.width(340.dp).fillMaxHeight().background(Tide.Hull).statusBarsPadding().padding(32.dp, 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        PosterArt(item.id, item.imageTag, item.name, Modifier.size(190.dp, 285.dp), large = true)
        Words(item.fullTitle, Type.Screen, maxLines = 4)
        Words(Format.yearAndLength(item.year, item.runtimeTicks), Type.Body, color = Tide.Mist)
    }
}

@Composable
private fun FileSize(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit) {
    val spec = state.choice.spec
    val window = currentWindow()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Without a running time the server cannot convert, which leaves the original.
        if (state.item.runtimeTicks > 0) {
            fun set(bytes: Long) = onChange { it.copy(bytes = bytes.coerceIn(it.range)) }
            SizeStepper(
                Format.size(state.size),
                if (window.isPhone) Type.PhoneSize else Type.Size,
                if (window.isPhone) Type.Section else Type.Panel,
                { set(state.smaller) },
                { set(state.larger) },
                exact = spec == null,
            )
            // Small sizes matter most, so the slider spends more of its length on them.
            FlatSlider(
                value = ln(state.size.toDouble()).toFloat(),
                range = ln(state.range.first.toDouble()).toFloat()..ln(state.range.last.toDouble()).toFloat(),
                description = "File size",
                onChange = { value ->
                    val raw = exp(value.toDouble()).toLong()
                    val step = sizeStep(raw) / 5
                    set((raw + step / 2) / step * step)
                },
            )
            Row {
                Words(Format.size(state.range.first), Type.Small, Modifier.weight(1f), color = Tide.Mist)
                Words(Format.size(state.range.last), Type.Small, color = Tide.Mist)
            }
        } else {
            Words(Format.size(state.expectedBytes), if (window.isPhone) Type.PhoneSize else Type.Size)
        }
        Words(spec?.let { "${it.resolution.label} at ${Format.rate(it.totalBitrate.toLong())}" } ?: "Original file", Type.Lead)
        spec?.let { trade(it, state.keep != null) }?.let { Words(it, Type.Body, color = Tide.Mist) }
    }
}

private class Field(val name: String, val control: @Composable (title: String?, modifier: Modifier) -> Unit)

private fun fields(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit): List<Field> = buildList {
    val item = state.item
    if (item.runtimeTicks <= 0) return@buildList
    add(Field("Resolution") { title, modifier ->
        Picker(state.limits.resolutions, state.keep, ::resolutionLabel, { keep -> onChange { it.copy(keep = keep) } }, modifier, title, "Resolution")
    })
    if (item.audioTracks.size > 1) {
        add(Field("Audio") { title, modifier ->
            Picker(item.audioTracks, state.audio, { it?.label ?: "Default" }, { t -> onChange { it.copy(audio = t) } }, modifier, title, "Audio")
        })
    }
    if (item.subtitleTracks.isNotEmpty()) {
        add(Field("Subtitles") { title, modifier ->
            val options = listOf<Track?>(null) + item.subtitleTracks
            Picker(options, state.subtitle, { it?.label ?: "Off" }, { t -> onChange { it.copy(subtitle = t) } }, modifier, title, "Subtitles")
        })
    }
}

/** Side by side where there is room. Otherwise one in each row, with its name at the side, or above it when the text is large. */
@Composable
private fun Fields(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit) {
    val window = currentWindow()
    val fields = fields(state, onChange)
    if (window.isWide) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { fields.forEach { it.control(it.name, Modifier.weight(1f)) } }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        fields.forEach { field ->
            if (window.largeText) {
                Words(field.name, Type.Strong)
                field.control(null, Modifier.fillMaxWidth())
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Words(field.name, Type.Strong, Modifier.weight(1f))
                    field.control(null, Modifier.weight(1.7f))
                }
            }
        }
    }
}
