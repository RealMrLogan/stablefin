package io.github.realmrlogan.stablefin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.data.DownloadWithItem
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.text.thisDevice
import java.util.Locale

@Composable
fun StorageScreen(model: StorageModel, onBack: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    state?.let { StorageContent(it, onBack, model::remove) }
}

/** What the downloads take up, and a way to remove several at once. */
@Composable
fun StorageContent(state: StorageState, onBack: () -> Unit, onRemove: (List<String>) -> Unit) {
    val window = currentWindow()
    var largestFirst by rememberSaveable { mutableStateOf(true) }
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = window.top), verticalArrangement = Arrangement.spacedBy(if (window.isPhone) 10.dp else 14.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = window.margin),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(Icons.Back, "Back", onBack)
            Words("Storage", if (window.isPhone) Type.PhoneScreen else Type.Screen, Modifier.weight(1f), maxLines = 1)
            if (state.finished.isNotEmpty()) ActionButton(if (largestFirst) "Sort: size" else "Sort: title", { largestFirst = !largestFirst })
        }
        Storage(state, largestFirst, onRemove, Modifier.weight(1f))
    }
}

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
private fun Storage(state: StorageState, largestFirst: Boolean, onRemove: (List<String>) -> Unit, modifier: Modifier) {
    val groups = remember(state.finished, largestFirst) {
        grouped(state.finished).let { all -> if (largestFirst) all.sortedByDescending { it.bytes } else all.sortedBy { it.title.lowercase(Locale.ROOT) } }
    }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var asking by remember { mutableStateOf(false) }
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
        val remove = { asking = true }
        if (asking && picked.isNotEmpty()) {
            val names = groups.filter { group -> group.ids.all { it in picked } }.map { it.title }
            val what = if (names.size == 1) names.single() else "${names.size} titles"
            Confirm(
                if (names.size == 1) "Remove this download?" else "Remove these downloads?",
                "$what (${Format.size(bytes)}) will be deleted from this $thisDevice.",
                "Remove",
                onConfirm = {
                    onRemove(picked.toList())
                    picked = emptySet()
                },
                onDismiss = { asking = false },
            )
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
private fun Volumes(state: StorageState) {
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
