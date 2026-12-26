package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.core.TranscodeSpec
import io.github.realmrlogan.stablefin.core.VideoCodec
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.download.Decoders
import io.github.realmrlogan.stablefin.download.DeviceDecoders
import io.github.realmrlogan.stablefin.download.DownloadChoice
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.download.audioTracks
import io.github.realmrlogan.stablefin.download.label
import io.github.realmrlogan.stablefin.download.playsHevc
import io.github.realmrlogan.stablefin.download.subtitleTracks
import io.github.realmrlogan.stablefin.download.thisDevice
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

enum class ChooseBy(val label: String, val shortLabel: String = label) { Size("File size"), Quality("Quality"), Original("Original file", "Original") }

data class ChooseState(
    val item: ItemEntity,
    val by: ChooseBy,
    val bytes: Long,
    val range: LongRange,
    val preset: Int,
    /** Null fits the resolution to the size. */
    val keep: Resolution?,
    val codec: VideoCodec,
    /** Empty when this device cannot play HEVC, because then there is nothing to choose. */
    val codecs: List<VideoCodec>,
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
            ChooseBy.Size -> Quality.forTargetSize(bytes, item.runtimeTicks, item.sourceWidth, keep, codec)
            ChooseBy.Quality -> presets[preset]
            // Without a running time the server cannot convert it either.
            ChooseBy.Original -> if (unplayable != null && item.runtimeTicks > 0) best else null
        }
    private val best: TranscodeSpec get() = Quality.forTargetSize(range.last, item.runtimeTicks, item.sourceWidth, codec = codec)
    val presets: List<TranscodeSpec> get() = presets(item, codec)
    val resolutions: List<Resolution?> get() = keepable(item.sourceWidth)
    val choice: DownloadChoice get() = DownloadChoice(spec, audio, subtitle, volume?.isCard ?: false)
    val expectedBytes: Long get() = choice.expectedBytes(item)
    val freeAfter: Long get() = (volume?.freeBytes ?: 0) - expectedBytes
    val fits: Boolean get() = freeAfter >= keepFreeBytes
}

private fun presets(item: ItemEntity, codec: VideoCodec): List<TranscodeSpec> = Quality.presets
    .map { Quality.forBitrate(it.totalBitrate, item.sourceWidth, codec = codec) }
    .filter { item.sourceBytes == null || it.estimatedBytes(item.runtimeTicks) <= item.sourceBytes }
    .ifEmpty { listOf(Quality.presets.last()) }

/** The choices for the resolution. Null is automatic. Nothing above the source, and 360p is only for the smallest files. */
internal fun keepable(sourceWidth: Int?): List<Resolution?> =
    listOf(null) + Resolution.entries.filter { it != Resolution.P360 && it.maxWidth <= Quality.largestFor(sourceWidth).maxWidth }

internal fun resolutionLabel(keep: Resolution?) = if (keep == null) "Automatic" else "Keep ${keep.label}"

internal fun codecLabel(codec: VideoCodec) = when (codec) {
    VideoCodec.H264 -> "H.264, plays anywhere"
    VideoCodec.HEVC -> "HEVC, for small sizes"
}

