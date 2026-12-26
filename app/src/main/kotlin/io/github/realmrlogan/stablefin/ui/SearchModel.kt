package io.github.realmrlogan.stablefin.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.download.Downloads
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

class SearchModel(library: Library, downloads: Downloads) : ViewModel() {
    val text = MutableStateFlow("")

    /** Searches the copy on the tablet, so it answers at once and works offline. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val results: StateFlow<List<PosterCell>> = combine(
        text.mapLatest { if (it.isBlank()) emptyList() else library.search(it) },
        downloads.marks(),
    ) { found, marks -> libraryCells(found, marks, LibraryFilter()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}
