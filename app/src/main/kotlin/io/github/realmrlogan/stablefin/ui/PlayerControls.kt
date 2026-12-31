package io.github.realmrlogan.stablefin.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.realmrlogan.stablefin.data.Chapter
import io.github.realmrlogan.stablefin.text.Format
import kotlinx.coroutines.delay

enum class PlayerPanel(val label: String) {
    Details("Playback details"),
    Audio("Audio"),
    Subtitles("Subtitles"),
    Speed("Speed"),
    Quality("Quality"),
}

/** The measures from the design, for a tablet and for a phone held sideways. */
private class Measures(
    val top: Dp,
    val bottom: Dp,
    val button: Dp,
    val gap: Dp,
    val play: Dp,
    val skip: Dp,
    val skipGap: Dp,
    val bar: Dp,
    val preview: Dp,
    val menu: Dp,
    val details: Dp,
    val row: Dp,
)

private val OnTablet = Measures(76.dp, 84.dp, 52.dp, 12.dp, 112.dp, 80.dp, 48.dp, 10.dp, 256.dp, 320.dp, 400.dp, 48.dp)
private val OnPhone = Measures(56.dp, 60.dp, 44.dp, 8.dp, 84.dp, 60.dp, 32.dp, 8.dp, 176.dp, 520.dp, 520.dp, 44.dp)

@Composable
private fun measures(): Measures = if (currentWindow().isShort) OnPhone else OnTablet

@Composable
fun PlayerControls(
    state: PlayerState,
    progress: Progress,
    overlay: PlayerOverlay,
    zoomed: Boolean,
    details: () -> PlayerDetails,
    actions: PlayerActions,
) {
    val measures = measures()
    val phone = measures === OnPhone
    Box(Modifier.fillMaxSize()) {
        TopBar(state, overlay, zoomed, actions, measures)
        if (state.error != null) {
            Problem(state.error, actions.retry.takeIf { state.canRetry })
        } else {
            // On a phone the buttons would lie under a panel or a preview.
            if (!state.ended && (!phone || (overlay.panel == null && overlay.target == null))) CenterButtons(state, overlay, actions, measures)
            BottomBar(state, progress, overlay, actions, measures)
        }
        overlay.panel?.let { panel ->
            val close = { overlay.panel = null }
            if (panel == PlayerPanel.Details) Details(details, close, measures) else Menu(panel, state.options(panel, actions), close, measures)
        }
    }
}

private fun PlayerState.options(panel: PlayerPanel, actions: PlayerActions): List<PlayerOption> = when (panel) {
    PlayerPanel.Details -> emptyList()
    PlayerPanel.Audio -> audio
    PlayerPanel.Subtitles -> subtitles
    PlayerPanel.Speed -> listOf(0.75f, 1f, 1.25f, 1.5f, 2f).map { PlayerOption("${it.toString().removeSuffix(".0")}x", it == speed) { actions.speed(it) } }
    PlayerPanel.Quality -> qualities
}

// region Bars and buttons

@Composable
private fun BoxScope.TopBar(state: PlayerState, overlay: PlayerOverlay, zoomed: Boolean, actions: PlayerActions, measures: Measures) {
    @Composable
    fun Opener(panel: PlayerPanel, icon: ImageVector) = BarButton(icon, panel.label, measures, on = overlay.panel == panel) {
        overlay.panel = panel.takeIf { it != overlay.panel }
    }
    Row(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(measures.top).background(Tide.Deep).padding(horizontal = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(measures.gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarButton(Icons.Back, "Back", measures, onClick = actions.back)
        Words(state.title, Type.Panel, Modifier.weight(1f), maxLines = 1)
        if (state.error == null) Opener(PlayerPanel.Details, Icons.Info)
        if (state.audio.size > 1) Opener(PlayerPanel.Audio, Icons.Sound)
        if (state.subtitles.isNotEmpty()) Opener(PlayerPanel.Subtitles, Icons.Subtitles)
        Opener(PlayerPanel.Speed, Icons.Speed)
        if (state.qualities.isNotEmpty()) Opener(PlayerPanel.Quality, Icons.Settings)
        BarButton(Icons.Zoom, if (zoomed) "Fit" else "Zoom", measures) {
            overlay.touches++
            actions.zoom()
        }
        BarButton(Icons.Lock, "Lock", measures) {
            overlay.panel = null
            overlay.locked = true
        }
    }
}

@Composable
private fun BarButton(icon: ImageVector, description: String, measures: Measures, on: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.size(measures.button).clip(RoundedCornerShape(10.dp)).background(if (on) Tide.Buoy else Tide.Deck).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, Modifier.size(24.dp), tint = if (on) Tide.OnBuoy else Tide.Foam) }
}

