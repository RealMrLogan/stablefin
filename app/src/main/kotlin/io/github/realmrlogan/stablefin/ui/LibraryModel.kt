package io.github.realmrlogan.stablefin.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.data.Connection
import io.github.realmrlogan.stablefin.data.DownloadMark
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.Poster
import io.github.realmrlogan.stablefin.data.SettingsStore
import io.github.realmrlogan.stablefin.download.Decoders
import io.github.realmrlogan.stablefin.download.Downloads
import io.github.realmrlogan.stablefin.download.usualChoice
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.coroutines.flow.mapLatest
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

data class LibraryState(
    val filter: LibraryFilter,
    val cells: List<PosterCell>,
    val syncing: Boolean,
    val isEmpty: Boolean,
    /** Search results come from the whole library, so they are neither only movies nor only shows. */
    val searching: Boolean = false,
)

class LibraryModel(
    private val library: Library,
    private val downloads: Downloads,
    private val connection: Connection,
    private val settings: SettingsStore,
    private val decoders: Decoders,
    private val appScope: CoroutineScope,
    val refresh: () -> Unit,
) : ViewModel() {
    /** What to search for. Blank shows the whole library. */
    val search = MutableStateFlow("")
    private val filter = MutableStateFlow(LibraryFilter())

    @OptIn(ExperimentalCoroutinesApi::class)
    private val videos = filter.map { it.shows }.distinctUntilChanged()
        .flatMapLatest { if (it) library.shows() else library.movies() }

    /** Null while there is nothing to search for. Searches the copy on the tablet, so it also works offline. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val found = search.mapLatest { if (it.isBlank()) null else library.search(it) }

    val state: StateFlow<LibraryState?> = combine(videos, found, downloads.marks(), filter, library.syncing) { all, found, marks, filter, syncing ->
        val cells = if (found == null) libraryCells(all, marks, filter) else libraryCells(found, marks, LibraryFilter())
        LibraryState(filter, cells, syncing, all.isEmpty(), searching = found != null)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun change(edit: (LibraryFilter) -> LibraryFilter) = filter.update(edit)

    /** A search ends the selection, because its results can be shows. */
    fun search(text: String) {
        search.value = text
        change { it.copy(selected = null) }
    }

    fun toggle(id: String) = change { it.copy(selected = it.selected?.let { chosen -> if (id in chosen) chosen - id else chosen + id }) }

    /** Downloads every selected movie at the usual size. */
    fun downloadSelected() {
        val ids = filter.value.selected.orEmpty()
        change { it.copy(selected = null) }
        appScope.launch {
            // The details help to choose, but without them the videos can still wait for the server in the queue.
            connection.attempt { ids.forEach { library.refreshItem(it) } }
            val rules = settings.settings.value
            downloads.enqueue(ids.mapNotNull { id -> library.get(id)?.let { it to rules.usualChoice(it, decoders) } })
        }
    }
}

/** Movies with a download cannot be selected, because downloading again would delete the copy. */
internal fun libraryCells(all: List<Poster>, marks: List<DownloadMark>, filter: LibraryFilter): List<PosterCell> {
    val byId = marks.associateBy { it.itemId }
    val byShow = marks.filter { it.seriesId != null }.groupBy { it.seriesId }
    return all.asSequence()
        .filter { !filter.unwatched || !it.played }
        .filter { !filter.notOnTablet || (it.id !in byId && it.id !in byShow) }
        .let { items -> if (filter.byYear) items.sortedByDescending { it.year ?: 0 } else items }
        .map { it.toCell(byId[it.id], byShow[it.id], filter.selected?.contains(it.id)?.takeIf { _ -> it.id !in byId }) }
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
