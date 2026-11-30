package com.ninedroid.app.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.ninedroid.app.di.LocalAppContainer
import com.ninedroid.app.ui.components.Hairline
import com.ninedroid.app.ui.screens.agents.AgentConfigRoute
import com.ninedroid.app.ui.screens.agents.AgentConfigViewModel
import com.ninedroid.app.ui.screens.chat.ChatRoute
import com.ninedroid.app.ui.screens.chat.ChatViewModel
import com.ninedroid.app.ui.screens.keys.KeyPoolEditorRoute
import com.ninedroid.app.ui.screens.keys.KeyPoolViewModel
import com.ninedroid.app.ui.screens.router.RouterDashboardRoute
import com.ninedroid.app.ui.screens.router.RouterDashboardViewModel
import com.ninedroid.app.ui.screens.settings.SettingsRoute
import com.ninedroid.app.ui.screens.settings.SettingsViewModel
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons

object Routes {
    const val CHAT = "chat"
    const val ROUTER = "router"
    const val AGENTS = "agents"
    const val SETTINGS = "settings"
    const val KEY_POOL = "router/keys"
}

enum class TopLevelTab(val route: String, val label: String, val icon: ImageVector) {
    CHAT(Routes.CHAT, "Chat", NineIcons.Chat),
    ROUTER(Routes.ROUTER, "Router", NineIcons.Router),
    AGENTS(Routes.AGENTS, "Agents", NineIcons.Agents),
    SETTINGS(Routes.SETTINGS, "Settings", NineIcons.Settings)
}

/** Navigation shell edge-to-edge: konten + bottom bar minimalis. */
@Composable
fun NineDroidNavHost() {
    val container = LocalAppContainer.current
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val activeTab = when {
        route == null -> TopLevelTab.CHAT
        route.startsWith(Routes.ROUTER) -> TopLevelTab.ROUTER
        else -> TopLevelTab.entries.firstOrNull { it.route == route } ?: TopLevelTab.CHAT
    }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    Scaffold(
        containerColor = NineColors.PageGround,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AnimatedVisibility(visible = !imeVisible, enter = fadeIn(), exit = fadeOut()) {
                NineBottomBar(active = activeTab, onSelect = { navController.navigateTab(it.route) })
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Routes.CHAT,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            enterTransition = { fadeIn() },
            exitTransition = { fadeOut() },
            popEnterTransition = { EnterTransition.None },
            popExitTransition = { ExitTransition.None }
        ) {
            composable(Routes.CHAT) {
                val vm: ChatViewModel = viewModel { ChatViewModel(container) }
                ChatRoute(vm, onOpenKeys = { navController.navigate(Routes.KEY_POOL) })
            }
            composable(Routes.ROUTER) {
                val vm: RouterDashboardViewModel = viewModel { RouterDashboardViewModel(container) }
                RouterDashboardRoute(vm, onOpenKeyPool = { navController.navigate(Routes.KEY_POOL) })
            }
            composable(Routes.KEY_POOL) {
                val vm: KeyPoolViewModel = viewModel { KeyPoolViewModel(container) }
                KeyPoolEditorRoute(vm, onBack = { navController.popBackStack() })
            }
            composable(Routes.AGENTS) {
                val vm: AgentConfigViewModel = viewModel { AgentConfigViewModel(container) }
                AgentConfigRoute(vm)
            }
            composable(Routes.SETTINGS) {
                val vm: SettingsViewModel = viewModel { SettingsViewModel(container) }
                SettingsRoute(vm)
            }
        }
    }
}

/**
 * Bottom bar minimalis: #121315, top border 1.dp #222325, indikator aktif berupa
 * garis tajam tipis di tepi atas item — bukan pil bulat.
 */
@Composable
fun NineBottomBar(active: TopLevelTab, onSelect: (TopLevelTab) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .background(NineColors.Surface)
    ) {
        Hairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(64.dp)
        ) {
            TopLevelTab.entries.forEach { tab ->
                val selected = tab == active
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab
                        ) { onSelect(tab) }
                ) {
                    Box(
                        Modifier
                            .align(Alignment.TopCenter)
                            .width(28.dp)
                            .height(2.dp)
                            .background(if (selected) NineColors.PrimaryText else Color.Transparent)
                    )
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            tab.icon,
                            contentDescription = tab.label,
                            tint = if (selected) NineColors.PrimaryText else NineColors.MutedText.copy(alpha = 0.62f),
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            tab.label.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) NineColors.PrimaryText else NineColors.MutedText.copy(alpha = 0.62f)
                        )
                    }
                }
            }
        }
    }
}

private fun NavHostController.navigateTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Preview(name = "Bottom bar", widthDp = 390, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun BottomBarPreview() {
    NineDroidTheme {
        NineBottomBar(active = TopLevelTab.ROUTER, onSelect = {})
    }
}
