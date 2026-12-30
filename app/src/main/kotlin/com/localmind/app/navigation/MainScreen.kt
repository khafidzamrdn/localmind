package com.localmind.app.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.localmind.app.LocalMindApplication
import com.localmind.app.core.ui.components.TechnicalDivider
import com.localmind.app.core.ui.theme.LocalMindExtras
import com.localmind.app.core.ui.theme.MonoMetricStyle
import com.localmind.app.feature.activity.ActivityScreen
import com.localmind.app.feature.activity.ActivityViewModel
import com.localmind.app.feature.chat.ChatScreen
import com.localmind.app.feature.chat.ChatViewModel
import com.localmind.app.feature.models.ModelsScreen
import com.localmind.app.feature.models.ModelsViewModel
import com.localmind.app.feature.projects.ProjectsScreen
import com.localmind.app.feature.projects.ProjectsViewModel
import com.localmind.app.feature.providers.ProvidersScreen
import com.localmind.app.feature.providers.ProvidersViewModel
import com.localmind.app.feature.settings.SettingsScreen
import com.localmind.app.feature.settings.SettingsViewModel
import com.localmind.app.feature.termux.TermuxConsoleScreen
import com.localmind.app.feature.termux.TermuxConsoleViewModel
import com.localmind.app.feature.tools.ToolsScreen
import com.localmind.app.feature.tools.ToolsViewModel

