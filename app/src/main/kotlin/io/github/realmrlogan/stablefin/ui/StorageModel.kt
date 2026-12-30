package io.github.realmrlogan.stablefin.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.data.DownloadWithItem
import io.github.realmrlogan.stablefin.download.Downloads
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.download.Volumes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class StorageState(val finished: List<DownloadWithItem>, val volumes: List<Volume>)

class StorageModel(private val downloads: Downloads, volumes: Volumes, private val appScope: CoroutineScope) : ViewModel() {
    val state: StateFlow<StorageState?> = downloads.finished().map { StorageState(it, volumes.all()) }
        .flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Runs beyond this page, so leaving right away does not stop it. */
    fun remove(ids: List<String>) {
        appScope.launch { downloads.remove(ids) }
    }
}
