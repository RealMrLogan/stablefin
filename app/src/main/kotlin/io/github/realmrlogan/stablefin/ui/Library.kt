package io.github.realmrlogan.stablefin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.download.USUAL_BYTES_PER_HOUR
import io.github.realmrlogan.stablefin.text.Format

@Composable
fun LibraryScreen(model: LibraryModel, onOpen: (PosterCell) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.refresh() }
    val search by model.search.collectAsStateWithLifecycle()
    state?.let { current ->
        LibraryContent(current, search, model::search, model::change, model::downloadSelected) { cell ->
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
    search: String,
    onSearch: (String) -> Unit,
    onChange: ((LibraryFilter) -> LibraryFilter) -> Unit,
    onDownload: () -> Unit,
    onOpen: (PosterCell) -> Unit,
) {
    val filter = state.filter
    val window = currentWindow()
    val margin = window.margin
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding().padding(top = window.top), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackHandler(search.isNotEmpty()) { onSearch("") }
        PageHeader("Library", Modifier.padding(horizontal = margin), beside = {
            SearchField(search, onSearch, if (window.isPhone) Modifier.fillMaxWidth() else Modifier.width(360.dp))
        }) {
            val chosen = if (state.searching) null else if (filter.shows) 1 else 0
            Segments(listOf("Movies", "Shows"), chosen, { index ->
                onSearch("")
                onChange { it.copy(shows = index == 1, selected = null) }
            })
        }
        if (!state.searching) Row(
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
                Words("About ${Format.size(USUAL_BYTES_PER_HOUR)} per hour", Type.Body, color = Tide.Mist)
            } else {
                Chip("Not downloaded", filter.notOnTablet) { onChange { it.copy(notOnTablet = !it.notOnTablet) } }
                Chip("Unwatched", filter.unwatched) { onChange { it.copy(unwatched = !it.unwatched) } }
                ActionButton(if (filter.byYear) "Sort: newest" else "Sort: title", { onChange { it.copy(byYear = !it.byYear) } })
                if (!filter.shows) ActionButton("Select", { onChange { it.copy(selected = emptySet()) } })
            }
        }
        if (state.cells.isEmpty()) {
            val (title, detail) = when {
                state.searching -> "No matches" to "Enter another title."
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
private fun SearchField(text: String, onChange: (String) -> Unit, modifier: Modifier) {
    val focus = LocalFocusManager.current
    AppTextField(
        text,
        onChange,
        "Search movies and shows",
        KeyboardType.Text,
        { focus.clearFocus() },
        modifier,
        placeholder = "Search",
        leading = { Icon(Icons.Search, null, tint = Tide.Mist) },
        trailing = if (text.isEmpty()) null else ({
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { onChange("") }, contentAlignment = Alignment.Center) {
                Icon(Icons.Close, "Clear search", tint = Tide.Mist)
            }
        }),
    )
}

@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) =
    ActionButton(label, onClick, emphasis = if (on) Emphasis.Chosen else Emphasis.Outline)
