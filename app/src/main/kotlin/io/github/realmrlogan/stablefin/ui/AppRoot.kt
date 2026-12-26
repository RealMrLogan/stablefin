package io.github.realmrlogan.stablefin.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.realmrlogan.stablefin.Graph

enum class Tab(val route: String, val label: String, val icon: () -> ImageVector) {
    Home("home", "Home", { Icons.Home }),
    Library("library", "Library", { Icons.Library }),
    Downloads("downloads", "Downloads", { Icons.Download }),
    Search("search", "Search", { Icons.Search }),
    Settings("settings", "Settings", { Icons.Settings }),
}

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
    val nav = rememberNavController()
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    val online by graph.online.collectAsStateWithLifecycle()
    val tab = when {
        route == null -> Tab.Home
        route.startsWith("movie") -> Tab.Library
        else -> Tab.entries.firstOrNull { route.startsWith(it.route) }
    }
    Shell(tab, online, { nav.switchTo(it.route) }) {
        // Cross-fades cost frames on a slow tablet and add nothing here.
        NavHost(
            nav,
            startDestination = Tab.Home.route,
            enterTransition = { EnterTransition.None },
            exitTransition = { ExitTransition.None },
        ) {
            fun open(cell: PosterCell) = nav.navigate(if (cell.isShow) "show/${cell.id}" else "movie/${cell.id}")
            composable(Tab.Home.route) {
                HomeScreen(viewModel { HomeModel(graph) }, ::open, { nav.navigate("play/$it") }) { nav.navigate("downloads?tab=1") }
            }
            composable(Tab.Library.route) { LibraryScreen(viewModel { LibraryModel(graph) }, ::open) }
            composable("downloads?tab={tab}") { entry ->
                DownloadsScreen(
                    viewModel { DownloadsModel(graph) },
                    entry.arguments?.getString("tab")?.toIntOrNull() ?: 0,
                    onRules = { nav.switchTo(Tab.Settings.route) },
                    onLibrary = { nav.switchTo(Tab.Library.route) },
                )
            }
            composable(Tab.Search.route) { SearchScreen(viewModel { SearchModel(graph) }, ::open) }
            composable(Tab.Settings.route) { SettingsScreen(viewModel { SettingsModel(graph) }) }
            composable("movie/{id}") { entry ->
                val id = entry.itemId
                DetailScreen(viewModel { DetailModel(graph, id) }, nav::popBackStack, { nav.navigate("choose/$id") }) {
                    nav.navigate("play/$id")
                }
            }
            composable("show/{id}") { entry ->
                val id = entry.itemId
                SeasonScreen(viewModel { SeasonModel(graph, id) }, nav::popBackStack) { nav.navigate("play/$it") }
            }
            composable("choose/{id}") { entry ->
                val id = entry.itemId
                ChooseScreen(viewModel { ChooseModel(graph, id) }, nav::popBackStack)
            }
            composable("play/{id}") { entry -> PlayerScreen(graph, entry.itemId, nav::popBackStack) }
        }
    }
}

private val NavBackStackEntry.itemId: String get() = requireNotNull(arguments?.getString("id"))

private fun NavHostController.switchTo(route: String) = navigate(route) {
    popUpTo(Tab.Home.route) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

/** Navigation on the side in landscape and at the bottom in portrait. Full-screen pages pass no tab. */
@Composable
fun Shell(tab: Tab?, online: Boolean, onTab: (Tab) -> Unit, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = maxWidth >= 840.dp && maxWidth > maxHeight
        if (side) {
            Row(Modifier.fillMaxSize()) {
                if (tab != null) Rail(tab, online, onTab)
                Box(Modifier.weight(1f).fillMaxHeight()) { content() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                if (tab != null) {
                    Row(Modifier.fillMaxWidth().background(Tide.Hull).navigationBarsPadding().padding(vertical = 4.dp)) {
                        Tab.entries.forEach { TabItem(it, it == tab, onTab, Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Rail(tab: Tab, online: Boolean, onTab: (Tab) -> Unit) {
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
private fun TabItem(tab: Tab, on: Boolean, onTab: (Tab) -> Unit, modifier: Modifier) {
    Column(
        modifier.height(68.dp).clip(RoundedCornerShape(Tide.ControlRadius))
            .clickable(role = Role.Tab) { onTab(tab) }
            .semantics { selected = on },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier.size(60.dp, 34.dp).clip(RoundedCornerShape(17.dp)).background(if (on) Tide.Buoy else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { Icon(tab.icon(), null, Modifier.size(24.dp), tint = if (on) Tide.OnBuoy else Tide.Mist) }
        Words(tab.label, Type.Small, color = if (on) Tide.Foam else Tide.Mist, maxLines = 1)
    }
}

/** Title on the left, controls on the right. Shared by the main pages. */
@Composable
fun PageHeader(title: String, modifier: Modifier = Modifier, beside: @Composable () -> Unit = {}, end: @Composable RowScope.() -> Unit = {}) {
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
