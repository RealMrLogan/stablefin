package io.github.realmrlogan.stablefin.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.data.Connection
import io.github.realmrlogan.stablefin.data.DownloadWithItem
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.SettingsStore
import io.github.realmrlogan.stablefin.download.Downloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class QueueState(
    val queue: List<DownloadWithItem>,
    val showTags: Map<String, String?>,
    val rules: Settings,
    val onWifi: Boolean = true,
    val hasMobileData: Boolean = true,
    /** What the finished downloads take up. */
    val usedBytes: Long = 0,
)

class QueueModel(
    library: Library,
    private val downloads: Downloads,
    connection: Connection,
    settings: SettingsStore,
    hasMobileData: Boolean,
    private val appScope: CoroutineScope,
) : ViewModel() {
    val state: StateFlow<QueueState?> = combine(
        downloads.queue(),
        library.showTags(),
        settings.settings,
        connection.onWifi,
        downloads.finished(),
    ) { queue, showTags, rules, onWifi, finished -> QueueState(queue, showTags, rules, onWifi, hasMobileData, finished.sumOf { it.download.bytes }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun act(block: suspend () -> Unit) {
        appScope.launch { block() }
    }

    fun pause(id: String) = act { downloads.pause(id) }

    fun resume(id: String) = act { downloads.resume(id) }

    fun first(id: String) = act { downloads.moveToFront(id) }

    fun remove(id: String) = act { downloads.remove(listOf(id)) }

    fun pauseAll() = act { downloads.pauseAll() }

    fun resumeAll() = act { downloads.resumeAll() }
}
