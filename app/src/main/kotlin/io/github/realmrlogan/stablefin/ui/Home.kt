package io.github.realmrlogan.stablefin.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.text.thisDevice
import io.github.realmrlogan.stablefin.update.UpdateState

@Composable
fun HomeScreen(model: HomeModel, queueModel: QueueModel, actions: HomeActions, onRules: () -> Unit, onLibrary: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val queue by queueModel.state.collectAsStateWithLifecycle()
    val update by model.update.collectAsStateWithLifecycle()
    val crash by model.crash.collectAsStateWithLifecycle()
    var section by rememberSaveable { mutableStateOf(HomeSection.Downloaded) }
    val queueActions = remember(queueModel) {
        with(queueModel) { QueueActions(::pause, ::resume, ::first, ::remove, ::pauseAll, ::resumeAll, onRules, onLibrary) }
    }
    HomeContent(state ?: return, queue ?: return, section, { section = it }, actions, queueActions, (update as? UpdateState.Ready)?.version, crash)
}

data class HomeActions(
    val open: (PosterCell) -> Unit = {},
    val play: (String) -> Unit = {},
    val storage: () -> Unit = {},
    val update: () -> Unit = {},
    val forgetCrash: () -> Unit = {},
    val signIn: () -> Unit = {},
)

enum class HomeSection { Downloaded, Queued }

@Composable
fun HomeContent(
    state: HomeState,
    queue: QueueState,
    section: HomeSection,
    onSection: (HomeSection) -> Unit,
    actions: HomeActions,
    queueActions: QueueActions,
    newVersion: String? = null,
    crash: String? = null,
) {
    val window = currentWindow()
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = window.top), verticalArrangement = Arrangement.spacedBy(if (window.isPhone) 10.dp else 14.dp)) {
        PageHeader("Home", Modifier.padding(horizontal = window.margin), beside = {
            val width = if (window.isPhone) Modifier.fillMaxWidth() else Modifier
            Segments(HomeSection.entries.map { it.name }, section.ordinal, { onSection(HomeSection.entries[it]) }, width, stretch = window.isPhone)
        }) {
            when (section) {
                HomeSection.Downloaded -> if (!state.online && !state.signInExpired) OfflinePill(if (window.isPhone) "Offline" else "Offline. Watch progress will sync later.")
                HomeSection.Queued -> PauseAll(queue.queue, queueActions)
            }
        }
        if (state.signInExpired) SignInLine(actions.signIn, Modifier.padding(horizontal = window.margin))
        when (section) {
            HomeSection.Downloaded -> Downloaded(state, actions, newVersion, crash, Modifier.weight(1f))
            HomeSection.Queued -> Queue(queue, queueActions)
        }
    }
}

