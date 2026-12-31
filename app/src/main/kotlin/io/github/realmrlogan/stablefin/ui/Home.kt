package io.github.realmrlogan.stablefin.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.text.thisDevice
import io.github.realmrlogan.stablefin.update.UpdateState

@Composable
fun HomeScreen(model: HomeModel, actions: HomeActions) {
    val state by model.state.collectAsStateWithLifecycle()
    val update by model.update.collectAsStateWithLifecycle()
    val crash by model.crash.collectAsStateWithLifecycle()
    HomeContent(state ?: return, actions, (update as? UpdateState.Ready)?.version, crash)
}

data class HomeActions(
    val play: (String) -> Unit = {},
    val open: (Destination) -> Unit = {},
    val library: () -> Unit = {},
    val update: () -> Unit = {},
    val forgetCrash: () -> Unit = {},
    val signIn: () -> Unit = {},
)

/** One video in front, and rows to put another one there. */
@Composable
fun HomeContent(state: HomeState, actions: HomeActions, newVersion: String? = null, crash: String? = null) {
    val window = currentWindow()
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val all = state.started + state.ready
    // What was in front can be gone, such as a download that was removed.
    val front = all.firstOrNull { it.key == chosen } ?: all.firstOrNull()
    val notices = @Composable { modifier: Modifier -> Notices(state, actions, newVersion, crash, modifier) }
    val choose = { key: String -> chosen = key }
    when {
        front == null -> Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(window.margin, window.top)) {
            notices(Modifier)
            Hint("Nothing to watch yet", "Choose a movie or show from the library. What you start or download appears here.") {
                ActionButton("Open library", actions.library, emphasis = Emphasis.Main)
            }
        }
        window.isRoomy -> Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                WideArt(front.art, Modifier.fillMaxSize(), large = true)
                Column(Modifier.fillMaxSize().padding(start = window.margin, end = window.margin, top = 24.dp, bottom = 32.dp)) {
                    notices(Modifier.widthIn(max = 560.dp))
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.width(430.dp).clip(RoundedCornerShape(Tide.PanelRadius)).background(Tide.Deep).padding(24.dp)) { Front(front, state.online, actions) }
                }
            }
            PickRow(listOf("Continue" to state.started, "On this $thisDevice" to state.ready), front, state.online, choose, Modifier.padding(top = 16.dp, bottom = 14.dp))
        }
        else -> Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(top = window.top, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            val inset = Modifier.padding(horizontal = window.margin)
            notices(inset)
            val picture = Modifier.clip(RoundedCornerShape(Tide.PanelRadius))
            if (window.isShort) {
                Row(inset, horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    WideArt(front.art, picture.weight(1f).aspectRatio(WIDE), large = true)
                    Box(Modifier.weight(1f)) { Front(front, state.online, actions) }
                }
            } else {
                WideArt(front.art, inset.then(picture).fillMaxWidth().aspectRatio(WIDE), large = true)
                Box(inset) { Front(front, state.online, actions) }
            }
            PickRow(listOf("Continue" to state.started), front, state.online, choose)
            PickRow(listOf("On this $thisDevice" to state.ready), front, state.online, choose)
        }
    }
}

private const val WIDE = 16f / 9

/** What is in front: its name, how far it is, and the two things to do with it. */
@Composable
private fun Front(pick: Pick, online: Boolean, actions: HomeActions) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Words(pick.title, Type.Feature, maxLines = 2)
            Words(pick.detail, Type.Body, color = Tide.Mist, maxLines = 1)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WhereItPlays(pick.isHere, online, Modifier.weight(1f))
                Words(pick.time, Type.Label, color = Tide.Mist, maxLines = 1)
            }
            pick.fraction?.let { ProgressBar(it) }
        }
        if (pick.isHere || online) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(pick.action, { actions.play(pick.videoId) }, Modifier.weight(1f), Emphasis.Main, Icons.Play, height = Tide.MainActionHeight)
                ActionButton("Details", { actions.open(pick.page) }, height = Tide.MainActionHeight)
            }
        } else {
            OfflineNote(if (pick.fraction != null) "Resumes from here when your server is back" else "Plays when your server is back", null, Modifier.fillMaxWidth())
            ActionButton("Details", { actions.open(pick.page) })
        }
    }
}