@Composable
fun MainScreen() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val app = LocalContext.current.applicationContext as LocalMindApplication

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            WorkstationBottomBar(
                currentRoute = currentRoute,
                onSelect = { navController.navigateToTab(it) },
            )
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Destination.Chat.route,
            modifier = Modifier
                .padding(bottom = padding.calculateBottomPadding())
                .imePadding(),
            enterTransition = { fadeIn(tween(120)) },
            exitTransition = { fadeOut(tween(100)) },
            popEnterTransition = { fadeIn(tween(120)) },
            popExitTransition = { fadeOut(tween(100)) },
        ) {
            composable(Destination.Chat.route) {
                val factory = remember(app) {
                    viewModelFactory {
                        initializer {
                            ChatViewModel(
                                conversationRepository = app.container.conversationRepository,
                                modelRepository = app.container.modelRepository,
                                providerRepository = app.container.providerRepository,
                                settingsRepository = app.container.settingsRepository,
                                workspaceRepository = app.container.workspaceRepository,
                                workspaceFileManager = app.container.workspaceFileManager,
                                engine = app.container.inferenceEngine,
                                remoteClient = app.container.remoteProviderClient,
                                controller = app.container.inferenceController,
                                termuxBridge = app.container.termuxBridge,
                            )
                        }
                    }
                }
                val chatViewModel: ChatViewModel = viewModel(factory = factory)
                ChatScreen(
                    viewModel = chatViewModel,
                    onManageModels = { navController.navigateToTab(Destination.Models) },
                    onManageProviders = { navController.navigate(API_PROVIDERS_ROUTE) },
                )
            }

            composable(Destination.Models.route) {
                val factory = remember(app) {
                    viewModelFactory {
                        initializer {
                            ModelsViewModel(
                                modelRepository = app.container.modelRepository,
                                settingsRepository = app.container.settingsRepository,
                                contentResolver = app.contentResolver,
                                validator = app.container.ggufValidator,
                                estimator = app.container.resourceEstimator,
                                controller = app.container.inferenceController,
                            )
                        }
                    }
                }
                val modelsViewModel: ModelsViewModel = viewModel(factory = factory)
                ModelsScreen(
                    viewModel = modelsViewModel,
                    onManageProviders = { navController.navigate(API_PROVIDERS_ROUTE) },
                )
            }

            composable(Destination.Tools.route) {
                val factory = remember(app) {
                    viewModelFactory {
                        initializer {
                            ToolsViewModel(
                                settingsRepository = app.container.settingsRepository,
                                workspaceRepository = app.container.workspaceRepository,
                                termuxBridge = app.container.termuxBridge,
                            )
                        }
                    }
                }
                val toolsViewModel: ToolsViewModel = viewModel(factory = factory)
                ToolsScreen(
                    viewModel = toolsViewModel,
                    onOpenWorkspace = { navController.navigate(PROJECTS_ROUTE) },
                    onOpenTermux = { navController.navigate(TERMUX_CONSOLE_ROUTE) },
                    onOpenProviders = { navController.navigate(API_PROVIDERS_ROUTE) },
                )
            }

            composable(Destination.Activity.route) {
                val factory = remember(app) {
                    viewModelFactory {
                        initializer {
                            ActivityViewModel(
                                conversationRepository = app.container.conversationRepository,
                                settingsRepository = app.container.settingsRepository,
                                providerRepository = app.container.providerRepository,
                                workspaceRepository = app.container.workspaceRepository,
                                resourceEstimator = app.container.resourceEstimator,
                                controller = app.container.inferenceController,
                                termuxBridge = app.container.termuxBridge,
                            )
                        }
                    }
                }
                val activityViewModel: ActivityViewModel = viewModel(factory = factory)
                ActivityScreen(viewModel = activityViewModel)
            }

            composable(Destination.Settings.route) {
                val factory = remember(app) {
                    viewModelFactory {
                        initializer {
                            SettingsViewModel(
                                settingsRepository = app.container.settingsRepository,
                                conversationRepository = app.container.conversationRepository,
                                modelRepository = app.container.modelRepository,
                                providerRepository = app.container.providerRepository,
                                workspaceRepository = app.container.workspaceRepository,
                                databaseFile = app.container.databaseFile,
                                resourceEstimator = app.container.resourceEstimator,
                                controller = app.container.inferenceController,
                                termuxBridge = app.container.termuxBridge,
                            )
                        }
                    }
                }
                val settingsViewModel: SettingsViewModel = viewModel(factory = factory)
                SettingsScreen(
                    viewModel = settingsViewModel,
                    onOpenModels = { navController.navigateToTab(Destination.Models) },
                    onOpenProviders = { navController.navigate(API_PROVIDERS_ROUTE) },
                    onOpenTermux = { navController.navigate(TERMUX_CONSOLE_ROUTE) },
                )
            }

            composable(PROJECTS_ROUTE) {
                val factory = remember(app) {
                    viewModelFactory {
                        initializer {
                            ProjectsViewModel(
                                workspaceRepository = app.container.workspaceRepository,
                                fileManager = app.container.workspaceFileManager,
                            )
                        }
                    }
                }
                val projectsViewModel: ProjectsViewModel = viewModel(factory = factory)
                ProjectsScreen(viewModel = projectsViewModel)
            }

            composable(API_PROVIDERS_ROUTE) {
                val factory = remember(app) {
                    viewModelFactory {
                        initializer {
                            ProvidersViewModel(
                                providerRepository = app.container.providerRepository,
                                settingsRepository = app.container.settingsRepository,
                                remoteClient = app.container.remoteProviderClient,
                            )
                        }
                    }
                }
                val providersViewModel: ProvidersViewModel = viewModel(factory = factory)
                ProvidersScreen(
                    viewModel = providersViewModel,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(TERMUX_CONSOLE_ROUTE) {
                val factory = remember(app) {
                    viewModelFactory {
                        initializer {
                            TermuxConsoleViewModel(bridge = app.container.termuxBridge)
                        }
                    }
                }
                val termuxViewModel: TermuxConsoleViewModel = viewModel(factory = factory)
                TermuxConsoleScreen(
                    viewModel = termuxViewModel,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}

@Composable
private fun WorkstationBottomBar(
    currentRoute: String?,
    onSelect: (Destination) -> Unit,
) {
    val extras = LocalMindExtras.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            TechnicalDivider()
            Row(modifier = Modifier.fillMaxWidth()) {
                Destination.entries.forEach { destination ->
                    val selected = currentRoute == destination.route ||
                        (destination == Destination.Tools && (currentRoute == PROJECTS_ROUTE || currentRoute == TERMUX_CONSOLE_ROUTE)) ||
                        (destination == Destination.Models && currentRoute == API_PROVIDERS_ROUTE)
                    val tint = if (selected) MaterialTheme.colorScheme.primary else extras.mutedText
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelect(destination) }
                            .padding(bottom = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent),
                        )
                        Spacer(Modifier.height(4.dp))
                        Icon(
                            painter = painterResource(destination.iconRes),
                            contentDescription = destination.label,
                            tint = tint,
                            modifier = Modifier.size(19.dp),
                        )
                        Text(
                            text = destination.label,
                            style = MonoMetricStyle,
                            color = tint,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

private fun NavHostController.navigateToTab(destination: Destination) {
    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private const val PROJECTS_ROUTE = "projects"
private const val API_PROVIDERS_ROUTE = "api-providers"
private const val TERMUX_CONSOLE_ROUTE = "termux-console"
