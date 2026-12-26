package io.github.realmrlogan.stablefin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.Graph
import io.github.realmrlogan.stablefin.data.DownloadKind
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.DownloadWithItem
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.download.thisDevice
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DownloadsState(
    val queue: List<DownloadWithItem>,
    val finished: List<DownloadWithItem>,
    val showTags: Map<String, String?>,
    val volumes: List<Volume>,
    val rules: Settings,
    val onWifi: Boolean = true,
    val hasMobileData: Boolean = true,
)

class DownloadsModel(private val graph: Graph) : ViewModel() {
    val state: StateFlow<DownloadsState?> = combine(
        graph.db.downloads().queue(),
        graph.db.downloads().finished(),
        graph.db.items().posters(ItemType.Series),
        graph.settings.settings,
        graph.onWifi,
    ) { queue, finished, shows, rules, onWifi ->
        DownloadsState(queue, finished, shows.associateBy({ it.id }, { it.imageTag }), graph.volumes.all(), rules, onWifi, graph.hasMobileData)
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun act(block: suspend () -> Unit) {
        graph.scope.launch { block() }
    }

    fun pause(id: String) = act { graph.downloads.pause(id) }

    fun resume(id: String) = act { graph.downloads.resume(id) }

    fun first(id: String) = act { graph.downloads.moveToFront(id) }

    fun remove(ids: List<String>) = act { graph.downloads.remove(ids) }

    fun pauseAll() = act { graph.downloads.pauseAll() }

    fun resumeAll() = act { graph.downloads.resumeAll() }
}

data class QueueActions(
    val pause: (String) -> Unit = {},
    val resume: (String) -> Unit = {},
    val first: (String) -> Unit = {},
    val remove: (List<String>) -> Unit = {},
    val pauseAll: () -> Unit = {},
    val resumeAll: () -> Unit = {},
    val rules: () -> Unit = {},
    val library: () -> Unit = {},
)

enum class DownloadsSection { Queue, Downloaded }

@Composable
fun DownloadsScreen(model: DownloadsModel, initialSection: DownloadsSection, onRules: () -> Unit, onLibrary: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val actions = remember(model) {
        QueueActions(model::pause, model::resume, model::first, model::remove, model::pauseAll, model::resumeAll, onRules, onLibrary)
    }
    var section by rememberSaveable { mutableStateOf(initialSection) }
    state?.let { DownloadsContent(it, section, { section = it }, actions) }
}

@Composable
fun DownloadsContent(state: DownloadsState, section: DownloadsSection, onSection: (DownloadsSection) -> Unit, actions: QueueActions) {
    val window = currentWindow()
    var largestFirst by rememberSaveable { mutableStateOf(true) }
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = window.top), verticalArrangement = Arrangement.spacedBy(if (window.isPhone) 10.dp else 14.dp)) {
        PageHeader("Downloads", Modifier.padding(horizontal = window.margin), beside = {
            val width = if (window.isPhone) Modifier.fillMaxWidth() else Modifier
            Segments(DownloadsSection.entries.map { it.name }, section.ordinal, { onSection(DownloadsSection.entries[it]) }, width, stretch = window.isPhone)
        }) {
            if (section == DownloadsSection.Queue && state.queue.isNotEmpty()) {
                val active = state.queue.any { it.download.state == DownloadState.Running || it.download.state == DownloadState.Queued }
                if (active) {
                    ActionButton("Pause all", actions.pauseAll, icon = Icons.Pause)
                } else {
                    ActionButton("Resume all", actions.resumeAll, icon = Icons.Play)
                }
            } else if (section == DownloadsSection.Downloaded && state.finished.isNotEmpty()) {
                ActionButton(if (largestFirst) "Sort: size" else "Sort: title", { largestFirst = !largestFirst })
            }
        }
        if (section == DownloadsSection.Queue) Queue(state, actions) else Storage(state, largestFirst, actions, Modifier.weight(1f))
    }
}

// region Queue

