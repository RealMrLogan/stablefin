package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** The panel that movies and shows share: who it is at the top, and what to do with it in reach at the bottom. */
@Composable
fun SidePanel(onBack: () -> Unit, actions: @Composable ColumnScope.() -> Unit, about: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.background(Tide.Hull).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
            .width(392.dp).fillMaxHeight().padding(horizontal = 32.dp),
    ) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            IconAction(Icons.Back, "Back", onBack)
            about()
        }
        Column(Modifier.padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = actions)
    }
}

/** Two short texts above a bar that shows how far a video has been watched. */
@Composable
fun WatchedBar(left: String, right: String, fraction: Float?, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(left, Type.Strong, Modifier.weight(1f), maxLines = 1)
            Words(right, Type.Label, color = Tide.Mist, maxLines = 1)
        }
        if (fraction != null) ProgressBar(fraction, Modifier.semanticsLabel("${(fraction * 100).toInt()} percent watched"))
    }
}

data class Choice(val label: String, val icon: ImageVector?, val enabled: Boolean = true, val act: () -> Unit)

/** The main button across the whole width, and the others below it, two in a row. */
@Composable
fun ButtonStack(main: Choice, others: List<Choice>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionButton(main.label, main.act, Modifier.fillMaxWidth(), Emphasis.Main, main.icon, main.enabled, Tide.MainActionHeight)
        others.chunked(if (currentWindow().largeText) 1 else 2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { ActionButton(it.label, it.act, Modifier.weight(1f), Emphasis.Quiet, it.icon, it.enabled) }
            }
        }
    }
}
