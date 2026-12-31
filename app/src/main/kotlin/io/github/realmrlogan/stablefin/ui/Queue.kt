package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.realmrlogan.stablefin.data.DownloadKind
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.DownloadWithItem
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.text.Format
import java.util.Locale

data class QueueActions(
    val pause: (String) -> Unit = {},
    val resume: (String) -> Unit = {},
    val first: (String) -> Unit = {},
    val remove: (String) -> Unit = {},
    val pauseAll: () -> Unit = {},
    val resumeAll: () -> Unit = {},
    val rules: () -> Unit = {},
    val library: () -> Unit = {},
    val storage: () -> Unit = {},
)

/** Pauses the whole queue, or resumes it when nothing in it is active. */
@Composable
fun PauseAll(queue: List<DownloadWithItem>, actions: QueueActions) {
    if (queue.isEmpty()) return
    if (queue.any { it.download.state == DownloadState.Running || it.download.state == DownloadState.Queued }) {
        ActionButton("Pause all", actions.pauseAll, icon = Icons.Pause)
    } else {
        ActionButton("Resume all", actions.resumeAll, icon = Icons.Play)
    }
}

@Composable
fun Queue(state: QueueState, actions: QueueActions) {
    val margin = currentWindow().margin
    if (state.queue.isEmpty()) {
        Hint("No active downloads", "Download a video from the library.", Modifier.padding(horizontal = margin)) {
            ActionButton("Open library", actions.library, emphasis = Emphasis.Main)
        }
        return
    }
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    val ask = { id: String -> asking = id }
    state.queue.firstOrNull { it.download.itemId == asking }?.let { row ->
        ConfirmCancel(Format.title(row.item), row.download.bytes, { actions.remove(row.download.itemId) }, { asking = null })
    }
    val running = state.queue.firstOrNull { it.download.state == DownloadState.Running }
    LazyColumn(contentPadding = PaddingValues(start = margin, end = margin, bottom = 24.dp)) {
        if (running != null) item(key = "running") { Running(running, state.showTags, actions, ask) }
        items(state.queue.filter { it !== running }, key = { it.download.itemId }) { row ->
            val isNext = row === state.queue.firstOrNull { it.download.state == DownloadState.Queued }
            val problem = Format.problem(row.download)
            val turn = when {
                !isNext -> "Waiting"
                problem != null -> problem
                running == null && state.rules.wifiOnly && !state.onWifi -> "Waiting for Wi-Fi"
                else -> "Next in queue"
            }
            QueueRow(row, turn, isNext, state.showTags, actions, ask)
            Rule()
        }
        item(key = "rules") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                val rules = state.rules
                val conditions = listOfNotNull(
                    "Wi-Fi only".takeIf { rules.wifiOnly && state.hasMobileData },
                    "Only while charging".takeIf { rules.onlyWhileCharging },
                )
                if (conditions.isNotEmpty()) Words(conditions.joinToString(", "), Type.Body, color = Tide.Mist)
                Box(Modifier.heightIn(min = 48.dp).clickable(onClick = actions.rules), contentAlignment = Alignment.Center) {
                    Words("Download settings", Type.Strong.copy(textDecoration = TextDecoration.Underline))
                }
            }
        }
    }
}

@Composable
private fun RowArt(row: DownloadWithItem, tags: Map<String, String?>, modifier: Modifier) {
    val item = row.item
    val series = item.seriesId
    if (item.type == ItemType.Episode && series != null) {
        PosterArt(series, tags[series], "", modifier)
    } else {
        PosterArt(item.id, item.imageTag, "", modifier)
    }
}

