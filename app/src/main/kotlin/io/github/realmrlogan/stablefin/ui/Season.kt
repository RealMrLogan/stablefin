package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.Graph
import io.github.realmrlogan.stablefin.core.Quality
import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.core.TICKS_PER_SECOND
import io.github.realmrlogan.stablefin.core.VideoCodec
import io.github.realmrlogan.stablefin.data.DownloadMark
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.download.Decoders
import io.github.realmrlogan.stablefin.download.DeviceDecoders
import io.github.realmrlogan.stablefin.download.DownloadChoice
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.download.audioTracks
import io.github.realmrlogan.stablefin.download.defaultAudio
import io.github.realmrlogan.stablefin.download.playsHevc
import io.github.realmrlogan.stablefin.download.subtitleIn
import io.github.realmrlogan.stablefin.download.subtitleTracks
import io.github.realmrlogan.stablefin.download.thisDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the person has changed. Nulls follow the download rules. */
data class SeasonEdits(
    val season: Int? = null,
    val picked: Set<String> = emptySet(),
    val megabytesPerHour: Int? = null,
    val audio: String? = null,
    val subtitle: String? = null,
    /** Null fits the resolution to the size. */
    val keep: Resolution? = null,
    val codec: VideoCodec = VideoCodec.H264,
)

data class SeasonState(
    val show: ItemEntity,
    val seasons: List<Int>,
    val season: Int,
    val episodes: List<ItemEntity>,
    val marks: Map<String, DownloadMark>,
    val picked: Set<String>,
    val megabytesPerHour: Int,
    val audio: String?,
    val subtitle: String?,
    val keep: Resolution?,
    val codec: VideoCodec,
    val offersHevc: Boolean,
    val volume: Volume?,
    val keepFreeBytes: Long,
    val online: Boolean,
) {
    fun choice(item: ItemEntity): DownloadChoice {
        val bytes = (megabytesPerHour * 1e6 * item.runtimeTicks / TICKS_PER_SECOND / 3600).toLong()
        val spec = Quality.forTargetSize(bytes.coerceIn(Quality.sizeRange(item.runtimeTicks, item.sourceBytes)), item.runtimeTicks, item.sourceWidth, keep, codec)
        return DownloadChoice(spec, item.defaultAudio(audio), item.subtitleIn(subtitle), volume?.isCard ?: false)
    }

    val chosen: List<ItemEntity> get() = episodes.filter { it.id in picked && it.runtimeTicks > 0 }
    val missing: List<ItemEntity> get() = episodes.filter { it.id !in marks }
    val totalBytes: Long get() = chosen.sumOf { choice(it).expectedBytes(it) }
    val typical: ItemEntity? get() = (chosen.ifEmpty { missing }.ifEmpty { episodes }).firstOrNull { it.runtimeTicks > 0 }
    val fits: Boolean get() = (volume?.freeBytes ?: 0) - totalBytes >= keepFreeBytes
    val audioLanguages: List<String?> get() = listOf<String?>(null) + episodes.flatMap { e -> e.audioTracks.mapNotNull { it.language } }.distinct()
    val subtitleLanguages: List<String?>
        get() = listOf<String?>(null) + episodes.flatMap { e -> e.subtitleTracks.mapNotNull { it.language } }.distinct()
}

class SeasonModel(private val graph: Graph, private val id: String) : ViewModel() {
    private val edits = MutableStateFlow(
        graph.settings.settings.value.let { SeasonEdits(audio = it.audioLanguage, subtitle = it.subtitleLanguage, keep = it.keepResolution, codec = it.codec) },
    )

    val state: StateFlow<SeasonState?> = combine(
        graph.db.items().observe(id),
        graph.db.items().episodes(id),
        marks(graph),
        edits,
        graph.online,
    ) { show, episodes, marks, edits, online ->
        show?.let {
            val rules = graph.settings.settings.value
            seasonState(it, episodes, marks, edits, rules, graph.volumes.pick(rules.saveToCard), online, DeviceDecoders)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            graph.tryOnline {
                graph.library.refreshItem(id)
                graph.library.refreshEpisodes(id)
            }
        }
    }

    fun change(edit: (SeasonEdits) -> SeasonEdits) = edits.update(edit)

