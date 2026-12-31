package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.PosterImage
import io.github.realmrlogan.stablefin.text.thisDevice

private val control = RoundedCornerShape(Tide.ControlRadius)

@Composable
fun Words(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Tide.Foam,
    maxLines: Int = Int.MAX_VALUE,
) = Text(text, modifier, color = color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

enum class Emphasis(val fill: Color, val ink: Color, val outline: Color? = null) {
    Main(Tide.Buoy, Tide.OnBuoy),
    Quiet(Tide.Deck, Tide.Foam),
    Outline(Color.Transparent, Tide.Foam, Tide.Rope),
    Chosen(Tide.Foam, Tide.Deep),
}

@Composable
fun ActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasis: Emphasis = Emphasis.Quiet,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    height: Dp = Tide.ControlHeight,
) = ButtonFace(label, modifier, Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick), emphasis, icon, enabled, height)

/** A button that stays on or off. */
@Composable
fun ToggleButton(label: String, on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, height: Dp = Tide.ControlHeight) =
    ButtonFace(label, modifier, Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange), if (on) Emphasis.Chosen else Emphasis.Outline, icon, true, height)

@Composable
private fun ButtonFace(label: String, modifier: Modifier, click: Modifier, emphasis: Emphasis, icon: ImageVector?, enabled: Boolean, height: Dp) {
    val fill = if (enabled) emphasis.fill else Tide.Deck
    val ink = if (enabled) emphasis.ink else Tide.Mist
    Row(
        modifier
            .height(height)
            .clip(control)
            .background(fill)
            .then(emphasis.outline?.let { Modifier.border(1.5.dp, it, control) } ?: Modifier)
            .then(click)
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = ink)
        Words(label, Type.Button, color = ink, maxLines = 1)
    }
}

@Composable
fun IconAction(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 48.dp) {
    Box(
        modifier.size(size).clip(control).background(Tide.Deck).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(24.dp), tint = Tide.Foam)
    }
}

/** Two or three choices side by side. */
@Composable
fun Segments(options: List<String>, selected: Int?, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, stretch: Boolean = false) {
    Row(modifier.clip(RoundedCornerShape(9.dp)).background(Tide.Hull).padding(3.dp).selectableGroup()) {
        options.forEachIndexed { index, label ->
            val on = index == selected
            Box(
                (if (stretch) Modifier.weight(1f) else Modifier)
                    .height(Tide.ControlHeight)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (on) Tide.Foam else Color.Transparent)
                    .selectable(selected = on, role = Role.Tab) { onSelect(index) }
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Words(label, Type.Strong, color = if (on) Tide.Deep else Tide.Foam, maxLines = 1)
            }
        }
    }
}

/** A labelled list of choices that opens in place. */
@Composable
fun <T> Picker(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    /** What the choice is about, for screen readers, where the title stands somewhere else. */
    spoken: String? = title,
    onOpen: (Boolean) -> Unit = {},
) {
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(open) { onOpen(open) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title != null) Words(title, Type.Label, color = Tide.Mist)
        Box {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(Tide.ControlHeight)
                    .clip(control)
                    .background(Tide.Hull)
                    .border(1.5.dp, Tide.Rope, control)
                    .clickable(role = Role.DropdownList, onClickLabel = spoken) { open = true }
                    .semantics { if (spoken != null) contentDescription = "$spoken, ${label(selected)}" }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Words(label(selected), Type.Strong, Modifier.weight(1f), maxLines = 1)
                Icon(Icons.Down, null, Modifier.size(20.dp), tint = Tide.Foam)
            }
            DropdownMenu(open, { open = false }, containerColor = Tide.Deck, shadowElevation = 0.dp) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Words(label(option), Type.Strong, color = if (option == selected) Tide.Buoy else Tide.Foam) },
                        onClick = {
                            open = false
                            onSelect(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier, height: Dp = 6.dp, color: Color = Tide.Buoy, track: Color = Tide.Rope) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        val round = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = round)
        val width = size.width * fraction.coerceIn(0f, 1f)
        if (width > 0) drawRoundRect(color, size = Size(width.coerceAtLeast(size.height), size.height), cornerRadius = round)
    }
}

@Composable
fun CheckSquare(checked: Boolean, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier.size(26.dp).clip(shape).background(if (checked) Tide.Buoy else Tide.Deep)
            .border(2.dp, if (checked) Tide.Buoy else Tide.Foam, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) Icon(Icons.Check, null, Modifier.size(20.dp), tint = Tide.OnBuoy)
    }
}

