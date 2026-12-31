package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.data.DownloadMark
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.text.thisDevice

data class ShowActions(
    val back: () -> Unit = {},
    val season: (Int) -> Unit = {},
    val play: (String) -> Unit = {},
    val restart: (String) -> Unit = {},
    /** Opens the page of an episode. */
    val open: (String) -> Unit = {},
    /** Opens the page where episodes of a season are chosen for download. */
    val download: (Int) -> Unit = {},
)

@Composable
fun ShowScreen(model: ShowModel, onBack: () -> Unit, onPlay: (String) -> Unit, onOpen: (String) -> Unit, onDownload: (Int) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    ShowContent(state ?: return, ShowActions(onBack, model::choose, onPlay, { model.restart(it, onPlay) }, onOpen, onDownload))
}

@Composable
fun ShowContent(state: ShowState, actions: ShowActions) {
    val window = currentWindow()
    if (window.isRoomy) {
        Row(Modifier.fillMaxSize()) {
            SidePanel(actions.back, { Next(state, actions) }) {
                PosterArt(state.show.id, state.show.imageTag, state.show.name, Modifier.size(180.dp, 270.dp), large = true)
                Name(state)
            }
            LazyColumn(Modifier.weight(1f).fillMaxHeight().statusBarsPadding(), contentPadding = PaddingValues(24.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item(key = "header") { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { ListHeader(state, actions) } }
                episodes(state, actions)
            }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(window.margin, window.top), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                IconAction(Icons.Back, "Back", actions.back)
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = if (window.isPhone) Alignment.Bottom else Alignment.Top) {
                    PosterArt(state.show.id, state.show.imageTag, state.show.name, if (window.isPhone || window.isShort) Modifier.size(110.dp, 165.dp) else Modifier.size(180.dp, 270.dp), large = true)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Name(state)
                        if (!window.isPhone) Next(state, actions)
                    }
                }
                if (window.isPhone) Next(state, actions)
                ListHeader(state, actions)
            }
        }
        episodes(state, actions)
    }
}

private fun LazyListScope.episodes(state: ShowState, actions: ShowActions) {
    items(state.episodes, key = { it.id }) { EpisodeRow(state, it, actions) }
    // The last row stays clear of Android's own bar.
    item(key = "end") { Spacer(Modifier.navigationBarsPadding().height(8.dp)) }
}

@Composable
private fun Name(state: ShowState) {
    val seasons = state.seasons.count { it > 0 }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Words(state.show.name, Type.Feature, maxLines = 3)
        Words(
            listOfNotNull(state.show.year?.toString(), if (seasons == 0) null else if (seasons == 1) "1 season" else "$seasons seasons").joinToString(", "),
            Type.Body,
            color = Tide.Mist,
        )
        state.next?.let { WhereItPlays(state.isHere(it), state.online) }
    }
}

/** The episode to watch next, with the button that plays it. */
@Composable
private fun Next(state: ShowState, actions: ShowActions) {
    val next = state.next ?: return
    val started = next.positionTicks > 0 && next.runtimeTicks > 0
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        WatchedBar(
            "S${next.season ?: 0} E${next.episode ?: 0}, ${next.name}",
            if (started) "${Format.duration(next.runtimeTicks - next.positionTicks)} left" else if (next.runtimeTicks > 0) Format.duration(next.runtimeTicks) else "",
            if (started) next.positionTicks.toFloat() / next.runtimeTicks else null,
        )
        ButtonStack(
            Choice(playLabel(next.positionTicks, next.played), Icons.Play, state.plays(next)) { actions.play(next.id) },
            listOfNotNull(
                if (started) Choice("Restart", Icons.Restart, state.plays(next)) { actions.restart(next.id) } else null,
                Choice("Download", Icons.Download, state.online) { actions.download(state.season) },
            ),
        )
    }
}

