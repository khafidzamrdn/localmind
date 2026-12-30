package com.localmind.app.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.localmind.app.core.inference.ModelRuntimeState
import com.localmind.app.core.ui.components.AmbientGlassBackground
import com.localmind.app.core.ui.components.LiveActivityState
import com.localmind.app.core.ui.components.TechnicalNowBar
import com.localmind.app.core.ui.theme.LocalMindExtras
import com.localmind.app.feature.activity.ActivityScreen
import com.localmind.app.feature.activity.ActivityViewModel
import com.localmind.app.feature.chat.ChatScreen
import com.localmind.app.feature.chat.ChatViewModel
import com.localmind.app.core.i18n.UiKey
import com.localmind.app.core.i18n.t
import com.localmind.app.feature.colab.ColabStudioScreen
import com.localmind.app.feature.colab.ColabStudioViewModel
import com.localmind.app.feature.models.ModelsScreen
import com.localmind.app.feature.models.ModelsViewModel
import com.localmind.app.feature.projects.ProjectsScreen
import com.localmind.app.feature.projects.ProjectsViewModel
import com.localmind.app.feature.providers.ProvidersScreen
import com.localmind.app.feature.providers.ProvidersViewModel
import com.localmind.app.feature.runtime.MicroRuntimeConsoleScreen
import com.localmind.app.feature.runtime.MicroRuntimeConsoleViewModel
import com.localmind.app.feature.settings.SettingsScreen
import com.localmind.app.feature.settings.SettingsViewModel
import com.localmind.app.feature.tools.ToolsScreen
import com.localmind.app.feature.tools.ToolsViewModel

