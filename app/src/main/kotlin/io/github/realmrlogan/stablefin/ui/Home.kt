package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.Graph
import io.github.realmrlogan.stablefin.data.DownloadWithItem
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.download.thisDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

data class Resumable(
    val id: String,
    val artId: String,
    val title: String,
    val detail: String,
    val tag: String?,
    val place: String,
    val fraction: Float,
    val left: String,
)

data class HomeState(
    val online: Boolean,
    val resumable: List<Resumable>,
    val cells: List<PosterCell>,
    val usedBytes: Long,
)

class HomeModel(graph: Graph) : ViewModel() {
    /** Null until the database has answered, so an empty state never flashes. */
    val state: StateFlow<HomeState?> = combine(
        graph.db.downloads().finished(),
        graph.db.items().posters(ItemType.Series),
        graph.online,
    ) { downloads, shows, online -> homeState(downloads, shows.associateBy({ it.id }, { it.imageTag }), online) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

internal fun homeState(downloads: List<DownloadWithItem>, showTags: Map<String, String?>, online: Boolean): HomeState {
    val resumable = downloads.filter { it.item.positionTicks > 0 && !it.item.played }
        .sortedByDescending { it.item.lastPlayedAt }
        .take(3)
        .map { (download, item) ->
            val episode = item.type == ItemType.Episode
            Resumable(
                id = item.id,
                artId = if (episode) item.seriesId ?: item.id else item.id,
                title = if (episode) item.seriesName ?: item.name else item.name,
                detail = if (episode) "${Format.episodeCode(item)}, ${item.name}" else Format.yearAndLength(item.year, item.runtimeTicks),
                tag = if (episode) showTags[item.seriesId] ?: item.imageTag else item.imageTag,
                place = "${download.qualityLabel}, ${Format.size(download.bytes)} on ${Format.place(download)}",
                fraction = if (item.runtimeTicks > 0) item.positionTicks.toFloat() / item.runtimeTicks else 0f,
                left = Format.timeLeft(item),
            )
        }
    val movies = downloads.filter { it.item.type == ItemType.Movie }.map { (_, item) ->
        PosterCell(item.id, item.name, Format.duration(item.runtimeTicks), item.imageTag, mark = Mark.OnTablet)
    }
    val shows = downloads.filter { it.item.type == ItemType.Episode && it.item.seriesId != null }.groupBy { it.item.seriesId!! }
        .map { (id, episodes) ->
            PosterCell(
                id,
                episodes.first().item.seriesName.orEmpty(),
                if (episodes.size == 1) "1 episode" else "${episodes.size} episodes",
                showTags[id],
                isShow = true,
                mark = Mark.PartOfShow(episodes.size, null),
            )
        }
    return HomeState(online, resumable, (movies + shows).sortedBy { it.title.lowercase() }, downloads.sumOf { it.download.bytes })
}

@Composable
fun HomeScreen(model: HomeModel, onOpen: (PosterCell) -> Unit, onPlay: (String) -> Unit, onStorage: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    state?.let { HomeContent(it, onOpen, onPlay, onStorage) }
}

@Composable
fun HomeContent(state: HomeState, onOpen: (PosterCell) -> Unit, onPlay: (String) -> Unit, onStorage: () -> Unit) {
    val window = currentWindow()
    PosterGrid(state.cells, onOpen, Modifier.statusBarsPadding(), PaddingValues(horizontal = window.margin, vertical = window.top)) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            PageHeader("Ready to watch") {
                if (!state.online) OfflinePill(if (window.isPhone) "No connection" else "No connection. Watch progress syncs later.")
            }
            if (state.resumable.isNotEmpty()) ResumeRow(state.resumable, onPlay)
            if (state.cells.isEmpty()) {
                Hint(
                    "Nothing on this $thisDevice yet",
                    "Pick something in the library and choose how big the file may be. It will be here when you have no connection.",
                )
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Words("On this $thisDevice", Type.Section, Modifier.weight(1f))
                    Row(
                        Modifier.height(48.dp).clickable(onClickLabel = "Manage storage", onClick = onStorage),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Words("${Format.size(state.usedBytes)} used", Type.Strong.copy(textDecoration = TextDecoration.Underline))
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflinePill(text: String) {
    Row(
        Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(18.dp)).background(Tide.Deck).padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Offline, null, Modifier.size(18.dp), tint = Tide.Foam)
        Words(text, Type.Label, maxLines = 1)
    }
}

@Composable
private fun ResumeRow(items: List<Resumable>, onPlay: (String) -> Unit) {
    val window = currentWindow()
    if (window.isPhone || window.largeText) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FeaturedOnPhone(items.first(), onPlay)
            items.drop(1).forEach { Compact(it, onPlay, Modifier.fillMaxWidth()) }
        }
        return
    }
    BoxWithConstraints {
        val wide = maxWidth >= 900.dp
        val rest = items.drop(1)
        if (wide) {
            Row(Modifier.height(250.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Featured(items.first(), onPlay, Modifier.weight(1f))
                if (rest.isNotEmpty()) {
                    Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        rest.forEach { Compact(it, onPlay, Modifier.fillMaxWidth().weight(1f)) }
                        if (rest.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Featured(items.first(), onPlay, Modifier.height(250.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    rest.forEach { Compact(it, onPlay, Modifier.weight(1f).height(118.dp)) }
                }
            }
        }
    }
}

@Composable
private fun Featured(item: Resumable, onPlay: (String) -> Unit, modifier: Modifier) {
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(Tide.PanelRadius)).background(Tide.Hull)) {
        PosterArt(item.artId, item.tag, item.title, Modifier.width(167.dp).fillMaxHeight(), large = true)
        Column(Modifier.weight(1f).fillMaxHeight().padding(24.dp, 22.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Words(item.title, Type.Feature, maxLines = 2)
                Words(item.detail, Type.Body, color = Tide.Mist, maxLines = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    MarkBadge(Mark.OnTablet, size = 24.dp)
                    Words(item.place, Type.Label, maxLines = 1)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ProgressBar(item.fraction)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    ActionButton("Resume", { onPlay(item.id) }, emphasis = Emphasis.Main, icon = Icons.Play)
                    Words(item.left, Type.Body, color = Tide.Mist, maxLines = 1)
                }
            }
        }
    }
}

/** The picture and the words side by side, with a button as wide as the panel. */
@Composable
private fun FeaturedOnPhone(item: Resumable, onPlay: (String) -> Unit) {
    Panel(Modifier.fillMaxWidth(), PaddingValues(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                PosterArt(item.artId, item.tag, item.title, Modifier.size(100.dp, 150.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Words(item.title, Type.Panel, maxLines = 2)
                    Words(item.detail, Type.Label, color = Tide.Mist, maxLines = 2)
                    Words(item.place, Type.Label, maxLines = 2)
                    Words(item.left, Type.Label, color = Tide.Mist, maxLines = 1)
                }
            }
            ProgressBar(item.fraction)
            ActionButton("Resume", { onPlay(item.id) }, Modifier.fillMaxWidth(), Emphasis.Main, Icons.Play)
        }
    }
}

@Composable
private fun Compact(item: Resumable, onPlay: (String) -> Unit, modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(Tide.PanelRadius)).background(Tide.Hull)
            .clickable(onClickLabel = "Resume") { onPlay(item.id) }.padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PosterArt(item.artId, item.tag, item.title, Modifier.size(62.dp, 93.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Words(item.title, Type.Row, maxLines = 1)
            Words(item.detail, Type.Label, color = Tide.Mist, maxLines = 1)
            ProgressBar(item.fraction)
            Words(item.left, Type.Small, color = Tide.Mist, maxLines = 1)
        }
    }
}
