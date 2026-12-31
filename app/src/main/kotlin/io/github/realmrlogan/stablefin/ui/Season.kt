package io.github.realmrlogan.stablefin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.realmrlogan.stablefin.data.DownloadMark
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.download.limits
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.text.thisDevice

@Composable
fun SeasonScreen(model: SeasonModel, onBack: () -> Unit, onOpen: (String) -> Unit, onPlay: (String) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    state?.let { SeasonContent(it, model::change, model::download, onBack, onOpen, onPlay) }
}

@Composable
fun SeasonContent(
    state: SeasonState,
    onChange: ((SeasonEdits) -> SeasonEdits) -> Unit,
    onDownload: () -> Unit,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onPlay: (String) -> Unit,
) {
    val window = currentWindow()
    // Without a wide window, the download options would cover most of the list. So they only show for a selection.
    val downloading = state.picked.isNotEmpty()
    // Kept here, so that turning the device does not lose the place in the list.
    val list = rememberLazyListState()
    val episodes = @Composable { modifier: Modifier, end: (@Composable () -> Unit)? ->
        Episodes(state, onChange, onBack, onOpen, onPlay, list, modifier, end)
    }
    when {
        window.isWide -> Row(Modifier.fillMaxSize()) {
            episodes(Modifier.weight(1f).fillMaxHeight(), null)
            Options(state, onChange, onDownload, Modifier.width(if (window.isShort) 360.dp else 420.dp).fillMaxHeight())
        }
        !downloading -> episodes(Modifier.fillMaxSize(), null)
        window.fitsBottomPanel -> Column(Modifier.fillMaxSize()) {
            // The options below stay clear of Android's own bar.
            episodes(Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(WindowInsets.navigationBars), null)
            CompactOptions(state, onChange, onDownload)
        }
        else -> episodes(Modifier.fillMaxSize().consumeWindowInsets(WindowInsets.navigationBars)) { CompactOptions(state, onChange, onDownload) }
    }
}

/** [end] comes after the last episode, for windows where it cannot be fixed to the bottom. */
@Composable
private fun Episodes(
    state: SeasonState,
    onChange: ((SeasonEdits) -> SeasonEdits) -> Unit,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onPlay: (String) -> Unit,
    list: LazyListState,
    modifier: Modifier,
    end: (@Composable () -> Unit)?,
) {
    val margin = currentWindow().margin
    LazyColumn(modifier.statusBarsPadding(), list) {
        item(key = "header") {
            Column(Modifier.padding(top = currentWindow().top, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Header(state, onChange, onBack, Modifier.padding(horizontal = margin))
                state.next?.let { NextButton(state, it, onPlay, Modifier.padding(horizontal = margin)) }
                PickButtons(state, onChange, Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = margin))
                if (state.episodes.isEmpty()) {
                    val (title, detail) = if (state.online) "Loading episodes" to null else "No episodes" to "Connect to your server to load the episodes."
                    Hint(title, detail, Modifier.padding(horizontal = margin))
                }
            }
        }
        items(state.episodes, key = { it.id }) { episode ->
            Column(Modifier.padding(horizontal = margin)) {
                EpisodeRow(state, episode, onOpen) {
                    onChange { it.copy(picked = if (episode.id in it.picked) it.picked - episode.id else it.picked + episode.id) }
                }
                Rule()
            }
        }
        item(key = "end") {
            Spacer(Modifier.navigationBarsPadding().height(16.dp))
            end?.invoke()
        }
    }
}

@Composable
private fun Header(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, onBack: () -> Unit, modifier: Modifier) {
    val window = currentWindow()
    val have = state.episodes.count { state.marks[it.id]?.state == DownloadState.Done }
    val seasons = @Composable { width: Modifier ->
        if (state.seasons.size > 1) {
            Picker(state.seasons, state.season, ::seasonName, { s -> onChange { it.copy(season = s, picked = emptySet()) } }, width, spoken = "Season")
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(if (window.isPhone) 12.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.Back, "Back", onBack)
            if (!window.isPhone) PosterArt(state.show.id, state.show.imageTag, "", Modifier.size(52.dp, 78.dp))
            Column(Modifier.weight(1f)) {
                Words(state.show.name, if (window.isPhone) Type.PhoneScreen else Type.Screen, maxLines = 2)
                Words(
                    if (window.isPhone) {
                        "${seasonName(state.season)}, $have of ${state.episodes.size} on this $thisDevice"
                    } else {
                        "${seasonName(state.season)}, ${state.episodes.size} episodes, $have on this $thisDevice"
                    },
                    Type.Body,
                    color = Tide.Mist,
                )
            }
            if (!window.isPhone) seasons(Modifier.width(170.dp))
        }
        if (window.isPhone) seasons(Modifier.fillMaxWidth())
    }
}