@Composable
private fun BoxScope.CenterButtons(state: PlayerState, overlay: PlayerOverlay, actions: PlayerActions, measures: Measures) {
    fun touch(block: () -> Unit): () -> Unit = {
        overlay.touches++
        block()
    }
    Row(
        // Midway between the two bars.
        Modifier.align(Alignment.Center).padding(top = measures.top, bottom = measures.bottom),
        horizontalArrangement = Arrangement.spacedBy(measures.skipGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundControl(measures.skip, Tide.Deep, "Back 10 seconds", touch(actions.rewind)) { Words("-10", Type.Lead) }
        RoundControl(measures.play, Tide.Buoy, if (state.playing) "Pause" else "Play", touch(actions.toggle)) {
            if (state.buffering) {
                CircularProgressIndicator(Modifier.size(measures.play * 0.45f), color = Tide.OnBuoy)
            } else {
                Icon(if (state.playing) Icons.Pause else Icons.Play, null, Modifier.size(measures.play * 0.45f), tint = Tide.OnBuoy)
            }
        }
        RoundControl(measures.skip, Tide.Deep, "Forward 30 seconds", touch(actions.forward)) { Words("+30", Type.Lead) }
    }
}

@Composable
private fun RoundControl(size: Dp, color: Color, description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(color).clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
            .semanticsLabel(description),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun BoxScope.Problem(message: String, onRetry: (() -> Unit)?) {
    Panel(Modifier.align(Alignment.Center)) {
        Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Words(message, Type.Lead)
            if (onRetry != null) ActionButton("Try again", onRetry, emphasis = Emphasis.Main, icon = Icons.Retry)
        }
    }
}

// endregion

/** Counts down to the next episode. The wait stops while the app is not in front, so nothing starts unseen. */
@Composable
fun UpNextCard(next: UpNext, onPlay: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val measures = measures()
    // Large text needs the room of the picture and the icon.
    val largeText = currentWindow().largeText
    var left by remember(next.id) { mutableIntStateOf(NEXT_AFTER_SECONDS) }
    val play by rememberUpdatedState(onPlay)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(next.id, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (left > 0) {
                delay(1_000)
                left--
            }
            play()
        }
    }
    Column(
        modifier.padding(start = 28.dp, end = 28.dp, bottom = measures.bottom + 16.dp).width(460.dp).clip(RoundedCornerShape(12.dp)).background(Tide.Deep)
            .clickable(remember { MutableInteractionSource() }, indication = null) {}.padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Words("Up next", Type.Section, Modifier.weight(1f))
            Words(if (largeText) "In $left s" else if (left == 1) "Starts in 1 second" else "Starts in $left seconds", Type.Label, maxLines = 1)
        }
        ProgressBar(1f - left.toFloat() / NEXT_AFTER_SECONDS)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!largeText) StillArt(next.id, next.stillTag, Modifier.size(160.dp, 90.dp).clip(RoundedCornerShape(Tide.PosterRadius)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Words(next.title, Type.Row, maxLines = 2)
                Words(next.detail, Type.Label, color = Tide.Mist, maxLines = 1)
                WhereItPlays(next.isHere, online = true)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton(if (largeText) "Play" else "Play now", onPlay, Modifier.weight(1f), Emphasis.Main, Icons.Play.takeUnless { largeText }, height = Tide.MainActionHeight)
            ActionButton("Cancel", onCancel, Modifier.weight(1f), height = Tide.MainActionHeight)
        }
    }
}

private const val NEXT_AFTER_SECONDS = 10

// region Progress

