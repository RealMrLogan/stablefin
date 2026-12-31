package io.github.realmrlogan.stablefin

import android.app.Application
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import androidx.core.content.getSystemService
import androidx.room.Room
import androidx.work.WorkManager
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade
import io.github.realmrlogan.stablefin.core.DeviceIdentity
import io.github.realmrlogan.stablefin.core.JellyfinClient
import io.github.realmrlogan.stablefin.core.Releases
import io.github.realmrlogan.stablefin.crash.CrashReports
import io.github.realmrlogan.stablefin.data.Connection
import io.github.realmrlogan.stablefin.data.DownloadDao
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.PosterImage
import io.github.realmrlogan.stablefin.data.SettingsStore
import io.github.realmrlogan.stablefin.data.StablefinDatabase
import io.github.realmrlogan.stablefin.download.Decoders
import io.github.realmrlogan.stablefin.download.DeviceDecoders
import io.github.realmrlogan.stablefin.download.Downloads
import io.github.realmrlogan.stablefin.download.Volumes
import io.github.realmrlogan.stablefin.download.limits
import io.github.realmrlogan.stablefin.update.Updates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

/** The app's long-lived objects, made by hand because there are only a few. */
class Graph(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsStore(app)
    val http: OkHttpClient by lazy { JellyfinClient.defaultHttpClient() }

    private val db: StablefinDatabase by lazy {
        Room.databaseBuilder(app, StablefinDatabase::class.java, "stablefin.db").build()
    }

    /** False on most tablets. */
    val hasMobileData: Boolean = app.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    private val device = DeviceIdentity(settings.deviceId, Build.MODEL ?: "Android", BuildConfig.VERSION_NAME)

    private val client: StateFlow<JellyfinClient?> = settings.session
        .map { session -> session?.let { clientFor(it.serverUrl, it.token, it.userId) } }
        .stateIn(scope, SharingStarted.Eagerly, settings.session.value?.let { clientFor(it.serverUrl, it.token, it.userId) })

    val connection = Connection(client)

    /** For the worker, which moves a download through its states. */
    val downloadTable: DownloadDao get() = db.downloads()

    val library by lazy { Library(db.items(), { client.value }) }
    val volumes = Volumes(app)
    val decoders: Decoders = DeviceDecoders

    val downloads by lazy {
        Downloads(db.downloads(), library, volumes, settings, { WorkManager.getInstance(app) }) { items ->
            savePictures(items)
        }
    }

    /** Pictures must be on disk before the connection goes away. */
    private suspend fun savePictures(videos: List<ItemEntity>) {
        val loader = SingletonImageLoader.get(app)
        val shows = videos.mapNotNull { it.seriesId }.distinct().mapNotNull { library.get(it) }
        (videos + shows).flatMap { item ->
            val poster = listOf(PosterImage.Size.Small, if (item.type == ItemType.Episode) PosterImage.Size.Wide else PosterImage.Size.Large)
            poster.map { PosterImage(item.id, item.imageTag, it) } +
                listOf(PosterImage.Size.Thumb, PosterImage.Size.Wide).map { PosterImage(item.id, item.backdropTag, it, backdrop = true) }
        }.filter { it.tag != null }.forEach {
            // Only the file matters here, so the picture is read as small as possible and not kept in memory.
            loader.enqueue(ImageRequest.Builder(app).data(it).size(1).memoryCachePolicy(CachePolicy.DISABLED).build())
        }
    }

    /** Downloads from before version 0.3.42 came without wide pictures. */
    private var picturesSaved = false

    /** An update is small, but it follows the same Wi-Fi rule as videos. */
    val updates by lazy { Updates(app, Releases(http), settings) { !hasMobileData || !settings.settings.value.wifiOnly || connection.onWifi.value } }

    val crashes = CrashReports(app.filesDir.resolve("crash.txt"))

    fun clientFor(server: String, token: String? = null, userId: String? = null) =
        JellyfinClient(http, device, server, token, userId)

    /** Catches up with the server whenever a network appears. */
    fun start() {
        app.getSystemService<ConnectivityManager>()?.let { connection.watch(it, ::refresh) }
        scope.launch(Dispatchers.IO) { crashes.load() }
        scope.launch { if (client.value != null) downloads.start() }
        // After a sign-in, also one that replaces an expired one.
        scope.launch { client.drop(1).collect { if (it != null) refresh() } }
        scope.launch { for (request in refreshes) catchUp() }
        // The first question to the system about its decoders is slow, so ask before a page needs the answer.
        scope.launch { DeviceDecoders.limits() }
    }

    /** Several networks can appear at once, and every visit to the library asks too. One more sync covers them all. */
    private val refreshes = Channel<Unit>(Channel.CONFLATED)

    fun refresh() {
        refreshes.trySend(Unit)
    }

    private suspend fun catchUp() {
        // A waiting download need not sit out its retry delay once the server answers.
        if (!connection.attempt { library.sync() } || client.value == null) return
        downloads.start()
        if (!picturesSaved) {
            picturesSaved = true
            savePictures(downloads.finished().first().mapNotNull { library.get(it.item.id) })
        }
    }

    fun signOut() {
        scope.launch {
            val old = client.value
            downloads.removeAll()
            settings.signOut()
            library.clear()
            connection.attempt { old?.signOut() }
        }
    }

    fun imageLoader(): ImageLoader = ImageLoader.Builder(app)
        .components {
            add(PosterImage.Keyer())
            add(PosterImage.Mapper { client.value })
            add(OkHttpNetworkFetcherFactory(callFactory = { http }))
        }
        .memoryCache { MemoryCache.Builder().maxSizePercent(app, 0.15).build() }
        // Kept in app files, not the cache folder, so the system does not clear posters needed offline.
        .diskCache {
            DiskCache.Builder().directory(app.filesDir.resolve("posters").toOkioPath()).maxSizeBytes(300L * 1024 * 1024).build()
        }
        .allowRgb565(true)
        .crossfade(false)
        .build()
}
