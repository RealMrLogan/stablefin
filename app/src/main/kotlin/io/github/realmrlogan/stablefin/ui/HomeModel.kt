package io.github.realmrlogan.stablefin.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.crash.CrashReports
import io.github.realmrlogan.stablefin.data.Connection
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.Poster
import io.github.realmrlogan.stablefin.data.nextEpisode
import io.github.realmrlogan.stablefin.download.Downloads
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.update.UpdateState
import io.github.realmrlogan.stablefin.update.Updates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** A movie, or a show with the episode to watch next. */
data class Pick(
    /** Tells the picks apart, also when a show is in both rows. */
    val key: String,
    /** The movie or episode that plays. */
    val videoId: String,
    val page: Destination,
    val title: String,
    val detail: String,
    val art: Art,
    /** How far it has been watched, or null if it was not started. */
    val fraction: Float?,
    val time: String,
    /** What the main button does. */
    val action: String,
    val isHere: Boolean,
)

data class HomeState(
    val online: Boolean,
    /** What the person is in the middle of, streamed or downloaded, with the latest first. */
    val started: List<Pick>,
    /** The other downloads. */
    val ready: List<Pick>,
    val signInExpired: Boolean = false,
)

class HomeModel(library: Library, downloads: Downloads, connection: Connection, updates: Updates, crashes: CrashReports) : ViewModel() {
    val update: StateFlow<UpdateState> = updates.state
    val crash: StateFlow<String?> = crashes.report

    /** Null until the database has answered, so an empty state never flashes. */
    val state: StateFlow<HomeState?> = combine(
        library.started(),
        downloads.finished().map { list -> list.map { it.item } },
        library.shows(),
        connection.online,
        connection.signInExpired,
        ::homeState,
    )
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** [started] has every episode of a show that was started, in order. */
internal fun homeState(started: List<Poster>, downloaded: List<Poster>, shows: List<Poster>, online: Boolean, signInExpired: Boolean = false): HomeState {
    val showsById = shows.associateBy { it.id }
    val here = downloaded.mapTo(HashSet()) { it.id }
    fun pick(video: Poster, key: String = video.seriesId ?: video.id): Pick {
        val show = video.seriesId?.takeIf { video.type == ItemType.Episode }
        val art = showsById[show] ?: video
        return Pick(
            key = key,
            videoId = video.id,
            page = if (show != null) Destination.Show(show) else Destination.Movie(video.id),
            title = if (show != null) video.seriesName ?: video.name else video.name,
            detail = if (show != null) "${Format.episodeCode(video)}, ${video.name}" else listOfNotNull("Movie", video.year?.toString()).joinToString(", "),
            art = Art(art.id, art.backdropTag, art.imageTag),
            fraction = if (video.positionTicks > 0 && video.runtimeTicks > 0) video.positionTicks.toFloat() / video.runtimeTicks else null,
            time = if (video.positionTicks > 0) Format.timeLeft(video) else if (video.runtimeTicks > 0) Format.duration(video.runtimeTicks) else "",
            action = playLabel(video.positionTicks, video.played),
            isHere = video.id in here,
        )
    }

    val (movies, episodes) = started.partition { it.type == ItemType.Movie }
    val going = movies.map { it to it.lastPlayedAt } + episodes.groupBy { it.seriesId }.mapNotNull { (_, all) ->
        // A show that was watched to its end is over.
        nextEpisode(all)?.takeIf { it.positionTicks > 0 || !it.played }?.let { next -> next to all.maxOf { it.lastPlayedAt } }
    }
    val first = going.sortedByDescending { it.second }.take(MOST_STARTED).map { pick(it.first) }
    val startedHere = first.filter { it.isHere }.mapTo(HashSet()) { it.key }
    val inBoth = first.mapTo(HashSet()) { it.key }
    val ready = downloaded.groupBy { it.seriesId ?: it.id }.filterKeys { it !in startedHere }
        .mapNotNull { (id, all) -> nextEpisode(all.sortedWith(compareBy({ it.season }, { it.episode })))?.let { id to it } }
        .sortedWith(compareBy({ it.second.played }, { (it.second.seriesName ?: it.second.name).lowercase() }))
        .map { (id, video) -> pick(video, if (id in inBoth) "$id here" else id) }
    return HomeState(online, first, ready, signInExpired)
}

/** Old videos that were never finished must not push the downloads out of reach. */
private const val MOST_STARTED = 12

internal fun playLabel(positionTicks: Long, played: Boolean): String = if (positionTicks > 0) "Resume" else if (played) "Play again" else "Play"