/** What a poster says about its download. Nothing is shown for videos that are only on the server. */
sealed interface Mark {
    data object OnTablet : Mark

    data class PartOfShow(val have: Int, val total: Int?) : Mark

    data class Downloading(val fraction: Float) : Mark

    data object Problem : Mark
}

fun markOf(state: DownloadState, fraction: Float): Mark = when (state) {
    DownloadState.Done -> Mark.OnTablet
    DownloadState.Failed -> Mark.Problem
    else -> Mark.Downloading(fraction)
}

@Composable
fun MarkBadge(mark: Mark, modifier: Modifier = Modifier, size: Dp = 28.dp) {
    when (mark) {
        Mark.OnTablet -> Box(
            modifier.size(size).clip(CircleShape).background(Tide.Harbor),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Check, "On this $thisDevice", Modifier.size(size * 0.65f), tint = Tide.OnHarbor) }

        is Mark.PartOfShow -> Box(
            modifier.height(28.dp).clip(RoundedCornerShape(14.dp)).background(Tide.Harbor).padding(horizontal = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Words(if (mark.total == null) "${mark.have}" else "${mark.have} of ${mark.total}", Type.Small, color = Tide.OnHarbor)
        }

        is Mark.Downloading -> Canvas(
            modifier.size(size).semantics { contentDescription = "Downloading, ${(mark.fraction * 100).toInt()} percent" },
        ) {
            drawCircle(Tide.Deep)
            val inset = this.size.width * 0.2f
            val area = Size(this.size.width - inset * 2, this.size.height - inset * 2)
            val at = Offset(inset, inset)
            val stroke = Stroke(3.dp.toPx())
            drawArc(Tide.Rope, 0f, 360f, false, at, area, style = stroke)
            drawArc(Tide.Buoy, -90f, 360f * mark.fraction, false, at, area, style = stroke)
        }

        Mark.Problem -> Box(
            modifier.size(size).clip(RoundedCornerShape(6.dp)).background(Tide.Flare),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Alert, "Download failed", Modifier.size(size * 0.65f), tint = Tide.OnFlare) }
    }
}

/** Shows the title until the picture arrives, or for good when there is none. */
@Composable
fun PosterArt(itemId: String, tag: String?, title: String, modifier: Modifier = Modifier, large: Boolean = false) {
    val image = PosterImage(itemId, tag, if (large) PosterImage.Size.Large else PosterImage.Size.Small)
    Picture(image, modifier.clip(RoundedCornerShape(Tide.PosterRadius))) {
        Words(title, if (large) Type.Feature else Type.Section, Modifier.padding(10.dp), color = Tide.Mist, maxLines = 5)
    }
}

/** Where the wide picture of a video comes from: its own, that of its show, or its poster if there is no wide one. */
data class Art(val itemId: String, val backdropTag: String?, val posterTag: String?)

/** A wide picture. The poster stands in until the wide one is on the device, and nothing at all does for a video without either. */
@Composable
fun WideArt(art: Art, modifier: Modifier = Modifier, large: Boolean = false) {
    val backdrop = PosterImage(art.itemId, art.backdropTag, if (large) PosterImage.Size.Wide else PosterImage.Size.Thumb, backdrop = true)
    Picture(backdrop, modifier) {
        Picture(PosterImage(art.itemId, art.posterTag, if (large) PosterImage.Size.Large else PosterImage.Size.Small), Modifier.fillMaxSize()) {}
    }
}

/** The still of an episode. */
@Composable
fun StillArt(itemId: String, tag: String?, modifier: Modifier = Modifier, large: Boolean = false) =
    Picture(PosterImage(itemId, tag, if (large) PosterImage.Size.Wide else PosterImage.Size.Small), modifier) {}

/** Faces are usually above the middle, so more is cut off at the bottom. */
private val AboveMiddle = BiasAlignment(0f, -0.5f)

@Composable
private fun Picture(image: PosterImage, modifier: Modifier, otherwise: @Composable () -> Unit) {
    Box(modifier.background(Tide.Deck)) {
        var missing = image.tag == null
        if (image.tag != null) {
            val painter = rememberAsyncImagePainter(remember(image) { image })
            val state by painter.state.collectAsState()
            missing = state is AsyncImagePainter.State.Error
            Image(painter, null, Modifier.fillMaxSize(), alignment = AboveMiddle, contentScale = ContentScale.Crop)
        }
        if (missing) otherwise()
    }
}

