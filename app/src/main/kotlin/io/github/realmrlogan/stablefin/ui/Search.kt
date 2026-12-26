package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.realmrlogan.stablefin.Graph
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

class SearchModel(graph: Graph) : ViewModel() {
    val text = MutableStateFlow("")

    /** Searches the copy on the tablet, so it answers at once and works offline. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val results: StateFlow<List<PosterCell>> = combine(
        text.mapLatest { if (it.isBlank()) emptyList() else graph.db.items().search(escapeLike(it.trim())) },
        marks(graph),
    ) { found, marks -> libraryCells(found, marks, LibraryFilter()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

internal fun escapeLike(text: String) = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

@Composable
fun SearchScreen(model: SearchModel, onOpen: (PosterCell) -> Unit) {
    val text by model.text.collectAsStateWithLifecycle()
    val results by model.results.collectAsStateWithLifecycle()
    val window = currentWindow()
    val focus = LocalFocusManager.current
    Column(
        Modifier.fillMaxSize().statusBarsPadding().imePadding().padding(top = window.top),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PageHeader("Search", Modifier.padding(horizontal = window.margin))
        AppTextField(
            text,
            { model.text.value = it },
            "Title of a movie or show",
            KeyboardType.Text,
            { focus.clearFocus() },
            Modifier.fillMaxWidth().padding(horizontal = window.margin),
        )
        if (text.isNotBlank() && results.isEmpty()) {
            Hint("No matches", "Search looks at the titles of movies and shows.", Modifier.padding(horizontal = window.margin))
        } else {
            PosterGrid(results, onOpen, Modifier.weight(1f), PaddingValues(horizontal = window.margin, vertical = 8.dp))
        }
    }
}
