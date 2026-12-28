package com.zenith.assistant.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.zenith.assistant.ui.screens.AutomationScreen
import com.zenith.assistant.ui.screens.RoutinesScreen
import com.zenith.assistant.ui.screens.ChatScreen
import com.zenith.assistant.ui.screens.HomeScreen
import com.zenith.assistant.ui.screens.MemoryVaultScreen
import com.zenith.assistant.ui.screens.SettingsScreen
import com.zenith.assistant.ui.screens.UpdateCenterScreen
import com.zenith.assistant.ui.screens.VoiceScreen
import com.zenith.assistant.viewmodel.AutomationViewModel
import com.zenith.assistant.viewmodel.RoutinesViewModel
import com.zenith.assistant.viewmodel.ChatViewModel
import com.zenith.assistant.viewmodel.HomeViewModel
import com.zenith.assistant.viewmodel.MemoryViewModel
import com.zenith.assistant.viewmodel.SettingsViewModel
import com.zenith.assistant.viewmodel.UpdateViewModel
import com.zenith.assistant.viewmodel.VoiceViewModel
import com.zenith.assistant.viewmodel.ZenithViewModelFactory

object ZenithRoutes {
    const val HOME = "home"
    const val CHAT = "chat"
    const val VOICE = "voice"
    const val MEMORY = "memory"
    const val SETTINGS = "settings"
    const val UPDATES = "updates"
    const val AUTOMATION = "automation"
    const val ROUTINES = "routines"
}

@Composable
fun ZenithNavGraph(factory: ZenithViewModelFactory) {
    val navController = rememberNavController()

    LaunchedEffect(navController) {
        ZenithNavigationBus.routes.collect { route ->
            if (navController.currentDestination?.route != route) {
                navController.navigate(route) {
                    launchSingleTop = true
                }
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = ZenithRoutes.HOME,
        enterTransition = {
            fadeIn(animationSpec = tween(220)) + slideIntoContainer(
                AnimatedContentTransitionScope.SlideDirection.Start,
                animationSpec = tween(240),
                initialOffset = { it / 8 }
            )
        },
        exitTransition = { fadeOut(animationSpec = tween(180)) },
        popEnterTransition = {
            fadeIn(animationSpec = tween(220)) + slideIntoContainer(
                AnimatedContentTransitionScope.SlideDirection.End,
                animationSpec = tween(240),
                initialOffset = { it / 8 }
            )
        },
        popExitTransition = { fadeOut(animationSpec = tween(180)) }
    ) {
        composable(ZenithRoutes.HOME) {
            val vm: HomeViewModel = viewModel(factory = factory)
            HomeScreen(
                viewModel = vm,
                onOpenChat = { navController.navigate(ZenithRoutes.CHAT) { launchSingleTop = true } },
                onOpenVoice = { navController.navigate(ZenithRoutes.VOICE) { launchSingleTop = true } },
                onOpenMemoryVault = { navController.navigate(ZenithRoutes.MEMORY) { launchSingleTop = true } },
                onOpenAutomation = { navController.navigate(ZenithRoutes.AUTOMATION) { launchSingleTop = true } },
                onOpenSettings = { navController.navigate(ZenithRoutes.SETTINGS) { launchSingleTop = true } }
            )
        }

        composable(ZenithRoutes.CHAT) {
            val vm: ChatViewModel = viewModel(factory = factory)
            ChatScreen(
                viewModel = vm,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(ZenithRoutes.VOICE) {
            val vm: VoiceViewModel = viewModel(factory = factory)
            VoiceScreen(
                viewModel = vm,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(ZenithRoutes.MEMORY) {
            val vm: MemoryViewModel = viewModel(factory = factory)
            MemoryVaultScreen(
                viewModel = vm,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(ZenithRoutes.SETTINGS) {
            val vm: SettingsViewModel = viewModel(factory = factory)
            SettingsScreen(
                viewModel = vm,
                onNavigateBack = { navController.popBackStack() },
                onOpenUpdates = { navController.navigate(ZenithRoutes.UPDATES) { launchSingleTop = true } },
                onOpenAutomation = { navController.navigate(ZenithRoutes.AUTOMATION) { launchSingleTop = true } },
                onOpenRoutines = { navController.navigate(ZenithRoutes.ROUTINES) { launchSingleTop = true } },
                onOpenMemoryVault = { navController.navigate(ZenithRoutes.MEMORY) { launchSingleTop = true } }
            )
        }

        composable(ZenithRoutes.UPDATES) {
            val vm: UpdateViewModel = viewModel(factory = factory)
            UpdateCenterScreen(
                viewModel = vm,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(ZenithRoutes.AUTOMATION) {
            val vm: AutomationViewModel = viewModel(factory = factory)
            AutomationScreen(
                viewModel = vm,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(ZenithRoutes.ROUTINES) {
            val vm: RoutinesViewModel = viewModel(factory = factory)
            RoutinesScreen(
                viewModel = vm,
                onNavigateBack = { navController.popBackStack() },
                onOpenVoiceSettings = {
                    navController.navigate(ZenithRoutes.SETTINGS) { launchSingleTop = true }
                }
            )
        }
    }
}