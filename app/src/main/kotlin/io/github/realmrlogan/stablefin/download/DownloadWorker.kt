package io.github.realmrlogan.stablefin.download

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import io.github.realmrlogan.stablefin.MainActivity
import io.github.realmrlogan.stablefin.R
import io.github.realmrlogan.stablefin.StablefinApp
import io.github.realmrlogan.stablefin.core.DownloadRequest
import io.github.realmrlogan.stablefin.core.Downloader
import io.github.realmrlogan.stablefin.core.HttpException
import io.github.realmrlogan.stablefin.core.JellyfinClient
import io.github.realmrlogan.stablefin.core.LowSpaceException
import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.core.SourceChangedException
import io.github.realmrlogan.stablefin.core.StorageException
import io.github.realmrlogan.stablefin.core.TrackChoice
import io.github.realmrlogan.stablefin.core.TranscodeRefusedException
import io.github.realmrlogan.stablefin.core.TranscodeSpec
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadKind
import io.github.realmrlogan.stablefin.data.DownloadProblem
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.PreviewPictures
import io.github.realmrlogan.stablefin.data.isSignInExpired
import io.github.realmrlogan.stablefin.text.Format
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Works through the queue one video at a time. The [Downloader] uses what the server can do for that one. */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val graph = (context.applicationContext as StablefinApp).graph
    private val dao = graph.downloadTable

    override suspend fun getForegroundInfo(): ForegroundInfo =
        foreground(applicationContext.getString(R.string.notification_preparing), null)

    override suspend fun doWork(): Result {
        val client = graph.connection.client.value ?: return Result.success()
        goForeground()
        dao.requeueInterrupted()
        while (true) {
            val next = dao.next() ?: return Result.success()
            if (dao.move(next.itemId, DownloadState.Queued, DownloadState.Running) == 0) continue
            when (runOne(client, next)) {
                Outcome.Continue -> Unit
                Outcome.RetryLater -> return Result.retry()
                Outcome.Stop -> return Result.success()
            }
        }
    }

    private enum class Outcome { Continue, RetryLater, Stop }

    private suspend fun runOne(client: JellyfinClient, row: DownloadEntity): Outcome {
        try {
            val finished = untilNoLongerRunning(row.itemId) { download(client, row) }
            if (!finished && dao.get(row.itemId) == null) File(row.folder).deleteRecursively()
            return Outcome.Continue
        } catch (e: CancellationException) {
            // The system stopped the work, for example because Wi-Fi went away. It starts again by itself.
            withContext(NonCancellable) { dao.move(row.itemId, DownloadState.Running, DownloadState.Queued) }
            throw e
        } catch (e: IOException) {
            Log.w(TAG, "Download of ${row.itemId} stopped", e)
            if (e is HttpException && e.isSignInExpired) {
                // Nothing in the queue can work until the person signs in, which starts the queue again.
                graph.connection.signInRefused(client)
                dao.move(row.itemId, DownloadState.Running, DownloadState.Queued, DownloadProblem.SignInExpired.name)
                // Unless that happened while this ran with the old sign-in.
                return if (graph.connection.client.value === client) Outcome.Stop else Outcome.RetryLater
            }
            // While the server is away nothing in the queue can work, so wait for it, however long that takes.
            // A missing card is worth a few more tries, but must not hold up the queue for good.
            val onStorage = e is StorageException
            val serverAnswers = graph.connection.serverAnswers()
            if (isTransient(e) && (runAttemptCount < MAX_ATTEMPTS || (!serverAnswers && !onStorage))) {
                val reason = if (onStorage) DownloadProblem.StorageAway else DownloadProblem.ServerAway
                dao.move(row.itemId, DownloadState.Running, DownloadState.Queued, reason.name)
                return Outcome.RetryLater
            }
            dao.move(row.itemId, DownloadState.Running, DownloadState.Failed, problemOf(e).name)
            return Outcome.Continue
        }
    }

    /** Runs [block] until it finishes, or cancels it as soon as the person pauses or removes the download. */
    private suspend fun untilNoLongerRunning(id: String, block: suspend () -> Unit): Boolean = coroutineScope {
        var finished = false
        val work = launch {
            block()
            finished = true
        }
        val watch = launch {
            dao.observe(id).first { it?.state != DownloadState.Running && it?.state != DownloadState.Done }
            work.cancel()
        }
        work.join()
        watch.cancel()
        finished
    }

    private suspend fun download(client: JellyfinClient, row: DownloadEntity) {
        val keepFree = graph.settings.settings.value.keepFreeGigabytes * 1_000_000_000L
        val folder = File(row.folder)
        // Conversion speed is only meaningful in memory, but the queue screen reads it from the row.
        var lastWrite = 0L
        // Chapters and preview pictures may have come after the video.
        graph.connection.attempt { graph.library.refreshItem(row.itemId) }
        val item = graph.library.get(row.itemId)
        val name = item?.name.orEmpty()
        val is4K = Format.resolution(item?.sourceWidth, item?.sourceHeight) == "4K"
        val media = Downloader(client, hasSpace = { roomLeft(folder) > keepFree }, maxConversions = if (is4K) 4 else 6).download(row.toRequest(), folder) { p ->
            val now = System.currentTimeMillis()
            if (now - lastWrite < PROGRESS_EVERY_MS && p.fraction < 1f) return@download
            lastWrite = now
            dao.progress(row.itemId, p.bytes, p.fraction, p.speed, p.remainingMs, item?.let { slowReason(it, p) })
            notify(name, p.fraction)
        }
        // Previews are an extra, so the download does not wait for a server that fails to send them.
        if (item != null) graph.connection.attempt { PreviewPictures.save(client, item, folder) }
        val made = media.made
        // The label so far says what was asked for. From here on it says what arrived.
        val label = made?.let { video -> Format.resolution(video.width, video.height) }
        dao.finish(row.itemId, media.bytes, media.mediaFile.path, media.subtitleFile?.path, label)
    }

    @SuppressLint("UsableSpace")
    private fun roomLeft(folder: File): Long = generateSequence(folder) { it.parentFile }.first { it.exists() }.usableSpace

    private fun DownloadEntity.toRequest(): DownloadRequest = when (kind) {
        DownloadKind.Original -> DownloadRequest.Original(itemId, extension)
        DownloadKind.Converted -> DownloadRequest.Converted(
            itemId,
            TranscodeSpec(videoBitrate, audioBitrate, Resolution.valueOf(resolution)),
            TrackChoice(audioIndex, subtitleIndex),
        )
    }

    private fun isTransient(e: IOException) = when (e) {
        is LowSpaceException, is SourceChangedException, is TranscodeRefusedException -> false
        is HttpException -> e.code >= 500
        else -> true
    }

    private fun problemOf(e: IOException): DownloadProblem = when {
        e is LowSpaceException -> DownloadProblem.NoSpace
        e is StorageException -> DownloadProblem.StorageRefused
        e is SourceChangedException -> DownloadProblem.SourceChanged
        e is TranscodeRefusedException -> DownloadProblem.ConversionRefused
        e is HttpException && e.code == 403 -> DownloadProblem.NotAllowed
        e is HttpException && e.code == 404 -> DownloadProblem.Gone
        else -> DownloadProblem.NoAnswer
    }

    // region Notification

    private suspend fun goForeground() {
        try {
            setForeground(getForegroundInfo())
        } catch (e: IllegalStateException) {
            // Newer Android versions refuse this from the background. The work still runs, with a time limit.
            Log.w(TAG, "Running without a foreground service", e)
        }
    }

    private fun notify(title: String, fraction: Float) {
        val manager = applicationContext.getSystemService<NotificationManager>() ?: return
        manager.notify(NOTIFICATION, notification(title, fraction))
    }

    private fun foreground(title: String, fraction: Float?): ForegroundInfo {
        val notification = notification(title, fraction)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION, notification)
        }
    }

    private fun notification(title: String, fraction: Float?): Notification {
        val context = applicationContext
        context.getSystemService<NotificationManager>()?.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_downloads), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setProgress(100, ((fraction ?: 0f) * 100).toInt(), fraction == null)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    // endregion

    private companion object {
        const val TAG = "DownloadWorker"
        const val CHANNEL = "downloads"
        const val NOTIFICATION = 1
        const val MAX_ATTEMPTS = 5
        const val PROGRESS_EVERY_MS = 1_000L
    }
}
