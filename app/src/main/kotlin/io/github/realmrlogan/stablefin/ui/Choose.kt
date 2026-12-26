package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.Graph
import io.github.realmrlogan.stablefin.core.Quality
import io.github.realmrlogan.stablefin.core.TranscodeSpec
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.download.Decoders
import io.github.realmrlogan.stablefin.download.DeviceDecoders
import io.github.realmrlogan.stablefin.download.DownloadChoice
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.download.audioTracks
import io.github.realmrlogan.stablefin.download.subtitleTracks
import io.github.realmrlogan.stablefin.download.unplayablePart
import io.github.realmrlogan.stablefin.download.usualChoice
import java.io.IOException
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

enum class ChooseBy(val label: String) { Size("File size"), Quality("Quality"), Original("Original file") }

data class ChooseState(
    val item: ItemEntity,
    val by: ChooseBy,
    val bytes: Long,
    val range: LongRange,
    val preset: Int,
    val presets: List<TranscodeSpec>,
    val audio: Track?,
    val subtitle: Track?,
    val volumes: List<Volume>,
    val volume: Volume?,
    val keepFreeBytes: Long,
    /** What this tablet cannot play in the original file, if anything. */
    val unplayable: String? = null,
    val error: String? = null,
) {
    val spec: TranscodeSpec?
        get() = when (by) {
            ChooseBy.Size -> Quality.forTargetSize(bytes, item.runtimeTicks, item.sourceWidth)
            ChooseBy.Quality -> presets[preset]
            // Without a running time the server cannot convert it either.
            ChooseBy.Original -> if (unplayable != null && item.runtimeTicks > 0) best else null
        }
    private val best: TranscodeSpec get() = Quality.forTargetSize(range.last, item.runtimeTicks, item.sourceWidth)
    val choice: DownloadChoice get() = DownloadChoice(spec, audio, subtitle, volume?.isCard ?: false)
    val expectedBytes: Long get() = choice.expectedBytes(item)
    val freeAfter: Long get() = (volume?.freeBytes ?: 0) - expectedBytes
    val fits: Boolean get() = freeAfter >= keepFreeBytes
}

/** The size control moves in steps a person would think in. */
internal fun sizeStep(bytes: Long): Long = when {
    bytes >= 1_000_000_000 -> 100_000_000
    bytes >= 300_000_000 -> 50_000_000
    else -> 10_000_000
}

internal fun chooseState(item: ItemEntity, rules: Settings, volumes: List<Volume>, decoders: Decoders): ChooseState {
    val usual = rules.usualChoice(item)
    val range = Quality.sizeRange(item.runtimeTicks, item.sourceBytes)
    val presets = Quality.presets
        .map { Quality.forBitrate(it.videoBitrate + it.audioBitrate, item.sourceWidth) }
        .filter { item.sourceBytes == null || it.estimatedBytes(item.runtimeTicks) <= item.sourceBytes }
        .ifEmpty { listOf(Quality.presets.last()) }
    return ChooseState(
        item = item,
        by = if (item.runtimeTicks > 0) ChooseBy.Size else ChooseBy.Original,
        bytes = usual.expectedBytes(item).coerceIn(range),
        range = range,
        preset = presets.indexOfFirst { it.resolution == usual.spec?.resolution }.coerceAtLeast(0),
        presets = presets,
        audio = usual.audio,
        subtitle = usual.subtitle,
        volumes = volumes,
        volume = volumes.firstOrNull { it.isCard == usual.onCard } ?: volumes.firstOrNull(),
        keepFreeBytes = rules.keepFreeGigabytes * 1_000_000_000L,
        unplayable = item.unplayablePart(decoders, rules.audioLanguage),
    )
}

class ChooseModel(private val graph: Graph, id: String) : ViewModel() {
    private val _state = MutableStateFlow<ChooseState?>(null)
    val state: StateFlow<ChooseState?> = _state

