package io.github.realmrlogan.stablefin.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.core.TICKS_PER_MS
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.download.audioTracks
import io.github.realmrlogan.stablefin.download.subtitleTracks
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.text.thisDevice
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun DetailScreen(model: DetailModel, onBack: () -> Unit, onDownload: () -> Unit, onPlay: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val actions = DetailActions(onDownload, onPlay, { model.restart(onPlay) }, model::remove, model::resume, model::setFavorite, model::setPlayed)
    state?.let { DetailContent(it, onBack, actions) }
}

class DetailActions(
    val download: () -> Unit = {},
    val play: () -> Unit = {},
    val restart: () -> Unit = {},
    val remove: () -> Unit = {},
    val resumeDownload: () -> Unit = {},
    val favorite: (Boolean) -> Unit = {},
    val played: (Boolean) -> Unit = {},
)

@Composable
fun DetailContent(state: DetailState, onBack: () -> Unit, actions: DetailActions) {
    val item = state.item
    val window = currentWindow()
    var asking by rememberSaveable { mutableStateOf(false) }
    val askToRemove = { asking = true }
    val download = state.download
    if (asking && download != null) {
        val dismiss = { asking = false }
        if (download.state == DownloadState.Done) {
            Confirm("Remove this download?", "${item.name} (${Format.size(download.bytes)}) will be deleted from this $thisDevice.", "Remove", actions.remove, dismiss)
        } else {
            ConfirmCancel(item.name, download.bytes, actions.remove, dismiss)
        }
    }
    if (window.isRoomy) {
        Row(Modifier.fillMaxSize()) {
            SidePanel(onBack, {
                WatchLine(item)
                Actions(state, actions, askToRemove)
            }) {
                Poster(state, Modifier.size(180.dp, 270.dp))
                Title(state)
                Status(state)
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(32.dp, 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                WidePicture(state, Modifier.fillMaxWidth().height(330.dp))
                Rest(state, actions)
            }
        }
        return
    }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(window.margin, window.top),
        verticalArrangement = Arrangement.spacedBy(if (window.isPhone) 16.dp else 20.dp),
    ) {
        IconAction(Icons.Back, "Back", onBack)
        if (window.isPhone) {
            WidePicture(state, Modifier.fillMaxWidth().aspectRatio(16f / 9))
            Title(state)
            Status(state)
            WatchLine(item)
            Actions(state, actions, askToRemove)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Poster(state, if (window.isShort) Modifier.size(160.dp, 240.dp) else Modifier.size(220.dp, 330.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Title(state)
                    Status(state)
                    WatchLine(item)
                    Actions(state, actions, askToRemove)
                }
            }
        }
        Rest(state, actions)
    }
}

/** An episode has a wide still of its own, and stands under the poster of its show. */
@Composable
private fun Poster(state: DetailState, modifier: Modifier) {
    val item = state.show ?: state.item
    PosterArt(item.id, item.imageTag, item.name, modifier, large = true)
}

@Composable
private fun WidePicture(state: DetailState, modifier: Modifier) {
    val item = state.item
    val shape = modifier.clip(RoundedCornerShape(Tide.PanelRadius))
    if (item.type == ItemType.Episode) StillArt(item.id, item.imageTag, shape, large = true) else WideArt(Art(item.id, item.backdropTag, item.imageTag), shape, large = true)
}

@Composable
private fun Title(state: DetailState) {
    val item = state.item
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Words(item.name, Type.Feature, maxLines = 4)
        if (item.type == ItemType.Episode) Words("${item.seriesName.orEmpty()}, S${item.season ?: 0} E${item.episode ?: 0}", Type.Body, color = Tide.Mist, maxLines = 2)
        Words(Format.yearAndLength(item.year, item.runtimeTicks), Type.Body, color = Tide.Mist)
    }
}

/** Where the video plays from, or how its download is going. */
@Composable
private fun Status(state: DetailState) {
    val download = state.download
    val here = download?.state == DownloadState.Done
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (download != null && !here) DownloadLine(download) else WhereItPlays(here, state.online)
        if (!here && !state.online) OfflineNote("You're offline", "This plays when your server is back.")
    }
}

/** How far the video has been watched, and when it would end if it played now. */
@Composable
private fun WatchLine(item: ItemEntity, modifier: Modifier = Modifier) {
    if (item.runtimeTicks <= 0) return
    val context = LocalContext.current
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(CLOCK_MS)
            value = System.currentTimeMillis()
        }
    }
    val left = (item.runtimeTicks - item.positionTicks).coerceAtLeast(0)
    val ends = "Ends at ${DateFormat.getTimeFormat(context).format(Date(now + left / TICKS_PER_MS))}"
    when {
        item.positionTicks > 0 -> WatchedBar("${Format.duration(left)} left", ends, item.positionTicks.toFloat() / item.runtimeTicks)
        item.played -> WatchedBar("Watched", "", 1f)
        else -> WatchedBar(ends, "", null)
    }
}