@Composable
private fun BoxScope.BottomBar(state: PlayerState, progress: Progress, overlay: PlayerOverlay, actions: PlayerActions, measures: Measures) {
    val duration = state.durationMs.coerceAtLeast(1)
    val shown = overlay.target ?: progress.positionMs.coerceIn(0, duration)
    Row(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(measures.bottom).background(Tide.Deep).padding(horizontal = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(Format.clock(shown), Type.Row, Modifier.width(88.dp), maxLines = 1)
        Box(Modifier.weight(1f)) {
            ChapterBar(state.chapters, shown, if (state.local) duration else progress.loadedMs, duration, measures.bar, { overlay.target = it }) {
                overlay.target?.let(actions.seek)
                overlay.target = null
            }
            if (overlay.target != null) {
                Preview(state, shown, measures.preview, Modifier.aboveThumb(shown.toFloat() / duration, (measures.bottom - Tide.ControlHeight) / 2 + 8.dp))
            }
        }
        // Whole seconds, so that both times always add up to the length.
        Words("-${Format.clock((duration / 1000 - shown / 1000) * 1000)}", Type.Row.copy(textAlign = TextAlign.End), Modifier.width(88.dp), maxLines = 1)
    }
}

/** The part of the bar for each chapter, in fractions of the video. One part if there are no chapters. */
internal fun chapterParts(chapters: List<Chapter>, durationMs: Long): List<ClosedFloatingPointRange<Float>> {
    val starts = (listOf(0L) + chapters.map { it.startMs }.filter { it in 1..<durationMs }).distinct().sorted()
    return starts.mapIndexed { index, start ->
        start.toFloat() / durationMs..(starts.getOrNull(index + 1) ?: durationMs).toFloat() / durationMs
    }
}

@Composable
private fun ChapterBar(chapters: List<Chapter>, positionMs: Long, loadedMs: Long, durationMs: Long, thickness: Dp, onDrag: (Long) -> Unit, onDrop: () -> Unit) {
    val parts = remember(chapters, durationMs) { chapterParts(chapters, durationMs) }
    Canvas(
        Modifier.fillMaxWidth().height(Tide.ControlHeight)
            .sliderInput(positionMs.toFloat(), 0f..durationMs.toFloat(), "Position", { onDrag(it.toLong()) }, onDrop),
    ) {
        val radius = THUMB.toPx()
        val width = size.width - radius * 2
        val line = thickness.toPx()
        val top = (size.height - line) / 2
        val gap = if (parts.size > 1) 3.dp.toPx() else 0f
        val round = CornerRadius(2.dp.toPx())
        val played = positionMs.toFloat() / durationMs
        val loaded = (loadedMs.toFloat() / durationMs).coerceAtMost(1f)
        for (part in parts) {
            fun draw(color: Color, until: Float) {
                val end = minOf(until, part.endInclusive)
                if (end <= part.start) return
                val right = if (end == part.endInclusive && end < 1f) end * width - gap else end * width
                drawRoundRect(color, Offset(radius + part.start * width, top), Size((right - part.start * width).coerceAtLeast(0f), line), round)
            }
            draw(Tide.Rope, 1f)
            draw(Tide.Loaded, loaded)
            draw(Tide.Buoy, played)
        }
        drawCircle(Tide.Buoy, 11.dp.toPx(), Offset(radius + width * played, size.height / 2))
    }
}

/** Centers a frame above the thumb of the bar below it, but keeps it between the ends of the bar. */
private fun Modifier.aboveThumb(fraction: Float, gap: Dp) = layout { measurable, constraints ->
    val frame = measurable.measure(Constraints())
    val radius = THUMB.toPx()
    val thumb = radius + (constraints.maxWidth - radius * 2) * fraction
    layout(0, 0) {
        val left = (thumb - frame.width / 2f).toInt().coerceIn(0, (constraints.maxWidth - frame.width).coerceAtLeast(0))
        frame.place(left, -frame.height - gap.roundToPx())
    }
}

/** The picture closest to the finger, if the server made any, with the chapter and the time under it. */
@Composable
private fun Preview(state: PlayerState, positionMs: Long, width: Dp, modifier: Modifier) {
    val source = state.previews
    val chapter = state.chapters.lastOrNull { it.startMs <= positionMs }?.name
    Column(
        modifier.clip(RoundedCornerShape(10.dp)).background(Tide.Deep).padding(start = 5.dp, end = 5.dp, top = 5.dp, bottom = 9.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (source != null) PreviewPicture(source, positionMs, width)
        // Without a picture the frame is only as wide as its words.
        Row(if (source != null) Modifier.width(width).padding(horizontal = 5.dp) else Modifier.padding(horizontal = 5.dp)) {
            if (chapter != null) {
                Words(chapter, Type.Strong, if (source != null) Modifier.weight(1f) else Modifier, maxLines = 1)
                Spacer(Modifier.width(12.dp))
            }
            Words(Format.clock(positionMs), Type.Strong, color = Tide.Buoy, maxLines = 1)
        }
    }
}

@Composable
private fun PreviewPicture(source: PreviewSource, positionMs: Long, width: Dp) {
    val trickplay = source.trickplay
    val picture = trickplay.at(positionMs)
    val sheet by produceState<Pair<Int, Bitmap?>?>(null, source, picture.sheet) { value = picture.sheet to source.pictures.sheet(picture.sheet) }
    Canvas(Modifier.size(width, width * trickplay.height / trickplay.width).clip(RoundedCornerShape(6.dp)).background(Tide.Deck)) {
        // While the right sheet loads, an empty frame is better than a picture of another place.
        val image = sheet?.takeIf { it.first == picture.sheet }?.second?.asImageBitmap() ?: return@Canvas
        drawImage(
            image,
            srcOffset = IntOffset(picture.column * trickplay.width, picture.row * trickplay.height),
            srcSize = IntSize(trickplay.width, trickplay.height),
            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
        )
    }
}

// endregion

// region Panels

@Composable
private fun BoxScope.SidePanel(title: String, width: Dp, onClose: () -> Unit, measures: Measures, content: @Composable () -> Unit) {
    Column(
        Modifier.align(Alignment.TopEnd).padding(top = measures.top + 12.dp, end = 28.dp, bottom = 12.dp).width(width)
            .clip(RoundedCornerShape(12.dp)).background(Tide.Hull)
            // Touches between the rows must not reach the video.
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Words(title, Type.Section, Modifier.weight(1f), maxLines = 1)
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClose), contentAlignment = Alignment.Center) {
                Icon(Icons.Close, "Close", Modifier.size(20.dp), tint = Tide.Foam)
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState())) { content() }
    }
}

