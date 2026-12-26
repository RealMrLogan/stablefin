package io.github.realmrlogan.stablefin.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.serialization.NavBackStackSerializer
import androidx.navigation3.ui.NavDisplay
import io.github.realmrlogan.stablefin.Graph

@Composable
fun AppRoot(graph: Graph) {
    val session by graph.settings.session.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().background(Tide.Deep)) {
        if (session == null) {
            Box(Modifier.safeDrawingPadding()) { SignInScreen(viewModel { SignInModel(graph) }) }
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
    val online by graph.online.collectAsStateWithLifecycle()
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
    Shell(navigator.tab.takeUnless { navigator.page.hidesTabs }, online, navigator::select) {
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

private val NoTransition = EnterTransition.None togetherWith ExitTransition.None

@Composable
private fun Page(page: Destination, graph: Graph, navigator: Navigator) {
    val open = { cell: PosterCell -> navigator.open(if (cell.isShow) Destination.Show(cell.id) else Destination.Movie(cell.id)) }
    val play = { id: String -> navigator.open(Destination.Play(id)) }
    when (page) {
        Destination.Home -> HomeScreen(viewModel { HomeModel(graph) }, open, play) {
            navigator.follow(Tab.Downloads, Destination.Downloads(DownloadsSection.Downloaded))
        }
        Destination.Library -> LibraryScreen(viewModel { LibraryModel(graph) }, open)
        is Destination.Downloads -> DownloadsScreen(
            viewModel { DownloadsModel(graph) },
            page.section,
            onRules = { navigator.follow(Tab.Settings, Destination.Settings(SettingsSection.Downloads)) },
            onLibrary = { navigator.follow(Tab.Library) },
        )
        Destination.Search -> SearchScreen(viewModel { SearchModel(graph) }, open)
        is Destination.Settings -> SettingsScreen(viewModel { SettingsModel(graph) }, page.section) { section ->
            when {
                section == null -> navigator.back()
                page.section == null -> navigator.open(Destination.Settings(section))
                else -> navigator.replace(Destination.Settings(section))
            }
        }
        is Destination.Movie -> DetailScreen(
            viewModel { DetailModel(graph, page.id) },
            navigator::back,
            { navigator.open(Destination.Choose(page.id)) },
        ) { play(page.id) }
        is Destination.Show -> SeasonScreen(viewModel { SeasonModel(graph, page.id) }, navigator::back, play)
        is Destination.Choose -> ChooseScreen(viewModel { ChooseModel(graph, page.id) }, navigator::back)
        is Destination.Play -> PlayerScreen(graph, page.id, navigator::back)
    }
}

/** Navigation on the side where there is width to spare and at the bottom otherwise. Full-screen pages pass no tab. */
@Composable
fun Shell(tab: Tab?, online: Boolean, onTab: (Tab) -> Unit, content: @Composable () -> Unit) {
    val window = currentWindow()
    val hideNavigation = remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(content)
    // Turning the device moves the page to another place in the layout. This way it keeps its state.
    val page = remember { movableContentOf { latest() } }
    CompositionLocalProvider(LocalHideNavigation provides hideNavigation) {
        if (window.sideNavigation) {
            Row(Modifier.fillMaxSize()) {
                if (tab != null) Rail(tab, online, onTab, slim = window.isShort)
                Box(Modifier.weight(1f).fillMaxHeight()) { page() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) { page() }
                if (tab != null && !hideNavigation.value) {
                    val edge = if (window.isPhone) 2.dp else 6.dp
                    Row(Modifier.fillMaxWidth().background(Tide.Hull).navigationBarsPadding().padding(vertical = edge)) {
                        Tab.entries.forEach { TabItem(it, it == tab, onTab, Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Rail(tab: Tab, online: Boolean, onTab: (Tab) -> Unit, slim: Boolean) {
    if (slim) {
        Column(
            Modifier.background(Tide.Hull).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
                .width(72.dp).fillMaxHeight().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            Tab.entries.forEach { TabItem(it, it == tab, onTab, Modifier.width(68.dp).weight(1f, fill = false), showLabel = false) }
        }
        return
    }
    Column(
        Modifier.width(96.dp).fillMaxHeight().background(Tide.Hull).statusBarsPadding().navigationBarsPadding()
            .padding(top = 20.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Tab.entries.forEach { TabItem(it, it == tab, onTab, Modifier.width(88.dp)) }
        Spacer(Modifier.weight(1f))
        Icon(if (online) Icons.Server else Icons.Offline, null, Modifier.size(24.dp), tint = if (online) Tide.Harbor else Tide.Foam)
        Words(if (online) "Connected" else "Offline", Type.Small, color = if (online) Tide.Mist else Tide.Foam)
    }
}

@Composable
private fun TabItem(tab: Tab, on: Boolean, onTab: (Tab) -> Unit, modifier: Modifier, showLabel: Boolean = true) {
    Column(
        modifier.height(if (showLabel) 68.dp else 56.dp).clip(RoundedCornerShape(Tide.ControlRadius))
            .clickable(role = Role.Tab) { onTab(tab) }
            .semantics { selected = on },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier.size(60.dp, 34.dp).clip(RoundedCornerShape(17.dp)).background(if (on) Tide.Buoy else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { Icon(tab.icon(), tab.label.takeIf { !showLabel }, Modifier.size(24.dp), tint = if (on) Tide.OnBuoy else Tide.Mist) }
        if (showLabel) {
            // Five labels share a narrow bar, so they grow only a little with the text size. Android's own bars do the same.
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.15f))) {
                Words(tab.label, Type.Small, color = if (on) Tide.Foam else Tide.Mist, maxLines = 1)
            }
        }
    }
}

/** Title on the left, controls on the right. On a phone, what goes beside the title goes below it. */
@Composable
fun PageHeader(title: String, modifier: Modifier = Modifier, beside: @Composable () -> Unit = {}, end: @Composable () -> Unit = {}) {
    if (currentWindow().isPhone) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Words(title, Type.PhoneScreen, Modifier.padding(end = 12.dp), maxLines = 2)
                end()
            }
            beside()
        }
        return
    }
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(title, Type.Screen, maxLines = 1)
        beside()
        Spacer(Modifier.weight(1f))
        end()
    }
}
