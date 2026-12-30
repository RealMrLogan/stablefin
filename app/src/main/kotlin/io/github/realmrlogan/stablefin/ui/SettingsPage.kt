package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.BuildConfig
import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.data.PlayerKind
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.download.Limits
import io.github.realmrlogan.stablefin.download.limits
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.text.thisDevice
import io.github.realmrlogan.stablefin.update.UpdateState
import java.util.Locale

enum class SettingsSection(val label: String) { Downloads("Downloads"), Playback("Playback"), Account("Server and account"), About("About") }

@Composable
fun SettingsScreen(model: SettingsModel, section: SettingsSection?, onSection: (SettingsSection?) -> Unit) {
    val rules by model.rules.collectAsStateWithLifecycle()
    val facts = SettingsFacts(model.server, model.hasCard, model.hasMobileData, model.limits, model.storageBytes)
    val update by model.update.collectAsStateWithLifecycle()
    SettingsContent(rules, facts, section, onSection, model::change, model.signOut, update, model::checkForUpdate, model::installUpdate)
}

/** What this device has. A setting that would do nothing here is not shown. */
data class SettingsFacts(
    val server: String,
    val hasCard: Boolean,
    val hasMobileData: Boolean,
    val limits: Limits,
    val storageBytes: Long,
) {
    /** Reserving more than a quarter of the storage would leave too little for videos. */
    val reserves: List<Int> get() = listOf(1, 2, 5, 10).filter { it == 1 || it * 4_000_000_000L <= storageBytes }
}

private val sizes = listOf(300, 500, 750, 1000, 1500, 2000, 3000, 4000)
private val languages = listOf(null, "eng", "spa", "fre", "ger", "ita", "jpn", "kor", "por", "chi", "rus", "ara", "hin")

/** The list of sections and the open one side by side where there is room, and one after the other elsewhere. */
@Composable
fun SettingsContent(
    rules: Settings,
    facts: SettingsFacts,
    section: SettingsSection?,
    onSection: (SettingsSection?) -> Unit,
    onChange: ((Settings) -> Settings) -> Unit,
    onSignOut: () -> Unit,
    update: UpdateState = UpdateState.Unknown,
    onCheck: () -> Unit = {},
    onUpdate: () -> Unit = {},
) {
    val window = currentWindow()
    val page = @Composable { open: SettingsSection ->
        when (open) {
            SettingsSection.Downloads -> DownloadRules(rules, facts, onChange)
            SettingsSection.Playback -> Playback(rules, onChange)
            SettingsSection.Account -> SignOut(facts.server, onSignOut)
            SettingsSection.About -> About(rules, update, onChange, onCheck, onUpdate)
        }
    }
    if (window.isWide) {
        val open = section ?: SettingsSection.Downloads
        Row(Modifier.fillMaxSize().statusBarsPadding()) {
            Column(Modifier.width(250.dp).verticalScroll(rememberScrollState()).padding(start = 28.dp, top = window.top), Arrangement.spacedBy(4.dp)) {
                Words("Settings", Type.Screen, Modifier.padding(bottom = 14.dp))
                SettingsSection.entries.forEach { SectionRow(it, it == open) { onSection(it) } }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 36.dp, end = 40.dp, top = window.top, bottom = 24.dp)) {
                Column(Modifier.widthIn(max = 860.dp)) { page(open) }
            }
        }
        return
    }
    // A new scroll position for each section, so that opening one starts at its top.
    key(section) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(window.margin, window.top)) {
            if (section == null) {
                Words("Settings", if (window.isPhone) Type.PhoneScreen else Type.Screen, Modifier.padding(bottom = 8.dp))
                SettingsSection.entries.forEach {
                    SectionRow(it, false) { onSection(it) }
                    Rule()
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconAction(Icons.Back, "Back to settings", { onSection(null) })
                    Words(section.label, if (window.isPhone) Type.PhoneScreen else Type.Screen)
                }
                page(section)
            }
        }
    }
}

@Composable
private fun SectionRow(section: SettingsSection, on: Boolean, onClick: () -> Unit) {
    val wide = currentWindow().isWide
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (wide) 52.dp else 60.dp).clip(RoundedCornerShape(Tide.ControlRadius))
            .background(if (on) Tide.Deck else Color.Transparent)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { selected = on }
            .padding(horizontal = if (wide) 18.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(section.label, if (wide) Type.Button else Type.Row, color = if (on || !wide) Tide.Foam else Tide.Mist)
    }
}

