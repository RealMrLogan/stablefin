package io.github.realmrlogan.stablefin

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.IntSize
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.realmrlogan.stablefin.data.Chapter
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadKind
import io.github.realmrlogan.stablefin.data.DownloadMark
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.DownloadWithItem
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Poster
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.data.TrackKind
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.download.limits
import io.github.realmrlogan.stablefin.download.usualChoice
import io.github.realmrlogan.stablefin.ui.*
import io.github.realmrlogan.stablefin.update.UpdateState
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws every screen with sample data, to compare with the art board. Images land in app/build/outputs/screens. */
@RunWith(RobolectricTestRunner::class)
abstract class Screens(private val shape: String) {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    protected fun shoot(name: String, tab: Tab? = null, online: Boolean = true, content: @Composable () -> Unit) {
        rule.setContent {
            StablefinTheme { Box(Modifier.fillMaxSize().background(Tide.Deep)) { Shell(tab, online, {}, content = content) } }
        }
        rule.onRoot().captureRoboImage("build/outputs/screens/$shape$name.png")
    }

    private val hour = 36_000_000_000L
    private val tracks = listOf(
        Track(1, TrackKind.Audio, "English - Dolby Digital - Stereo", "eng", true),
        Track(2, TrackKind.Audio, "German - AAC - Stereo", "ger"),
        Track(3, TrackKind.Subtitle, "English - SUBRIP", "eng"),
    )
    private val charade = ItemEntity(
        "charade", ItemType.Movie, "Charade", "charade", 1963, (hour * 1.88).toLong(),
        "A widow in Paris is pursued by several men who want the fortune her murdered husband had stolen.",
        "Mystery, Romance", sourceBytes = 14_200_000_000, sourceBitrate = 16_800_000, sourceWidth = 1920, sourceHeight = 1080,
        sourceCodec = "h264", container = "mkv", tracks = tracks,
    )
    private val volumes = listOf(
        Volume(File("/a"), false, 6_600_000_000, 24_000_000_000),
        Volume(File("/b"), true, 87_000_000_000, 119_000_000_000),
    )

    private fun poster(name: String, year: Int, position: Double = 0.0, show: String? = null, ep: Int = 1, played: Boolean = false) = Poster(
        name, if (show == null) ItemType.Movie else ItemType.Episode, name, year, hour * 3 / 2, show, show, 1, ep, null,
        (hour * 1.5 * position).toLong(), played, year.toLong(),
    )

    private fun download(p: Poster, state: DownloadState, gb: Double, fraction: Float = 1f, error: String? = null) = DownloadWithItem(
        DownloadEntity(
            p.id, state, 1, DownloadKind.Converted, qualityLabel = "720p", audioLabel = "English - AAC", folder = "/x", onCard = p.year!! % 2 == 1,
            expectedBytes = (gb * 1e9).toLong(), bytes = (gb * 1e9 * fraction).toLong(), fraction = fraction, error = error,
            speed = if (state == DownloadState.Running) 3.5f else null, remainingMs = if (state == DownloadState.Running) 720_000 else null,
        ),
        p,
    )

    private val finished = listOf(
        download(poster("Metropolis", 1927, 0.69), DownloadState.Done, 2.9),
        download(poster("Alone in the Night", 1925, 0.36, "Pioneer One", 3), DownloadState.Done, 0.6),
        download(poster("The General", 1926, 0.33), DownloadState.Done, 2.2),
        download(poster("Night of the Living Dead", 1900), DownloadState.Done, 1.7),
        download(poster("Nosferatu", 1901, played = true), DownloadState.Done, 1.6),
        download(poster("Detour", 1902), DownloadState.Done, 0.7),
    )
    private val started = finished.map { it.item }.filter { it.positionTicks > 0 } + poster("Charade", 1920, 0.5)

    private fun home(online: Boolean) = homeState(started, finished.map { it.item }, emptyList(), online)

    @Test fun signIn() = shoot("SignIn") { SignInContent(SignInState(), "http://192.168.1.20:8096", { _, _, _ -> }, {}, {}) }

    @Test fun signInAgain() = shoot("SignInAgain") { SignInContent(SignInState(), "http://192.168.1.20:8096", { _, _, _ -> }, {}, {}, renewing = true) }

    @Test fun homeWithExpiredSignIn() = shoot("Expired", Tab.Home, false) {
        HomeContent(home(false).copy(signInExpired = true), HomeActions())
    }

