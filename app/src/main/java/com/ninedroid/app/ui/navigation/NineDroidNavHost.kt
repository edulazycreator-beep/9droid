package com.ninedroid.app.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import com.ninedroid.app.ui.screens.onboarding.OnboardingRoute
import com.ninedroid.app.ui.screens.onboarding.OnboardingViewModel
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.ui.theme.Radius
import com.ninedroid.app.ui.screens.agents.AgentConfigRoute
import com.ninedroid.app.ui.screens.agents.AgentConfigViewModel
import com.ninedroid.app.ui.screens.chat.ChatRoute
import com.ninedroid.app.ui.screens.chat.ChatViewModel
import com.ninedroid.app.ui.screens.keys.KeyPoolEditorRoute
import com.ninedroid.app.ui.screens.keys.KeyPoolViewModel
import com.ninedroid.app.ui.screens.router.RouterDashboardRoute
import com.ninedroid.app.ui.screens.router.RouterDashboardViewModel
import com.ninedroid.app.ui.screens.settings.SettingsRoute
import com.ninedroid.app.ui.screens.projects.ProjectsScreen
import com.ninedroid.app.ui.screens.settings.SettingsViewModel
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons

object Routes {
    const val CHAT = "chat"
    const val ROUTER = "router"
    const val PROJECTS = "projects"
    const val AGENTS = "agents"
    const val SETTINGS = "settings"
    const val KEY_POOL = "router/keys"
}

enum class TopLevelTab(val route: String, val label: String, val icon: ImageVector) {
    CHAT(Routes.CHAT, "Chat", NineIcons.Chat),
    PROJECTS(Routes.PROJECTS, "Proyek", NineIcons.Folder),
    AGENTS(Routes.AGENTS, "Agent", NineIcons.Agents),
    SETTINGS(Routes.SETTINGS, "Pengaturan", NineIcons.Settings)
}

/** Gerbang onboarding → shell utama. */
@Composable
fun NineDroidNavHost() {
    val container = LocalAppContainer.current
    val settings by container.settingsRepository.settings.collectAsState()
    val keys by container.providerRepository.keys.collectAsState(initial = null)
    val loaded = keys != null
    when {
        !loaded -> Box(
            Modifier
                .fillMaxSize()
                .background(NineColors.PageGround)
                .windowInsetsPadding(WindowInsets.statusBars)
        ) { com.ninedroid.app.ui.components.SkeletonChat(Modifier.padding(top = 56.dp)) }
        !settings.onboardingDone && !settings.introSeen -> com.ninedroid.app.ui.screens.onboarding.IntroScreen(
            onDone = { container.settingsRepository.update { it.copy(introSeen = true) } }
        )
        !settings.onboardingDone -> {
            val vm: OnboardingViewModel = viewModel { OnboardingViewModel(container) }
            OnboardingRoute(vm, onFinish = {})
        }
        else -> MainShell()
    }
}

