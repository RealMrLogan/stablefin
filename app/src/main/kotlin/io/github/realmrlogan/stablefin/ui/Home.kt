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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.text.thisDevice
import io.github.realmrlogan.stablefin.update.UpdateState

@Composable
fun HomeScreen(model: HomeModel, onOpen: (PosterCell) -> Unit, onPlay: (String) -> Unit, onStorage: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val update by model.update.collectAsStateWithLifecycle()
    state?.let { HomeContent(it, onOpen, onPlay, onStorage, (update as? UpdateState.Ready)?.version, model::installUpdate) }
}

@Composable
fun HomeContent(
    state: HomeState,
    onOpen: (PosterCell) -> Unit,
    onPlay: (String) -> Unit,
    onStorage: () -> Unit,
    newVersion: String? = null,
    onUpdate: () -> Unit = {},
) {
    val window = currentWindow()
    PosterGrid(state.cells, onOpen, Modifier.statusBarsPadding(), PaddingValues(horizontal = window.margin, vertical = window.top)) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            PageHeader("Ready to watch") {
                if (!state.online) OfflinePill(if (window.isPhone) "Offline" else "Offline. Watch progress will sync later.")
            }
            if (newVersion != null) UpdateLine(newVersion, onUpdate)
            if (state.resumable.isNotEmpty()) ResumeRow(state.resumable, onPlay)
            if (state.cells.isEmpty()) {
                Hint(
                    "No downloads",
                    "Download a video from the library to watch it offline.",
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
private fun UpdateLine(version: String, onUpdate: () -> Unit) {
    Panel(Modifier.fillMaxWidth(), PaddingValues(20.dp, 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Words("Stablefin $version is ready", Type.Row, Modifier.weight(1f))
            ActionButton("Update", onUpdate, emphasis = Emphasis.Main)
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
