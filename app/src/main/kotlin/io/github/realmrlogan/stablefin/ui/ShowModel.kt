package io.github.realmrlogan.stablefin.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.data.Connection
import io.github.realmrlogan.stablefin.data.DownloadMark
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.nextEpisode
import io.github.realmrlogan.stablefin.download.Downloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ShowState(
    val show: ItemEntity,
    val seasons: List<Int>,
    val season: Int,
    /** Those of the chosen season. */
    val episodes: List<ItemEntity>,
    val marks: Map<String, DownloadMark>,
    /** The episode to watch next, from any season. */
    val next: ItemEntity?,
    val online: Boolean,
) {
    fun isHere(episode: ItemEntity): Boolean = marks[episode.id]?.state == DownloadState.Done

    fun plays(episode: ItemEntity): Boolean = online || isHere(episode)
}

class ShowModel(private val id: String, private val library: Library, downloads: Downloads, connection: Connection) : ViewModel() {
    /** Null follows the episode to watch next. */
    private val season = MutableStateFlow<Int?>(null)

    val state: StateFlow<ShowState?> = combine(library.observe(id), library.episodes(id), downloads.marks(), season, connection.online) { show, episodes, marks, season, online ->
        show?.let { showState(it, episodes, marks, season, online) }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            connection.attempt {
                library.refreshItem(id)
                library.refreshEpisodes(id)
            }
        }
    }

    fun choose(number: Int) {
        season.value = number
    }

    /** Forgets the position first, so that the player starts from the beginning. */
    fun restart(episode: String, play: (String) -> Unit) {
        viewModelScope.launch {
            library.startOver(episode)
            play(episode)
        }
    }
}

internal fun showState(show: ItemEntity, all: List<ItemEntity>, marks: List<DownloadMark>, chosen: Int?, online: Boolean): ShowState {
    val seasons = all.map { it.season ?: 0 }.distinct().sorted()
    val next = nextEpisode(all)
    val season = chosen ?: next?.season ?: seasons.firstOrNull() ?: 1
    return ShowState(
        show = show,
        seasons = seasons,
        season = season,
        episodes = all.filter { (it.season ?: 0) == season },
        marks = marks.filter { it.seriesId == show.id }.associateBy { it.itemId },
        next = next,
        online = online,
    )
}
