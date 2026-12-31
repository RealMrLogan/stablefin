package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

/** Navigation on the side where there is width to spare and at the bottom otherwise. Full-screen pages pass no tab. */
@Composable
fun Shell(tab: Tab?, online: Boolean, onTab: (Tab) -> Unit, signInExpired: Boolean = false, queue: QueueNote = QueueNote(null, false), content: @Composable () -> Unit) {
    val window = currentWindow()
    val hideNavigation = remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(content)
    // Turning the device moves the page to another place in the layout. This way it keeps its state.
    val page = remember { movableContentOf { latest() } }
    CompositionLocalProvider(LocalHideNavigation provides hideNavigation) {
        if (window.sideNavigation) {
            Row(Modifier.fillMaxSize()) {
                if (tab != null) Rail(tab, online, signInExpired, queue, onTab, slim = window.isShort)
                // Beside the rail, nothing else keeps a page clear of Android's own bar at the bottom.
                val bars = WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.End + WindowInsetsSides.Bottom)
                Box(Modifier.weight(1f).fillMaxHeight().then(if (tab != null) Modifier.windowInsetsPadding(bars) else Modifier)) { page() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) { page() }
                if (tab != null && !hideNavigation.value) {
                    val edge = if (window.isPhone) 2.dp else 6.dp
                    Row(Modifier.fillMaxWidth().background(Tide.Hull).navigationBarsPadding().padding(vertical = edge)) {
                        Tab.entries.forEach { TabItem(it, it == tab, onTab, Modifier.weight(1f), queue) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Rail(tab: Tab, online: Boolean, signInExpired: Boolean, queue: QueueNote, onTab: (Tab) -> Unit, slim: Boolean) {
    if (slim) {
        Column(
            Modifier.background(Tide.Hull).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
                .width(72.dp).fillMaxHeight().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            Tab.entries.forEach { TabItem(it, it == tab, onTab, Modifier.width(68.dp).weight(1f, fill = false), queue, showLabel = false) }
        }
        return
    }
    Column(
        Modifier.width(96.dp).fillMaxHeight().background(Tide.Hull).statusBarsPadding().navigationBarsPadding()
            .padding(top = 20.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        (Tab.entries - Tab.Downloads).forEach { TabItem(it, it == tab, onTab, Modifier.width(88.dp), queue) }
        Spacer(Modifier.weight(1f))
        if (!online) {
            Icon(Icons.Offline, null, Modifier.size(24.dp), tint = Tide.Foam)
            Words(if (signInExpired) "Signed out" else "Offline", Type.Small)
        }
        TabItem(Tab.Downloads, tab == Tab.Downloads, onTab, Modifier.width(88.dp), queue)
    }
}

@Composable
private fun TabItem(tab: Tab, on: Boolean, onTab: (Tab) -> Unit, modifier: Modifier, queue: QueueNote, showLabel: Boolean = true) {
    // The way to the downloads also says how far they are.
    val fraction = queue.fraction?.takeIf { tab == Tab.Downloads }
    val failed = queue.failed && tab == Tab.Downloads
    val percent = fraction?.let { "${(it * 100).toInt()}%" }
    val spoken = listOfNotNull(tab.label, percent, "a download failed".takeIf { failed }).joinToString(", ")
    Column(
        modifier.height(if (showLabel) 68.dp else 56.dp).clip(RoundedCornerShape(Tide.ControlRadius))
            .clickable(role = Role.Tab) { onTab(tab) }
            .semantics {
                selected = on
                if (percent != null || failed) contentDescription = spoken
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier.size(60.dp, 34.dp).clip(RoundedCornerShape(17.dp)).background(if (on) Tide.Buoy else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { Icon(tab.icon(), tab.label.takeIf { !showLabel }, Modifier.size(24.dp), tint = if (on) Tide.OnBuoy else if (failed) Tide.Flare else Tide.Mist) }
        if (showLabel) {
            // The labels share a narrow bar, so they grow only a little with the text size. Android's own bars do the same.
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.15f))) {
                Words(percent ?: tab.label, Type.Small, color = if (on) Tide.Foam else if (failed) Tide.Flare else Tide.Mist, maxLines = 1)
            }
            if (fraction != null) ProgressBar(fraction, Modifier.width(56.dp), height = 4.dp)
        }
    }
}

/** Title on the left, controls on the right. On a phone, what goes beside the title goes below it. */
@Composable
fun PageHeader(title: String, modifier: Modifier = Modifier, beside: @Composable () -> Unit = {}, end: @Composable () -> Unit = {}) {
    if (currentWindow().isPhone) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FlowRow(
                Modifier.fillMaxWidth().heightIn(min = Tide.ControlHeight),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Words(title, Type.PhoneScreen, Modifier.padding(end = 12.dp), maxLines = 2)
                end()
            }
            beside()
        }
        return
    }
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(title, Type.Screen, maxLines = 1)
        beside()
        Spacer(Modifier.weight(1f))
        end()
    }
}
