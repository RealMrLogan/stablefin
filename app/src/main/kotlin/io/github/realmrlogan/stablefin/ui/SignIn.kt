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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.text.thisDevice

@Composable
fun SignInScreen(model: SignInModel, onBack: (() -> Unit)? = null) {
    val state by model.state.collectAsStateWithLifecycle()
    if (onBack != null && state.done) LaunchedEffect(Unit) { onBack() }
    Column {
        if (onBack != null) IconAction(Icons.Back, "Back", onBack)
        SignInContent(state, model.server, model::signIn, model::quickConnect, model::cancel, model.renewing)
    }
}

@Composable
fun SignInContent(
    state: SignInState,
    initialServer: String,
    onSignIn: (String, String, String) -> Unit,
    onQuickConnect: (String) -> Unit,
    onCancel: () -> Unit,
    renewing: Boolean = false,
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
            Words(if (renewing) "Sign in again to use your server. Your downloads stay on this $thisDevice." else "Watch your Jellyfin library offline.", Type.Reading, color = Tide.Mist)
            if (state.code != null) {
                Words(state.code, Type.Size)
                Words("On a signed-in device, open Quick Connect in Jellyfin and enter this code.", Type.Reading)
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
                    "Use Quick Connect",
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
    placeholder: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value,
        onChange,
        modifier.semanticsLabel(description),
        singleLine = true,
        textStyle = Type.Row,
        placeholder = placeholder?.let { { Words(it, Type.Row, color = Tide.Mist, maxLines = 1) } },
        leadingIcon = leading,
        trailingIcon = trailing,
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