/** Whether a video is on this device, or what it needs. */
@Composable
fun WhereItPlays(here: Boolean, online: Boolean, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (here) MarkBadge(Mark.OnTablet, size = 22.dp)
        Words(if (here) "On this $thisDevice" else if (online) "Streams from your server" else "Needs your server", Type.Label, color = if (here) Tide.Foam else Tide.Mist, maxLines = 1)
    }
}

/** Says why something cannot be used without the server. */
@Composable
fun OfflineNote(title: String, detail: String?, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(Tide.PanelRadius)).background(Tide.Deck).padding(18.dp, 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Offline, null, Modifier.size(24.dp), tint = Tide.Foam)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Words(title, Type.Strong)
            if (detail != null) Words(detail, Type.Label, color = Tide.Mist)
        }
    }
}

/** "Up to 2.0 GB" in large figures, with buttons that change it. The buttons move below when the text is large. */
@Composable
fun SizeStepper(text: String, figures: TextStyle, unit: TextStyle, onSmaller: () -> Unit, onLarger: () -> Unit, exact: Boolean) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!exact) Words("Up to", Type.Row, Modifier.alignByBaseline(), color = Tide.Mist, maxLines = 1)
            Words(text.substringBefore(' '), figures, Modifier.alignByBaseline(), maxLines = 1)
            Words(text.substringAfter(' '), unit, Modifier.alignByBaseline(), maxLines = 1)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconAction(Icons.Minus, "Smaller", onSmaller, size = 56.dp)
            IconAction(Icons.Plus, "Larger", onLarger, size = 56.dp)
        }
    }
}

/** A labelled value, stacked. */
@Composable
fun Fact(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Words(label, Type.Small, color = Tide.Mist)
        Words(value, Type.Strong, maxLines = 2)
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(20.dp), content: @Composable () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(Tide.PanelRadius)).background(Tide.Hull).padding(padding)) { content() }
}

@Composable
fun Rule(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.5.dp).background(Tide.Deck))

@Composable
fun Hint(title: String, detail: String?, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Column(modifier.padding(vertical = 48.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Words(title, Type.Panel)
        if (detail != null) Words(detail, Type.Reading, Modifier.widthIn(max = 520.dp), color = Tide.Mist)
        action()
    }
}

/** Two parts of one bar: what this app uses, then everything else. */
@Composable
fun StorageBar(mine: Float, others: Float, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(4.dp)).background(Tide.Deck)) {
        if (mine > 0) Box(Modifier.weight(mine.coerceAtLeast(0.005f)).fillMaxHeight().background(Tide.Harbor))
        if (others > 0) Box(Modifier.weight(others).fillMaxHeight().background(Tide.Mist))
        val rest = 1f - mine - others
        if (rest > 0) Box(Modifier.weight(rest).fillMaxHeight())
    }
}

fun Modifier.semanticsLabel(label: String): Modifier = semantics { contentDescription = label }

/** Touch and accessibility for a horizontal slider, whose thumb stays [THUMB] away from both ends. */
@Composable
fun Modifier.sliderInput(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    description: String,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
): Modifier {
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val span = (range.endInclusive - range.start).coerceAtLeast(Float.MIN_VALUE)
    return semantics {
        contentDescription = description
        progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(range), range)
        setProgress { target ->
            change(target.coerceIn(range))
            done()
            true
        }
    }.pointerInput(range) {
        val radius = THUMB.toPx()
        fun at(x: Float) = range.start + span * ((x - radius) / (size.width - radius * 2)).coerceIn(0f, 1f)
        awaitEachGesture {
            val down = awaitFirstDown()
            change(at(down.position.x))
            down.consume()
            horizontalDrag(down.id) {
                change(at(it.position.x))
                it.consume()
            }
            done()
        }
    }
}

/** A flat slider. Tap or drag anywhere on it; screen readers can step it. */
@Composable
fun FlatSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    description: String,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onDone: () -> Unit = {},
) {
    val span = (range.endInclusive - range.start).coerceAtLeast(Float.MIN_VALUE)
    val fraction = ((value - range.start) / span).coerceIn(0f, 1f)
    Canvas(modifier.fillMaxWidth().height(48.dp).sliderInput(value, range, description, onChange, onDone)) {
        val radius = THUMB.toPx()
        val line = 8.dp.toPx()
        val round = CornerRadius(line / 2)
        val top = (size.height - line) / 2
        val x = radius + (size.width - radius * 2) * fraction
        drawRoundRect(Tide.Rope, Offset(0f, top), Size(size.width, line), round)
        drawRoundRect(Tide.Buoy, Offset(0f, top), Size(x, line), round)
        drawCircle(Tide.Buoy, radius, Offset(x, size.height / 2))
    }
}

val THUMB = 14.dp
