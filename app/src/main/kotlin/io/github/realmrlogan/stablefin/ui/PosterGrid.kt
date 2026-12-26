package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Ready-made strings, so scrolling formats nothing. */
@Immutable
data class PosterCell(
    val id: String,
    val title: String,
    val detail: String,
    val tag: String?,
    val isShow: Boolean = false,
    val mark: Mark? = null,
    val selected: Boolean? = null,
)

@Composable
fun PosterGrid(
    cells: List<PosterCell>,
    onOpen: (PosterCell) -> Unit,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(),
    header: (@Composable LazyGridItemScope.() -> Unit)? = null,
) {
    val window = currentWindow()
    val gap = if (window.isPhone) 12.dp else 20.dp
    LazyVerticalGrid(
        // Three posters across on a phone, five on an upright tablet and seven on a wide one. Fewer when the text is large.
        columns = GridCells.Adaptive(if (window.largeText) 150.dp else if (window.isPhone) 100.dp else 128.dp),
        modifier = modifier.fillMaxSize(),
        contentPadding = padding,
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (header != null) item(span = { GridItemSpan(maxLineSpan) }, contentType = "header", content = header)
        items(cells, key = { it.id }, contentType = { "poster" }) { cell -> PosterCard(cell) { onOpen(cell) } }
    }
}

@Composable
private fun PosterCard(cell: PosterCell, onClick: () -> Unit) {
    Column(Modifier.clickable(onClickLabel = "Open", onClick = onClick)) {
        Box {
            PosterArt(cell.id, cell.tag, cell.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
            cell.mark?.let { MarkBadge(it, Modifier.align(Alignment.BottomEnd).padding(8.dp)) }
            cell.selected?.let { CheckSquare(it, Modifier.align(Alignment.TopStart).padding(8.dp)) }
        }
        Words(cell.title, Type.Strong, Modifier.padding(top = 6.dp), maxLines = 1)
        Words(cell.detail, Type.Small, color = Tide.Mist, maxLines = 1)
    }
}