private const val CLOCK_MS = 10_000L

@Composable
private fun Actions(state: DetailState, act: DetailActions, askToRemove: () -> Unit) {
    val item = state.item
    val here = state.download?.state == DownloadState.Done
    val plays = here || state.online
    val cancel = Choice("Cancel download", Icons.Close, act = askToRemove)
    val others = when (state.download?.state) {
        null -> listOf(Choice("Download", Icons.Download, state.online, act.download))
        DownloadState.Done -> listOf(Choice("Remove", Icons.Trash, act = askToRemove), Choice("Change quality", null, state.online, act.download))
        DownloadState.Failed -> listOf(Choice("Try again", Icons.Retry, act = act.resumeDownload), cancel)
        DownloadState.Paused -> listOf(Choice("Resume download", Icons.Retry, act = act.resumeDownload), cancel)
        else -> listOf(cancel)
    }
    val restart = if (item.positionTicks > 0) listOf(Choice("Restart", Icons.Restart, plays, act.restart)) else emptyList()
    ButtonStack(Choice(playLabel(item.positionTicks, item.played), Icons.Play, plays, act.play), restart + others)
}

@Composable
private fun Rest(state: DetailState, act: DetailActions) {
    val item = state.item
    item.overview?.let { Words(it, Type.Reading, Modifier.widthIn(max = 760.dp)) }
    Facts(state)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToggleButton("Favorite", item.favorite, act.favorite, icon = Icons.Heart)
        ToggleButton(if (item.played) "Watched" else "Mark as watched", item.played, act.played, icon = Icons.Check)
    }
}

@Composable
private fun DownloadLine(download: DownloadEntity) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        MarkBadge(markOf(download.state, download.fraction), size = 24.dp)
        Words(
            when (download.state) {
                DownloadState.Done -> saved(download)
                DownloadState.Failed -> Format.problem(download) ?: "Download failed"
                DownloadState.Paused -> "Paused at ${(download.fraction * 100).toInt()}%"
                DownloadState.Queued -> "Waiting to download, ${Format.expected(download)}"
                DownloadState.Running -> "${(download.fraction * 100).toInt()}% downloaded, ${Format.expected(download)}"
            },
            Type.Body,
            color = if (download.state == DownloadState.Failed) Tide.Flare else Tide.Foam,
        )
    }
}

private fun saved(download: DownloadEntity) = "${download.qualityLabel}, ${Format.size(download.bytes)} on ${Format.place(download)}"

@Composable
private fun Facts(state: DetailState) {
    val item = state.item
    val usual = state.usual
    val window = currentWindow()
    val video = listOfNotNull(Format.resolution(item.sourceWidth, item.sourceHeight), Format.codec(item.sourceCodec), item.sourceBitrate?.let(Format::rate))
    val download = state.download?.takeIf { it.state == DownloadState.Done }
    // Only the genres are known before the details have been loaded.
    val known = item.sourceBytes != null
    val facts = listOfNotNull(
        item.genres.takeIf { it.isNotEmpty() }?.let { "Genre" to it },
        "Audio" to languages(item.audioTracks),
        "Subtitles" to languages(item.subtitleTracks).ifEmpty { if (known) "None" else "" },
        "Video" to video.joinToString(", "),
        item.sourceBytes?.let { "File on server" to Format.size(it) },
        when {
            download != null -> "Download" to saved(download)
            known -> "If you download" to (usual.spec?.let { "Up to ${Format.size(usual.expectedBytes(item))} at ${it.resolution.label}" } ?: "Original file")
            else -> null
        },
    ).filter { it.second.isNotEmpty() }
    if (facts.isEmpty()) return
    Panel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            facts.chunked(if (window.largeText) 1 else if (window.isPhone) 2 else 3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { (label, value) -> Fact(label, value, Modifier.weight(1f)) }
                    if (!window.largeText) repeat((if (window.isPhone) 2 else 3) - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private fun languages(tracks: List<Track>): String = tracks.map { languageName(it.language) ?: it.label }.distinct().joinToString(", ")

fun languageName(code: String?): String? =
    code?.takeIf { it.isNotBlank() && it != "und" }?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }?.takeIf { it.isNotBlank() }
