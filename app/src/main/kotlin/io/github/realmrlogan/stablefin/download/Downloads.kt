package io.github.realmrlogan.stablefin.download

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import io.github.realmrlogan.stablefin.data.Connection
import io.github.realmrlogan.stablefin.data.DownloadDao
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadMark
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.DownloadWithItem
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.SettingsStore
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Everything the screens can do to the download queue. The work itself happens in [DownloadWorker]. */
class Downloads(
    private val dao: DownloadDao,
    private val library: Library,
    private val volumes: Volumes,
    private val settings: SettingsStore,
    private val workManager: () -> WorkManager,
    private val onQueued: suspend (List<ItemEntity>) -> Unit = {},
) {
    fun queue(): Flow<List<DownloadWithItem>> = dao.queue()

    fun finished(): Flow<List<DownloadWithItem>> = dao.finished()

    fun observe(id: String): Flow<DownloadEntity?> = dao.observe(id)

    suspend fun finished(id: String): DownloadEntity? = dao.get(id)?.takeIf { it.state == DownloadState.Done }

    /** Rounded, so a running download does not rebuild a whole grid many times a minute. */
    fun marks(): Flow<List<DownloadMark>> = dao.marks()
        .map { list -> list.map { it.copy(fraction = (it.fraction * 20).toInt() / 20f) } }
        .distinctUntilChanged()

    /** Works without a connection too: the queue waits for the server. */
    suspend fun enqueue(picks: List<Pair<ItemEntity, DownloadChoice>>) {
        if (picks.isEmpty()) return
        library.keep(picks.map { it.first })
        var position = dao.lastPosition()
        val rows = picks.map { (item, choice) ->
            val volume = volumes.pick(choice.onCard)
            DownloadEntity(
                itemId = item.id,
                state = DownloadState.Queued,
                position = ++position,
                kind = choice.kind,
                videoBitrate = choice.spec?.videoBitrate ?: 0,
                audioBitrate = choice.spec?.audioBitrate ?: 0,
                resolution = choice.spec?.resolution?.name.orEmpty(),
                qualityLabel = choice.spec?.resolution?.label ?: "Original",
                audioIndex = choice.audio?.index,
                audioLabel = choice.audio?.label,
                subtitleIndex = choice.subtitle?.index,
                subtitleLabel = choice.subtitle?.label,
                extension = if (choice.spec == null) item.container.orEmpty().substringBefore(',') else "",
                folder = File(volume.root, item.id).path,
                onCard = volume.isCard,
                expectedBytes = choice.expectedBytes(item),
            )
        }
        // Downloading again with other choices replaces the old copy.
        deleteFiles(rows.mapNotNull { dao.get(it.itemId) }.filter { it.state == DownloadState.Done })
        dao.upsert(rows)
        start()
        onQueued(picks.map { it.first })
    }

    suspend fun pause(id: String) = dao.pause(id)

    suspend fun pauseAll() = dao.pauseAll()

    suspend fun resume(id: String) {
        dao.resume(id)
        start()
    }

    suspend fun resumeAll() {
        dao.resumeAll()
        start()
    }

    suspend fun moveToFront(id: String) = dao.moveToFront(id)

    /** Cancels or removes downloads. The watch state stays. */
    suspend fun remove(ids: List<String>) {
        val rows = ids.mapNotNull { dao.get(it) }
        // Deleting the row first makes the worker let go of the folder.
        ids.chunked(500).forEach { dao.delete(it) }
        deleteFiles(rows)
    }

    suspend fun removeAll() {
        workManager().cancelUniqueWork(WORK)
        remove(dao.all().map { it.itemId })
    }

    /** Starts the worker if there is something to do. Call after the queue or the rules change. */
    suspend fun start(rulesChanged: Boolean = false) {
        val manager = workManager()
        val running = manager.getWorkInfosForUniqueWorkFlow(WORK).first().any { it.state == WorkInfo.State.RUNNING }
        if (!running) dao.requeueInterrupted()
        if (dao.next() == null) return
        val rules = settings.settings.value
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkRequest(
                        Connection.networkRequest(rules.wifiOnly),
                        if (rules.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
                    )
                    .setRequiresCharging(rules.onlyWhileCharging)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build()
        // Appending to a running worker closes the gap where it has just found the queue empty.
        // Otherwise replace, so that new rules apply and a waiting retry starts now.
        val policy = if (running && !rulesChanged) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
        manager.enqueueUniqueWork(WORK, policy, request)
    }

    private suspend fun deleteFiles(rows: List<DownloadEntity>) = withContext(Dispatchers.IO) {
        rows.forEach { File(it.folder).deleteRecursively() }
    }

    companion object {
        const val WORK = "downloads"
    }
}
