package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.data.DownloadMark
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.text.Format

/** What the navigation says about the queue. */
data class QueueNote(val fraction: Float?, val failed: Boolean)

internal fun queueNote(marks: List<DownloadMark>) =
    QueueNote(marks.firstOrNull { it.state == DownloadState.Running }?.fraction, marks.any { it.state == DownloadState.Failed })

@Composable
fun DownloadsScreen(model: QueueModel, onRules: () -> Unit, onLibrary: () -> Unit, onStorage: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val actions = remember(model) {
        with(model) { QueueActions(::pause, ::resume, ::first, ::remove, ::pauseAll, ::resumeAll, onRules, onLibrary, onStorage) }
    }
    DownloadsContent(state ?: return, actions)
}

/** The queue, and the way to what is already here. */
@Composable
fun DownloadsContent(state: QueueState, actions: QueueActions) {
    val window = currentWindow()
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = window.top), verticalArrangement = Arrangement.spacedBy(if (window.isPhone) 10.dp else 14.dp)) {
        PageHeader("Downloads", Modifier.padding(horizontal = window.margin), beside = {
            Row(Modifier.height(48.dp).clickable(onClickLabel = "Manage storage", onClick = actions.storage), verticalAlignment = Alignment.CenterVertically) {
                Words("${Format.size(state.usedBytes)} used", Type.Strong.copy(textDecoration = TextDecoration.Underline))
            }
        }) { PauseAll(state.queue, actions) }
        Queue(state, actions)
    }
}
