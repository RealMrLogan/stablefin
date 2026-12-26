package io.github.realmrlogan.stablefin

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import androidx.core.content.getSystemService
import androidx.room.Room
import androidx.work.WorkManager
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade
import io.github.realmrlogan.stablefin.core.DeviceIdentity
import io.github.realmrlogan.stablefin.core.JellyfinClient
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.SettingsStore
import io.github.realmrlogan.stablefin.data.StablefinDatabase
import io.github.realmrlogan.stablefin.download.Downloads
import io.github.realmrlogan.stablefin.download.Volumes
import io.github.realmrlogan.stablefin.ui.PosterImage
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

/** The app's long-lived objects, made by hand because there are only a few. */
class Graph(private val app: Application) {
    val context: Context get() = app
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsStore(app)
    val http: OkHttpClient by lazy { JellyfinClient.defaultHttpClient() }

    val db: StablefinDatabase by lazy {
        Room.databaseBuilder(app, StablefinDatabase::class.java, "stablefin.db").build()
    }

    /** False on most tablets. */
    val hasMobileData: Boolean = app.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    private val device = DeviceIdentity(settings.deviceId, Build.MODEL ?: "Android", BuildConfig.VERSION_NAME)

    val client: StateFlow<JellyfinClient?> = settings.session
        .map { session -> session?.let { clientFor(it.serverUrl, it.token, it.userId) } }
        .stateIn(scope, SharingStarted.Eagerly, settings.session.value?.let { clientFor(it.serverUrl, it.token, it.userId) })

    val library by lazy { Library(db, { client.value }) }
    val volumes = Volumes(app)

    val downloads by lazy {
        Downloads(db, volumes, settings, { WorkManager.getInstance(app) }) { items ->
            // Posters must be on disk before the connection goes away.
            val loader = SingletonImageLoader.get(app)
            items.flatMap { listOfNotNull(it.id to it.imageTag, it.seriesId?.let { id -> id to seriesTag(id) }) }
                .distinct()
                .forEach { (id, tag) ->
                    PosterImage.Size.entries.forEach { size ->
                        loader.enqueue(ImageRequest.Builder(app).data(PosterImage(id, tag, size)).build())
                    }
                }
        }
    }

    private suspend fun seriesTag(id: String) = db.items().get(id)?.imageTag

    private val _online = MutableStateFlow(false)

    /** Whether the server answered the last time the app tried. */
    val online: StateFlow<Boolean> = _online

    private val _onWifi = MutableStateFlow(false)
    val onWifi: StateFlow<Boolean> = _onWifi

    fun clientFor(server: String, token: String? = null, userId: String? = null) =
        JellyfinClient(http, device, server, token, userId)

    /** Catches up with the server whenever a network appears. */
    fun start() {
        val connectivity = app.getSystemService<ConnectivityManager>() ?: return
        val request = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .build()
        connectivity.registerNetworkCallback(
            request,
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    refresh()
                }

                override fun onLost(network: Network) {
                    _online.value = false
                }
            },
        )
        connectivity.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    _onWifi.value = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                }

                override fun onLost(network: Network) {
                    _onWifi.value = false
                }
            },
        )
        scope.launch { if (client.value != null) downloads.start() }
    }

    fun refresh() {
        scope.launch {
            // A waiting download need not sit out its retry delay once the server answers.
            if (tryOnline { library.sync() } && client.value != null) downloads.start()
        }
    }

    /** Runs a network task whose failure only means "offline". Returns whether it worked. */
    suspend fun tryOnline(block: suspend () -> Unit): Boolean = try {
        block()
        _online.value = client.value != null
        true
    } catch (e: IOException) {
        Log.i("Graph", "Server not reachable: $e")
        _online.value = false
        false
    }

    fun signOut() {
        scope.launch {
            val old = client.value
            downloads.removeAll()
            settings.signOut()
            db.items().clear()
            _online.value = false
            try {
                old?.signOut()
            } catch (e: IOException) {
                Log.i("Graph", "Could not tell the server about signing out: $e")
            }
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