/** What the person gives up with this resolution at this size, or null if there is nothing to say. */
internal fun trade(spec: TranscodeSpec, kept: Boolean, offersHevc: Boolean): String? {
    val strain = Quality.strain(spec)
    val couldUseHevc = offersHevc && spec.codec != VideoCodec.HEVC
    return when {
        !kept -> null
        strain >= 2 -> "Expect a blocky picture. ${if (couldUseHevc) "HEVC or a" else "A"} larger size will help."
        strain == 1 -> "Fast or dark scenes may look blocky.${if (couldUseHevc) " HEVC helps." else ""}"
        strain < 0 -> "A clean picture with softer detail."
        else -> null
    }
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
    val codecs = if (decoders.playsHevc(item.sourceWidth)) VideoCodec.entries else emptyList()
    val codec = if (codecs.isEmpty()) VideoCodec.H264 else rules.codec
    return ChooseState(
        item = item,
        by = if (item.runtimeTicks > 0) ChooseBy.Size else ChooseBy.Original,
        bytes = usual.expectedBytes(item).coerceIn(range),
        range = range,
        preset = presets(item, codec).indexOfFirst { it.resolution == usual.spec?.resolution }.coerceAtLeast(0),
        keep = rules.keepResolution?.let { wanted -> keepable(item.sourceWidth).firstOrNull { it != null && it.maxWidth <= wanted.maxWidth } },
        codec = codec,
        codecs = codecs,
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
                // A video that has no more detail to give must not lower the usual resolution for the others.
                keepResolution = if (state.keep != null && state.keep == Quality.largestFor(state.item.sourceWidth)) {
                    rules.keepResolution?.takeIf { it.maxWidth >= state.keep.maxWidth } ?: state.keep
                } else {
                    state.keep
                },
                codec = if (state.codecs.isEmpty()) rules.codec else state.codec,
                saveToCard = state.volume?.takeIf { state.volumes.size > 1 }?.isCard ?: rules.saveToCard,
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
    val window = currentWindow()
    if (window.isWide) {
        Row(Modifier.fillMaxSize()) {
            if (!window.isShort) Source(state.item)
            Column(
                Modifier.weight(1f).fillMaxHeight().statusBarsPadding().navigationBarsPadding()
                    .verticalScroll(rememberScrollState()).padding(36.dp, if (window.isShort) 16.dp else 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Top(state, onChange, onClose)
                Fields(state, onChange)
                Space(state)
                state.error?.let { Words(it, Type.Body, color = Tide.Flare) }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    DownloadButton(state, onDownload, Modifier)
                    RememberButton(state, onRemember, Modifier)
                }
            }
        }
        return
    }
    WithFooter(
        Modifier.statusBarsPadding().padding(window.margin, window.top),
        spacing = 12.dp,
        footer = {
            Column(
                Modifier.fillMaxWidth().background(Tide.Hull).navigationBarsPadding().padding(window.margin, 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Space(state)
                state.error?.let { Words(it, Type.Body, color = Tide.Flare) }
                DownloadButton(state, onDownload, Modifier.fillMaxWidth())
            }
        },
    ) {
        Top(state, onChange, onClose)
        FieldRows(state, onChange)
        RememberButton(state, onRemember, Modifier.fillMaxWidth())
    }
}

/** The title, the three ways to choose, and the chosen way. */
@Composable
private fun ColumnScope.Top(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit, onClose: () -> Unit) {
    val window = currentWindow()
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Words("Download", if (window.isPhone) Type.PhoneScreen else Type.Screen)
            if (!window.isWide || window.isShort) {
                val size = state.item.sourceBytes?.let { ", ${Format.size(it)} on the server" }.orEmpty()
                Words(state.item.fullTitle + size, Type.Label, color = Tide.Mist, maxLines = 2)
            }
        }
        IconAction(Icons.Close, "Close", onClose)
    }
    val labels = ChooseBy.entries.map { if (window.isPhone) it.shortLabel else it.label }
    Segments(labels, state.by.ordinal, { index -> onChange { it.copy(by = ChooseBy.entries[index]) } }, Modifier.fillMaxWidth(), stretch = true)
    // On a tablet the fields below stay where they are when another way is chosen.
    Box(if (window.isWide) Modifier.heightIn(min = 214.dp) else Modifier.padding(top = 6.dp), contentAlignment = Alignment.CenterStart) {
        when (state.by) {
            ChooseBy.Size -> BySize(state, onChange)
            ChooseBy.Quality -> ByQuality(state, onChange)
            ChooseBy.Original -> OriginalFile(state)
        }
    }
}

@Composable
private fun DownloadButton(state: ChooseState, onDownload: () -> Unit, modifier: Modifier) = ActionButton(
    "Download ${if (state.spec == null) "" else "up to "}${Format.size(state.expectedBytes)}",
    onDownload,
    modifier,
    Emphasis.Main,
    Icons.Download,
    enabled = state.fits,
    height = Tide.MainActionHeight,
)

@Composable
private fun RememberButton(state: ChooseState, onRemember: () -> Unit, modifier: Modifier) {
    var saved by remember(state) { mutableStateOf(false) }
    ActionButton(
        if (saved) "Saved for next time" else "Use these choices every time",
        {
            onRemember()
            saved = true
        },
        modifier,
        Emphasis.Outline,
        icon = if (saved) Icons.Check else null,
        height = if (currentWindow().isWide) Tide.MainActionHeight else Tide.ControlHeight,
    )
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
    val spec = state.spec!!
    val window = currentWindow()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SizeStepper(
            Format.size(state.bytes),
            if (window.isPhone) Type.PhoneSize else Type.Size,
            if (window.isPhone) Type.Section else Type.Panel,
            { set(state.bytes - sizeStep(state.bytes - 1)) },
            { set(state.bytes + sizeStep(state.bytes)) },
        )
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
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Words("${spec.resolution.label} at ${Format.rate(spec.totalBitrate.toLong())}", Type.Lead)
                Words(
                    trade(spec, state.keep != null, state.codecs.isNotEmpty()) ?: "Simple scenes need less, so it often comes out smaller.",
                    Type.Body,
                    color = Tide.Mist,
                )
            }
            if (window.isWide) {
                Words("Resolution", Type.Label, color = Tide.Mist)
                ResolutionPicker(state, onChange, Modifier.width(170.dp))
            }
        }
    }
}

