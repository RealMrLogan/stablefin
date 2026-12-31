package io.github.realmrlogan.stablefin.data

import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverters
import androidx.room.Upsert
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

enum class ItemType { Movie, Series, Episode }

/** What decides which episode of a show comes next. */
interface Watched {
    val season: Int?
    val positionTicks: Long
    val played: Boolean
}

/** One video or show from the server, kept so the library opens without a connection. */
@Entity(
    tableName = "items",
    indices = [Index("type", "sortName"), Index("seriesId"), Index("dirtyAt")],
)
data class ItemEntity(
    @PrimaryKey val id: String,
    val type: ItemType,
    val name: String,
    val sortName: String,
    val year: Int? = null,
    val runtimeTicks: Long = 0,
    val overview: String? = null,
    val genres: String = "",
    val seriesId: String? = null,
    val seriesName: String? = null,
    override val season: Int? = null,
    val episode: Int? = null,
    val imageTag: String? = null,
    val dateCreated: String = "",
    // Filled when the details are opened.
    val sourceBytes: Long? = null,
    val sourceBitrate: Long? = null,
    val sourceWidth: Int? = null,
    val sourceHeight: Int? = null,
    val sourceCodec: String? = null,
    val sourceBitDepth: Int? = null,
    val sourceRange: String? = null,
    val sourceProfile: String? = null,
    val sourceFrameRate: Double? = null,
    val container: String? = null,
    val tracks: List<Track> = emptyList(),
    @ColumnInfo(defaultValue = "") val chapters: List<Chapter> = emptyList(),
    /** Null if the server has not made any preview pictures, which it does not do by default. */
    val trickplay: Trickplay? = null,
    // Watch state.
    override val positionTicks: Long = 0,
    override val played: Boolean = false,
    val lastPlayedAt: Long = 0,
    /** When the watch state changed here and has not reached the server yet. */
    val dirtyAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val favorite: Boolean = false,
    /** Whether [favorite] changed here and has not reached the server yet. */
    @ColumnInfo(defaultValue = "0") val favoriteDirty: Boolean = false,
    /** The wide picture of a movie or show. Episodes use the one of their show. */
    val backdropTag: String? = null,
) : Watched {
    val fullTitle: String get() = if (type == ItemType.Episode) "$seriesName, S${season ?: 0} E${episode ?: 0}, $name" else name
}

/** The columns a poster needs. Scrolling never loads overviews or track lists. */
data class Poster(
    val id: String,
    val type: ItemType,
    val name: String,
    val year: Int?,
    val runtimeTicks: Long,
    val seriesId: String?,
    val seriesName: String?,
    override val season: Int?,
    val episode: Int?,
    val imageTag: String?,
    override val positionTicks: Long,
    override val played: Boolean,
    val lastPlayedAt: Long,
    val backdropTag: String? = null,
) : Watched

enum class DownloadState { Queued, Running, Paused, Failed, Done }

enum class DownloadKind { Converted, Original }

@Entity(tableName = "downloads", indices = [Index("state", "position")])
data class DownloadEntity(
    @PrimaryKey val itemId: String,
    val state: DownloadState,
    val position: Long,
    val kind: DownloadKind,
    val videoBitrate: Int = 0,
    val audioBitrate: Int = 0,
    val resolution: String = "",
    val qualityLabel: String,
    val audioIndex: Int? = null,
    val audioLabel: String? = null,
    val subtitleIndex: Int? = null,
    val subtitleLabel: String? = null,
    val extension: String = "",
    val folder: String,
    val onCard: Boolean,
    val expectedBytes: Long,
    val bytes: Long = 0,
    val fraction: Float = 0f,
    val speed: Float? = null,
    val remainingMs: Long? = null,
    /** Why the conversion is slow, or null if it is not. */
    val slowReason: String? = null,
    val error: String? = null,
    val mediaFile: String? = null,
    val subtitleFile: String? = null,
)

data class DownloadWithItem(@Embedded val download: DownloadEntity, @Embedded(prefix = "i_") val item: Poster)

data class DownloadMark(val itemId: String, val seriesId: String?, val state: DownloadState, val fraction: Float)

/** SQLite limits how many values one question can hold. */
internal const val SQL_CHUNK = 500

private const val POSTER =
    "id, type, name, year, runtimeTicks, seriesId, seriesName, season, episode, imageTag, positionTicks, played, lastPlayedAt, backdropTag"

