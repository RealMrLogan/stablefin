package io.github.realmrlogan.stablefin.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.core.AuthResult
import io.github.realmrlogan.stablefin.core.HttpException
import io.github.realmrlogan.stablefin.core.JellyfinClient
import io.github.realmrlogan.stablefin.core.Session
import io.github.realmrlogan.stablefin.data.SettingsStore
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException

data class SignInState(val busy: Boolean = false, val error: String? = null, val code: String? = null, val done: Boolean = false)

class SignInModel(
    private val settings: SettingsStore,
    private val clientFor: (server: String) -> JellyfinClient,
) : ViewModel() {
    private val _state = MutableStateFlow(SignInState())
    val state: StateFlow<SignInState> = _state
    val server: String get() = settings.lastServer

    /** Whether this replaces an expired sign-in. The downloads and the watch progress here belong to that account. */
    val renewing: Boolean = settings.session.value != null
    private var job: Job? = null

    fun signIn(server: String, username: String, password: String) = attempt(server) { client ->
        client.signIn(username.trim(), password)
    }

    /** Shows a code and waits until the person approves it in another Jellyfin app. */
    fun quickConnect(server: String) = attempt(server) { client ->
        val start = client.quickConnectStart()
        _state.value = SignInState(busy = true, code = start.code)
        while (!client.quickConnectState(start.secret).authenticated) delay(2_000)
        client.signInWithQuickConnect(start.secret)
    }

    fun cancel() {
        job?.cancel()
        _state.value = SignInState()
    }

    private fun attempt(server: String, block: suspend (JellyfinClient) -> AuthResult) {
        val url = JellyfinClient.normalizeServerUrl(server)
        if (url == null) {
            _state.value = SignInState(error = "Enter the server address. Example: http://192.168.1.20:8096")
            return
        }
        job?.cancel()
        _state.value = SignInState(busy = true)
        job = viewModelScope.launch {
            try {
                val result = block(clientFor(url.toString()))
                val before = settings.session.value
                if (before != null && before.userId != result.user.id) {
                    _state.value = SignInState(error = "This is a different account. To use it, sign out under Settings first.")
                    return@launch
                }
                settings.signIn(Session(url.toString(), result.user.id, result.accessToken))
                _state.value = SignInState(done = true)
            } catch (e: HttpException) {
                _state.value = SignInState(
                    error = when {
                        _state.value.code != null -> "The code expired. Request a new code."
                        e.isDenied -> "Sign-in failed. Check the username and password. Quick Connect must be enabled on the server to use a code."
                        else -> "Server error ${e.code}. Check the address."
                    },
                )
            } catch (_: IOException) {
                _state.value = SignInState(error = "Cannot connect to the server. Check the address and the network connection.")
            } catch (_: SerializationException) {
                _state.value = SignInState(error = "No Jellyfin server found at this address.")
            }
        }
    }
}
