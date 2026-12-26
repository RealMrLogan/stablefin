package io.github.realmrlogan.stablefin.download

import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkRequest
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadKind
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.SettingsStore
import io.github.realmrlogan.stablefin.data.StablefinDatabase
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Everything the screens can do to the download queue. The work itself happens in [DownloadWorker]. */
class Downloads(
    private val db: StablefinDatabase,
    private val volumes: Volumes,
    private val settings: SettingsStore,
    private val workManager: () -> WorkManager,
    private val onQueued: suspend (List<ItemEntity>) -> Unit = {},
) {
    private val dao = db.downloads()

    suspend fun enqueue(picks: List<Pair<ItemEntity, DownloadChoice>>) {
        if (picks.isEmpty()) return
        db.items().upsert(picks.map { it.first }.filter { db.items().get(it.id) == null })
        var position = dao.lastPosition()
        val rows = picks.map { (item, choice) ->
            val volume = volumes.pick(choice.onCard) ?: throw IOException("No storage is available")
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
                        networkRequest(rules.wifiOnly),
                        if (rules.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
                    )
                    .setRequiresCharging(rules.onlyWhileCharging)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, WorkRequest.MIN_BACKOFF_MILLIS, TimeUnit.MILLISECONDS)
            .build()
        // Appending to a running worker closes the gap where it has just found the queue empty.
        // Otherwise replace, so that new rules apply and a waiting retry starts now.
        val policy = if (running && !rulesChanged) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
        manager.enqueueUniqueWork(WORK, policy, request)
    }

    /**
     * The ready-made network types only accept networks with working internet access. A server at home is reachable
     * without it, or through a VPN, so neither is required here.
     */
    private fun networkRequest(wifiOnly: Boolean): NetworkRequest = NetworkRequest.Builder()
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
        .apply { if (!wifiOnly) addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR) }
        .build()

    private suspend fun deleteFiles(rows: List<DownloadEntity>) = withContext(Dispatchers.IO) {
        rows.forEach { File(it.folder).deleteRecursively() }
    }

    companion object {
        const val WORK = "downloads"
    }
}
