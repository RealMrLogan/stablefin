package io.github.realmrlogan.stablefin.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.crash.CrashReports
import io.github.realmrlogan.stablefin.data.Connection
import io.github.realmrlogan.stablefin.data.DownloadWithItem
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.download.Downloads
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.update.UpdateState
import io.github.realmrlogan.stablefin.update.Updates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

data class Resumable(
    val id: String,
    val artId: String,
    val title: String,
    val detail: String,
    val tag: String?,
    val place: String,
    val fraction: Float,
    val left: String,
)

data class HomeState(
    val online: Boolean,
    val resumable: List<Resumable>,
    val cells: List<PosterCell>,
    val usedBytes: Long,
    val signInExpired: Boolean = false,
)

class HomeModel(library: Library, downloads: Downloads, connection: Connection, updates: Updates, crashes: CrashReports) : ViewModel() {
    val update: StateFlow<UpdateState> = updates.state
    val crash: StateFlow<String?> = crashes.report

    /** Null until the database has answered, so an empty state never flashes. */
    val state: StateFlow<HomeState?> = combine(
        downloads.finished(),
        library.showTags(),
        connection.online,
        connection.signInExpired,
        ::homeState,
    )
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

internal fun homeState(downloads: List<DownloadWithItem>, showTags: Map<String, String?>, online: Boolean, signInExpired: Boolean = false): HomeState {
    val resumable = downloads.filter { it.item.positionTicks > 0 && !it.item.played }
        .sortedByDescending { it.item.lastPlayedAt }
        .take(3)
        .map { (download, item) ->
            val episode = item.type == ItemType.Episode
            Resumable(
                id = item.id,
                artId = if (episode) item.seriesId ?: item.id else item.id,
                title = if (episode) item.seriesName ?: item.name else item.name,
                detail = if (episode) "${Format.episodeCode(item)}, ${item.name}" else Format.yearAndLength(item.year, item.runtimeTicks),
                tag = if (episode) showTags[item.seriesId] ?: item.imageTag else item.imageTag,
                place = "${download.qualityLabel}, ${Format.size(download.bytes)} on ${Format.place(download)}",
                fraction = if (item.runtimeTicks > 0) item.positionTicks.toFloat() / item.runtimeTicks else 0f,
                left = Format.timeLeft(item),
            )
        }
    val movies = downloads.filter { it.item.type == ItemType.Movie }.map { (_, item) ->
        PosterCell(item.id, item.name, Format.duration(item.runtimeTicks), item.imageTag, mark = Mark.OnTablet)
    }
    val shows = downloads.filter { it.item.type == ItemType.Episode && it.item.seriesId != null }.groupBy { it.item.seriesId!! }
        .map { (id, episodes) ->
            PosterCell(
                id,
                episodes.first().item.seriesName.orEmpty(),
                if (episodes.size == 1) "1 episode" else "${episodes.size} episodes",
                showTags[id],
                isShow = true,
                mark = Mark.PartOfShow(episodes.size, null),
            )
        }
    return HomeState(online, resumable, (movies + shows).sortedBy { it.title.lowercase() }, downloads.sumOf { it.download.bytes }, signInExpired)
}