/** Groups of pictures in one row that scrolls. Each group has its name above its first picture. */
@Composable
private fun PickRow(groups: List<Pair<String, List<Pick>>>, front: Pick, online: Boolean, onChoose: (String) -> Unit, modifier: Modifier = Modifier) {
    val filled = groups.filter { it.second.isNotEmpty() }
    if (filled.isEmpty()) return
    val margin = currentWindow().margin
    LazyRow(modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = margin), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        filled.forEachIndexed { number, (name, picks) ->
            itemsIndexed(picks, key = { _, pick -> pick.key }) { index, pick ->
                Column(
                    // A wider gap between two groups.
                    Modifier.padding(start = if (number > 0 && index == 0) 24.dp else 0.dp).width(THUMB_WIDTH),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Words(if (index == 0) name else "", Type.Section, maxLines = 1)
                    Thumb(pick, pick.key == front.key, pick.isHere || online) { onChoose(pick.key) }
                }
            }
        }
    }
}

private val THUMB_WIDTH = 174.dp

@Composable
private fun Thumb(pick: Pick, isFront: Boolean, plays: Boolean, onChoose: () -> Unit) {
    val shape = RoundedCornerShape(9.dp)
    Column(Modifier.selectable(isFront, role = Role.RadioButton, onClick = onChoose), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().border(3.dp, if (isFront) Tide.Buoy else Color.Transparent, shape).padding(3.dp)) {
            WideArt(pick.art, Modifier.fillMaxWidth().aspectRatio(WIDE).clip(RoundedCornerShape(Tide.PosterRadius)).alpha(if (plays) 1f else 0.35f))
            if (pick.isHere) MarkBadge(Mark.OnTablet, Modifier.align(Alignment.BottomEnd).padding(6.dp), size = 22.dp)
        }
        Words(pick.title, Type.Label, color = if (plays) Tide.Foam else Tide.Mist, maxLines = 1)
    }
}

/** What the person has to know before anything else. Usually nothing. */
@Composable
private fun Notices(state: HomeState, actions: HomeActions, newVersion: String?, crash: String?, modifier: Modifier) {
    val offline = !state.online && !state.signInExpired
    if (!offline && !state.signInExpired && newVersion == null && crash == null) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (offline) OfflinePill()
        if (state.signInExpired) Notice("Your sign-in has expired. Your downloads still play.") { ActionButton("Sign in", actions.signIn, emphasis = Emphasis.Main) }
        if (newVersion != null) Notice("Stablefin $newVersion is ready") { ActionButton("Update", actions.update, emphasis = Emphasis.Main) }
        if (crash != null) {
            val context = LocalContext.current
            Notice("Stablefin closed unexpectedly") {
                // Only the person can send the report, with an app of their choice.
                ActionButton("Share report", {
                    val text = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Stablefin crash report").putExtra(Intent.EXTRA_TEXT, crash)
                    context.startActivity(Intent.createChooser(text, "Share the report"))
                })
                IconAction(Icons.Close, "Delete the report", actions.forgetCrash)
            }
        }
    }
}

@Composable
private fun Notice(text: String, buttons: @Composable () -> Unit) {
    Panel(Modifier.fillMaxWidth(), PaddingValues(20.dp, 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(text, Type.Row, Modifier.weight(1f))
            buttons()
        }
    }
}

@Composable
private fun OfflinePill() {
    Row(
        Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(Tide.ControlRadius)).background(if (currentWindow().isRoomy) Tide.Deep else Tide.Deck).padding(16.dp, 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Offline, null, Modifier.size(20.dp), tint = Tide.Foam)
        Words("You're offline. Anything on this $thisDevice still plays.", Type.Strong, maxLines = 3)
    }
}
