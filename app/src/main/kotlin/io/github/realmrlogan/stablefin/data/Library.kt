package io.github.realmrlogan.stablefin.data

import io.github.realmrlogan.stablefin.core.ItemDto
import io.github.realmrlogan.stablefin.core.TICKS_PER_MS
import io.github.realmrlogan.stablefin.core.TrickplayDto
import io.github.realmrlogan.stablefin.core.JellyfinClient
import io.github.realmrlogan.stablefin.core.UserDataUpdate
import java.time.Instant
import java.time.OffsetDateTime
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
    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing

    fun movies(): Flow<List<Poster>> = items.posters(ItemType.Movie)

    fun shows(): Flow<List<Poster>> = items.posters(ItemType.Series)

    /** The poster of each show. Episodes have none of their own. */
    fun showTags(): Flow<Map<String, String?>> = shows().map { shows -> shows.associateBy({ it.id }, { it.imageTag }) }

    fun observe(id: String): Flow<ItemEntity?> = items.observe(id)

    fun episodes(showId: String): Flow<List<ItemEntity>> = items.episodes(showId)

    suspend fun get(id: String): ItemEntity? = items.get(id)

    suspend fun search(text: String): List<Poster> = items.search(escapeLike(text.trim()))

    /** Adds the videos the library does not have yet. */
    suspend fun keep(videos: List<ItemEntity>) = items.upsert(videos.filter { items.get(it.id) == null })

    suspend fun clear() = items.clear()

    /** Sends the changes made here first, so the server's older copy cannot overwrite it. */
    suspend fun sync(): Unit = mutex.withLock {
        val client = client() ?: return
        _syncing.value = true
        try {
            sendChanges(client)
            syncType(client, ItemType.Movie)
            syncType(client, ItemType.Series)
        } finally {
            _syncing.value = false
        }
    }

    suspend fun refreshItem(id: String) {
        val client = client() ?: return
        val dto = client.item(id) ?: return
        save(listOf(dto))
    }

    suspend fun refreshEpisodes(seriesId: String) {
        val client = client() ?: return
        val episodes = client.episodes(seriesId)
        save(episodes)
        removeMissing(items.episodeIds(seriesId), episodes.mapTo(HashSet()) { it.id })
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
            val remote = client.item(item.id)
            if (item.favoriteDirty) {
                if (remote != null) client.setFavorite(item.id, item.favorite)
                items.markFavoriteSynced(item.id, item.favorite)
            }
            val changedAt = item.dirtyAt ?: continue
            // Someone watched it further on another device after this one went offline: keep the newer state.
            if (remote != null && parseTime(remote.userData?.lastPlayedDate) <= changedAt) {
                client.updateUserData(
                    item.id,
                    UserDataUpdate(item.positionTicks, item.played, Instant.ofEpochMilli(changedAt).toString()),
                )
            }
            items.markSynced(item.id, changedAt)
        }
    }

    private suspend fun syncType(client: JellyfinClient, type: ItemType) {
        val seen = HashSet<String>()
        var start = 0
        while (true) {
            val page = client.items(listOf(type.name), start, PAGE)
            save(page.items)
            page.items.mapTo(seen) { it.id }
            start += page.items.size
            if (page.items.isEmpty() || start >= page.totalRecordCount) break
        }
        removeMissing(items.ids(type), seen)
    }

    private suspend fun removeMissing(known: List<String>, seen: Set<String>) {
        known.filterNot(seen::contains).chunked(SQL_CHUNK).forEach { items.deleteUnlessDownloaded(it) }
    }

    private suspend fun save(found: List<ItemDto>) {
        val known = found.map { it.id }.chunked(SQL_CHUNK).flatMap { items.getAll(it) }.associateBy { it.id }
        val changed = found.mapNotNull { dto ->
            val old = known[dto.id]
            dto.toEntity(old)?.takeIf { it != old }
        }
        // Writing only what changed keeps open screens from redrawing for nothing.
        if (changed.isNotEmpty()) items.upsert(changed)
    }

    private companion object {
        const val PAGE = 300
        const val SQL_CHUNK = 500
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
    )
}

private fun TrickplayDto.toTrickplay() = Trickplay(width, height, tileWidth, tileHeight, thumbnailCount, interval)

internal fun parseTime(text: String?): Long =
    text?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: 0L

internal fun escapeLike(text: String) = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