@Composable
private fun Running(row: DownloadWithItem, tags: Map<String, String?>, actions: QueueActions, onCancel: (String) -> Unit) {
    val download = row.download
    val title = Format.title(row.item)
    val phone = currentWindow().isPhone
    val audio = if (download.kind == DownloadKind.Converted) download.audioLabel?.substringBefore(" - ") else null
    val about = listOfNotNull(
        Format.quality(download).replaceFirstChar(Char::uppercase),
        audio?.let { "$it audio" },
        if (phone) null else "saving to ${Format.place(download)}",
    ).joinToString(", ")
    if (phone) {
        Panel(Modifier.fillMaxWidth().padding(bottom = 4.dp), PaddingValues(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RowArt(row, tags, Modifier.size(50.dp, 75.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Words(title, Type.Section, maxLines = 2)
                        Words(about, Type.Label, color = Tide.Mist, maxLines = 2)
                    }
                    IconAction(Icons.Pause, "Pause $title", { actions.pause(download.itemId) })
                    IconAction(Icons.Close, "Cancel $title", { onCancel(download.itemId) })
                }
                ProgressBar(download.fraction, height = 12.dp)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Words("${Format.size(download.bytes)} downloaded, ${Format.expected(download)}", Type.Strong)
                    Words(pace(row), Type.Label, color = Tide.Mist)
                    download.slowReason?.let { Words(it, Type.Label, color = Tide.Mist) }
                }
            }
        }
        return
    }
    Panel(Modifier.fillMaxWidth().padding(bottom = 8.dp), PaddingValues(20.dp, 18.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            RowArt(row, tags, Modifier.size(98.dp, 147.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Words(title, Type.Panel, maxLines = 1)
                        Words(about, Type.Body, color = Tide.Mist, maxLines = 1)
                    }
                    IconAction(Icons.Pause, "Pause $title", { actions.pause(download.itemId) })
                    IconAction(Icons.Close, "Cancel $title", { onCancel(download.itemId) })
                }
                ProgressBar(download.fraction, height = 12.dp)
                Row {
                    Words("${Format.size(download.bytes)} downloaded, ${Format.expected(download)}", Type.Button, Modifier.weight(1f))
                    Words(pace(row), Type.Body, color = Tide.Mist)
                }
                download.slowReason?.let { Words(it, Type.Body, color = Tide.Mist) }
            }
        }
    }
}

private fun pace(row: DownloadWithItem): String {
    val left = row.download.remainingMs?.let(Format::remaining)
    val speed = row.download.speed?.let { "Current speed: %.1fx.".format(Locale.ROOT, it) }
    return listOfNotNull(left?.let { "$it." }, speed).joinToString(" ").ifEmpty { "Waiting for the server." }
}

@Composable
private fun QueueRow(row: DownloadWithItem, turn: String, isNext: Boolean, tags: Map<String, String?>, actions: QueueActions, onCancel: (String) -> Unit) {
    val download = row.download
    val title = Format.title(row.item)
    val size = "${Format.expected(download)}${if (download.kind == DownloadKind.Converted) " at ${download.qualityLabel}" else ""}"
    val phone = currentWindow().isPhone
    val lines = if (phone) 2 else 1
    Row(Modifier.heightIn(min = 88.dp).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(if (phone) 10.dp else 18.dp), verticalAlignment = Alignment.CenterVertically) {
        RowArt(row, tags, Modifier.size(44.dp, 66.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Words(title, Type.Row, maxLines = lines)
            when (download.state) {
                DownloadState.Failed -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    MarkBadge(Mark.Problem, size = 22.dp)
                    Words("${Format.problem(download) ?: "Download failed"}. ${size.replaceFirstChar(Char::uppercase)}", Type.Body, color = Tide.Flare, maxLines = lines + 1)
                }
                DownloadState.Paused -> Words("Paused. ${Format.size(download.bytes)} downloaded, $size", Type.Body, color = Tide.Mist, maxLines = lines)
                else -> Words("$turn. ${size.replaceFirstChar(Char::uppercase)}", Type.Body, color = Tide.Mist, maxLines = lines)
            }
        }
        when (download.state) {
            DownloadState.Failed -> if (phone) {
                IconAction(Icons.Retry, "Try $title again", { actions.resume(download.itemId) })
            } else {
                ActionButton("Try again", { actions.resume(download.itemId) }, icon = Icons.Retry)
            }
            DownloadState.Paused -> if (phone) {
                IconAction(Icons.Play, "Resume $title", { actions.resume(download.itemId) })
            } else {
                ActionButton("Resume", { actions.resume(download.itemId) })
            }
            else -> if (!isNext) IconAction(Icons.Up, "Download $title next", { actions.first(download.itemId) })
        }
        IconAction(Icons.Close, "Cancel $title", { onCancel(download.itemId) })
    }
}
