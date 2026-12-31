package io.github.realmrlogan.stablefin.data

import android.util.Log
import io.github.realmrlogan.stablefin.core.HttpException
import io.github.realmrlogan.stablefin.core.ItemDto
import io.github.realmrlogan.stablefin.core.JellyfinClient
import io.github.realmrlogan.stablefin.core.TICKS_PER_MS
import io.github.realmrlogan.stablefin.core.TrickplayDto
import io.github.realmrlogan.stablefin.core.UserDataUpdate
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Copies the library into the database. Screens read only the database, so they never wait for the network. */
class Library(
    private val items: ItemDao,
    private val client: () -> JellyfinClient?,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()

    /** Counts the changes sent to the server. */
    private val sent = AtomicInteger()

    /** The next episodes whose shows were loaded because of them. */
    private val asked = HashSet<String>()
    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing

    fun movies(): Flow<List<Poster>> = items.posters(ItemType.Movie)

    fun shows(): Flow<List<Poster>> = items.posters(ItemType.Series)

    /** What was started here or on another device, with all episodes of a show in order. */
    fun started(): Flow<List<Poster>> = items.started()

    /** The poster of each show. Episodes have none of their own. */
    fun showTags(): Flow<Map<String, String?>> = shows().map { shows -> shows.associateBy({ it.id }, { it.imageTag }) }

    fun observe(id: String): Flow<ItemEntity?> = items.observe(id)

    fun episodes(showId: String): Flow<List<ItemEntity>> = items.episodes(showId)

    suspend fun get(id: String): ItemEntity? = items.get(id)

    suspend fun search(text: String): List<Poster> = items.search(escapeLike(text.trim()))

    /** Adds the videos the library does not have yet. */
    suspend fun keep(videos: List<ItemEntity>) = items.merge(videos.map { it.id }) { known -> videos.filter { it.id !in known } }

    /** Waits for a running sync, which would bring the library back. */
    suspend fun clear() = mutex.withLock { items.clear() }

    /** Sends the changes made here first, so the server's older copy cannot overwrite it. */
    suspend fun sync(): Unit = mutex.withLock {
        val client = client() ?: return
        _syncing.value = true
        try {
            sendChanges(client)
            syncType(client, ItemType.Movie)
            syncType(client, ItemType.Series)
            syncNextUp(client)
        } finally {
            _syncing.value = false
        }
    }

    suspend fun refreshItem(id: String) {
        val client = client() ?: return
        save(listOf(upToDate { client.item(id) } ?: return))
    }

    suspend fun refreshEpisodes(seriesId: String) {
        val client = client() ?: return
        val episodes = upToDate { client.episodes(seriesId) }
        save(episodes)
        removeMissing(items.episodeIds(seriesId), episodes.mapTo(HashSet()) { it.id })
    }

    /** An answer from before a change was sent would bring back the old state, so this asks again. */
    private suspend fun <T> upToDate(ask: suspend () -> T): T {
        while (true) {
            val before = sent.get()
            val answer = ask()
            if (sent.get() == before) return answer
        }
    }

    suspend fun recordProgress(id: String, positionTicks: Long, runtimeTicks: Long) {
        val finished = runtimeTicks > 0 && positionTicks >= runtimeTicks * WATCHED_FRACTION
        items.setProgress(id, if (finished) 0 else positionTicks, finished, now())
    }

    /** Marking a video as played or not also forgets the position, as Jellyfin does. */
    suspend fun setPlayed(id: String, played: Boolean) = items.setProgress(id, 0, played, now())

    suspend fun startOver(id: String) = items.setProgress(id, 0, false, now())

    suspend fun setFavorite(id: String, favorite: Boolean) = items.setFavorite(id, favorite)

    suspend fun sendChanges() = mutex.withLock { client()?.let { sendChanges(it) } }

    private suspend fun sendChanges(client: JellyfinClient) {
        for (item in items.dirty()) {
            try {
                sendChanges(client, item)
            } catch (e: HttpException) {
                if (e.leavesOffline) throw e
                // One video the server refuses must not hold up the others. Its change stays for the next time.
                Log.w("Library", "Changes of ${item.id} refused", e)
            }
        }
    }

    private suspend fun sendChanges(client: JellyfinClient, item: ItemEntity) {
        val remote = client.item(item.id)
        if (item.favoriteDirty) {
            if (remote != null) client.setFavorite(item.id, item.favorite)
            sent.incrementAndGet()
            items.markFavoriteSynced(item.id, item.favorite)
        }
        val changedAt = item.dirtyAt ?: return
        // Someone watched it further on another device after this one went offline: keep the newer state.
        if (remote != null && parseTime(remote.userData?.lastPlayedDate) <= changedAt) {
            client.updateUserData(
                item.id,
                UserDataUpdate(item.positionTicks, item.played, Instant.ofEpochMilli(changedAt).toString()),
            )
        }
        sent.incrementAndGet()
        items.markSynced(item.id, changedAt)
    }

    private suspend fun syncType(client: JellyfinClient, type: ItemType) {
        val seen = HashSet<String>()
        var start = 0
        var total: Int
        while (true) {
            val page = client.items(listOf(type.name), start, PAGE)
            save(page.items)
            page.items.mapTo(seen) { it.id }
            start += page.items.size
            total = page.totalRecordCount
            if (page.items.isEmpty() || start >= total) break
        }
        // The list can shift while it is read page by page. What it left out is not necessarily gone.
        if (seen.size >= total) removeMissing(items.ids(type), seen)
    }

    /** Shows load their episodes when they are opened. This also loads those that were watched on another device. */
    private suspend fun syncNextUp(client: JellyfinClient) {
        try {
            for (next in client.nextUp(NEXT_UP)) {
                val show = next.seriesId ?: continue
                // The server can choose another episode than this app does. Asking again would not change that.
                if (nextEpisode(items.episodePosters(show))?.id != next.id && asked.add(next.id)) refreshEpisodes(show)
            }
        } catch (e: HttpException) {
            if (e.leavesOffline) throw e
            Log.w("Library", "No next episodes", e)
        }
    }

    private suspend fun removeMissing(known: List<String>, seen: Set<String>) {
        known.filterNot(seen::contains).chunked(SQL_CHUNK).forEach { items.deleteUnlessDownloaded(it) }
    }

    /** Writing only what changed keeps open screens from redrawing for nothing. */
    private suspend fun save(found: List<ItemDto>) = items.merge(found.map { it.id }) { known ->
        found.mapNotNull { dto ->
            val old = known[dto.id]
            dto.toEntity(old)?.takeIf { it != old }
        }
    }

    private companion object {
        const val PAGE = 300
        const val NEXT_UP = 12
        const val WATCHED_FRACTION = 0.92
    }
}

