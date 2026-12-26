package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.Graph
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.download.DownloadChoice
import io.github.realmrlogan.stablefin.download.audioTracks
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
    ) { item, download, rules, online -> item?.let { DetailState(it, download, rules.usualChoice(it), online) } }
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
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(32.dp, 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.Back, "Back", onBack)
            Words("Library", Type.Body, color = Tide.Mist)
        }
        BoxWithConstraints {
            val wide = maxWidth >= 860.dp
            val art = if (wide) Modifier.size(340.dp, 510.dp) else Modifier.size(200.dp, 300.dp)
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.CenterVertically) {
                    PosterArt(item.id, item.imageTag, item.name, art, large = true)
                    About(state, onDownload, onPlay, onRemove, onResume, Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    PosterArt(item.id, item.imageTag, item.name, art, large = true)
                    About(state, onDownload, onPlay, onRemove, onResume, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun About(
    state: DetailState,
    onDownload: () -> Unit,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
    onResume: () -> Unit,
    modifier: Modifier,
) {
    val item = state.item
    val download = state.download
    Column(modifier, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Words(item.name, Type.Hero, maxLines = 3)
        Words(
            listOf(Format.yearAndLength(item.year, item.runtimeTicks), item.genres.lowercase(Locale.ROOT)).filter { it.isNotEmpty() }.joinToString(", "),
            Type.Reading,
            color = Tide.Mist,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val tall = Tide.MainActionHeight
            when (download?.state) {
                DownloadState.Done -> {
                    ActionButton(if (item.positionTicks > 0) "Resume" else "Play", onPlay, emphasis = Emphasis.Main, icon = Icons.Play, height = tall)
                    ActionButton("Change size", onDownload, enabled = state.online, height = tall)
                    ActionButton("Remove", onRemove, icon = Icons.Trash, height = tall)
                }
                null -> {
                    ActionButton("Download", onDownload, emphasis = Emphasis.Main, icon = Icons.Download, enabled = state.online, height = tall)
                    ActionButton("Stream now", onPlay, icon = Icons.Play, enabled = state.online, height = tall)
                }
                else -> {
                    if (download.state == DownloadState.Failed || download.state == DownloadState.Paused) {
                        val label = if (download.state == DownloadState.Failed) "Try again" else "Resume download"
                        ActionButton(label, onResume, emphasis = Emphasis.Main, icon = Icons.Retry, height = tall)
                    }
                    ActionButton("Cancel download", onRemove, icon = Icons.Close, height = tall)
                    ActionButton("Stream now", onPlay, icon = Icons.Play, enabled = state.online, height = tall)
                }
            }
        }
        if (download != null) DownloadLine(download)
        item.overview?.let { Words(it, Type.Reading, Modifier.widthIn(max = 640.dp), maxLines = 6) }
        if (item.sourceBytes != null) Facts(state)
    }
}

@Composable
private fun DownloadLine(download: DownloadEntity) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        MarkBadge(markOf(download.state, download.fraction), size = 24.dp)
        Words(
            when (download.state) {
                DownloadState.Done -> "${download.qualityLabel}, ${Format.size(download.bytes)} on ${Format.place(download)}"
                DownloadState.Failed -> download.error ?: "Something went wrong"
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
    val facts = listOfNotNull(
        item.sourceBytes?.let { "File on server" to Format.size(it) },
        "Video" to listOfNotNull(Format.resolution(item.sourceWidth, item.sourceHeight), Format.codec(item.sourceCodec)).joinToString(", "),
        item.sourceBitrate?.let { "Bitrate" to Format.rate(it) },
        "Audio" to languages(item.audioTracks),
        "Subtitles" to languages(item.subtitleTracks).ifEmpty { "None" },
        usual.spec?.let { "If you download" to "About ${Format.size(usual.expectedBytes(item))} at ${it.resolution.label}" },
    )
    Panel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            facts.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { (label, value) -> Fact(label, value, Modifier.weight(1f)) }
                }
            }
        }
    }
}

private fun languages(tracks: List<Track>): String = tracks.map { languageName(it.language) ?: it.label }.distinct().joinToString(", ")

fun languageName(code: String?): String? =
    code?.takeIf { it.isNotBlank() && it != "und" }?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }?.takeIf { it.isNotBlank() }