    init {
        viewModelScope.launch {
            val saved = graph.db.items().get(id)
            // Items saved by an older version have no bit depth yet.
            if (saved?.sourceBytes == null || saved.sourceBitDepth == null) graph.tryOnline { graph.library.refreshItem(id) }
            val item = graph.db.items().observe(id).first { it != null }!!
            _state.value = chooseState(item, graph.settings.settings.value, graph.volumes.all(), DeviceDecoders)
        }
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

    fun rememberChoices() {
        val state = _state.value ?: return
        val hours = state.item.runtimeTicks / 36_000_000_000.0
        graph.settings.update { rules ->
            rules.copy(
                megabytesPerHour = if (state.by == ChooseBy.Original || hours <= 0) {
                    rules.megabytesPerHour
                } else {
                    (state.expectedBytes / 1e6 / hours / 50).roundToLong().toInt().coerceAtLeast(2) * 50
                },
                audioLanguage = state.audio?.takeIf { !it.isDefault }?.language,
                subtitleLanguage = state.subtitle?.language,
                saveToCard = state.volume?.isCard ?: rules.saveToCard,
            )
        }
    }
}

@Composable
fun ChooseScreen(model: ChooseModel, onClose: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    state?.let { ChooseContent(it, model::change, { model.download(onClose) }, model::rememberChoices, onClose) }
}

@Composable
fun ChooseContent(
    state: ChooseState,
    onChange: ((ChooseState) -> ChooseState) -> Unit,
    onDownload: () -> Unit,
    onRemember: () -> Unit,
    onClose: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1000.dp
        Row(Modifier.fillMaxSize()) {
            if (wide) Source(state.item)
            Column(
                Modifier.weight(1f).fillMaxHeight().statusBarsPadding().navigationBarsPadding()
                    .verticalScroll(rememberScrollState()).padding(36.dp, 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                PageHeader(if (wide) "Download" else "Download ${state.item.name}") { IconAction(Icons.Close, "Close", onClose) }
                Segments(ChooseBy.entries.map { it.label }, state.by.ordinal, { index ->
                    onChange { it.copy(by = ChooseBy.entries[index]) }
                }, Modifier.fillMaxWidth(), stretch = true)
                Box(Modifier.heightIn(min = 214.dp), contentAlignment = Alignment.CenterStart) {
                    when (state.by) {
                        ChooseBy.Size -> BySize(state, onChange)
                        ChooseBy.Quality -> ByQuality(state, onChange)
                        ChooseBy.Original -> OriginalFile(state)
                    }
                }
                Tracks(state, onChange)
                Space(state)
                state.error?.let { Words(it, Type.Body, color = Tide.Flare) }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ActionButton(
                        "Download ${if (state.spec == null) "" else "up to "}${Format.size(state.expectedBytes)}",
                        onDownload,
                        emphasis = Emphasis.Main,
                        icon = Icons.Download,
                        enabled = state.fits,
                        height = Tide.MainActionHeight,
                    )
                    ActionButton("Use these choices every time", onRemember, emphasis = Emphasis.Outline, height = Tide.MainActionHeight)
                }
            }
        }
    }
}

@Composable
private fun Source(item: ItemEntity) {
    Column(
        Modifier.width(340.dp).fillMaxHeight().background(Tide.Hull).statusBarsPadding().padding(32.dp, 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        PosterArt(item.id, item.imageTag, item.name, Modifier.size(190.dp, 285.dp), large = true)
        Words(item.name, Type.Screen, maxLines = 3)
        Words(Format.yearAndLength(item.year, item.runtimeTicks), Type.Body, color = Tide.Mist)
        Rule()
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Words("File on server", Type.Small, color = Tide.Mist)
            Words(item.sourceBytes?.let(Format::size) ?: "Unknown", Type.Lead)
            Words(
                listOfNotNull(
                    Format.resolution(item.sourceWidth, item.sourceHeight),
                    Format.codec(item.sourceCodec),
                    item.sourceBitrate?.let(Format::rate),
                ).joinToString(", "),
                Type.Body,
            )
        }
    }
}

@Composable
private fun BySize(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit) {
    fun set(bytes: Long) = onChange { it.copy(bytes = bytes.coerceIn(it.range)) }
    // Small sizes matter most, so the slider spends more of its length on them.
    val low = ln(state.range.first.toDouble())
    val high = ln(state.range.last.toDouble())
    val text = Format.size(state.bytes)
    val spec = state.spec!!
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Words("Up to", Type.Section, Modifier.alignByBaseline(), color = Tide.Mist)
                Words(text.substringBefore(' '), Type.Size, Modifier.alignByBaseline())
                Words(text.substringAfter(' '), Type.Panel, Modifier.alignByBaseline())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IconAction(Icons.Minus, "Smaller", { set(state.bytes - sizeStep(state.bytes - 1)) }, size = 56.dp)
                IconAction(Icons.Plus, "Larger", { set(state.bytes + sizeStep(state.bytes)) }, size = 56.dp)
            }
        }
        FlatSlider(
            value = ln(state.bytes.toDouble()).toFloat(),
            range = low.toFloat()..high.toFloat(),
            description = "Target file size",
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
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Words("${spec.resolution.label} at ${Format.rate((spec.videoBitrate + spec.audioBitrate).toLong())}", Type.Lead)
            Words("Simple scenes need less, so it often comes out smaller.", Type.Body, color = Tide.Mist)
        }
    }
}