/** What stands above the episodes: what the show is about or why some do not play, and the season. */
@Composable
private fun ListHeader(state: ShowState, actions: ShowActions) {
    val window = currentWindow()
    val here = state.episodes.count(state::isHere)
    if (!state.online) {
        OfflineNote("You're offline. ${offlineEpisodes(here, state.episodes.size)}", "Your progress syncs when your server is back.", Modifier.fillMaxWidth())
    } else {
        state.show.overview?.let { Words(it, Type.Body, Modifier.widthIn(max = 760.dp), maxLines = if (window.isRoomy) 3 else 4) }
    }
    Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (state.seasons.size > 1) {
            Picker(state.seasons, state.season, ::seasonName, actions.season, Modifier.width(170.dp), spoken = "Season")
        } else {
            Words(seasonName(state.season), Type.Section)
        }
        Spacer(Modifier.weight(1f))
        if (state.episodes.isNotEmpty()) Words("$here of ${state.episodes.size} on this $thisDevice", Type.Label, color = Tide.Mist, maxLines = 1)
    }
    if (state.episodes.isEmpty()) {
        val (title, detail) = if (state.online) "Loading episodes" to null else "No episodes" to "Connect to your server to load the episodes."
        Hint(title, detail)
    }
}

internal fun offlineEpisodes(here: Int, all: Int): String = when {
    here == 0 -> "These episodes need your server."
    here == all -> "Every episode of this season still plays."
    here == 1 -> "The episode on this $thisDevice still plays."
    else -> "The $here episodes on this $thisDevice still play."
}

/** Opens the page of the episode, where it can also be downloaded or marked. The button at the end plays it at once. */
@Composable
private fun EpisodeRow(state: ShowState, episode: ItemEntity, actions: ShowActions) {
    val phone = currentWindow().isPhone
    val mark = state.marks[episode.id]
    val plays = state.plays(episode)
    val isNext = episode.id == state.next?.id
    val title = "${episode.episode ?: ""}"
    Row(
        Modifier.fillMaxWidth().heightIn(min = 80.dp).clip(RoundedCornerShape(Tide.PanelRadius)).background(if (isNext) Tide.Deck else Tide.Deep)
            .clickable(onClickLabel = "Open") { actions.open(episode.id) }.padding(if (phone) 6.dp else 10.dp, 6.dp),
        horizontalArrangement = Arrangement.spacedBy(if (phone) 10.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            StillArt(episode.id, episode.imageTag, (if (phone) Modifier.size(96.dp, 54.dp) else Modifier.size(120.dp, 68.dp)).clip(RoundedCornerShape(Tide.PosterRadius)).alpha(if (plays) 1f else 0.35f))
            if (mark != null) MarkBadge(markOf(mark.state, mark.fraction), Modifier.align(Alignment.BottomEnd).padding(4.dp), size = 22.dp)
        }
        if (!phone) Words(title, Type.Section, Modifier.widthIn(min = 24.dp), color = Tide.Mist)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Words(if (phone && title.isNotEmpty()) "$title. ${episode.name}" else episode.name, Type.Row, color = if (plays) Tide.Foam else Tide.Mist, maxLines = if (phone) 2 else 1)
            Words(about(state, episode, mark), Type.Label, color = if (mark?.state == DownloadState.Failed) Tide.Flare else Tide.Mist, maxLines = 2)
            if (phone && episode.positionTicks > 0 && episode.runtimeTicks > 0) ProgressBar(episode.positionTicks.toFloat() / episode.runtimeTicks, height = 4.dp)
        }
        if (!phone && episode.positionTicks > 0 && episode.runtimeTicks > 0) ProgressBar(episode.positionTicks.toFloat() / episode.runtimeTicks, Modifier.width(110.dp))
        if (plays) {
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(Tide.ControlRadius)).clickable(role = Role.Button) { actions.play(episode.id) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Play, "Play ${episode.name}", Modifier.size(22.dp), tint = Tide.Foam) }
        }
    }
}

private fun about(state: ShowState, episode: ItemEntity, mark: DownloadMark?): String {
    val watched = when {
        episode.positionTicks > 0 -> "${Format.duration((episode.runtimeTicks - episode.positionTicks).coerceAtLeast(0))} left"
        episode.played -> "Watched"
        else -> Format.duration(episode.runtimeTicks)
    }
    val download = mark?.let(::progress) ?: "needs your server".takeIf { !state.plays(episode) }
    return listOfNotNull(watched, download).joinToString(", ")
}

internal fun progress(mark: DownloadMark): String? = when (mark.state) {
    DownloadState.Done -> null
    DownloadState.Queued -> "waiting to download"
    DownloadState.Running -> "${(mark.fraction * 100).toInt()}% downloaded"
    DownloadState.Paused -> "paused at ${(mark.fraction * 100).toInt()}%"
    DownloadState.Failed -> "download failed"
}