@Composable
private fun Queue(state: DownloadsState, actions: QueueActions) {
    val margin = currentWindow().margin
    if (state.queue.isEmpty()) {
        Hint("No active downloads", "Download a video from the library.", Modifier.padding(horizontal = margin)) {
            ActionButton("Open library", actions.library, emphasis = Emphasis.Main)
        }
        return
    }
    val running = state.queue.firstOrNull { it.download.state == DownloadState.Running }
    LazyColumn(contentPadding = PaddingValues(start = margin, end = margin, bottom = 24.dp)) {
        if (running != null) item(key = "running") { Running(running, state.showTags, actions) }
        items(state.queue.filter { it !== running }, key = { it.download.itemId }) { row ->
            val isNext = row === state.queue.firstOrNull { it.download.state == DownloadState.Queued }
            val turn = when {
                !isNext -> "Waiting"
                row.download.error != null -> row.download.error
                running == null && state.rules.wifiOnly && !state.onWifi -> "Waiting for Wi-Fi"
                else -> "Next in queue"
            }
            QueueRow(row, turn, isNext, state.showTags, actions)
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
private fun Running(row: DownloadWithItem, tags: Map<String, String?>, actions: QueueActions) {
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
                    IconAction(Icons.Close, "Cancel $title", { actions.remove(listOf(download.itemId)) })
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
                    IconAction(Icons.Close, "Cancel $title", { actions.remove(listOf(download.itemId)) })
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
private fun QueueRow(row: DownloadWithItem, turn: String, isNext: Boolean, tags: Map<String, String?>, actions: QueueActions) {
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
                    Words("${download.error ?: "Download failed"}. ${size.replaceFirstChar(Char::uppercase)}", Type.Body, color = Tide.Flare, maxLines = lines + 1)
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
        IconAction(Icons.Close, "Cancel $title", { actions.remove(listOf(download.itemId)) })
    }
}

// endregion

// region Storage

private data class StoredGroup(val ids: List<String>, val title: String, val watched: String, val isWatched: Boolean, val quality: String, val place: String, val bytes: Long)

private fun grouped(rows: List<DownloadWithItem>): List<StoredGroup> = rows
    .groupBy { if (it.item.type == ItemType.Episode) it.item.seriesId ?: it.item.id else it.item.id }
    .map { (_, group) ->
        val first = group.first()
        val watched = group.count { it.item.played }
        val episode = first.item.type == ItemType.Episode
        StoredGroup(
            ids = group.map { it.item.id },
            title = when {
                !episode -> first.item.name
                group.size == 1 -> Format.title(first.item)
                else -> "${first.item.seriesName}, ${group.size} episodes"
            },
            watched = when {
                group.size > 1 -> if (watched == 0) "Not started" else "$watched watched"
                first.item.played -> "Watched"
                first.item.positionTicks > 0 -> Format.timeLeft(first.item)
                else -> "Not started"
            },
            isWatched = watched == group.size,
            quality = group.map { it.download.qualityLabel }.distinct().singleOrNull() ?: "Mixed",
            place = group.map { if (it.download.onCard) "microSD" else thisDevice.replaceFirstChar(Char::uppercase) }.distinct().singleOrNull() ?: "$thisDevice and microSD".replaceFirstChar(Char::uppercase),
            bytes = group.sumOf { it.download.bytes },
        )
    }

@Composable
private fun Storage(state: DownloadsState, largestFirst: Boolean, actions: QueueActions, modifier: Modifier) {
    val groups = remember(state.finished, largestFirst) {
        grouped(state.finished).let { all -> if (largestFirst) all.sortedByDescending { it.bytes } else all.sortedBy { it.title.lowercase(Locale.ROOT) } }
    }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    val window = currentWindow()
    val margin = window.margin
    // On a phone the buttons for the selection take the place of the navigation. Back clears the selection.
    val hideNavigation = LocalHideNavigation.current
    DisposableEffect(window.isPhone && picked.isNotEmpty()) {
        hideNavigation.value = window.isPhone && picked.isNotEmpty()
        onDispose { hideNavigation.value = false }
    }
    BackHandler(picked.isNotEmpty()) { picked = emptySet() }
    val list = rememberLazyListState()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LazyColumn(Modifier.weight(1f), list, PaddingValues(start = margin, end = margin, bottom = 12.dp)) {
            item(key = "volumes") {
                Volumes(state)
                if (groups.isEmpty()) Hint("No downloads", "Completed downloads appear here.")
            }
            items(groups, key = { it.ids.first() }) { group ->
                val on = picked.containsAll(group.ids)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Checkbox) { checked ->
                        picked = if (checked) picked + group.ids else picked - group.ids.toSet()
                    },
                    horizontalArrangement = Arrangement.spacedBy(if (window.isPhone) 6.dp else 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) { CheckSquare(on) }
                    if (window.isPhone || window.largeText) {
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            Words(group.title, Type.Row, maxLines = 1)
                            val place = if (state.volumes.size > 1) ", ${group.place}" else ""
                            Words("${group.watched}, ${group.quality}$place", Type.Label, color = Tide.Mist, maxLines = 1)
                        }
                    } else {
                        Words(group.title, Type.Row, Modifier.weight(2.6f), maxLines = 1)
                        Words(group.watched, Type.Body, Modifier.weight(1f), maxLines = 1)
                        Words(group.quality, Type.Body, Modifier.weight(0.9f), maxLines = 1)
                        Words(group.place, Type.Body, Modifier.weight(0.8f), maxLines = 1)
                    }
                    // As wide in every row, so that the columns line up.
                    Box(Modifier.widthIn(min = 72.dp), contentAlignment = Alignment.CenterEnd) { Words(Format.size(group.bytes), Type.Strong, maxLines = 1) }
                }
                Rule()
            }
        }
        if (groups.isEmpty() || ((window.isPhone || window.isShort) && picked.isEmpty())) return@Column
        val bytes = state.finished.filter { it.item.id in picked }.sumOf { it.download.bytes }
        val pickWatched = { picked = groups.filter { it.isWatched }.flatMap { it.ids }.toSet() }
        val remove = {
            actions.remove(picked.toList())
            picked = emptySet()
        }
        if (window.isPhone) {
            Row(
                Modifier.fillMaxWidth().background(Tide.Hull).navigationBarsPadding().padding(margin, 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(Icons.Close, "Clear selection", { picked = emptySet() })
                ActionButton("Watched", pickWatched, emphasis = Emphasis.Outline)
                ActionButton("Remove ${Format.size(bytes)}", remove, Modifier.weight(1f), Emphasis.Main, Icons.Trash)
            }
            return@Column
        }
        Row(
            Modifier.padding(start = margin, end = margin, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionButton("Select watched", pickWatched, emphasis = Emphasis.Outline)
            ActionButton("Clear", { picked = emptySet() }, emphasis = Emphasis.Outline)
            Words(if (picked.isEmpty()) "" else "Frees ${Format.size(bytes)}", Type.Strong, Modifier.weight(1f).padding(start = 8.dp))
            ActionButton("Remove", remove, emphasis = Emphasis.Main, icon = Icons.Trash, enabled = picked.isNotEmpty())
        }
    }
}

/** One below the other on a phone, side by side elsewhere. */
@Composable
private fun Volumes(state: DownloadsState) {
    val panels = state.volumes.sortedByDescending { it.isCard }
        .map { volume -> volume to state.finished.filter { it.download.onCard == volume.isCard }.sumOf { it.download.bytes } }
    if (currentWindow().isPhone) {
        Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            panels.forEach { (volume, mine) -> VolumePanel(volume, mine, Modifier.fillMaxWidth()) }
        }
    } else {
        Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            panels.forEach { (volume, mine) -> VolumePanel(volume, mine, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun VolumePanel(volume: Volume, mine: Long, modifier: Modifier) {
    val total = volume.totalBytes.coerceAtLeast(1).toFloat()
    val others = (volume.totalBytes - volume.freeBytes - mine).coerceAtLeast(0)
    Panel(modifier, PaddingValues(18.dp, 14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row {
                Words(volume.label, Type.Strong, Modifier.weight(1f))
                Words("${Format.size(volume.freeBytes)} free", Type.Strong)
            }
            StorageBar(mine / total, others / total)
            Words("Stablefin ${Format.size(mine)}, other ${Format.size(others)}", Type.Small, color = Tide.Mist)
        }
    }
}

// endregion