    fun download() {
        val state = state.value ?: return
        val picks = state.chosen.map { it to state.choice(it) }
        change { it.copy(picked = emptySet()) }
        graph.scope.launch { graph.tryOnline { graph.downloads.enqueue(picks) } }
    }
}

internal fun seasonState(
    show: ItemEntity,
    all: List<ItemEntity>,
    marks: List<DownloadMark>,
    edits: SeasonEdits,
    rules: Settings,
    volume: Volume?,
    online: Boolean,
    decoders: Decoders,
): SeasonState {
    val seasons = all.map { it.season ?: 0 }.distinct().sorted()
    // Specials are season 0. Start with the first regular season.
    val season = edits.season ?: seasons.firstOrNull { it > 0 } ?: seasons.firstOrNull() ?: 1
    val episodes = all.filter { (it.season ?: 0) == season }
    val offersHevc = decoders.playsHevc(episodes.mapNotNull { it.sourceWidth }.maxOrNull())
    return SeasonState(
        show = show,
        seasons = seasons,
        season = season,
        episodes = episodes,
        marks = marks.filter { it.seriesId == show.id }.associateBy { it.itemId },
        picked = edits.picked,
        megabytesPerHour = edits.megabytesPerHour ?: rules.megabytesPerHour,
        audio = edits.audio,
        subtitle = edits.subtitle,
        keep = edits.keep,
        codec = if (offersHevc) edits.codec else VideoCodec.H264,
        offersHevc = offersHevc,
        volume = volume,
        keepFreeBytes = rules.keepFreeGigabytes * 1_000_000_000L,
        online = online,
    )
}

@Composable
fun SeasonScreen(model: SeasonModel, onBack: () -> Unit, onPlay: (String) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    state?.let { SeasonContent(it, model::change, model::download, onBack, onPlay) }
}

@Composable
fun SeasonContent(
    state: SeasonState,
    onChange: ((SeasonEdits) -> SeasonEdits) -> Unit,
    onDownload: () -> Unit,
    onBack: () -> Unit,
    onPlay: (String) -> Unit,
) {
    val window = currentWindow()
    // Kept here, so that turning the device does not lose the place in the list.
    val list = rememberLazyListState()
    val episodes = @Composable { modifier: Modifier, end: (@Composable () -> Unit)? ->
        Episodes(state, onChange, onBack, onPlay, list, modifier, end)
    }
    when {
        window.isWide -> Row(Modifier.fillMaxSize()) {
            episodes(Modifier.weight(1f).fillMaxHeight(), null)
            Options(state, onChange, onDownload, Modifier.width(if (window.isShort) 360.dp else 420.dp).fillMaxHeight())
        }
        window.fitsBottomPanel -> Column(Modifier.fillMaxSize()) {
            episodes(Modifier.weight(1f).fillMaxWidth(), null)
            CompactOptions(state, onChange, onDownload)
        }
        else -> episodes(Modifier.fillMaxSize()) { CompactOptions(state, onChange, onDownload) }
    }
}

/** [end] comes after the last episode, for windows where it cannot be fixed to the bottom. */
@Composable
private fun Episodes(
    state: SeasonState,
    onChange: ((SeasonEdits) -> SeasonEdits) -> Unit,
    onBack: () -> Unit,
    onPlay: (String) -> Unit,
    list: LazyListState,
    modifier: Modifier,
    end: (@Composable () -> Unit)?,
) {
    val margin = currentWindow().margin
    LazyColumn(modifier.statusBarsPadding(), list) {
        item(key = "header") {
            Column(Modifier.padding(top = currentWindow().top, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Header(state, onChange, onBack, Modifier.padding(horizontal = margin))
                PickButtons(state, onChange, Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = margin))
                if (state.episodes.isEmpty()) {
                    val detail = if (state.online) "Loading them from your server." else "Connect to your server to see them."
                    Hint("No episodes yet", detail, Modifier.padding(horizontal = margin))
                }
            }
        }
        items(state.episodes, key = { it.id }) { episode ->
            Column(Modifier.padding(horizontal = margin)) {
                EpisodeRow(state, episode, onPlay) {
                    onChange { it.copy(picked = if (episode.id in it.picked) it.picked - episode.id else it.picked + episode.id) }
                }
                Rule()
            }
        }
        item(key = "end") {
            Spacer(Modifier.height(16.dp))
            end?.invoke()
        }
    }
}