/** Plays the episode to watch next: the copy on this device if there is one, and a stream otherwise. */
@Composable
private fun NextButton(state: SeasonState, next: ItemEntity, onPlay: (String) -> Unit, modifier: Modifier) {
    val here = state.isHere(next)
    val started = next.positionTicks > 0
    val verb = if (here) (if (started) "Resume" else "Play") else if (started) "Resume stream of" else "Stream"
    ActionButton(
        "$verb S${next.season ?: 0} E${next.episode ?: 0}",
        { onPlay(next.id) },
        if (currentWindow().isPhone) modifier.fillMaxWidth() else modifier,
        Emphasis.Main,
        Icons.Play,
        here || state.online,
        Tide.MainActionHeight,
    )
}

@Composable
private fun PickButtons(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, modifier: Modifier) {
    val missing = state.missing
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("Select next", {
            val next = missing.firstOrNull { !it.played } ?: missing.firstOrNull()
            onChange { it.copy(picked = setOfNotNull(next?.id)) }
        }, emphasis = Emphasis.Outline, enabled = missing.isNotEmpty())
        ActionButton("Select all", { onChange { it.copy(picked = missing.mapTo(HashSet()) { e -> e.id }) } }, emphasis = Emphasis.Outline, enabled = missing.isNotEmpty())
        ActionButton("Clear", { onChange { it.copy(picked = emptySet()) } }, emphasis = Emphasis.Outline, enabled = state.picked.isNotEmpty())
    }
}

internal fun seasonName(number: Int) = if (number == 0) "Specials" else "Season $number"

@Composable
private fun EpisodeRow(state: SeasonState, episode: ItemEntity, onOpen: (String) -> Unit, onToggle: () -> Unit) {
    val mark = state.marks[episode.id]
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClickLabel = "Open") { onOpen(episode.id) }.padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(if (currentWindow().isPhone) 8.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mark == null) {
            val picked = episode.id in state.picked
            Box(
                Modifier.size(48.dp).toggleable(picked, role = Role.Checkbox) { onToggle() }.semanticsLabel("Select ${episode.name}"),
                contentAlignment = Alignment.Center,
            ) { CheckSquare(picked) }
        } else {
            Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) { MarkBadge(markOf(mark.state, mark.fraction)) }
        }
        Words("${episode.episode ?: ""}", Type.Section, Modifier.widthIn(min = 28.dp), color = Tide.Mist)
        Column(Modifier.weight(1f)) {
            Words(episode.name, Type.Row, maxLines = 1)
            val watched = when {
                episode.positionTicks > 0 -> Format.duration((episode.runtimeTicks - episode.positionTicks).coerceAtLeast(0)) + " left"
                episode.played -> "${Format.duration(episode.runtimeTicks)}, watched"
                else -> Format.duration(episode.runtimeTicks)
            }
            Words(listOfNotNull(watched, mark?.let(::progress)).joinToString(", "), Type.Label, color = if (mark?.state == DownloadState.Failed) Tide.Flare else Tide.Mist)
        }
        if (mark == null && episode.runtimeTicks > 0) {
            Words("Up to ${Format.size(state.choice(episode).expectedBytes(episode))}", Type.Strong)
        }
    }
}

private fun progress(mark: DownloadMark): String? = when (mark.state) {
    DownloadState.Done -> null
    DownloadState.Queued -> "waiting to download"
    DownloadState.Running -> "${(mark.fraction * 100).toInt()}% downloaded"
    DownloadState.Paused -> "paused at ${(mark.fraction * 100).toInt()}%"
    DownloadState.Failed -> "download failed"
}

private const val LEAST_PER_HOUR = 150
private const val MOST_PER_HOUR = 5_000