@Composable
private fun DownloadRules(rules: Settings, facts: SettingsFacts, onChange: ((Settings) -> Settings) -> Unit) {
    Heading("Download defaults")
    Setting("File size", "Maximum ${Format.size(rules.megabytesPerHour * 2_000_000L)} for a 2-hour movie") {
        Picker(
            (sizes + rules.megabytesPerHour).distinct().sorted(),
            rules.megabytesPerHour,
            { "%.1f GB per hour".format(Locale.ROOT, it / 1000.0) },
            { size -> onChange { it.copy(megabytesPerHour = size) } },
            spoken = "File size",
        )
    }
    Setting("Resolution") {
        Picker(facts.limits.resolutions, facts.limits.keep(rules.keepResolution), ::resolutionLabel, { keep -> onChange { it.copy(keepResolution = keep) } }, spoken = "Resolution")
    }
    Setting("Audio language") {
        Picker(languages, rules.audioLanguage, { languageName(it) ?: "Default" }, { a -> onChange { it.copy(audioLanguage = a) } }, spoken = "Audio language")
    }
    Setting("Subtitle language") {
        Picker(languages, rules.subtitleLanguage, { languageName(it) ?: "Off" }, { s -> onChange { it.copy(subtitleLanguage = s) } }, spoken = "Subtitle language")
    }
    if (facts.hasCard) {
        val storage = "$thisDevice storage"
        Setting("Storage location") {
            Picker(
                listOf(true, false),
                rules.saveToCard,
                { if (it) "microSD card" else storage.replaceFirstChar(Char::uppercase) },
                { c -> onChange { it.copy(saveToCard = c) } },
                spoken = "Storage location",
            )
        }
    }
    Heading("Download conditions")
    if (facts.hasMobileData) Toggle("Use Wi-Fi only", rules.wifiOnly) { on -> onChange { it.copy(wifiOnly = on) } }
    Toggle("Download only while charging", rules.onlyWhileCharging) { on -> onChange { it.copy(onlyWhileCharging = on) } }
    Setting("Reserved free space", "Downloads stop at this limit") {
        Picker((facts.reserves + rules.keepFreeGigabytes).distinct().sorted(), rules.keepFreeGigabytes, { "$it GB" }, { gb -> onChange { it.copy(keepFreeGigabytes = gb) } }, spoken = "Reserved free space")
    }
}

@Composable
private fun Playback(rules: Settings, onChange: ((Settings) -> Settings) -> Unit) {
    Setting("Video player", "The Stablefin player has larger controls") {
        Picker(PlayerKind.entries, rules.player, { it.label }, { player -> onChange { it.copy(player = player) } }, spoken = "Video player")
    }
    if (rules.player == PlayerKind.Integrated) {
        Toggle("Player gestures", rules.gestures, "Swipe to seek or to change volume and brightness. Double-tap to skip. Hold for 2x speed.") { on -> onChange { it.copy(gestures = on) } }
    }
}

@Composable
private fun About(rules: Settings, update: UpdateState, onChange: ((Settings) -> Settings) -> Unit, onCheck: () -> Unit, onUpdate: () -> Unit) {
    val detail = when (update) {
        UpdateState.Unknown -> null
        UpdateState.Checking -> "Checking for an update"
        UpdateState.Latest -> "This is the latest version"
        UpdateState.Failed -> "Cannot check for updates. Check the internet connection."
        is UpdateState.Ready -> "Version ${update.version} is ready"
    }
    Setting("Stablefin ${BuildConfig.VERSION_NAME}", detail) {
        val fill = Modifier.fillMaxWidth()
        if (update is UpdateState.Ready) {
            ActionButton("Update", onUpdate, fill, Emphasis.Main)
        } else {
            ActionButton("Check now", onCheck, fill, enabled = update != UpdateState.Checking)
        }
    }
    Toggle("Download updates automatically", rules.autoUpdate) { on -> onChange { it.copy(autoUpdate = on) } }
}

@Composable
private fun SignOut(server: String, onSignOut: () -> Unit) {
    var sure by rememberSaveable { mutableStateOf(false) }
    Setting(server.ifEmpty { "Not connected" }, if (sure) "This deletes all downloads from this $thisDevice" else null, controlWidth = 340.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
            if (sure) {
                ActionButton("Cancel", { sure = false }, emphasis = Emphasis.Outline)
                ActionButton("Sign out", onSignOut, emphasis = Emphasis.Main)
            } else {
                ActionButton("Sign out", { sure = true })
            }
        }
    }
}

@Composable
private fun Heading(text: String) = Words(text, Type.Section, Modifier.padding(top = 24.dp, bottom = 4.dp))

/** The control goes below the words where both would not fit in a row. */
@Composable
private fun Setting(title: String, detail: String? = null, controlWidth: Dp? = null, control: @Composable () -> Unit) {
    val window = currentWindow()
    val words = @Composable { modifier: Modifier ->
        Column(modifier) {
            Words(title, Type.Row)
            if (detail != null) Words(detail, Type.Label, color = Tide.Mist)
        }
    }
    if (window.largeText || (window.isPhone && controlWidth != null)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            words(Modifier)
            control()
        }
    } else {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            words(Modifier.weight(1f))
            Column(Modifier.width(controlWidth ?: if (window.isPhone) 180.dp else 230.dp)) { control() }
        }
    }
    Rule()
}

@Composable
private fun Toggle(title: String, on: Boolean, detail: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).toggleable(on, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Words(title, Type.Row)
            if (detail != null) Words(detail, Type.Body, color = Tide.Mist)
        }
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
