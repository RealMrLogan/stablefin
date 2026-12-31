package io.github.realmrlogan.stablefin.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.core.TICKS_PER_SECOND
import io.github.realmrlogan.stablefin.data.Connection
import io.github.realmrlogan.stablefin.data.DownloadMark
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.SettingsStore
import io.github.realmrlogan.stablefin.download.Decoders
import io.github.realmrlogan.stablefin.download.DownloadChoice
import io.github.realmrlogan.stablefin.download.Downloads
import io.github.realmrlogan.stablefin.download.Limits
import io.github.realmrlogan.stablefin.download.USUAL_BYTES_PER_HOUR
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.download.Volumes
import io.github.realmrlogan.stablefin.download.audioTracks
import io.github.realmrlogan.stablefin.download.choose
import io.github.realmrlogan.stablefin.download.defaultAudio
import io.github.realmrlogan.stablefin.download.limits
import io.github.realmrlogan.stablefin.download.subtitleIn
import io.github.realmrlogan.stablefin.download.subtitleTracks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the person has changed. Nulls follow the download rules. */
data class SeasonEdits(
    val season: Int? = null,
    val picked: Set<String> = emptySet(),
    val megabytesPerHour: Int? = null,
    val audio: String? = null,
    val subtitle: String? = null,
    /** Null fits the resolution to the size. */
    val keep: Resolution? = null,
)

data class SeasonState(
    val show: ItemEntity,
    val seasons: List<Int>,
    val season: Int,
    val episodes: List<ItemEntity>,
    val marks: Map<String, DownloadMark>,
    val picked: Set<String>,
    val megabytesPerHour: Int,
    val audio: String?,
    val subtitle: String?,
    val keep: Resolution?,
    /** What this device can play of every episode shown. */
    val limits: Limits,
    val decoders: Decoders,
    val volume: Volume,
    val keepFreeBytes: Long,
    val online: Boolean,
    /** The episode to watch next, from any season. */
    val next: ItemEntity?,
) {
    // Worked out once for each state, away from the main thread, because the page reads these for every episode.
    private val choices: Map<String, DownloadChoice> = episodes.associate { it.id to choose(it) }

    fun isHere(item: ItemEntity): Boolean = marks[item.id]?.state == DownloadState.Done

    fun choice(item: ItemEntity): DownloadChoice = choices.getValue(item.id)

    private fun choose(item: ItemEntity): DownloadChoice {
        val bytes = (megabytesPerHour * 1e6 * item.runtimeTicks / TICKS_PER_SECOND / 3600).toLong()
        return item.choose(bytes, keep, item.defaultAudio(audio), item.subtitleIn(subtitle), volume.isCard, decoders)
    }

    val chosen: List<ItemEntity> = episodes.filter { it.id in picked && it.runtimeTicks > 0 }
    val missing: List<ItemEntity> = episodes.filter { it.id !in marks }
    val totalBytes: Long = chosen.sumOf { choice(it).expectedBytes(it) }
    val typical: ItemEntity? = (chosen.ifEmpty { missing }.ifEmpty { episodes }).firstOrNull { it.runtimeTicks > 0 }
    val fits: Boolean = volume.freeBytes - totalBytes >= keepFreeBytes
    val audioLanguages: List<String?> = listOf<String?>(null) + episodes.flatMap { e -> e.audioTracks.mapNotNull { it.language } }.distinct()
    val subtitleLanguages: List<String?> = listOf<String?>(null) + episodes.flatMap { e -> e.subtitleTracks.mapNotNull { it.language } }.distinct()
}

class SeasonModel(
    private val id: String,
    library: Library,
    private val downloads: Downloads,
    connection: Connection,
    settings: SettingsStore,
    volumes: Volumes,
    decoders: Decoders,
    private val appScope: CoroutineScope,
) : ViewModel() {
    private val edits = MutableStateFlow(
        settings.settings.value.let { SeasonEdits(audio = it.audioLanguage, subtitle = it.subtitleLanguage, keep = it.keepResolution) },
    )

    val state: StateFlow<SeasonState?> = combine(
        library.observe(id),
        library.episodes(id),
        downloads.marks(),
        edits,
        connection.online,
    ) { show, episodes, marks, edits, online ->
        show?.let {
            val rules = settings.settings.value
            seasonState(it, episodes, marks, edits, rules, volumes.pick(rules.saveToCard), online, decoders)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            connection.attempt {
                library.refreshItem(id)
                library.refreshEpisodes(id)
            }
        }
    }

    fun change(edit: (SeasonEdits) -> SeasonEdits) = edits.update(edit)

    fun download() {
        val state = state.value ?: return
        val picks = state.chosen.map { it to state.choice(it) }
        change { it.copy(picked = emptySet()) }
        appScope.launch { downloads.enqueue(picks) }
    }
}

internal fun seasonState(
    show: ItemEntity,
    all: List<ItemEntity>,
    marks: List<DownloadMark>,
    edits: SeasonEdits,
    rules: Settings,
    volume: Volume,
    online: Boolean,
    decoders: Decoders,
): SeasonState {
    val seasons = all.map { it.season ?: 0 }.distinct().sorted()
    val next = nextEpisode(all)
    val season = edits.season ?: next?.season ?: seasons.firstOrNull() ?: 1
    val episodes = all.filter { (it.season ?: 0) == season }
    val limits = decoders.limits(episodes)
    return SeasonState(
        show = show,
        seasons = seasons,
        season = season,
        episodes = episodes,
        marks = marks.filter { it.seriesId == show.id }.associateBy { it.itemId },
        picked = edits.picked,
        megabytesPerHour = edits.megabytesPerHour ?: (USUAL_BYTES_PER_HOUR / 1_000_000).toInt(),
        audio = edits.audio,
        subtitle = edits.subtitle,
        keep = limits.keep(edits.keep),
        limits = limits,
        decoders = decoders,
        volume = volume,
        keepFreeBytes = rules.keepFreeGigabytes * 1_000_000_000L,
        online = online,
        next = next,
    )
}

/** The one after the last that was watched, or that one if it was not finished. [all] is in order. */
internal fun nextEpisode(all: List<ItemEntity>): ItemEntity? {
    // Specials are season 0, and belong to no order.
    val regular = all.filter { (it.season ?: 0) > 0 }.ifEmpty { all }
    val last = regular.indexOfLast { it.played || it.positionTicks > 0 }
    if (last >= 0 && regular[last].positionTicks > 0) return regular[last]
    return regular.drop(last + 1).firstOrNull() ?: regular.firstOrNull { !it.played } ?: regular.firstOrNull()
}
