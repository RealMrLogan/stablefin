package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import io.github.realmrlogan.stablefin.core.TICKS_PER_SECOND
import io.github.realmrlogan.stablefin.data.DownloadMark
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.download.DownloadChoice
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.download.audioTracks
import io.github.realmrlogan.stablefin.download.defaultAudio
import io.github.realmrlogan.stablefin.download.subtitleIn
import io.github.realmrlogan.stablefin.download.subtitleTracks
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
    val volume: Volume?,
    val keepFreeBytes: Long,
    val online: Boolean,
) {
    fun choice(item: ItemEntity): DownloadChoice {
        val bytes = (megabytesPerHour * 1e6 * item.runtimeTicks / TICKS_PER_SECOND / 3600).toLong()
        val spec = Quality.forTargetSize(bytes.coerceIn(Quality.sizeRange(item.runtimeTicks, item.sourceBytes)), item.runtimeTicks, item.sourceWidth)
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
        graph.settings.settings.value.let { SeasonEdits(audio = it.audioLanguage, subtitle = it.subtitleLanguage) },
    )

    val state: StateFlow<SeasonState?> = combine(
        graph.db.items().observe(id),
        graph.db.items().episodes(id),
        marks(graph),
        edits,
        graph.online,
    ) { show, episodes, marks, edits, online ->
        show?.let { seasonState(it, episodes, marks, edits, graph.settings.settings.value, graph.volumes.pick(graph.settings.settings.value.saveToCard), online) }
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
): SeasonState {
    val seasons = all.map { it.season ?: 0 }.distinct().sorted()
    // Specials are season 0. Start with the first regular season.
    val season = edits.season ?: seasons.firstOrNull { it > 0 } ?: seasons.firstOrNull() ?: 1
    return SeasonState(
        show = show,
        seasons = seasons,
        season = season,
        episodes = all.filter { (it.season ?: 0) == season },
        marks = marks.filter { it.seriesId == show.id }.associateBy { it.itemId },
        picked = edits.picked,
        megabytesPerHour = edits.megabytesPerHour ?: rules.megabytesPerHour,
        audio = edits.audio,
        subtitle = edits.subtitle,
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
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 1000.dp) {
            Row {
                Episodes(state, onChange, onBack, onPlay, Modifier.weight(1f).fillMaxHeight())
                Options(state, onChange, onDownload, Modifier.width(420.dp).fillMaxHeight())
            }
        } else {
            Column {
                Episodes(state, onChange, onBack, onPlay, Modifier.weight(1f).fillMaxWidth())
                Options(state, onChange, onDownload, Modifier.fillMaxWidth().height(460.dp))
            }
        }
    }
}