private const val JOINED = """
    SELECT d.*, i.id AS i_id, i.type AS i_type, i.name AS i_name, i.year AS i_year, i.runtimeTicks AS i_runtimeTicks,
    i.seriesId AS i_seriesId, i.seriesName AS i_seriesName, i.season AS i_season, i.episode AS i_episode,
    i.imageTag AS i_imageTag, i.positionTicks AS i_positionTicks, i.played AS i_played, i.lastPlayedAt AS i_lastPlayedAt,
    i.backdropTag AS i_backdropTag
    FROM downloads d JOIN items i ON i.id = d.itemId
"""

@Dao
interface ItemDao {
    @Query("SELECT $POSTER FROM items WHERE type = :type ORDER BY sortName COLLATE NOCASE")
    fun posters(type: ItemType): Flow<List<Poster>>

    @Query(
        """SELECT $POSTER FROM items WHERE type != 'Episode' AND name LIKE '%' || :text || '%' ESCAPE '\'
        ORDER BY name LIKE :text || '%' ESCAPE '\' DESC, sortName COLLATE NOCASE LIMIT 60""",
    )
    suspend fun search(text: String): List<Poster>

    /** Movies that were started, and every episode of the shows that were. */
    @Query(
        """SELECT $POSTER FROM items WHERE (type = 'Movie' AND positionTicks > 0) OR (type = 'Episode' AND seriesId IN
        (SELECT seriesId FROM items WHERE type = 'Episode' AND (played OR positionTicks > 0))) ORDER BY season, episode""",
    )
    fun started(): Flow<List<Poster>>

    @Query("SELECT * FROM items WHERE id = :id")
    fun observe(id: String): Flow<ItemEntity?>

    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun get(id: String): ItemEntity?

    @Query("SELECT * FROM items WHERE id IN (:ids)")
    suspend fun getAll(ids: List<String>): List<ItemEntity>

    @Query("SELECT * FROM items WHERE type = 'Episode' AND seriesId = :seriesId ORDER BY season, episode")
    fun episodes(seriesId: String): Flow<List<ItemEntity>>

    @Query("SELECT $POSTER FROM items WHERE type = 'Episode' AND seriesId = :seriesId ORDER BY season, episode")
    suspend fun episodePosters(seriesId: String): List<Poster>

    @Upsert
    suspend fun upsert(items: List<ItemEntity>)

    /** Writes what [change] makes of the saved items, without losing what else is written in the meantime. */
    @Transaction
    suspend fun merge(ids: List<String>, change: (Map<String, ItemEntity>) -> List<ItemEntity>) {
        val changed = change(ids.chunked(SQL_CHUNK).flatMap { getAll(it) }.associateBy { it.id })
        if (changed.isNotEmpty()) upsert(changed)
    }

    @Query("SELECT id FROM items WHERE type = :type")
    suspend fun ids(type: ItemType): List<String>

    @Query("SELECT id FROM items WHERE type = 'Episode' AND seriesId = :seriesId")
    suspend fun episodeIds(seriesId: String): List<String>

    /** Downloaded videos stay, even when the server no longer has them. */
    @Query(
        """DELETE FROM items WHERE id IN (:ids) AND id NOT IN (SELECT itemId FROM downloads)
        AND id NOT IN (SELECT i.seriesId FROM items i JOIN downloads d ON d.itemId = i.id WHERE i.seriesId IS NOT NULL)""",
    )
    suspend fun deleteUnlessDownloaded(ids: List<String>)

    @Query(
        "UPDATE items SET positionTicks = :position, played = :played, lastPlayedAt = :at, dirtyAt = :at WHERE id = :id",
    )
    suspend fun setProgress(id: String, position: Long, played: Boolean, at: Long)

    @Query("UPDATE items SET favorite = :favorite, favoriteDirty = 1 WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("SELECT * FROM items WHERE dirtyAt IS NOT NULL OR favoriteDirty")
    suspend fun dirty(): List<ItemEntity>

    /** Only clears the mark if nothing changed while it was being sent. */
    @Query("UPDATE items SET dirtyAt = NULL WHERE id = :id AND dirtyAt = :sentAt")
    suspend fun markSynced(id: String, sentAt: Long)

    @Query("UPDATE items SET favoriteDirty = 0 WHERE id = :id AND favorite = :sent")
    suspend fun markFavoriteSynced(id: String, sent: Boolean)

    @Query("DELETE FROM items")
    suspend fun clear()
}

@Dao
interface DownloadDao {
    @Query("$JOINED WHERE d.state != 'Done' ORDER BY d.state = 'Running' DESC, d.position")
    fun queue(): Flow<List<DownloadWithItem>>