/** Navigation shell edge-to-edge dengan bar navigasi pill mengambang. */
@Composable
private fun MainShell() {
    val container = LocalAppContainer.current
    val navController = rememberNavController()
    val inbox by container.sharedInbox.payload.collectAsState()
    val backStack by navController.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val activeTab = when {
        route == null -> TopLevelTab.CHAT
        route.startsWith(Routes.ROUTER) -> TopLevelTab.SETTINGS
        else -> TopLevelTab.entries.firstOrNull { it.route == route } ?: TopLevelTab.CHAT
    }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val guest = container.settingsRepository.settings.collectAsState().value.guestMode
    // Mode tamu: hanya Chat (tanpa Proyek, Agent, Pengaturan).
    val showBar = !imeVisible && route != Routes.KEY_POOL && !guest &&
        !(ChatChrome.hideBar && route == Routes.CHAT)
    LaunchedEffect(guest, route) {
        if (guest && route != null && route != Routes.CHAT) navController.navigateTab(Routes.CHAT)
    }

    // Konten dari share sheet / tile / widget / notifikasi.
    LaunchedEffect(inbox) {
        val p = inbox ?: return@LaunchedEffect
        if (p.openRouter) {
            navController.navigateTab(Routes.ROUTER)
            container.sharedInbox.consume()
        } else if (route != Routes.CHAT) {
            navController.navigateTab(Routes.CHAT)
        }
    }

    Scaffold(
        containerColor = NineColors.PageGround,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AnimatedVisibility(
                visible = showBar,
                enter = androidx.compose.animation.expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = androidx.compose.animation.shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()
            ) {
                NineBottomBar(active = activeTab, onSelect = { navController.navigateTab(it.route) })
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Routes.CHAT,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                // Saat bilah bawah disembunyikan (keyboard terbuka, layar Kunci), konten selain chat tidak tertutup
                // bilah navigasi/keyboard. Chat mengatur insetnya sendiri.
                .then(
                    if (!showBar && route != Routes.CHAT)
                        Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom))
                    else Modifier
                ),
            enterTransition = { fadeIn(tween(220)) },
            exitTransition = { fadeOut(tween(160)) },
            popEnterTransition = { fadeIn(tween(220)) },
            popExitTransition = { fadeOut(tween(160)) }
        ) {
            composable(Routes.CHAT) {
                val vm: ChatViewModel = viewModel { ChatViewModel(container) }
                ChatRoute(vm, onOpenKeys = { navController.navigate(Routes.KEY_POOL) })
            }
            composable(Routes.PROJECTS) {
                ProjectsScreen(onOpenChat = { navController.navigateTab(Routes.CHAT) })
            }
            composable(
                Routes.ROUTER,
                enterTransition = { slideInHorizontally(tween(260)) { it / 4 } + fadeIn(tween(260)) },
                popExitTransition = { slideOutHorizontally(tween(220)) { it / 4 } + fadeOut(tween(220)) }
            ) {
                val vm: RouterDashboardViewModel = viewModel { RouterDashboardViewModel(container) }
                RouterDashboardRoute(
                    vm,
                    onOpenKeyPool = { navController.navigate(Routes.KEY_POOL) },
                    onBack = { navController.popBackStack() }
                )
            }
            composable(
                Routes.KEY_POOL,
                enterTransition = { slideInHorizontally(tween(260)) { it / 4 } + fadeIn(tween(260)) },
                popExitTransition = { slideOutHorizontally(tween(220)) { it / 4 } + fadeOut(tween(220)) }
            ) {
                val vm: KeyPoolViewModel = viewModel { KeyPoolViewModel(container) }
                KeyPoolEditorRoute(vm, onBack = { navController.popBackStack() })
            }
            composable(Routes.AGENTS) {
                val vm: AgentConfigViewModel = viewModel { AgentConfigViewModel(container) }
                AgentConfigRoute(vm)
            }
            composable(Routes.SETTINGS) {
                val vm: SettingsViewModel = viewModel { SettingsViewModel(container) }
                SettingsRoute(
                    vm,
                    onOpenRouter = { navController.navigate(Routes.ROUTER) },
                    onOpenKeys = { navController.navigate(Routes.KEY_POOL) },
                    onOpenProjects = { navController.navigateTab(Routes.PROJECTS) }
                )
            }
        }
    }
}

/**
 * Bar navigasi pill mengambang. Tab aktif melebar menjadi pill terang berisi ikon + label;
 * tab lain cukup ikon. Transisi berpegas dan haptic ringan.
 */
@Composable
fun NineBottomBar(active: TopLevelTab, onSelect: (TopLevelTab) -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    Box(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .background(NineColors.Elevated, Radius.Pill)
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TopLevelTab.entries.forEach { tab ->
                val selected = tab == active
                val bg by animateColorAsState(if (selected) NineColors.InverseGround else Color.Transparent, label = "tabBg")
                val fg by animateColorAsState(if (selected) NineColors.InverseText else NineColors.TertiaryText, label = "tabFg")
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .background(bg, Radius.Pill)
                        .pressable(role = Role.Tab, scaleTo = 0.92f) {
                            if (!selected) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(tab)
                        }
                        .animateContentSize(spring(dampingRatio = 0.75f, stiffness = 500f))
                        .padding(horizontal = if (selected) 18.dp else 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(tab.icon, contentDescription = tab.label, tint = fg, modifier = Modifier.size(21.dp))
                    if (selected) {
                        Spacer(Modifier.width(8.dp))
                        Text(tab.label, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1)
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
        NineBottomBar(active = TopLevelTab.PROJECTS, onSelect = {})
    }
}