@Composable
private fun Header(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, onBack: () -> Unit, modifier: Modifier) {
    val window = currentWindow()
    val have = state.episodes.count { state.marks[it.id]?.state == DownloadState.Done }
    val seasons = @Composable { width: Modifier ->
        if (state.seasons.size > 1) {
            Picker(state.seasons, state.season, ::seasonName, { s -> onChange { it.copy(season = s, picked = emptySet()) } }, width, spoken = "Season")
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(if (window.isPhone) 12.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.Back, "Back", onBack)
            if (!window.isPhone) PosterArt(state.show.id, state.show.imageTag, "", Modifier.size(52.dp, 78.dp))
            Column(Modifier.weight(1f)) {
                Words(state.show.name, if (window.isPhone) Type.PhoneScreen else Type.Screen, maxLines = 2)
                Words(
                    if (window.isPhone) {
                        "${seasonName(state.season)}, $have of ${state.episodes.size} on this $thisDevice"
                    } else {
                        "${seasonName(state.season)}, ${state.episodes.size} episodes, $have on this $thisDevice"
                    },
                    Type.Body,
                    color = Tide.Mist,
                )
            }
            if (!window.isPhone) seasons(Modifier.width(170.dp))
        }
        if (window.isPhone) seasons(Modifier.fillMaxWidth())
    }
}

@Composable
private fun PickButtons(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, modifier: Modifier) {
    val missing = state.missing
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton(if (currentWindow().isPhone) "Next only" else "Next episode only", {
            val next = missing.firstOrNull { !it.played } ?: missing.firstOrNull()
            onChange { it.copy(picked = setOfNotNull(next?.id)) }
        }, emphasis = Emphasis.Outline, enabled = missing.isNotEmpty())
        ActionButton("All missing", { onChange { it.copy(picked = missing.mapTo(HashSet()) { e -> e.id }) } }, emphasis = Emphasis.Outline, enabled = missing.isNotEmpty())
        ActionButton("Clear", { onChange { it.copy(picked = emptySet()) } }, emphasis = Emphasis.Outline)
    }
}

private fun seasonName(number: Int) = if (number == 0) "Specials" else "Season $number"

@Composable
private fun EpisodeRow(state: SeasonState, episode: ItemEntity, onPlay: (String) -> Unit, onToggle: () -> Unit) {
    val mark = state.marks[episode.id]
    val click = when {
        mark?.state == DownloadState.Done -> Modifier.clickable(onClickLabel = "Play") { onPlay(episode.id) }
        mark == null -> Modifier.toggleable(episode.id in state.picked, role = Role.Checkbox) { onToggle() }
        else -> Modifier
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).then(click).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(if (currentWindow().isPhone) 8.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
            if (mark == null) CheckSquare(episode.id in state.picked) else MarkBadge(markOf(mark.state, mark.fraction))
        }
        Words("${episode.episode ?: ""}", Type.Section, Modifier.widthIn(min = 28.dp), color = Tide.Mist)
        Column(Modifier.weight(1f)) {
            Words(episode.name, Type.Row, maxLines = 1)
            Words(listOfNotNull(Format.duration(episode.runtimeTicks), if (episode.played) "watched" else null).joinToString(", "), Type.Label, color = Tide.Mist)
        }
        if (mark == null && episode.runtimeTicks > 0) {
            Words("Up to ${Format.size(state.choice(episode).expectedBytes(episode))}", Type.Strong)
        }
    }
}

private const val LEAST_PER_HOUR = 150
private const val MOST_PER_HOUR = 5_000

@Composable
private fun EpisodeSize(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit) {
    val episode = state.typical ?: return
    val choice = state.choice(episode)
    fun step(by: Int) = onChange { it.copy(megabytesPerHour = (state.megabytesPerHour + by).coerceIn(LEAST_PER_HOUR, MOST_PER_HOUR)) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SizeStepper(
            Format.size(choice.expectedBytes(episode)),
            if (currentWindow().isWide) Type.Hero else Type.Feature,
            Type.Section,
            { step(-100) },
            { step(100) },
        )
        val spec = choice.spec ?: return@Column
        Words("${spec.resolution.label} at ${Format.rate(spec.totalBitrate.toLong())}, ${Format.duration(episode.runtimeTicks)} each", Type.Strong)
        trade(spec, state.keep != null, state.offersHevc)?.let { Words(it, Type.Label, color = Tide.Mist) }
    }
}

