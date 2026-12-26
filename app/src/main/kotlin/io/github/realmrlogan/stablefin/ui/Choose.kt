package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.download.audioTracks
import io.github.realmrlogan.stablefin.download.limits
import io.github.realmrlogan.stablefin.download.subtitleTracks
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.text.thisDevice
import kotlin.math.exp
import kotlin.math.ln
import kotlinx.coroutines.flow.first

@Composable
fun ChooseScreen(model: ChooseModel, onClose: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    state?.let { ChooseContent(it, model::change, { model.download(onClose) }, onClose) }
}

@Composable
fun ChooseContent(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit, onDownload: () -> Unit, onClose: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    if (asking) {
        Confirm(
            "Replace this download?",
            "The copy of ${state.item.name} on this $thisDevice will be deleted before the new download starts.",
            "Replace",
            onDownload,
            { asking = false },
        )
    }
    val start = if (state.replaces) ({ asking = true }) else onDownload
    val window = currentWindow()
    if (window.isWide) {
        Row(Modifier.fillMaxSize()) {
            if (!window.isShort) Source(state.item)
            Column(
                Modifier.weight(1f).fillMaxHeight().statusBarsPadding().navigationBarsPadding()
                    .verticalScroll(rememberScrollState()).padding(36.dp, if (window.isShort) 16.dp else 22.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Top(state.item, onClose)
                FileSize(state, onChange)
                Fields(state, onChange)
                Footer(state, start)
            }
        }
        return
    }
    WithFooter(
        Modifier.statusBarsPadding().padding(window.margin, window.top),
        spacing = 20.dp,
        footer = { Footer(state, start, Modifier.background(Tide.Hull).navigationBarsPadding().padding(window.margin, 14.dp)) },
    ) {
        Top(state.item, onClose)
        FileSize(state, onChange)
        Fields(state, onChange)
    }
}

@Composable
private fun Top(item: ItemEntity, onClose: () -> Unit) {
    val window = currentWindow()
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Words("Download", if (window.isPhone) Type.PhoneScreen else Type.Screen)
            if (!window.isWide || window.isShort) Words(item.fullTitle, Type.Label, color = Tide.Mist, maxLines = 2)
        }
        IconAction(Icons.Close, "Close", onClose)
    }
}

@Composable
private fun Footer(state: ChooseState, onDownload: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val volume = state.volume
        val space = when {
            state.fits -> "${volume.label}: ${Format.size(state.freeAfter)} free after download"
            else -> "Not enough space on the ${volume.label.replaceFirstChar(Char::lowercase)}"
        }
        Words(space, Type.Body, color = if (state.fits) Tide.Mist else Tide.Flare)
        ActionButton("Download", onDownload, Modifier.fillMaxWidth(), Emphasis.Main, Icons.Download, enabled = state.fits, height = Tide.MainActionHeight)
    }
}

@Composable
private fun Source(item: ItemEntity) {
    Column(
        Modifier.width(340.dp).fillMaxHeight().background(Tide.Hull).statusBarsPadding().padding(32.dp, 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        PosterArt(item.id, item.imageTag, item.name, Modifier.size(190.dp, 285.dp), large = true)
        Words(item.fullTitle, Type.Screen, maxLines = 4)
        Words(Format.yearAndLength(item.year, item.runtimeTicks), Type.Body, color = Tide.Mist)
    }
}

@Composable
private fun FileSize(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit) {
    val spec = state.choice.spec
    val window = currentWindow()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Without a running time the server cannot convert, which leaves the original.
        if (state.item.runtimeTicks > 0) {
            fun set(bytes: Long) = onChange { it.copy(bytes = bytes.coerceIn(it.range)) }
            SizeStepper(
                Format.size(state.size),
                if (window.isPhone) Type.PhoneSize else Type.Size,
                if (window.isPhone) Type.Section else Type.Panel,
                { set(state.smaller) },
                { set(state.larger) },
                exact = spec == null,
            )
            // Small sizes matter most, so the slider spends more of its length on them.
            FlatSlider(
                value = ln(state.size.toDouble()).toFloat(),
                range = ln(state.range.first.toDouble()).toFloat()..ln(state.range.last.toDouble()).toFloat(),
                description = "File size",
                onChange = { value ->
                    val raw = exp(value.toDouble()).toLong()
                    val step = sizeStep(raw) / 5
                    set((raw + step / 2) / step * step)
                },
            )
            Row {
                Words(Format.size(state.range.first), Type.Small, Modifier.weight(1f), color = Tide.Mist)
                Words(Format.size(state.range.last), Type.Small, color = Tide.Mist)
            }
        } else {
            Words(Format.size(state.expectedBytes), if (window.isPhone) Type.PhoneSize else Type.Size)
        }
        Words(spec?.let { "${it.resolution.label} at ${Format.rate(it.totalBitrate.toLong())}" } ?: "Original file", Type.Lead)
        spec?.let { trade(it, state.keep != null) }?.let { Words(it, Type.Body, color = Tide.Mist) }
    }
}

private class Field(val name: String, val control: @Composable (title: String?, modifier: Modifier) -> Unit)

private fun fields(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit): List<Field> = buildList {
    val item = state.item
    if (item.runtimeTicks <= 0) return@buildList
    add(Field("Resolution") { title, modifier ->
        Picker(state.limits.resolutions, state.keep, ::resolutionLabel, { keep -> onChange { it.copy(keep = keep) } }, modifier, title, "Resolution")
    })
    if (item.audioTracks.size > 1) {
        add(Field("Audio") { title, modifier ->
            Picker(item.audioTracks, state.audio, { it?.label ?: "Default" }, { t -> onChange { it.copy(audio = t) } }, modifier, title, "Audio")
        })
    }
    if (item.subtitleTracks.isNotEmpty()) {
        add(Field("Subtitles") { title, modifier ->
            val options = listOf<Track?>(null) + item.subtitleTracks
            Picker(options, state.subtitle, { it?.label ?: "Off" }, { t -> onChange { it.copy(subtitle = t) } }, modifier, title, "Subtitles")
        })
    }
}

/** Side by side where there is room. Otherwise one in each row, with its name at the side, or above it when the text is large. */
@Composable
private fun Fields(state: ChooseState, onChange: ((ChooseState) -> ChooseState) -> Unit) {
    val window = currentWindow()
    val fields = fields(state, onChange)
    if (window.isWide) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { fields.forEach { it.control(it.name, Modifier.weight(1f)) } }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        fields.forEach { field ->
            if (window.largeText) {
                Words(field.name, Type.Strong)
                field.control(null, Modifier.fillMaxWidth())
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Words(field.name, Type.Strong, Modifier.weight(1f))
                    field.control(null, Modifier.weight(1.7f))
                }
            }
        }
    }
}
