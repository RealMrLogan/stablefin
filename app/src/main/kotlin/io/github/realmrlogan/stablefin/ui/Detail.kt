package io.github.realmrlogan.stablefin.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.core.TICKS_PER_MS
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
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
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(window.margin, window.top),
        verticalArrangement = Arrangement.spacedBy(if (window.isPhone) 16.dp else 20.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.Back, "Back", onBack)
            Words(item.seriesName?.let { "$it, ${seasonName(item.season ?: 0)}" } ?: "Library", Type.Body, color = Tide.Mist, maxLines = 1)
        }
        if (window.isPhone) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
                PosterArt(item.id, item.imageTag, item.name, Modifier.size(130.dp, 195.dp), large = true)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { Title(item, Type.Feature, Type.Body) }
            }
            WatchLine(item)
            Actions(state, actions, askToRemove)
            Rest(state)
        } else {
            val art = when {
                window.isShort -> Modifier.size(160.dp, 240.dp)
                window.isWide -> Modifier.size(340.dp, 510.dp)
                else -> Modifier.size(220.dp, 330.dp)
            }
            val roomy = window.isWide && !window.isShort
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (roomy) 40.dp else 24.dp),
                verticalAlignment = if (roomy) Alignment.CenterVertically else Alignment.Top,
            ) {
                PosterArt(item.id, item.imageTag, item.name, art, large = true)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Title(item, Type.Hero, Type.Reading)
                    WatchLine(item, Modifier.widthIn(max = 480.dp))
                    Actions(state, actions, askToRemove)
                    Rest(state)
                }
            }
        }
    }
}

@Composable
private fun Title(item: ItemEntity, title: TextStyle, detail: TextStyle) {
    Words(item.name, title, maxLines = 4)
    Words(
        listOf(item.episode?.let { "Episode $it" }.orEmpty(), Format.yearAndLength(item.year, item.runtimeTicks), item.genres.lowercase(Locale.ROOT)).filter { it.isNotEmpty() }.joinToString(", "),
        detail,
        color = Tide.Mist,
    )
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
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (item.positionTicks > 0) {
            val fraction = item.positionTicks.toFloat() / item.runtimeTicks
            ProgressBar(fraction, Modifier.semanticsLabel("${(fraction * 100).toInt()} percent watched"))
            Words("${Format.duration(left)} left. $ends", Type.Strong)
        } else {
            Words(ends, Type.Strong)
        }
    }
}

private const val CLOCK_MS = 10_000L

private data class DetailButton(val label: String, val icon: ImageVector?, val emphasis: Emphasis, val enabled: Boolean, val act: () -> Unit)

private fun buttons(state: DetailState, act: DetailActions, askToRemove: () -> Unit): List<DetailButton> {
    fun main(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) = DetailButton(label, icon, Emphasis.Main, enabled, onClick)
    fun quiet(label: String, icon: ImageVector?, enabled: Boolean = true, onClick: () -> Unit) = DetailButton(label, icon, Emphasis.Quiet, enabled, onClick)
    val started = state.item.positionTicks > 0
    val here = state.download?.state == DownloadState.Done
    val stream = main(if (started) "Resume stream" else "Stream", Icons.Play, state.online, act.play)
    val restart = if (started) listOf(quiet("Restart", Icons.Restart, here || state.online, act.restart)) else emptyList()
    val cancel = quiet("Cancel download", Icons.Close, onClick = askToRemove)
    return when (state.download?.state) {
        null -> listOf(stream) + restart + quiet("Download", Icons.Download, state.online, act.download)
        DownloadState.Done -> listOf(
            main(if (started) "Resume" else "Play", Icons.Play, onClick = act.play),
        ) + restart + listOf(
            quiet("Change quality", null, state.online, act.download),
            quiet("Remove", Icons.Trash, onClick = askToRemove),
        )
        DownloadState.Failed -> listOf(stream) + restart + listOf(quiet("Retry download", Icons.Retry, onClick = act.resumeDownload), cancel)
        DownloadState.Paused -> listOf(stream) + restart + listOf(quiet("Resume download", Icons.Retry, onClick = act.resumeDownload), cancel)
        else -> listOf(stream) + restart + cancel
    }
}

/** One below the other across a phone, side by side elsewhere. */
@Composable
private fun Actions(state: DetailState, act: DetailActions, askToRemove: () -> Unit) {
    val buttons = buttons(state, act, askToRemove)
    if (currentWindow().isPhone) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            buttons.forEach {
                val height = if (it.emphasis == Emphasis.Main) Tide.MainActionHeight else Tide.ControlHeight
                ActionButton(it.label, it.act, Modifier.fillMaxWidth(), it.emphasis, it.icon, it.enabled, height)
            }
            Toggles(state.item, act, Modifier.fillMaxWidth(), Tide.ControlHeight)
        }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            buttons.forEach { ActionButton(it.label, it.act, Modifier, it.emphasis, it.icon, it.enabled, Tide.MainActionHeight) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Toggles(state.item, act, Modifier, Tide.ControlHeight)
        }
    }
}

@Composable
private fun Toggles(item: ItemEntity, act: DetailActions, modifier: Modifier, height: Dp) {
    ToggleButton("Favorite", item.favorite, act.favorite, modifier, Icons.Heart, height)
    ToggleButton(if (item.played) "Played" else "Mark as played", item.played, act.played, modifier, Icons.Check, height)
}

@Composable
private fun Rest(state: DetailState) {
    val item = state.item
    state.download?.let { DownloadLine(it) }
    item.overview?.let { Words(it, Type.Reading, Modifier.widthIn(max = 640.dp), maxLines = if (currentWindow().isPhone) Int.MAX_VALUE else 6) }
    if (item.sourceBytes != null) Facts(state)
}

@Composable
private fun DownloadLine(download: DownloadEntity) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        MarkBadge(markOf(download.state, download.fraction), size = 24.dp)
        Words(
            when (download.state) {
                DownloadState.Done -> "${download.qualityLabel}, ${Format.size(download.bytes)} on ${Format.place(download)}"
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

@Composable
private fun Facts(state: DetailState) {
    val item = state.item
    val usual = state.usual
    val window = currentWindow()
    val facts = listOfNotNull(
        item.sourceBytes?.let { "File on server" to Format.size(it) },
        "Video" to listOfNotNull(Format.resolution(item.sourceWidth, item.sourceHeight), Format.codec(item.sourceCodec)).joinToString(", "),
        item.sourceBitrate?.let { "Bitrate" to Format.rate(it) },
        "Audio" to languages(item.audioTracks),
        "Subtitles" to languages(item.subtitleTracks).ifEmpty { "None" },
        "Default download" to (usual.spec?.let { "Up to ${Format.size(usual.expectedBytes(item))} at ${it.resolution.label}" } ?: "Original file"),
    )
    Panel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            facts.chunked(if (window.largeText) 1 else if (window.isPhone) 2 else 3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { (label, value) -> Fact(label, value, Modifier.weight(1f)) }
                    if (row.size == 1 && !window.largeText) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

private fun languages(tracks: List<Track>): String = tracks.map { languageName(it.language) ?: it.label }.distinct().joinToString(", ")

fun languageName(code: String?): String? =
    code?.takeIf { it.isNotBlank() && it != "und" }?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }?.takeIf { it.isNotBlank() }
