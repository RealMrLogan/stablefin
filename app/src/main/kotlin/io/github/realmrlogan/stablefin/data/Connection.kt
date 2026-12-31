package io.github.realmrlogan.stablefin.data

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import io.github.realmrlogan.stablefin.core.HttpException
import io.github.realmrlogan.stablefin.core.JellyfinClient
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Whether nothing else will work either: the sign-in has expired, or a proxy answers for a server that is away. */
internal val HttpException.leavesOffline: Boolean get() = isSignInExpired || code in 502..504

internal val HttpException.isSignInExpired: Boolean get() = code == 401

/** Knows whether the server answers and what kind of network there is. */
class Connection(val client: StateFlow<JellyfinClient?>) {
    private val _online = MutableStateFlow(false)

    /** Whether the server answered the last time the app tried. */
    val online: StateFlow<Boolean> = _online

    private val _onWifi = MutableStateFlow(false)
    val onWifi: StateFlow<Boolean> = _onWifi

    /** The client whose sign-in the server no longer accepts. A new sign-in makes a new client. */
    private val refused = MutableStateFlow<JellyfinClient?>(null)

    /** Whether the person has to sign in again. Everything on the device keeps working until then. */
    val signInExpired: Flow<Boolean> = combine(client, refused) { now, refused -> now != null && now === refused }.distinctUntilChanged()

    /** Runs a network task that may fail, and notes whether the server answered. Returns whether the task worked. */
    suspend fun attempt(task: suspend () -> Unit): Boolean {
        val asked = client.value
        val worked = reaches(asked, task)
        if (worked) refused.compareAndSet(asked, null)
        return worked
    }

    /** For work outside [attempt], which knows the client that it used. */
    fun signInRefused(by: JellyfinClient) {
        refused.value = by
    }

    /** Asks for something that needs no sign-in, so a good answer says nothing about that. */
    suspend fun serverAnswers(): Boolean {
        val asked = client.value ?: return false
        return reaches(asked) { asked.serverInfo() }
    }

    private suspend fun reaches(asked: JellyfinClient?, task: suspend () -> Unit): Boolean = try {
        task()
        _online.value = asked != null
        true
    } catch (e: HttpException) {
        Log.i("Connection", "The server refused: $e")
        _online.value = !e.leavesOffline
        if (e.isSignInExpired) refused.value = asked
        false
    } catch (e: IOException) {
        Log.i("Connection", "Server not reachable: $e")
        _online.value = false
        false
    }

    /** Calls [onChange] whenever another network could lead to the server. */
    fun watch(connectivity: ConnectivityManager, onChange: () -> Unit) {
        // The system reports all changes on one thread.
        val networks = mutableSetOf<Network>()
        connectivity.registerNetworkCallback(
            networkRequest(wifiOnly = false),
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    networks += network
                    onChange()
                }

                override fun onLost(network: Network) {
                    networks -= network
                    // A phone drops mobile data when it joins Wi-Fi, and the server still answers there.
                    if (networks.isEmpty()) _online.value = false else onChange()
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
