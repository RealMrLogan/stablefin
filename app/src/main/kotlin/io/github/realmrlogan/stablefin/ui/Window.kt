package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Android's window size classes. Upright is a tablet held upright, or half of a split screen. */
enum class Span { Phone, Upright, Wide }

/** The shape of the current window, which is not always the shape of the screen. */
@Immutable
data class Window(val span: Span, val isShort: Boolean, val largeText: Boolean) {
    val isPhone: Boolean get() = span == Span.Phone
    val isWide: Boolean get() = span == Span.Wide

    /** Whether a page can stand next to a side panel, or on top of a picture. */
    val isRoomy: Boolean get() = isWide && !isShort && !largeText
    val margin: Dp get() = if (isPhone) 16.dp else 32.dp
    val top: Dp get() = if (isPhone || isShort) 16.dp else 24.dp

    /** A short window has more room at the side than at the bottom, however narrow it is. */
    val sideNavigation: Boolean get() = isWide || isShort

    /** Whether a panel fixed to the bottom leaves enough room for the list above it. */
    val fitsBottomPanel: Boolean get() = !isShort && !largeText
}

@Composable
fun currentWindow(): Window {
    val density = LocalDensity.current
    val size = LocalWindowInfo.current.containerSize
    val (width, height) = with(density) { size.width.toDp() to size.height.toDp() }
    return Window(
        span = when {
            width < 600.dp -> Span.Phone
            width < 840.dp -> Span.Upright
            else -> Span.Wide
        },
        isShort = height < 480.dp,
        largeText = density.fontScale >= 1.5f,
    )
}

/** A page can set this to put its own buttons where the bottom navigation is. */
val LocalHideNavigation = staticCompositionLocalOf<MutableState<Boolean>> { mutableStateOf(false) }

/** A scrolling page with [footer] fixed under it, or at the end of the page where fixing it would leave too little room. */
@Composable
fun WithFooter(modifier: Modifier, spacing: Dp, footer: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    if (currentWindow().fitsBottomPanel) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).verticalScroll(scroll).then(modifier), Arrangement.spacedBy(spacing), content = content)
            footer()
        }
    } else {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Column(modifier, Arrangement.spacedBy(spacing), content = content)
            Box { footer() }
        }
    }
}