@Composable
private fun ByQuality(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        state.presets.forEachIndexed { index, spec ->
            val on = index == state.preset
            val shape = RoundedCornerShape(Tide.ControlRadius)
            Row(
                Modifier.fillMaxWidth().height(48.dp).clip(shape).background(Tide.Hull)
                    .border(2.dp, if (on) Tide.Foam else Color.Transparent, shape)
                    .selectable(on, role = Role.RadioButton) { onChange { it.copy(preset = index) } }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Words(spec.resolution.label, Type.Button, Modifier.weight(1f))
                Words(Format.rate((spec.videoBitrate + spec.audioBitrate).toLong()), Type.Button, Modifier.width(130.dp), color = Tide.Mist)
                Words("Up to ${Format.size(spec.estimatedBytes(state.item.runtimeTicks))}", Type.Button)
            }
        }
    }
}

@Composable
private fun OriginalFile(state: ChooseState) {
    val size = Format.size(state.expectedBytes)
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Words(size.substringBefore(' '), Type.Size, Modifier.alignByBaseline())
            Words(size.substringAfter(' '), Type.Panel, Modifier.alignByBaseline())
        }
        val spec = state.spec
        if (spec != null) {
            Words("This tablet cannot play ${state.unplayable}, so your server converts it first.", Type.Lead)
            Words("You get the best quality it can make, up to ${spec.resolution.label}. The size is an upper limit.", Type.Body, color = Tide.Mist)
            return@Column
        }
        Words("An exact copy of the file on the server, with every audio and subtitle track.", Type.Lead)
        Words("There is nothing to convert, so only your network limits the speed.${state.unplayable?.let { " This tablet cannot play $it." }.orEmpty()}", Type.Body, color = Tide.Mist)
    }
}

@Composable
private fun Tracks(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit) {
    val item = state.item
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (state.spec != null) {
            if (item.audioTracks.isNotEmpty()) {
                Picker(item.audioTracks, state.audio, { it?.label ?: "Default" }, { t -> onChange { it.copy(audio = t) } }, Modifier.weight(1f), "Audio track")
            }
            Picker(
                listOf<Track?>(null) + item.subtitleTracks,
                state.subtitle,
                { it?.label ?: "Off" },
                { t -> onChange { it.copy(subtitle = t) } },
                Modifier.weight(1f),
                "Subtitles",
            )
        }
        if (state.volumes.isNotEmpty()) {
            Picker(state.volumes, state.volume, { it?.label.orEmpty() }, { v -> onChange { it.copy(volume = v) } }, Modifier.weight(1f), "Save to")
        }
    }
}

@Composable
private fun Space(state: ChooseState) {
    val volume = state.volume ?: return Words("No storage is available", Type.Strong, color = Tide.Flare)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
            Words(volume.label, Type.Strong, Modifier.weight(1f))
            val after = state.freeAfter.coerceAtLeast(0)
            Words(
                if (state.fits) "${Format.size(after)} free afterwards" else "Not enough space. ${Format.size(state.keepFreeBytes)} must stay free.",
                Type.Strong,
                color = if (state.fits) Tide.Foam else Tide.Flare,
            )
        }
        val total = volume.totalBytes.coerceAtLeast(1).toFloat()
        val used = (volume.totalBytes - volume.freeBytes) / total
        Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(4.dp)).background(Tide.Deck)) {
            if (used > 0) Box(Modifier.weight(used).fillMaxHeight().background(Tide.Rope))
            val mine = (state.expectedBytes / total).coerceIn(0.004f, (1f - used).coerceAtLeast(0.004f))
            Box(Modifier.weight(mine).fillMaxHeight().background(if (state.fits) Tide.Buoy else Tide.Flare))
            val rest = 1f - used - mine
            if (rest > 0) Box(Modifier.weight(rest))
        }
    }
}
