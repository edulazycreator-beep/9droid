package com.ninedroid.app.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.ninedroid.app.di.LocalAppContainer
import com.ninedroid.app.ui.agent.AgentConfigScreen
import com.ninedroid.app.ui.agent.AgentConfigViewModel
import com.ninedroid.app.ui.chat.ChatScreen
import com.ninedroid.app.ui.chat.ChatViewModel
import com.ninedroid.app.ui.keys.KeyPoolEditorScreen
import com.ninedroid.app.ui.keys.KeyPoolViewModel
import com.ninedroid.app.ui.router.RouterDashboardScreen
import com.ninedroid.app.ui.router.RouterDashboardViewModel
import com.ninedroid.app.ui.settings.SettingsScreen
import com.ninedroid.app.ui.settings.SettingsViewModel
import com.ninedroid.app.ui.theme.NineIcons

enum class Destination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val icon: ImageVector
) {
    CHAT("chat", "Chat", Icons.AutoMirrored.Filled.Chat, Icons.AutoMirrored.Outlined.Chat),
    ROUTER("router", "Router", NineIcons.RouterHub, NineIcons.RouterHub),
    KEYS("keys", "Keys", NineIcons.KeyPool, NineIcons.KeyPool),
    AGENTS("agents", "Agents", NineIcons.AgentSpark, NineIcons.AgentSpark),
    SETTINGS("settings", "Settings", Icons.Filled.Settings, Icons.Outlined.Settings)
}

@Composable
fun NineDroidApp() {
    val container = LocalAppContainer.current
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AnimatedVisibility(
                visible = !imeVisible,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut()
            ) {
                NavigationBar {
                    Destination.entries.forEach { dest ->
                        val selected = currentRoute == dest.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navController.navigateTab(dest.route) },
                            icon = { Icon(if (selected) dest.selectedIcon else dest.icon, contentDescription = dest.label) },
                            label = { Text(dest.label) }
                        )
                    }
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Destination.CHAT.route,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            composable(Destination.CHAT.route) {
                val vm: ChatViewModel = viewModel { ChatViewModel(container) }
                ChatScreen(viewModel = vm, onOpenKeys = { navController.navigateTab(Destination.KEYS.route) })
            }
            composable(Destination.ROUTER.route) {
                val vm: RouterDashboardViewModel = viewModel { RouterDashboardViewModel(container) }
                RouterDashboardScreen(viewModel = vm, onOpenKeys = { navController.navigateTab(Destination.KEYS.route) })
            }
            composable(Destination.KEYS.route) {
                val vm: KeyPoolViewModel = viewModel { KeyPoolViewModel(container) }
                KeyPoolEditorScreen(viewModel = vm)
            }
            composable(Destination.AGENTS.route) {
                val vm: AgentConfigViewModel = viewModel { AgentConfigViewModel(container) }
                AgentConfigScreen(viewModel = vm)
            }
            composable(Destination.SETTINGS.route) {
                val vm: SettingsViewModel = viewModel { SettingsViewModel(container) }
                SettingsScreen(viewModel = vm)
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