/** Each picker takes a title when there is room for one above it. */
@Composable
private fun AudioPicker(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, modifier: Modifier, title: String? = null) =
    Picker(state.audioLanguages, state.audio, { languageName(it) ?: "Original language" }, { a -> onChange { it.copy(audio = a) } }, modifier, title, "Audio")

@Composable
private fun SubtitlePicker(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, modifier: Modifier, title: String? = null) = Picker(
    state.subtitleLanguages,
    state.subtitle,
    { languageName(it) ?: if (title == null) "No subtitles" else "Off" },
    { s -> onChange { it.copy(subtitle = s) } },
    modifier,
    title,
    "Subtitles",
)

@Composable
private fun KeepPicker(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, modifier: Modifier, title: String? = null) = Picker(
    keepable(state.episodes.mapNotNull { it.sourceWidth }.maxOrNull()),
    state.keep,
    { if (it == null && title == null) "Auto resolution" else resolutionLabel(it) },
    { k -> onChange { it.copy(keep = k) } },
    modifier,
    title,
    "Resolution",
)

@Composable
private fun CodecPicker(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, modifier: Modifier, title: String? = null) = Picker(
    VideoCodec.entries,
    state.codec,
    { if (title == null) it.label else codecLabel(it) },
    { c -> onChange { it.copy(codec = c) } },
    modifier,
    title,
    "Video format",
)

private fun SeasonState.space(): String? = volume?.let {
    if (fits) "${Format.size(it.freeBytes)} free on ${if (it.isCard) "microSD" else "$thisDevice storage"}" else "Not enough space"
}

@Composable
private fun Options(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, onDownload: () -> Unit, modifier: Modifier) {
    val fill = Modifier.fillMaxWidth()
    Column(modifier.background(Tide.Hull).statusBarsPadding().navigationBarsPadding()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 30.dp, end = 30.dp, top = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Words("Size per episode", Type.Panel)
            EpisodeSize(state, onChange)
            KeepPicker(state, onChange, fill, "Resolution")
            if (state.offersHevc) CodecPicker(state, onChange, fill, "Video format")
            AudioPicker(state, onChange, fill, "Audio")
            SubtitlePicker(state, onChange, fill, "Subtitles")
        }
        Column(Modifier.padding(start = 30.dp, end = 30.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row {
                val count = state.chosen.size
                Words(if (count == 1) "1 episode" else "$count episodes", Type.Row, Modifier.weight(1f))
                Words("Up to ${Format.size(state.totalBytes)}", Type.Row)
            }
            state.space()?.let { Words(it, Type.Body, color = if (state.fits) Tide.Mist else Tide.Flare) }
            ActionButton("Download", onDownload, fill, Emphasis.Main, Icons.Download, state.canDownload, Tide.MainActionHeight)
        }
    }
}

private val SeasonState.canDownload: Boolean get() = chosen.isNotEmpty() && fits && online

/** The same options in as little height as they can take. */
@Composable
private fun CompactOptions(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, onDownload: () -> Unit) {
    val margin = currentWindow().margin
    Column(
        Modifier.fillMaxWidth().background(Tide.Hull).navigationBarsPadding().padding(margin, 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EpisodeSize(state, onChange)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AudioPicker(state, onChange, Modifier.weight(1f))
            SubtitlePicker(state, onChange, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KeepPicker(state, onChange, Modifier.weight(1f))
            if (state.offersHevc) CodecPicker(state, onChange, Modifier.weight(1f))
        }
        if (!state.fits) Words("Not enough space", Type.Label, color = Tide.Flare)
        val count = state.chosen.size
        ActionButton(
            if (count == 0) "Download" else "Download $count, up to ${Format.size(state.totalBytes)}",
            onDownload,
            Modifier.fillMaxWidth(),
            Emphasis.Main,
            Icons.Download,
            state.canDownload,
            Tide.MainActionHeight,
        )
    }
}