@Composable
private fun ResolutionPicker(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit, modifier: Modifier) =
    Picker(state.resolutions, state.keep, ::resolutionLabel, { keep -> onChange { it.copy(keep = keep) } }, modifier, spoken = "Resolution")

@Composable
private fun ByQuality(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit) {
    val window = currentWindow()
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        state.presets.forEachIndexed { index, spec ->
            val on = index == state.preset
            val shape = RoundedCornerShape(Tide.ControlRadius)
            Row(
                Modifier.fillMaxWidth().heightIn(min = if (window.isPhone) 56.dp else 48.dp).clip(shape).background(Tide.Hull)
                    .border(2.dp, if (on) Tide.Foam else Color.Transparent, shape)
                    .selectable(on, role = Role.RadioButton) { onChange { it.copy(preset = index) } }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val rate = Format.rate(spec.totalBitrate.toLong())
                Column(Modifier.weight(1f)) {
                    Words(spec.resolution.label, Type.Button)
                    if (window.isPhone) Words(rate, Type.Small, color = Tide.Mist)
                }
                if (!window.isPhone) Words(rate, Type.Button, Modifier.width(130.dp), color = Tide.Mist)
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
            Words(size.substringBefore(' '), if (currentWindow().isPhone) Type.PhoneSize else Type.Size, Modifier.alignByBaseline())
            Words(size.substringAfter(' '), Type.Panel, Modifier.alignByBaseline())
        }
        val spec = state.spec
        if (spec != null) {
            Words("This $thisDevice cannot play ${state.unplayable}, so your server converts it first.", Type.Lead)
            Words("You get the best quality it can make, up to ${spec.resolution.label}. The size is an upper limit.", Type.Body, color = Tide.Mist)
            return@Column
        }
        Words("An exact copy of the file on the server, with every audio and subtitle track.", Type.Lead)
        Words("There is nothing to convert, so only your network limits the speed.${state.unplayable?.let { " This $thisDevice cannot play $it." }.orEmpty()}", Type.Body, color = Tide.Mist)
    }
}

private class Field(val name: String, val control: @Composable (title: String?, modifier: Modifier) -> Unit)

private fun fields(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit): List<Field> = buildList {
    val item = state.item
    if (state.spec != null) {
        if (item.audioTracks.isNotEmpty()) {
            add(Field("Audio") { title, modifier ->
                Picker(item.audioTracks, state.audio, { it?.label ?: "Default" }, { t -> onChange { it.copy(audio = t) } }, modifier, title, "Audio")
            })
        }
        add(Field("Subtitles") { title, modifier ->
            val options = listOf<Track?>(null) + item.subtitleTracks
            Picker(options, state.subtitle, { it?.label ?: "Off" }, { t -> onChange { it.copy(subtitle = t) } }, modifier, title, "Subtitles")
        })
        if (state.codecs.isNotEmpty()) {
            add(Field("Video format") { title, modifier ->
                Picker(state.codecs, state.codec, ::codecLabel, { c -> onChange { it.copy(codec = c) } }, modifier, title, "Video format")
            })
        }
    }
    if (state.volumes.size > 1) {
        add(Field("Save to") { title, modifier ->
            Picker(state.volumes, state.volume, { it?.label.orEmpty() }, { v -> onChange { it.copy(volume = v) } }, modifier, title, "Save to")
        })
    }
}

@Composable
private fun SlowNote(state: ChooseState) {
    if (state.spec?.codec == VideoCodec.HEVC) {
        Words("Your server needs longer to convert to HEVC, unless its graphics hardware can do it.", Type.Label, color = Tide.Mist)
    }
}

/** Two fields in each row, with their names above. */
@Composable
private fun Fields(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        fields(state, onChange).chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { it.control(it.name, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        SlowNote(state)
    }
}

/** One field in each row, with its name at the side, or above it when the text is large. */
@Composable
private fun FieldRows(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit) {
    val resolution = Field("Resolution") { _, modifier -> ResolutionPicker(state, onChange, modifier) }
    val stacked = currentWindow().largeText
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf(resolution).filter { state.by == ChooseBy.Size } + fields(state, onChange)).forEach { field ->
            if (stacked) {
                Words(field.name, Type.Strong)
                field.control(null, Modifier.fillMaxWidth())
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Words(field.name, Type.Strong, Modifier.weight(1f))
                    field.control(null, Modifier.weight(1.7f))
                }
            }
        }
        SlowNote(state)
    }
}

@Composable
private fun Space(state: ChooseState) {
    val volume = state.volume ?: return Words("No storage is available", Type.Strong, color = Tide.Flare)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Words(volume.label, Type.Strong, Modifier.weight(1f))
            val after = state.freeAfter.coerceAtLeast(0)
            Words(
                if (state.fits) "At least ${Format.size(after)} free afterwards" else "Not enough space. ${Format.size(state.keepFreeBytes)} has to stay free.",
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