@Composable
fun MainScreen() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val app = LocalContext.current.applicationContext as LocalMindApplication
    val density = LocalDensity.current

    val chatActivity by app.container.liveActivityHub.state.collectAsStateWithLifecycle()
    val runtimeState by app.container.inferenceController.state.collectAsStateWithLifecycle()

    val activeNowBarState = remember(chatActivity, runtimeState) {
        chatActivity ?: (runtimeState as? ModelRuntimeState.Loading)?.let { loading ->
            LiveActivityState(
                title = "Local GGUF",
                badge = "loading ${loading.percent}%",
                detail = "${loading.phase.name.lowercase().replace('_', ' ')} · llama.cpp CPU",
                targetRoute = Destination.Models.route,
                actionLabel = "Cancel",
                isSpinner = true,
                onStop = { app.container.inferenceController.cancelLoad() },
            )
        }
    }

    var navBarHeightPx by remember { mutableIntStateOf(0) }
    val navBarHeightDp = with(density) { navBarHeightPx.toDp() }
    val overlayScrollTab = currentRoute == Destination.Models.route ||
        currentRoute == Destination.Tools.route ||
        currentRoute == Destination.Activity.route ||
        currentRoute == Destination.Settings.route

    // Show TechnicalNowBar ONLY on non-Chat tabs when work is active.
    val showNowBar = currentRoute != Destination.Chat.route && activeNowBarState != null

    AmbientGlassBackground {
        Box(modifier = Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = Destination.Chat.route,
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (overlayScrollTab) Modifier
                        else Modifier
                            .padding(bottom = navBarHeightDp)
                            .imePadding(),
                    ),
                enterTransition = { fadeIn(tween(180)) },
                exitTransition = { fadeOut(tween(140)) },
                popEnterTransition = { fadeIn(tween(180)) },
                popExitTransition = { fadeOut(tween(140)) },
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
                                    microRuntimeManager = app.container.microRuntimeManager,
                                    liveActivityHub = app.container.liveActivityHub,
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
                        onOpenColabStudio = { navController.navigate(COLAB_STUDIO_ROUTE) { launchSingleTop = true } },
                    )
                }

                composable(Destination.Tools.route) {
                    val factory = remember(app) {
                        viewModelFactory {
                            initializer {
                                ToolsViewModel(
                                    settingsRepository = app.container.settingsRepository,
                                    workspaceRepository = app.container.workspaceRepository,
                                    microRuntimeManager = app.container.microRuntimeManager,
                                )
                            }
                        }
                    }
                    val toolsViewModel: ToolsViewModel = viewModel(factory = factory)
                    ToolsScreen(
                        viewModel = toolsViewModel,
                        onOpenWorkspace = { navController.navigate(PROJECTS_ROUTE) },
                        onOpenMicroRuntime = { navController.navigate(MICRO_RUNTIME_CONSOLE_ROUTE) },
                        onOpenProviders = { navController.navigate(API_PROVIDERS_ROUTE) },
                        onOpenColabStudio = { navController.navigate(COLAB_STUDIO_ROUTE) { launchSingleTop = true } },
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
                                    microRuntimeManager = app.container.microRuntimeManager,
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
                                    microRuntimeManager = app.container.microRuntimeManager,
                                )
                            }
                        }
                    }
                    val settingsViewModel: SettingsViewModel = viewModel(factory = factory)
                    SettingsScreen(
                        viewModel = settingsViewModel,
                        onOpenModels = { navController.navigateToTab(Destination.Models) },
                        onOpenProviders = { navController.navigate(API_PROVIDERS_ROUTE) },
                        onOpenMicroRuntime = { navController.navigate(MICRO_RUNTIME_CONSOLE_ROUTE) },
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

                composable(MICRO_RUNTIME_CONSOLE_ROUTE) {
                    val factory = remember(app) {
                        viewModelFactory {
                            initializer {
                                MicroRuntimeConsoleViewModel(runtimeManager = app.container.microRuntimeManager)
                            }
                        }
                    }
                    val runtimeViewModel: MicroRuntimeConsoleViewModel = viewModel(factory = factory)
                    MicroRuntimeConsoleScreen(
                        viewModel = runtimeViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }

                composable(COLAB_STUDIO_ROUTE) {
                    val factory = remember(app) {
                        viewModelFactory {
                            initializer {
                                ColabStudioViewModel(
                                    settingsRepository = app.container.settingsRepository,
                                    microRuntimeManager = app.container.microRuntimeManager,
                                    contentResolver = app.contentResolver,
                                )
                            }
                        }
                    }
                    val colabStudioViewModel: ColabStudioViewModel = viewModel(factory = factory)
                    ColabStudioScreen(
                        viewModel = colabStudioViewModel,
                        onBack = { navController.popBackStack() },
                        onOpenTools = { navController.navigateToTab(Destination.Tools) },
                    )
                }
            }

            // Floating Frosted Bottom Dock: TechnicalNowBar (non-Chat only) + One UI Bottom Nav
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            ) {
                AnimatedVisibility(
                    visible = showNowBar,
                    enter = fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 2 },
                    exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 2 },
                ) {
                    activeNowBarState?.let { activity ->
                        TechnicalNowBar(
                            activity = activity,
                            onOpenTarget = { route ->
                                val target = Destination.entries.firstOrNull { it.route == route }
                                if (target != null) navController.navigateToTab(target)
                                else navController.navigate(route)
                            },
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }

                OneUiBottomBar(
                    currentRoute = currentRoute,
                    onSelect = { navController.navigateToTab(it) },
                    modifier = Modifier.onSizeChanged { navBarHeightPx = it.height },
                )
            }
        }
    }
}

@Composable
private fun OneUiBottomBar(
    currentRoute: String?,
    onSelect: (Destination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extras = LocalMindExtras.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(extras.glassBar),
    ) {
        HorizontalDivider(thickness = 1.dp, color = extras.borderSubtle)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Destination.entries.forEach { destination ->
                val selected = currentRoute == destination.route ||
                    (destination == Destination.Tools && (currentRoute == PROJECTS_ROUTE || currentRoute == MICRO_RUNTIME_CONSOLE_ROUTE || currentRoute == COLAB_STUDIO_ROUTE)) ||
                    (destination == Destination.Models && currentRoute == API_PROVIDERS_ROUTE)
                val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                val interactionSource = remember { MutableInteractionSource() }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                        ) { onSelect(destination) }
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    val navLabel = when (destination) {
                        Destination.Chat -> t(UiKey.navChat)
                        Destination.Models -> t(UiKey.navModels)
                        Destination.Tools -> t(UiKey.navTools)
                        Destination.Activity -> t(UiKey.navActivity)
                        Destination.Settings -> t(UiKey.navSettings)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                else Color.Transparent,
                            )
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(destination.iconRes),
                            contentDescription = navLabel,
                            tint = tint,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Text(
                        text = navLabel,
                        color = tint,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                    )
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
private const val MICRO_RUNTIME_CONSOLE_ROUTE = "micro-runtime-console"
private const val COLAB_STUDIO_ROUTE = "colab-studio"