internal fun ItemDto.toEntity(old: ItemEntity?): ItemEntity? {
    val itemType = ItemType.entries.firstOrNull { it.name == type } ?: return null
    val source = mediaSources.firstOrNull()
    val video = source?.mediaStreams?.firstOrNull { it.type == "Video" }
    val keepLocal = old?.dirtyAt != null
    return ItemEntity(
        id = id,
        type = itemType,
        name = name,
        sortName = sortName ?: name,
        year = productionYear,
        runtimeTicks = runTimeTicks ?: old?.runtimeTicks ?: 0,
        overview = overview ?: old?.overview,
        genres = genres.joinToString(", ").ifEmpty { old?.genres.orEmpty() },
        seriesId = seriesId,
        seriesName = seriesName,
        season = parentIndexNumber,
        episode = indexNumber,
        imageTag = imageTags["Primary"],
        dateCreated = dateCreated.orEmpty(),
        sourceBytes = source?.size ?: old?.sourceBytes,
        sourceBitrate = source?.bitrate ?: old?.sourceBitrate,
        sourceWidth = video?.width ?: old?.sourceWidth,
        sourceHeight = video?.height ?: old?.sourceHeight,
        sourceCodec = video?.codec ?: old?.sourceCodec,
        sourceBitDepth = video?.bitDepth ?: old?.sourceBitDepth,
        sourceRange = video?.videoRangeType ?: old?.sourceRange,
        sourceProfile = video?.profile ?: old?.sourceProfile,
        sourceFrameRate = video?.referenceFrameRate ?: old?.sourceFrameRate,
        container = source?.container ?: old?.container,
        tracks = source?.mediaStreams?.mapNotNull { stream ->
            val kind = when {
                stream.type == "Audio" -> TrackKind.Audio
                // Picture subtitles would have to be burned into the video.
                stream.type == "Subtitle" && stream.isTextSubtitleStream -> TrackKind.Subtitle
                else -> return@mapNotNull null
            }
            Track(
                index = stream.index,
                kind = kind,
                label = stream.displayTitle ?: stream.language ?: "Track ${stream.index}",
                language = stream.language,
                isDefault = stream.index == source.defaultAudioStreamIndex,
                codec = stream.codec,
            )
        } ?: old?.tracks.orEmpty(),
        chapters = chapters?.map { Chapter(it.startPositionTicks / TICKS_PER_MS, it.name) } ?: old?.chapters.orEmpty(),
        trickplay = if (trickplay == null) old?.trickplay else trickplay.orEmpty().values.firstOrNull()?.values?.map { it.toTrickplay() }?.firstOrNull { it.count > 0 },
        positionTicks = if (keepLocal) old.positionTicks else userData?.playbackPositionTicks ?: 0,
        played = if (keepLocal) old.played else userData?.played ?: false,
        lastPlayedAt = if (keepLocal) old.lastPlayedAt else parseTime(userData?.lastPlayedDate),
        dirtyAt = old?.dirtyAt,
        favorite = if (old?.favoriteDirty == true) old.favorite else userData?.isFavorite ?: false,
        favoriteDirty = old?.favoriteDirty ?: false,
        backdropTag = backdropImageTags.firstOrNull(),
    )
}

/** The one after the last that was watched, or that one if it was not finished. [all] is in order. */
fun <T : Watched> nextEpisode(all: List<T>): T? {
    // Specials are season 0, and belong to no order.
    val regular = all.filter { (it.season ?: 0) > 0 }.ifEmpty { all }
    val last = regular.indexOfLast { it.played || it.positionTicks > 0 }
    if (last >= 0 && regular[last].positionTicks > 0) return regular[last]
    return regular.drop(last + 1).firstOrNull() ?: regular.firstOrNull { !it.played } ?: regular.firstOrNull()
}

private fun TrickplayDto.toTrickplay() = Trickplay(width, height, tileWidth, tileHeight, thumbnailCount, interval)

internal fun parseTime(text: String?): Long =
    text?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: 0L

internal fun escapeLike(text: String) = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