@Composable
private fun BoxScope.Menu(panel: PlayerPanel, options: List<PlayerOption>, onClose: () -> Unit, measures: Measures) {
    SidePanel(panel.label, measures.menu, onClose, measures) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            options.chunked(if (measures === OnPhone) 3 else 1).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { MenuRow(it, measures.row, Modifier.weight(1f)) }
                    repeat(if (measures === OnPhone) 3 - row.size else 0) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun MenuRow(option: PlayerOption, height: Dp, modifier: Modifier) {
    Box(
        modifier.heightIn(min = height).clip(RoundedCornerShape(Tide.ControlRadius)).background(if (option.selected) Tide.Buoy else Tide.Deck)
            .selectable(option.selected, role = Role.RadioButton, onClick = option.choose).padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Words(option.label, Type.Button, color = if (option.selected) Tide.OnBuoy else Tide.Foam, maxLines = 2) }
}

@Composable
private fun BoxScope.Details(details: () -> PlayerDetails, onClose: () -> Unit, measures: Measures) {
    var shown by remember { mutableStateOf(details()) }
    LaunchedEffect(details) {
        while (true) {
            shown = details()
            delay(1_000)
        }
    }
    SidePanel(PlayerPanel.Details.label, measures.details, onClose, measures) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Words(
                shown.summary,
                Type.Button,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(Tide.ControlRadius)).background(Tide.Deck).padding(12.dp, 10.dp),
            )
            shown.facts.forEach { (name, value) ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Words(name, Type.Button, color = Tide.Mist)
                    Words(value, Type.Button.copy(textAlign = TextAlign.End), Modifier.weight(1f))
                }
            }
        }
    }
}

// endregion
