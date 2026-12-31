package io.github.realmrlogan.stablefin.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.serialization.NavBackStackSerializer
import androidx.navigation3.ui.NavDisplay
import io.github.realmrlogan.stablefin.Graph
import kotlinx.coroutines.delay

@Composable
fun AppRoot(graph: Graph) {
    val session by graph.settings.session.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().background(Tide.Deep)) {
        if (session == null) {
            Box(Modifier.safeDrawingPadding()) { SignInScreen(viewModel { SignInModel(graph.settings, graph::clientFor) }) }
        } else {
            SignedIn(graph)
        }
    }
}

@Composable
private fun SignedIn(graph: Graph) {
    val stacks = Tab.entries.associateWith { tab ->
        rememberSerializable(serializer = NavBackStackSerializer(Destination.serializer())) { NavBackStack(tab.root) }
    }
    val visited = rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) { mutableStateListOf(Tab.Home) }
    val navigator = remember { Navigator(stacks, visited) }
    val online by graph.connection.online.collectAsStateWithLifecycle()
    val signInExpired by graph.connection.signInExpired.collectAsStateWithLifecycle(false)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // The server can come back without any change of the network.
    if (!online && !signInExpired) LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(RETRY_MS)
                graph.refresh()
            }
        }
    }
    // All tabs stay remembered, so that each one looks the same when the user comes back to it.
    val entries = Tab.entries.associateWith { tab ->
        rememberDecoratedNavEntries(
            backStack = stacks.getValue(tab),
            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
        ) { page ->
            // The same video can be open in two tabs, and each needs its own state.
            NavEntry(page, contentKey = "$tab $page") { Page(it, graph, navigator) }
        }
    }
    val marks by remember { graph.downloads.marks() }.collectAsStateWithLifecycle(emptyList())
    // Here, and not in the player, so that the screen stays as it is from one episode to the next.
    if (navigator.page is Destination.Play) FullScreen()
    Shell(navigator.tab.takeUnless { navigator.page.hidesTabs }, online, navigator::select, signInExpired, queueNote(marks)) {
        NavDisplay(
            entries = visited.flatMap(entries::getValue),
            // Cross-fades cost frames on a slow tablet and add nothing here.
            transitionSpec = { NoTransition },
            popTransitionSpec = { NoTransition },
            predictivePopTransitionSpec = { NoTransition },
            onBack = navigator::back,
        )
    }
}

private const val RETRY_MS = 10_000L

private val NoTransition = EnterTransition.None togetherWith ExitTransition.None

@Composable
private fun Page(page: Destination, graph: Graph, navigator: Navigator) = with(graph) {
    val context = LocalContext.current.applicationContext
    val open = { cell: PosterCell -> navigator.open(if (cell.isShow) Destination.Show(cell.id) else Destination.Movie(cell.id)) }
    val play = { id: String -> navigator.open(Destination.Play(id)) }
    when (page) {
        Destination.Home -> HomeScreen(
            viewModel { HomeModel(library, downloads, connection, updates, crashes) },
            HomeActions(
                play,
                navigator::open,
                library = { navigator.follow(Tab.Library) },
                update = updates::install,
                forgetCrash = crashes::forget,
                signIn = { navigator.open(Destination.SignIn) },
            ),
        )
        Destination.Downloads -> DownloadsScreen(
            viewModel { QueueModel(library, downloads, connection, settings, hasMobileData, scope) },
            onRules = { navigator.follow(Tab.Settings, Destination.Settings(SettingsSection.Downloads)) },
            onLibrary = { navigator.follow(Tab.Library) },
            onStorage = { navigator.open(Destination.Storage) },
        )
        Destination.SignIn -> Box(Modifier.safeDrawingPadding()) { SignInScreen(viewModel { SignInModel(settings, graph::clientFor) }, navigator::back) }
        Destination.Storage -> StorageScreen(viewModel { StorageModel(downloads, volumes, scope) }, navigator::back)
        Destination.Library -> LibraryScreen(viewModel { LibraryModel(library, downloads, connection, settings, decoders, scope, graph::refresh) }, open)
        is Destination.Settings -> SettingsScreen(viewModel { SettingsModel(settings, downloads, volumes, hasMobileData, scope, updates, graph::signOut) }, page.section) { section ->
            when {
                section == null -> navigator.back()
                page.section == null -> navigator.open(Destination.Settings(section))
                else -> navigator.replace(Destination.Settings(section))
            }
        }
        is Destination.Movie -> DetailScreen(
            viewModel { DetailModel(page.id, library, downloads, connection, settings, decoders, scope) },
            navigator::back,
            { navigator.open(Destination.Choose(page.id)) },
        ) { play(page.id) }
        is Destination.Show -> ShowScreen(
            viewModel { ShowModel(page.id, library, downloads, connection) },
            navigator::back,
            play,
            onOpen = { navigator.open(Destination.Movie(it)) },
            onDownload = { navigator.open(Destination.ChooseEpisodes(page.id, it)) },
        )
        is Destination.ChooseEpisodes -> SeasonScreen(viewModel { SeasonModel(page.id, page.season, library, downloads, connection, settings, volumes, decoders, scope) }, navigator::back)
        is Destination.Choose -> ChooseScreen(viewModel { ChooseModel(page.id, library, downloads, connection, settings, volumes, decoders, scope) }, navigator::back)
        is Destination.Play -> PlayerScreen(
            viewModel { PlayerModel(page.id, context, http, library, downloads, connection, settings, scope) },
            navigator::back,
            onNext = { navigator.replace(Destination.Play(it)) },
            onEnd = navigator::finish,
        )
    }
}
