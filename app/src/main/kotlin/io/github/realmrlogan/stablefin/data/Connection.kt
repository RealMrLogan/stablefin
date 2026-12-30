package io.github.realmrlogan.stablefin.data

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import io.github.realmrlogan.stablefin.core.HttpException
import io.github.realmrlogan.stablefin.core.JellyfinClient
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Whether nothing else will work either: the sign-in has expired, or a proxy answers for a server that is away. */
internal val HttpException.leavesOffline: Boolean get() = code == 401 || code in 502..504

/** Knows whether the server answers and what kind of network there is. */
class Connection(val client: StateFlow<JellyfinClient?>) {
    private val _online = MutableStateFlow(false)

    /** Whether the server answered the last time the app tried. */
    val online: StateFlow<Boolean> = _online

    private val _onWifi = MutableStateFlow(false)
    val onWifi: StateFlow<Boolean> = _onWifi

    /** Runs a network task that may fail, and notes whether the server answered. Returns whether the task worked. */
    suspend fun attempt(task: suspend () -> Unit): Boolean = try {
        task()
        _online.value = client.value != null
        true
    } catch (e: HttpException) {
        Log.i("Connection", "The server refused: $e")
        _online.value = !e.leavesOffline
        false
    } catch (e: IOException) {
        Log.i("Connection", "Server not reachable: $e")
        _online.value = false
        false
    }

    /** Calls [onAvailable] whenever a network appears that could lead to the server. */
    fun watch(connectivity: ConnectivityManager, onAvailable: () -> Unit) {
        connectivity.registerNetworkCallback(
            networkRequest(wifiOnly = false),
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = onAvailable()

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
    }

    companion object {
        /**
         * The ready-made network types only accept networks with working internet access. A server at home is reachable
         * without it, or through a VPN, so neither is required here.
         */
        fun networkRequest(wifiOnly: Boolean): NetworkRequest = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .apply { if (!wifiOnly) addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR) }
            .build()
    }
}