@Composable
private fun EpisodeSize(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit) {
    val episode = state.typical ?: return
    val choice = state.choice(episode)
    fun step(by: Int) = onChange { it.copy(megabytesPerHour = (state.megabytesPerHour + by).coerceIn(LEAST_PER_HOUR, MOST_PER_HOUR)) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SizeStepper(
            Format.size(choice.expectedBytes(episode)),
            if (currentWindow().isWide) Type.Hero else Type.Feature,
            Type.Section,
            { step(-100) },
            { step(100) },
            exact = choice.spec == null,
        )
        val quality = choice.spec?.let { "${it.resolution.label} at ${Format.rate(it.totalBitrate.toLong())}" } ?: "Original file"
        Words("$quality, ${Format.duration(episode.runtimeTicks)} per episode", Type.Strong)
        choice.spec?.let { trade(it, state.keep != null) }?.let { Words(it, Type.Label, color = Tide.Mist) }
    }
}

/** Each picker takes a title when there is room for one above it. */
@Composable
private fun AudioPicker(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, modifier: Modifier, title: String? = null) =
    Picker(state.audioLanguages, state.audio, { languageName(it) ?: if (title == null) "Default audio" else "Default" }, { a -> onChange { it.copy(audio = a) } }, modifier, title, "Audio")

@Composable
private fun SubtitlePicker(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, modifier: Modifier, title: String? = null) = Picker(
    state.subtitleLanguages,
    state.subtitle,
    { languageName(it) ?: if (title == null) "No subtitles" else "Off" },
    { s -> onChange { it.copy(subtitle = s) } },
    modifier,
    title,
    "Subtitles",
)

@Composable
private fun KeepPicker(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, modifier: Modifier, title: String? = null) = Picker(
    state.limits.resolutions,
    state.keep,
    { if (it == null && title == null) "Automatic resolution" else resolutionLabel(it) },
    { k -> onChange { it.copy(keep = k) } },
    modifier,
    title,
    "Resolution",
)

private fun SeasonState.space(): String =
    if (fits) "${Format.size(volume.freeBytes)} free on ${if (volume.isCard) "microSD" else "$thisDevice storage"}" else "Not enough space"

@Composable
private fun Options(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, onDownload: () -> Unit, modifier: Modifier) {
    val fill = Modifier.fillMaxWidth()
    Column(modifier.background(Tide.Hull).statusBarsPadding().navigationBarsPadding()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 30.dp, end = 30.dp, top = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Words("Size per episode", Type.Panel)
            EpisodeSize(state, onChange)
            KeepPicker(state, onChange, fill, "Resolution")
            AudioPicker(state, onChange, fill, "Audio")
            SubtitlePicker(state, onChange, fill, "Subtitles")
        }
        Column(Modifier.padding(start = 30.dp, end = 30.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row {
                val count = state.chosen.size
                Words(if (count == 1) "1 episode" else "$count episodes", Type.Row, Modifier.weight(1f))
                Words("Up to ${Format.size(state.totalBytes)}", Type.Row)
            }
            Words(state.space(), Type.Body, color = if (state.fits) Tide.Mist else Tide.Flare)
            ActionButton("Download", onDownload, fill, Emphasis.Main, Icons.Download, state.canDownload, Tide.MainActionHeight)
        }
    }
}

private val SeasonState.canDownload: Boolean get() = chosen.isNotEmpty() && fits && online

/** The same options in as little height as they can take. */
@Composable
private fun CompactOptions(state: SeasonState, onChange: ((SeasonEdits) -> SeasonEdits) -> Unit, onDownload: () -> Unit) {
    val margin = currentWindow().margin
    Column(
        Modifier.fillMaxWidth().background(Tide.Hull).navigationBarsPadding().padding(margin, 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EpisodeSize(state, onChange)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AudioPicker(state, onChange, Modifier.weight(1f))
            SubtitlePicker(state, onChange, Modifier.weight(1f))
        }
        KeepPicker(state, onChange, Modifier.fillMaxWidth())
        if (!state.fits) Words("Not enough space", Type.Label, color = Tide.Flare)
        val count = state.chosen.size
        ActionButton(
            if (count == 0) "Download" else "Download $count, up to ${Format.size(state.totalBytes)}",
            onDownload,
            Modifier.fillMaxWidth(),
            Emphasis.Main,
            Icons.Download,
            state.canDownload,
            Tide.MainActionHeight,
        )
    }
}
