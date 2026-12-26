package io.github.realmrlogan.stablefin.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.data.Connection
import io.github.realmrlogan.stablefin.data.DownloadWithItem
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.SettingsStore
import io.github.realmrlogan.stablefin.download.Downloads
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.download.Volumes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DownloadsState(
    val queue: List<DownloadWithItem>,
    val finished: List<DownloadWithItem>,
    val showTags: Map<String, String?>,
    val volumes: List<Volume>,
    val rules: Settings,
    val onWifi: Boolean = true,
    val hasMobileData: Boolean = true,
)

class DownloadsModel(
    library: Library,
    private val downloads: Downloads,
    connection: Connection,
    settings: SettingsStore,
    volumes: Volumes,
    hasMobileData: Boolean,
    private val appScope: CoroutineScope,
) : ViewModel() {
    val state: StateFlow<DownloadsState?> = combine(
        downloads.queue(),
        downloads.finished(),
        library.showTags(),
        settings.settings,
        connection.onWifi,
    ) { queue, finished, showTags, rules, onWifi ->
        DownloadsState(queue, finished, showTags, volumes.all(), rules, onWifi, hasMobileData)
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun act(block: suspend () -> Unit) {
        appScope.launch { block() }
    }

    fun pause(id: String) = act { downloads.pause(id) }

    fun resume(id: String) = act { downloads.resume(id) }

    fun first(id: String) = act { downloads.moveToFront(id) }

    fun remove(ids: List<String>) = act { downloads.remove(ids) }

    fun pauseAll() = act { downloads.pauseAll() }

    fun resumeAll() = act { downloads.resumeAll() }
}