    @Query("$JOINED WHERE d.state = 'Done'")
    fun finished(): Flow<List<DownloadWithItem>>

    @Query("SELECT d.itemId, i.seriesId, d.state, d.fraction FROM downloads d JOIN items i ON i.id = d.itemId")
    fun marks(): Flow<List<DownloadMark>>

    @Query("SELECT * FROM downloads WHERE itemId = :id")
    fun observe(id: String): Flow<DownloadEntity?>

    @Query("SELECT * FROM downloads WHERE itemId = :id")
    suspend fun get(id: String): DownloadEntity?

    @Query("SELECT * FROM downloads")
    suspend fun all(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE state = 'Queued' ORDER BY position LIMIT 1")
    suspend fun next(): DownloadEntity?

    @Query("SELECT COALESCE(MAX(position), 0) FROM downloads")
    suspend fun lastPosition(): Long

    @Query("SELECT COALESCE(MIN(position), 0) FROM downloads")
    suspend fun firstPosition(): Long

    @Upsert
    suspend fun upsert(downloads: List<DownloadEntity>)

    @Query("UPDATE downloads SET state = :to, error = :error, speed = NULL, remainingMs = NULL, slowReason = NULL WHERE itemId = :id AND state = :from")
    suspend fun move(id: String, from: DownloadState, to: DownloadState, error: String? = null): Int

    @Query("UPDATE downloads SET state = 'Paused', speed = NULL, remainingMs = NULL, slowReason = NULL WHERE itemId = :id AND state IN ('Queued', 'Running')")
    suspend fun pause(id: String)

    @Query("UPDATE downloads SET state = 'Paused', speed = NULL, remainingMs = NULL, slowReason = NULL WHERE state IN ('Queued', 'Running')")
    suspend fun pauseAll()

    @Query("UPDATE downloads SET state = 'Queued', error = NULL WHERE itemId = :id AND state IN ('Paused', 'Failed')")
    suspend fun resume(id: String)

    @Query("UPDATE downloads SET state = 'Queued', error = NULL WHERE state IN ('Paused', 'Failed')")
    suspend fun resumeAll()

    /** After the process was killed, nothing is really running. */
    @Query("UPDATE downloads SET state = 'Queued', speed = NULL, remainingMs = NULL, slowReason = NULL WHERE state = 'Running'")
    suspend fun requeueInterrupted()

    @Query("UPDATE downloads SET position = :position WHERE itemId = :id")
    suspend fun setPosition(id: String, position: Long)

    @Query(
        """UPDATE downloads SET bytes = :bytes, fraction = :fraction, speed = :speed, remainingMs = :remainingMs, slowReason = :slowReason
        WHERE itemId = :id AND state = 'Running'""",
    )
    suspend fun progress(id: String, bytes: Long, fraction: Float, speed: Float?, remainingMs: Long?, slowReason: String?)

    @Query(
        """UPDATE downloads SET state = 'Done', bytes = :bytes, fraction = 1, speed = NULL, remainingMs = NULL, slowReason = NULL,
        error = NULL, mediaFile = :media, subtitleFile = :subtitles, qualityLabel = COALESCE(:label, qualityLabel)
        WHERE itemId = :id""",
    )
    suspend fun finish(id: String, bytes: Long, media: String, subtitles: String?, label: String?)

    @Query("DELETE FROM downloads WHERE itemId IN (:ids)")
    suspend fun delete(ids: List<String>)

    @Transaction
    suspend fun moveToFront(id: String) = setPosition(id, firstPosition() - 1)
}

/** Version 2 could also ask for HEVC. A download that is still waiting for it starts over in H.264. */
@DeleteColumn(tableName = "downloads", columnName = "codec")
@DeleteColumn(tableName = "downloads", columnName = "madeCodec")
class OnlyH264 : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) =
        db.execSQL("UPDATE downloads SET qualityLabel = REPLACE(qualityLabel, ' HEVC', '') WHERE state != 'Done'")
}

@Database(
    entities = [ItemEntity::class, DownloadEntity::class],
    version = 7,
    autoMigrations = [AutoMigration(1, 2), AutoMigration(2, 3, OnlyH264::class), AutoMigration(3, 4), AutoMigration(4, 5), AutoMigration(5, 6), AutoMigration(6, 7)],
)
@TypeConverters(Converters::class)
abstract class StablefinDatabase : RoomDatabase() {
    abstract fun items(): ItemDao
    abstract fun downloads(): DownloadDao
}
