package io.github.realmrlogan.stablefin.ui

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.Graph
import io.github.realmrlogan.stablefin.core.VideoCodec
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.download.DeviceDecoders
import io.github.realmrlogan.stablefin.download.DownloadChoice
import io.github.realmrlogan.stablefin.download.audioTracks
import io.github.realmrlogan.stablefin.download.label
import io.github.realmrlogan.stablefin.download.subtitleTracks
import io.github.realmrlogan.stablefin.download.usualChoice
import java.util.Locale
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DetailState(val item: ItemEntity, val download: DownloadEntity?, val usual: DownloadChoice, val online: Boolean)

class DetailModel(private val graph: Graph, private val id: String) : ViewModel() {
    val state: StateFlow<DetailState?> = combine(
        graph.db.items().observe(id),
        graph.db.downloads().observe(id),
        graph.settings.settings,
        graph.online,
    ) { item, download, rules, online -> item?.let { DetailState(it, download, rules.usualChoice(it, DeviceDecoders), online) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch { graph.tryOnline { graph.library.refreshItem(id) } }
    }

    fun remove() {
        graph.scope.launch { graph.downloads.remove(listOf(id)) }
    }

    fun resume() {
        graph.scope.launch { graph.downloads.resume(id) }
    }
}

@Composable
fun DetailScreen(model: DetailModel, onBack: () -> Unit, onDownload: () -> Unit, onPlay: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    state?.let { DetailContent(it, onBack, onDownload, onPlay, model::remove, model::resume) }
}

@Composable
fun DetailContent(
    state: DetailState,
    onBack: () -> Unit,
    onDownload: () -> Unit,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
    onResume: () -> Unit,
) {
    val item = state.item
    val window = currentWindow()
    val actions = DetailActions(onDownload, onPlay, onRemove, onResume)
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(window.margin, window.top),
        verticalArrangement = Arrangement.spacedBy(if (window.isPhone) 16.dp else 20.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.Back, "Back", onBack)
            Words("Library", Type.Body, color = Tide.Mist)
        }
        if (window.isPhone) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
                PosterArt(item.id, item.imageTag, item.name, Modifier.size(130.dp, 195.dp), large = true)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { Title(item, Type.Feature, Type.Body) }
            }
            Actions(state, actions)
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
                    Actions(state, actions)
                    Rest(state)
                }
            }
        }
    }
}

private class DetailActions(val download: () -> Unit, val play: () -> Unit, val remove: () -> Unit, val resume: () -> Unit)

@Composable
private fun Title(item: ItemEntity, title: TextStyle, detail: TextStyle) {
    Words(item.name, title, maxLines = 4)
    Words(
        listOf(Format.yearAndLength(item.year, item.runtimeTicks), item.genres.lowercase(Locale.ROOT)).filter { it.isNotEmpty() }.joinToString(", "),
        detail,
        color = Tide.Mist,
    )
}

private data class DetailButton(val label: String, val icon: ImageVector?, val emphasis: Emphasis, val enabled: Boolean, val act: () -> Unit)

private fun buttons(state: DetailState, act: DetailActions): List<DetailButton> {
    fun main(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) = DetailButton(label, icon, Emphasis.Main, enabled, onClick)
    fun quiet(label: String, icon: ImageVector?, enabled: Boolean = true, onClick: () -> Unit) = DetailButton(label, icon, Emphasis.Quiet, enabled, onClick)
    val stream = quiet("Stream", Icons.Play, state.online, act.play)
    val cancel = quiet("Cancel download", Icons.Close, onClick = act.remove)
    return when (state.download?.state) {
        null -> listOf(main("Download", Icons.Download, state.online, act.download), stream)
        DownloadState.Done -> listOf(
            main(if (state.item.positionTicks > 0) "Resume" else "Play", Icons.Play, onClick = act.play),
            quiet("Change quality", null, state.online, act.download),
            quiet("Remove", Icons.Trash, onClick = act.remove),
        )
        DownloadState.Failed -> listOf(main("Try again", Icons.Retry, onClick = act.resume), cancel, stream)
        DownloadState.Paused -> listOf(main("Resume download", Icons.Retry, onClick = act.resume), cancel, stream)
        else -> listOf(cancel, stream)
    }
}

/** One below the other across a phone, side by side elsewhere. */
@Composable
private fun Actions(state: DetailState, act: DetailActions) {
    val buttons = buttons(state, act)
    if (currentWindow().isPhone) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            buttons.forEach {
                val height = if (it.emphasis == Emphasis.Main) Tide.MainActionHeight else Tide.ControlHeight
                ActionButton(it.label, it.act, Modifier.fillMaxWidth(), it.emphasis, it.icon, it.enabled, height)
            }
        }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            buttons.forEach { ActionButton(it.label, it.act, Modifier, it.emphasis, it.icon, it.enabled, Tide.MainActionHeight) }
        }
    }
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
                DownloadState.Done -> "${download.qualityLabel}, ${Format.size(download.bytes)} on ${Format.place(download)}" +
                    if (download.codec == VideoCodec.HEVC && download.madeCodec == VideoCodec.H264) ". The server used H.264 instead of HEVC." else ""
                DownloadState.Failed -> download.error ?: "Download failed"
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
        "Default download" to (usual.spec?.let { "Up to ${Format.size(usual.expectedBytes(item))} at ${it.label}" } ?: "Original file"),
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
