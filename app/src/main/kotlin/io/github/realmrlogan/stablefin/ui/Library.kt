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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.Graph
import io.github.realmrlogan.stablefin.data.DownloadMark
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Poster
import io.github.realmrlogan.stablefin.download.thisDevice
import io.github.realmrlogan.stablefin.download.usualChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LibraryFilter(
    val shows: Boolean = false,
    val notOnTablet: Boolean = false,
    val unwatched: Boolean = false,
    val byYear: Boolean = false,
    /** Null when not selecting. */
    val selected: Set<String>? = null,
)

data class LibraryState(val filter: LibraryFilter, val cells: List<PosterCell>, val syncing: Boolean, val isEmpty: Boolean)

class LibraryModel(private val graph: Graph) : ViewModel() {
    private val filter = MutableStateFlow(LibraryFilter())

    @OptIn(ExperimentalCoroutinesApi::class)
    private val posters = filter.map { it.shows }.distinctUntilChanged()
        .flatMapLatest { graph.db.items().posters(if (it) ItemType.Series else ItemType.Movie) }

    val state: StateFlow<LibraryState?> = combine(posters, marks(graph), filter, graph.library.syncing) { all, marks, filter, syncing ->
        LibraryState(filter, libraryCells(all, marks, filter), syncing, all.isEmpty())
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun change(edit: (LibraryFilter) -> LibraryFilter) = filter.update(edit)

    fun refresh() = graph.refresh()

    fun toggle(id: String) = change { it.copy(selected = it.selected?.let { chosen -> if (id in chosen) chosen - id else chosen + id }) }

    /** Downloads every selected movie at the usual size. */
    fun downloadSelected() {
        val ids = filter.value.selected.orEmpty()
        change { it.copy(selected = null) }
        graph.scope.launch {
            graph.tryOnline {
                val rules = graph.settings.settings.value
                val picks = ids.mapNotNull { id ->
                    graph.library.refreshItem(id)
                    graph.db.items().get(id)?.let { it to rules.usualChoice(it) }
                }
                graph.downloads.enqueue(picks)
            }
        }
    }
}

/** Rounded, so a running download does not rebuild the whole grid many times a minute. */
internal fun marks(graph: Graph) = graph.db.downloads().marks()
    .map { list -> list.map { it.copy(fraction = (it.fraction * 20).toInt() / 20f) } }
    .distinctUntilChanged()

internal fun libraryCells(all: List<Poster>, marks: List<DownloadMark>, filter: LibraryFilter): List<PosterCell> {
    val byId = marks.associateBy { it.itemId }
    val byShow = marks.filter { it.seriesId != null }.groupBy { it.seriesId }
    return all.asSequence()
        .filter { !filter.unwatched || !it.played }
        .filter { !filter.notOnTablet || (it.id !in byId && it.id !in byShow) }
        .let { items -> if (filter.byYear) items.sortedByDescending { it.year ?: 0 } else items }
        .map { it.toCell(byId[it.id], byShow[it.id], filter.selected?.contains(it.id)) }
        .toList()
}

internal fun Poster.toCell(own: DownloadMark?, episodes: List<DownloadMark>?, selected: Boolean? = null) = PosterCell(
    id = id,
    title = name,
    detail = year?.toString().orEmpty(),
    tag = imageTag,
    isShow = type == ItemType.Series,
    mark = when {
        own != null -> markOf(own.state, own.fraction)
        episodes == null -> null
        episodes.any { it.state == DownloadState.Failed } -> Mark.Problem
        episodes.any { it.state != DownloadState.Done } ->
            Mark.Downloading(episodes.map { it.fraction }.average().toFloat())
        else -> Mark.PartOfShow(episodes.size, null)
    },
    selected = selected,
)

@Composable
fun LibraryScreen(model: LibraryModel, onOpen: (PosterCell) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.refresh() }
    state?.let { current ->
        LibraryContent(current, model::change, model::downloadSelected) { cell ->
            if (current.filter.selected != null) model.toggle(cell.id) else onOpen(cell)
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
                    if (chosen.isEmpty()) "Pick movies" else "Download ${chosen.size}",
                    onDownload,
                    emphasis = Emphasis.Main,
                    icon = Icons.Download,
                    enabled = chosen.isNotEmpty(),
                )
                ActionButton("Cancel", { onChange { it.copy(selected = null) } }, emphasis = Emphasis.Outline)
                Words("Each one at your usual size", Type.Body, color = Tide.Mist)
            } else {
                Chip("Not on $thisDevice", filter.notOnTablet) { onChange { it.copy(notOnTablet = !it.notOnTablet) } }
                Chip("Unwatched", filter.unwatched) { onChange { it.copy(unwatched = !it.unwatched) } }
                ActionButton(if (filter.byYear) "Sort: newest" else "Sort: title", { onChange { it.copy(byYear = !it.byYear) } })
                if (!filter.shows) ActionButton("Select several", { onChange { it.copy(selected = emptySet()) } })
            }
        }
        if (state.cells.isEmpty()) {
            val (title, detail) = when {
                state.isEmpty && state.syncing -> "Loading your library" to "This happens once. After that it opens without a connection."
                state.isEmpty -> "Nothing here yet" to "Connect to your server to load the library."
                else -> "No matches" to "Turn off a filter to see more."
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
