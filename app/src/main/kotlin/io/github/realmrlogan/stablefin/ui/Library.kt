package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun LibraryScreen(model: LibraryModel, onOpen: (PosterCell) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.refresh() }
    state?.let { current ->
        LibraryContent(current, model::change, model::downloadSelected) { cell ->
            when {
                current.filter.selected == null -> onOpen(cell)
                cell.selected != null -> model.toggle(cell.id)
            }
        }
    }
}

@Composable
fun LibraryContent(
    state: LibraryState,
    onChange: ((LibraryFilter) -> LibraryFilter) -> Unit,
    onDownload: () -> Unit,
    onOpen: (PosterCell) -> Unit,
) {
    val filter = state.filter
    val window = currentWindow()
    val margin = window.margin
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = window.top), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageHeader("Library", Modifier.padding(horizontal = margin)) {
            Segments(listOf("Movies", "Shows"), if (filter.shows) 1 else 0, { index ->
                onChange { it.copy(shows = index == 1, selected = null) }
            })
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = margin),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val chosen = filter.selected
            if (chosen != null) {
                ActionButton(
                    if (chosen.isEmpty()) "Select movies" else "Download ${chosen.size}",
                    onDownload,
                    emphasis = Emphasis.Main,
                    icon = Icons.Download,
                    enabled = chosen.isNotEmpty(),
                )
                ActionButton("Cancel", { onChange { it.copy(selected = null) } }, emphasis = Emphasis.Outline)
                Words("Uses your default file size", Type.Body, color = Tide.Mist)
            } else {
                Chip("Not downloaded", filter.notOnTablet) { onChange { it.copy(notOnTablet = !it.notOnTablet) } }
                Chip("Unwatched", filter.unwatched) { onChange { it.copy(unwatched = !it.unwatched) } }
                ActionButton(if (filter.byYear) "Sort: newest" else "Sort: title", { onChange { it.copy(byYear = !it.byYear) } })
                if (!filter.shows) ActionButton("Select", { onChange { it.copy(selected = emptySet()) } })
            }
        }
        if (state.cells.isEmpty()) {
            val (title, detail) = when {
                state.isEmpty && state.syncing -> "Loading library" to null
                state.isEmpty -> "No videos" to "Connect to your server to load the library."
                else -> "No matches" to "Turn off a filter to show more videos."
            }
            Hint(title, detail, Modifier.padding(horizontal = margin))
        } else {
            PosterGrid(state.cells, onOpen, Modifier.weight(1f), PaddingValues(start = margin, end = margin, top = 4.dp, bottom = 24.dp))
        }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) =
    ActionButton(label, onClick, emphasis = if (on) Emphasis.Chosen else Emphasis.Outline)
