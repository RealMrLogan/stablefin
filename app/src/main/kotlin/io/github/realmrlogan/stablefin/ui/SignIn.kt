package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.Graph
import io.github.realmrlogan.stablefin.core.AuthResult
import io.github.realmrlogan.stablefin.core.HttpException
import io.github.realmrlogan.stablefin.core.JellyfinClient
import io.github.realmrlogan.stablefin.core.Session
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException

data class SignInState(val busy: Boolean = false, val error: String? = null, val code: String? = null)

class SignInModel(private val graph: Graph) : ViewModel() {
    private val _state = MutableStateFlow(SignInState())
    val state: StateFlow<SignInState> = _state
    val server: String get() = graph.settings.lastServer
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
            _state.value = SignInState(error = "Enter your server's address, such as http://192.168.1.20:8096")
            return
        }
        job?.cancel()
        _state.value = SignInState(busy = true)
        job = viewModelScope.launch {
            try {
                val result = block(graph.clientFor(url.toString()))
                graph.settings.signIn(Session(url.toString(), result.user.id, result.accessToken))
                graph.refresh()
            } catch (e: HttpException) {
                _state.value = SignInState(
                    error = when {
                        _state.value.code != null -> "The code expired. Ask for a new one."
                        e.isDenied -> "That username and password did not work, or Quick Connect is turned off."
                        else -> "The server answered with an error (${e.code}). Check the address."
                    },
                )
            } catch (_: IOException) {
                _state.value = SignInState(error = "Could not reach the server. Check the address and your Wi-Fi.")
            } catch (_: SerializationException) {
                _state.value = SignInState(error = "That address is not a Jellyfin server.")
            }
        }
    }
}

@Composable
fun SignInScreen(model: SignInModel) {
    val state by model.state.collectAsStateWithLifecycle()
    SignInContent(state, model.server, model::signIn, model::quickConnect, model::cancel)
}

@Composable
fun SignInContent(
    state: SignInState,
    initialServer: String,
    onSignIn: (String, String, String) -> Unit,
    onQuickConnect: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var server by rememberSaveable { mutableStateOf(initialServer) }
    var username by rememberSaveable { mutableStateOf("") }
    // Not saved with the screen, so the password never reaches disk.
    val password = remember { TextFieldState() }
    val submit = { onSignIn(server, username, password.text.toString()) }
    Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 472.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Words("Stablefin", Type.Hero)
            Words("Your Jellyfin library, ready without a connection.", Type.Reading, color = Tide.Mist)
            if (state.code != null) {
                Words(state.code, Type.Size)
                Words("Enter this code in Jellyfin on a device where you are signed in, under Quick Connect.", Type.Reading)
                ActionButton("Cancel", onCancel, Modifier.fillMaxWidth(), Emphasis.Outline, height = Tide.MainActionHeight)
            } else {
                Field("Server address", server, { server = it }, KeyboardType.Uri)
                Field("Username", username, { username = it }, KeyboardType.Text)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Words("Password", Type.Strong)
                    OutlinedSecureTextField(
                        password,
                        Modifier.fillMaxWidth().semanticsLabel("Password"),
                        textStyle = Type.Row,
                        shape = RoundedCornerShape(Tide.ControlRadius),
                        colors = fieldColors(),
                        onKeyboardAction = { submit() },
                    )
                }
                state.error?.let { Words(it, Type.Body, color = Tide.Flare) }
                ActionButton(
                    if (state.busy) "Signing in" else "Sign in",
                    submit,
                    Modifier.fillMaxWidth(),
                    Emphasis.Main,
                    enabled = !state.busy && username.isNotBlank(),
                    height = Tide.MainActionHeight,
                )
                ActionButton(
                    "Use a Quick Connect code",
                    { onQuickConnect(server) },
                    Modifier.fillMaxWidth(),
                    Emphasis.Outline,
                    enabled = !state.busy,
                    height = Tide.MainActionHeight,
                )
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, type: KeyboardType) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Words(label, Type.Strong)
        AppTextField(value, onChange, label, type, null, Modifier.fillMaxWidth())
    }
}

@Composable
fun AppTextField(
    value: String,
    onChange: (String) -> Unit,
    description: String,
    type: KeyboardType,
    onDone: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value,
        onChange,
        modifier.semanticsLabel(description),
        textStyle = Type.Row,
        singleLine = true,
        shape = RoundedCornerShape(Tide.ControlRadius),
        keyboardOptions = KeyboardOptions(
            keyboardType = type,
            autoCorrectEnabled = false,
            imeAction = if (onDone == null) ImeAction.Next else ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        colors = fieldColors(),
    )
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = Tide.Hull,
    unfocusedContainerColor = Tide.Hull,
    unfocusedBorderColor = Tide.Rope,
    focusedBorderColor = Tide.Foam,
    cursorColor = Tide.Buoy,
)
