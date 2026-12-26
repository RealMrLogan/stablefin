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
import androidx.lifecycle.compose.collectAsStateWithLifecycle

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
            "Movie or show title",
            KeyboardType.Text,
            { focus.clearFocus() },
            Modifier.fillMaxWidth().padding(horizontal = window.margin),
        )
        if (text.isNotBlank() && results.isEmpty()) {
            Hint("No matches", "Enter a movie or show title.", Modifier.padding(horizontal = window.margin))
        } else {
            PosterGrid(results, onOpen, Modifier.weight(1f), PaddingValues(horizontal = window.margin, vertical = 8.dp))
        }
    }
}