    @Test fun home() = shoot("Main", Tab.Home) { HomeContent(home(true), HomeActions()) }

    @Test fun homeOffline() = shoot("Offline", Tab.Home, false) { HomeContent(home(false), HomeActions()) }

    @Test fun homeEmpty() = shoot("Empty", Tab.Home) { HomeContent(HomeState(true, emptyList(), emptyList()), HomeActions()) }

    @Test fun homeWithUpdate() = shoot("Update", Tab.Home) { HomeContent(home(true), HomeActions(), "0.4.0", "crash") }

    @Test fun about() = shoot("About", Tab.Settings) {
        SettingsContent(Settings(), facts, SettingsSection.About, {}, {}, {}, UpdateState.Ready("0.4.0"))
    }

    @Test fun library() = shoot("Library", Tab.Library) {
        val marks = listOf(Mark.OnTablet, Mark.Downloading(0.6f), null, Mark.Problem, Mark.PartOfShow(4, 6), null, null)
        val cells = List(30) { PosterCell("$it", "Movie number $it", "${1950 + it}", null, mark = marks[it % marks.size]) }
        LibraryContent(LibraryState(LibraryFilter(unwatched = true), cells, false, false), "", {}, {}, {}, {})
    }

    @Test fun detail() = shoot("Detail") {
        DetailContent(DetailState(charade, null, Settings().usualChoice(charade, SimpleTablet), true), {}, DetailActions())
    }

    @Test fun detailStarted() = shoot("DetailStarted") {
        val started = charade.copy(positionTicks = hour, favorite = true)
        val copy = finished.first().download.copy(itemId = started.id)
        DetailContent(DetailState(started, copy, Settings().usualChoice(started, SimpleTablet), true), {}, DetailActions())
    }

    @Test fun chooseSize() = choose()

    protected fun choose() = shoot("Download") { ChooseContent(chooseState(charade, Settings(), volumes[0], SimpleTablet), {}, {}, {}) }

    @Test fun chooseOriginal() = shoot("DownloadOriginal") {
        ChooseContent(chooseState(charade, Settings(), volumes[0], SimpleTablet).copy(bytes = 14_200_000_000), {}, {}, {})
    }

    private val show = ItemEntity("p1", ItemType.Series, "Pioneer One", "pioneer one", 2010, overview = "An object from space falls over Montana, and the agents who follow its trail find a person inside.")
    private val episodes by lazy {
        List(6) {
            charade.copy(id = "e$it", type = ItemType.Episode, name = "Episode title $it", seriesId = "p1", season = 1, episode = it + 1, runtimeTicks = hour * 35 / 60, sourceBytes = 3_000_000_000, played = it < 2, positionTicks = if (it == 2) hour / 5 else 0)
        }
    }
    private val marks = List(4) { DownloadMark("e$it", "p1", DownloadState.Done, 1f) }

    @Test fun show() = shoot("Show") { ShowContent(showState(show, episodes, marks, null, true), ShowActions()) }

    @Test fun showOffline() = shoot("ShowOffline") { ShowContent(showState(show, episodes, marks, null, false), ShowActions()) }

    @Test fun season() = shoot("Season") {
        SeasonContent(seasonState(show, episodes, marks, SeasonEdits(picked = setOf("e4", "e5")), Settings(), volumes[1], true, SimpleTablet), {}, {}, {})
    }

    private val queue = listOf(
        download(poster("Charade", 1963), DownloadState.Running, 2.0, 0.62f),
        download(poster("Sea Change", 1925, show = "Pioneer One", ep = 5), DownloadState.Queued, 0.6, 0f),
        download(poster("War of the World", 1925, show = "Pioneer One", ep = 6), DownloadState.Queued, 0.6, 0f),
        download(poster("His Girl Friday", 1941), DownloadState.Paused, 1.5, 0.27f),
        download(poster("Carnival of Souls", 1962), DownloadState.Failed, 1.3, 0f, "The server stopped responding"),
    )

    @Test fun queue() = shoot("Queue", Tab.Downloads) { DownloadsContent(QueueState(queue, emptyMap(), Settings(), usedBytes = 9_700_000_000), QueueActions()) }

    @Test fun storage() = shoot("Storage", Tab.Downloads, content = storagePage)

    protected val storagePage = @Composable {
        StorageContent(StorageState(finished, volumes), {}, {})
    }