@Composable
private fun Episodes(
    state: SeasonState,
    onChange: ((SeasonEdits) -> SeasonEdits) -> Unit,
    onBack: () -> Unit,
    onPlay: (String) -> Unit,
    modifier: Modifier,
) {
    val have = state.episodes.count { state.marks[it.id]?.state == DownloadState.Done }
    Column(modifier.statusBarsPadding().padding(32.dp, 24.dp, 32.dp, 0.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.Back, "Back", onBack)
            PosterArt(state.show.id, state.show.imageTag, "", Modifier.size(52.dp, 78.dp))
            Column(Modifier.weight(1f)) {
                Words(state.show.name, Type.Screen, maxLines = 1)
                Words(
                    "${seasonName(state.season)}, ${state.episodes.size} episodes, $have on this tablet",
                    Type.Body,
                    color = Tide.Mist,
                )
            }
            if (state.seasons.size > 1) {
                Picker(state.seasons, state.season, ::seasonName, { s -> onChange { it.copy(season = s, picked = emptySet()) } }, Modifier.width(170.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val missing = state.missing
            ActionButton("Next episode only", {
                val next = missing.firstOrNull { !it.played } ?: missing.firstOrNull()
                onChange { it.copy(picked = setOfNotNull(next?.id)) }
            }, emphasis = Emphasis.Outline, enabled = missing.isNotEmpty())
            ActionButton("All missing", { onChange { it.copy(picked = missing.mapTo(HashSet()) { e -> e.id }) } }, emphasis = Emphasis.Outline, enabled = missing.isNotEmpty())
            ActionButton("Clear", { onChange { it.copy(picked = emptySet()) } }, emphasis = Emphasis.Outline)
        }
        if (state.episodes.isEmpty()) {
            Hint("No episodes yet", if (state.online) "Loading them from your server." else "Connect to your server to see them.")
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(state.episodes, key = { it.id }) { episode ->
                EpisodeRow(state, episode, onPlay) {
                    onChange { it.copy(picked = if (episode.id in it.picked) it.picked - episode.id else it.picked + episode.id) }
                }
                Rule()
            }
        }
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
        Modifier.fillMaxWidth().height(72.dp).then(click),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
            if (mark == null) CheckSquare(episode.id in state.picked) else MarkBadge(markOf(mark.state, mark.fraction))
        }
        Words("${episode.episode ?: ""}", Type.Section, Modifier.width(28.dp), color = Tide.Mist)
        Column(Modifier.weight(1f)) {
            Words(episode.name, Type.Row, maxLines = 1)
            Words(listOfNotNull(Format.duration(episode.runtimeTicks), if (episode.played) "watched" else null).joinToString(", "), Type.Label, color = Tide.Mist)
        }
        if (mark == null && episode.runtimeTicks > 0) {
            Words("Up to ${Format.size(state.choice(episode).expectedBytes(episode))}", Type.Strong)
        }
    }
}

@Composable
private fun Options(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, onDownload: () -> Unit, modifier: Modifier) {
    Column(
        modifier.background(Tide.Hull).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(30.dp, 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Words("Size per episode", Type.Panel)
        state.typical?.let { episode ->
            val choice = state.choice(episode)
            val text = Format.size(choice.expectedBytes(episode))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Words("Up to", Type.Body, Modifier.alignByBaseline(), color = Tide.Mist)
                    Words(text.substringBefore(' '), Type.Hero, Modifier.alignByBaseline())
                    Words(text.substringAfter(' '), Type.Section, Modifier.alignByBaseline())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    fun step(by: Int) = onChange { it.copy(megabytesPerHour = (state.megabytesPerHour + by).coerceIn(150, 5_000)) }
                    IconAction(Icons.Minus, "Smaller", { step(-100) }, size = 56.dp)
                    IconAction(Icons.Plus, "Larger", { step(100) }, size = 56.dp)
                }
            }
            Words("${choice.spec?.resolution?.label}, ${Format.duration(episode.runtimeTicks)} each", Type.Strong)
        }
        Picker(state.audioLanguages, state.audio, { languageName(it) ?: "Original language" }, { a -> onChange { it.copy(audio = a) } }, Modifier.fillMaxWidth(), "Audio track")
        Picker(state.subtitleLanguages, state.subtitle, { languageName(it) ?: "Off" }, { s -> onChange { it.copy(subtitle = s) } }, Modifier.fillMaxWidth(), "Subtitles")
        Spacer(Modifier.height(4.dp))
        Row {
            val count = state.chosen.size
            Words(if (count == 1) "1 episode" else "$count episodes", Type.Row, Modifier.weight(1f))
            Words("Up to ${Format.size(state.totalBytes)}", Type.Row)
        }
        state.volume?.let {
            Words(
                if (state.fits) "${Format.size(it.freeBytes)} free on ${if (it.isCard) "microSD" else "tablet storage"}" else "Not enough space",
                Type.Body,
                color = if (state.fits) Tide.Mist else Tide.Flare,
            )
        }
        ActionButton(
            "Download",
            onDownload,
            Modifier.fillMaxWidth(),
            Emphasis.Main,
            Icons.Download,
            enabled = state.chosen.isNotEmpty() && state.fits && state.online,
            height = Tide.MainActionHeight,
        )
    }
}