@Composable
private fun Downloaded(state: HomeState, actions: HomeActions, newVersion: String?, crash: String?, modifier: Modifier) {
    val margin = currentWindow().margin
    PosterGrid(state.cells, actions.open, modifier, PaddingValues(start = margin, end = margin, top = 4.dp, bottom = 24.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (newVersion != null) UpdateLine(newVersion, actions.update)
            if (crash != null) CrashLine(crash, actions.forgetCrash)
            if (state.resumable.isNotEmpty()) ResumeRow(state.resumable, actions.play)
            if (state.cells.isEmpty()) {
                Hint(
                    "No downloads",
                    "Download a video from the library to watch it offline.",
                )
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Words("On this $thisDevice", Type.Section, Modifier.weight(1f))
                    Row(
                        Modifier.height(48.dp).clickable(onClickLabel = "Manage storage", onClick = actions.storage),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Words("${Format.size(state.usedBytes)} used", Type.Strong.copy(textDecoration = TextDecoration.Underline))
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateLine(version: String, onUpdate: () -> Unit) {
    Panel(Modifier.fillMaxWidth(), PaddingValues(20.dp, 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Words("Stablefin $version is ready", Type.Row, Modifier.weight(1f))
            ActionButton("Update", onUpdate, emphasis = Emphasis.Main)
        }
    }
}

/** Offers the report of the last crash. Only the person can send it, with an app of their choice. */
@Composable
private fun CrashLine(report: String, onForget: () -> Unit) {
    val context = LocalContext.current
    val share = {
        val text = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Stablefin crash report").putExtra(Intent.EXTRA_TEXT, report)
        context.startActivity(Intent.createChooser(text, "Share the report"))
    }
    Panel(Modifier.fillMaxWidth(), PaddingValues(20.dp, 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Words("Stablefin closed unexpectedly", Type.Row, Modifier.weight(1f))
            ActionButton("Share report", share)
            IconAction(Icons.Close, "Delete the report", onForget)
        }
    }
}

@Composable
private fun SignInLine(onSignIn: () -> Unit, modifier: Modifier) {
    Panel(modifier.fillMaxWidth(), PaddingValues(20.dp, 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Words("Your sign-in has expired. Your downloads still play.", Type.Row, Modifier.weight(1f))
            ActionButton("Sign in", onSignIn, emphasis = Emphasis.Main)
        }
    }
}

@Composable
private fun OfflinePill(text: String) {
    Row(
        Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(18.dp)).background(Tide.Deck).padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Offline, null, Modifier.size(18.dp), tint = Tide.Foam)
        Words(text, Type.Label, maxLines = 1)
    }
}

@Composable
private fun ResumeRow(items: List<Resumable>, onPlay: (String) -> Unit) {
    val window = currentWindow()
    if (window.isPhone || window.largeText) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FeaturedOnPhone(items.first(), onPlay)
            items.drop(1).forEach { Compact(it, onPlay, Modifier.fillMaxWidth()) }
        }
        return
    }
    BoxWithConstraints {
        val wide = maxWidth >= 900.dp
        val rest = items.drop(1)
        if (wide) {
            Row(Modifier.height(250.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Featured(items.first(), onPlay, Modifier.weight(1f))
                if (rest.isNotEmpty()) {
                    Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        rest.forEach { Compact(it, onPlay, Modifier.fillMaxWidth().weight(1f)) }
                        if (rest.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Featured(items.first(), onPlay, Modifier.height(250.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    rest.forEach { Compact(it, onPlay, Modifier.weight(1f).height(118.dp)) }
                }
            }
        }
    }
}

@Composable
private fun Featured(item: Resumable, onPlay: (String) -> Unit, modifier: Modifier) {
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(Tide.PanelRadius)).background(Tide.Hull)) {
        PosterArt(item.artId, item.tag, item.title, Modifier.width(167.dp).fillMaxHeight(), large = true)
        Column(Modifier.weight(1f).fillMaxHeight().padding(24.dp, 22.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Words(item.title, Type.Feature, maxLines = 2)
                Words(item.detail, Type.Body, color = Tide.Mist, maxLines = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    MarkBadge(Mark.OnTablet, size = 24.dp)
                    Words(item.place, Type.Label, maxLines = 1)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ProgressBar(item.fraction)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    ActionButton("Resume", { onPlay(item.id) }, emphasis = Emphasis.Main, icon = Icons.Play)
                    Words(item.left, Type.Body, color = Tide.Mist, maxLines = 1)
                }
            }
        }
    }
}

/** The picture and the words side by side, with a button as wide as the panel. */
@Composable
private fun FeaturedOnPhone(item: Resumable, onPlay: (String) -> Unit) {
    Panel(Modifier.fillMaxWidth(), PaddingValues(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                PosterArt(item.artId, item.tag, item.title, Modifier.size(100.dp, 150.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Words(item.title, Type.Panel, maxLines = 2)
                    Words(item.detail, Type.Label, color = Tide.Mist, maxLines = 2)
                    Words(item.place, Type.Label, maxLines = 2)
                    Words(item.left, Type.Label, color = Tide.Mist, maxLines = 1)
                }
            }
            ProgressBar(item.fraction)
            ActionButton("Resume", { onPlay(item.id) }, Modifier.fillMaxWidth(), Emphasis.Main, Icons.Play)
        }
    }
}

@Composable
private fun Compact(item: Resumable, onPlay: (String) -> Unit, modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(Tide.PanelRadius)).background(Tide.Hull)
            .clickable(onClickLabel = "Resume") { onPlay(item.id) }.padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PosterArt(item.artId, item.tag, item.title, Modifier.size(62.dp, 93.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Words(item.title, Type.Row, maxLines = 1)
            Words(item.detail, Type.Label, color = Tide.Mist, maxLines = 1)
            ProgressBar(item.fraction)
            Words(item.left, Type.Small, color = Tide.Mist, maxLines = 1)
        }
    }
}