    private val facts = SettingsFacts("http://192.168.1.20:8096", hasCard = true, hasMobileData = false, SimpleTablet.limits(), 32_000_000_000)

    @Test fun settings() = shoot("Settings", Tab.Settings) { SettingsContent(Settings(), facts, null, {}, {}, {}) }

    private val chapters = listOf("The city above" to 0L, "The machine halls" to 860L, "The catacombs" to 1985L, "The inventor" to 3160L, "The flood" to 7125L)
        .map { (name, seconds) -> Chapter(seconds * 1_000, name) }

    private fun player(name: String, overlay: PlayerOverlay) = shoot(name) {
        val options = listOf("Automatic", "1080p, 8.0 Mbps", "720p, 2.5 Mbps", "480p, 0.9 Mbps").map { PlayerOption(it, it == "Automatic") {} }
        val details = PlayerDetails("Streaming slowed down, so Automatic went from 720p to 480p.", listOf("Playing" to "480p, H.264, 1.2 Mbps", "Loaded ahead" to "48 seconds"))
        PlayerControls(
            PlayerState("Metropolis", local = false, playing = true, buffering = false, durationMs = 9_180_000, chapters = chapters, qualities = options),
            Progress(6_312_000, 6_360_000), overlay, false, { details }, PlayerActions(),
        )
    }

    @Test fun player() = player("Player", PlayerOverlay())

    @Test fun upNext() = shoot("UpNext") {
        Box(Modifier.fillMaxSize()) { UpNextCard(UpNext("e3", "Alone in the Night", "S1 E4, 35 min", null, true), {}, {}, Modifier.align(Alignment.BottomEnd)) }
    }

    @Test fun playerDrag() = player("PlayerDrag", PlayerOverlay().apply { target = 7_690_000 })

    @Test fun playerDetails() = player("PlayerDetails", PlayerOverlay().apply { panel = PlayerPanel.Details })

    @Test fun playerQuality() = player("PlayerQuality", PlayerOverlay().apply { panel = PlayerPanel.Quality })
}

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, qualifiers = "w1280dp-h800dp-land-hdpi")
class ScreenshotTest : Screens("")

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, qualifiers = "w390dp-h820dp-port-xhdpi")
class PhoneScreenshotTest : Screens("Phone") {
    @Test fun settingsSection() = shoot("SettingsDownloads", Tab.Settings) {
        SettingsContent(Settings(), SettingsFacts("http://192.168.1.20:8096", hasCard = false, hasMobileData = true, SimpleTablet.limits(), 128_000_000_000), SettingsSection.Downloads, {}, {}, {})
    }

    @Test fun downloadButtonIsAlwaysInView() {
        choose()
        rule.onNodeWithText("free after download", substring = true).assertIsDisplayed()
    }

    @Test fun selectingReplacesTheNavigation() {
        storage()
        rule.onNodeWithText("Library").assertIsDisplayed()
        rule.onNodeWithText("Nosferatu").performClick()
        rule.onNodeWithText("Remove 1.6 GB").assertIsDisplayed()
        rule.onNodeWithText("Library").assertDoesNotExist()
        rule.onNodeWithContentDescription("Clear selection").performClick()
        rule.onNodeWithText("Library").assertIsDisplayed()
    }

    @Test fun turningThePhoneKeepsTheSelection() {
        var sideways by mutableStateOf(false)
        val window = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = if (sideways) IntSize(1688, 780) else IntSize(780, 1640)
        }
        rule.setContent {
            CompositionLocalProvider(LocalWindowInfo provides window) { StablefinTheme { Shell(Tab.Home, true, {}) { storagePage() } } }
        }
        rule.onNodeWithText("Nosferatu").performClick()
        sideways = true
        rule.waitForIdle()
        rule.onNodeWithText("Frees 1.6 GB").assertExists()
    }
}

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, qualifiers = "w360dp-h640dp-port-xhdpi", fontScale = 2f)
class LargeTextScreenshotTest : Screens("LargeText") {
    @Test fun downloadButtonCanBeReached() {
        choose()
        rule.onNodeWithText("free after download", substring = true).performScrollTo().assertIsDisplayed()
    }
}

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, qualifiers = "w844dp-h390dp-land-xhdpi")
class SidewaysScreenshotTest : Screens("Sideways")

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, qualifiers = "w800dp-h1280dp-port-hdpi")
class UprightScreenshotTest : Screens("Upright")
