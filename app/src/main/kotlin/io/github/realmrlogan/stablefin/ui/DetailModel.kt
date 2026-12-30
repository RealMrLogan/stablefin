package io.github.realmrlogan.stablefin.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.data.Connection
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.SettingsStore
import io.github.realmrlogan.stablefin.download.Decoders
import io.github.realmrlogan.stablefin.download.DownloadChoice
import io.github.realmrlogan.stablefin.download.Downloads
import io.github.realmrlogan.stablefin.download.usualChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DetailState(val item: ItemEntity, val download: DownloadEntity?, val usual: DownloadChoice, val online: Boolean)

class DetailModel(
    private val id: String,
    private val library: Library,
    private val downloads: Downloads,
    private val connection: Connection,
    settings: SettingsStore,
    decoders: Decoders,
    private val appScope: CoroutineScope,
) : ViewModel() {
    val state: StateFlow<DetailState?> = combine(
        library.observe(id),
        downloads.observe(id),
        settings.settings,
        connection.online,
    ) { item, download, rules, online -> item?.let { DetailState(it, download, rules.usualChoice(it, decoders), online) } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch { connection.attempt { library.refreshItem(id) } }
    }

    fun setFavorite(on: Boolean) = change { it.setFavorite(id, on) }

    fun setPlayed(on: Boolean) = change { it.setPlayed(id, on) }

    /** Forgets the position first, so that the player starts from the beginning. */
    fun restart(play: () -> Unit) {
        viewModelScope.launch {
            library.startOver(id)
            play()
        }
    }

    /** Saves a change here at once, and sends it now or whenever the server is back. */
    private fun change(edit: suspend (Library) -> Unit) {
        appScope.launch {
            edit(library)
            connection.attempt { library.sendChanges() }
        }
    }

    fun remove() {
        appScope.launch { downloads.remove(listOf(id)) }
    }

    fun resume() {
        appScope.launch { downloads.resume(id) }
    }
}
