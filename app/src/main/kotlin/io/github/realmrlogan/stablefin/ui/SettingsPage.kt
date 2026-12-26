package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.BuildConfig
import io.github.realmrlogan.stablefin.Graph
import io.github.realmrlogan.stablefin.data.PlayerKind
import io.github.realmrlogan.stablefin.data.Settings
import java.util.Locale
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class SettingsModel(private val graph: Graph) : ViewModel() {
    val rules: StateFlow<Settings> = graph.settings.settings
    val server: String get() = graph.settings.lastServer
    val hasCard: Boolean = graph.volumes.all().any { it.isCard }

    fun change(edit: (Settings) -> Settings) {
        val before = rules.value
        graph.settings.update(edit)
        val after = rules.value
        if (before.wifiOnly != after.wifiOnly || before.onlyWhileCharging != after.onlyWhileCharging) {
            graph.scope.launch { graph.downloads.start(rulesChanged = true) }
        }
    }

    fun signOut() = graph.signOut()
}

@Composable
fun SettingsScreen(model: SettingsModel) {
    val rules by model.rules.collectAsStateWithLifecycle()
    SettingsContent(rules, model.server, model.hasCard, model::change, model::signOut)
}

private val sizes = listOf(300, 500, 750, 1000, 1500, 2000, 3000, 4000)
private val languages = listOf(null, "eng", "spa", "fre", "ger", "ita", "jpn", "kor", "por", "chi", "rus", "ara", "hin")
private val reserves = listOf(1, 2, 5, 10)

@Composable
fun SettingsContent(rules: Settings, server: String, hasCard: Boolean, onChange: ((Settings) -> Settings) -> Unit, onSignOut: () -> Unit) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(32.dp, 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(Modifier.widthIn(max = 860.dp)) {
            PageHeader("Settings")
            Heading("What to download")
            Setting("Usual size", "A 2-hour movie comes to about ${Format.size(rules.megabytesPerHour * 2_000_000L)}") {
                Picker(
                    (sizes + rules.megabytesPerHour).distinct().sorted(),
                    rules.megabytesPerHour,
                    { "%.1f GB per hour".format(Locale.ROOT, it / 1000.0) },
                    { size -> onChange { it.copy(megabytesPerHour = size) } },
                )
            }
            Setting("Audio") {
                Picker(languages, rules.audioLanguage, { languageName(it) ?: "Original language" }, { a -> onChange { it.copy(audioLanguage = a) } })
            }
            Setting("Subtitles") {
                Picker(languages, rules.subtitleLanguage, { languageName(it) ?: "Off" }, { s -> onChange { it.copy(subtitleLanguage = s) } })
            }
            if (hasCard) {
                Setting("Save to", "Uses tablet storage if the card is missing") {
                    Picker(listOf(true, false), rules.saveToCard, { if (it) "microSD card" else "Tablet storage" }, { c -> onChange { it.copy(saveToCard = c) } })
                }
            }
            Heading("When to download")
            Toggle("Wi-Fi only", rules.wifiOnly) { on -> onChange { it.copy(wifiOnly = on) } }
            Toggle("Only while charging", rules.onlyWhileCharging) { on -> onChange { it.copy(onlyWhileCharging = on) } }
            Setting("Always keep free", "Downloads stop before the space runs out") {
                Picker(reserves, rules.keepFreeGigabytes, { "$it GB" }, { gb -> onChange { it.copy(keepFreeGigabytes = gb) } })
            }
            Heading("Watching")
            Setting("Video player", "Stablefin has larger buttons and a screen lock") {
                Picker(PlayerKind.entries, rules.player, { it.label }, { player -> onChange { it.copy(player = player) } })
            }
            Heading("Server and account")
            SignOut(server, onSignOut)
            Heading("About")
            Words("Stablefin ${BuildConfig.VERSION_NAME}", Type.Body, Modifier.padding(vertical = 12.dp), color = Tide.Mist)
        }
    }
}

@Composable
private fun SignOut(server: String, onSignOut: () -> Unit) {
    var sure by rememberSaveable { mutableStateOf(false) }
    Setting(server.ifEmpty { "Not connected" }, if (sure) "This also removes every download from this tablet." else null, controlWidth = 340) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
            if (sure) {
                ActionButton("Keep", { sure = false }, emphasis = Emphasis.Outline)
                ActionButton("Sign out", onSignOut, emphasis = Emphasis.Main)
            } else {
                ActionButton("Sign out", { sure = true })
            }
        }
    }
}

@Composable
private fun Heading(text: String) = Words(text, Type.Section, Modifier.padding(top = 24.dp, bottom = 4.dp))

@Composable
private fun Setting(title: String, detail: String? = null, controlWidth: Int = 230, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Words(title, Type.Row)
            if (detail != null) Words(detail, Type.Label, color = Tide.Mist)
        }
        Column(Modifier.width(controlWidth.dp)) { control() }
    }
    Rule()
}

@Composable
private fun Toggle(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).toggleable(on, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(title, Type.Row, Modifier.weight(1f))
        Switch(
            on,
            null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Tide.OnBuoy,
                checkedTrackColor = Tide.Buoy,
                uncheckedThumbColor = Tide.Mist,
                uncheckedTrackColor = Tide.Hull,
                uncheckedBorderColor = Tide.Rope,
            ),
        )
    }
    Rule()
}
