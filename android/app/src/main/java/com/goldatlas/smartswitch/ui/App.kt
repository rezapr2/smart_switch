package com.goldatlas.smartswitch.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.ui.components.FloatingNavBar
import com.goldatlas.smartswitch.ui.components.NavItem
import com.goldatlas.smartswitch.ui.home.HomeScreen
import com.goldatlas.smartswitch.ui.manage.SceneEditorScreen
import com.goldatlas.smartswitch.ui.manage.SwitchesScreen
import com.goldatlas.smartswitch.ui.schedules.ScheduleEditorScreen
import com.goldatlas.smartswitch.ui.schedules.SchedulesScreen
import com.goldatlas.smartswitch.ui.settings.ControllerScreen
import com.goldatlas.smartswitch.ui.settings.SettingsScreen
import com.goldatlas.smartswitch.ui.switchdetail.SwitchScreen
import com.goldatlas.smartswitch.ui.theme.Palette
import com.goldatlas.smartswitch.ui.voice.VoiceScreen
import kotlinx.serialization.Serializable

@Serializable data object HomeTab
@Serializable data object SchedulesTab
@Serializable data object SwitchesTab
@Serializable data object SettingsTab
@Serializable data object VoiceRoute
@Serializable data class SwitchRoute(val controllerId: String, val relay: Int)
/** [id] 0: a new schedule. */
@Serializable data class ScheduleRoute(val controllerId: String, val id: Int = 0)
/** [id] empty: a new scene, for [roomId], named after suggestion [suggestion] if not -1. */
@Serializable data class SceneRoute(val id: String = "", val roomId: String? = null, val suggestion: Int = -1)
/** [id] empty: a new controller. */
@Serializable data class ControllerRoute(val id: String = "")

private val Tabs = listOf<Any>(HomeTab, SchedulesTab, SwitchesTab, SettingsTab)

/** Room for the floating navigation bar under a tab's content. */
@Composable
fun tabContentPadding(): PaddingValues {
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return PaddingValues(bottom = bottom + 112.dp)
}

@Composable
fun SmartSwitchApp(viewModel: AppViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(Unit) {
        viewModel.messages.collect { message ->
            snackbar.showSnackbar(resources.getString(message.text, *message.args.toTypedArray()))
        }
    }

    val entry by nav.currentBackStackEntryAsState()
    val destination = entry?.destination
    val tabIndex = when {
        destination == null -> 0
        destination.hasRoute<HomeTab>() -> 0
        destination.hasRoute<SchedulesTab>() -> 1
        destination.hasRoute<SwitchesTab>() -> 2
        destination.hasRoute<SettingsTab>() -> 3
        else -> -1
    }

    Box(Modifier.fillMaxSize().background(Palette.Background)) {
        NavHost(nav, startDestination = HomeTab, modifier = Modifier.fillMaxSize()) {
            composable<HomeTab> {
                HomeScreen(
                    state = state,
                    viewModel = viewModel,
                    onOpenSwitch = { nav.navigate(SwitchRoute(it.controllerId, it.relay)) },
                    onVoice = { nav.navigate(VoiceRoute) },
                    onAddController = { nav.navigate(ControllerRoute()) },
                    onNewScene = { roomId, suggestion -> nav.navigate(SceneRoute(roomId = roomId, suggestion = suggestion)) },
                    onEditScene = { nav.navigate(SceneRoute(id = it)) },
                    onOpenSettings = { nav.navigateTab(SettingsTab) },
                )
            }
            composable<SchedulesTab> {
                SchedulesScreen(
                    state = state,
                    viewModel = viewModel,
                    onOpen = { controllerId, id -> nav.navigate(ScheduleRoute(controllerId, id)) },
                    onAddController = { nav.navigate(ControllerRoute()) },
                )
            }
            composable<SwitchesTab> {
                SwitchesScreen(
                    state = state,
                    viewModel = viewModel,
                    onEditScene = { nav.navigate(SceneRoute(id = it)) },
                    onNewScene = { nav.navigate(SceneRoute()) },
                    onAddController = { nav.navigate(ControllerRoute()) },
                )
            }
            composable<SettingsTab> {
                SettingsScreen(
                    state = state,
                    viewModel = viewModel,
                    onEditController = { nav.navigate(ControllerRoute(it)) },
                    onAddController = { nav.navigate(ControllerRoute()) },
                )
            }
            composable<VoiceRoute> {
                VoiceScreen(state = state, viewModel = viewModel, onBack = { nav.popBackStack() })
            }
            composable<SwitchRoute> { backStack ->
                val route = backStack.toRoute<SwitchRoute>()
                SwitchScreen(
                    controllerId = route.controllerId,
                    relay = route.relay,
                    state = state,
                    viewModel = viewModel,
                    onBack = { nav.popBackStack() },
                    onOpenSchedules = { nav.navigateTab(SchedulesTab) },
                )
            }
            composable<ScheduleRoute> { backStack ->
                val route = backStack.toRoute<ScheduleRoute>()
                ScheduleEditorScreen(
                    controllerId = route.controllerId,
                    id = route.id,
                    state = state,
                    viewModel = viewModel,
                    onBack = { nav.popBackStack() },
                )
            }
            composable<SceneRoute> { backStack ->
                val route = backStack.toRoute<SceneRoute>()
                SceneEditorScreen(
                    id = route.id,
                    roomId = route.roomId,
                    suggestion = route.suggestion,
                    state = state,
                    viewModel = viewModel,
                    onBack = { nav.popBackStack() },
                )
            }
            composable<ControllerRoute> { backStack ->
                val route = backStack.toRoute<ControllerRoute>()
                ControllerScreen(
                    id = route.id,
                    state = state,
                    viewModel = viewModel,
                    onBack = { nav.popBackStack() },
                )
            }
        }

        AnimatedVisibility(
            visible = tabIndex >= 0,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp),
        ) {
            FloatingNavBar(
                items = listOf(
                    NavItem(Icons.Rounded.Home, stringResource(R.string.tab_home)),
                    NavItem(Icons.Rounded.CalendarMonth, stringResource(R.string.tab_schedules)),
                    NavItem(Icons.Rounded.GridView, stringResource(R.string.tab_switches)),
                    NavItem(Icons.Rounded.Person, stringResource(R.string.tab_settings)),
                ),
                selected = tabIndex.coerceAtLeast(0),
                onSelect = { nav.navigateTab(Tabs[it]) },
            )
        }

        SnackbarHost(
            snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (tabIndex >= 0) 96.dp else 16.dp, start = 16.dp, end = 16.dp),
        ) { data ->
            Snackbar(data, containerColor = Palette.Ink, contentColor = androidx.compose.ui.graphics.Color.White)
        }
    }
}

private fun NavHostController.navigateTab(tab: Any) {
    navigate(tab) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
