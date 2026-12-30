package io.lakio.dorsal.ui

import android.Manifest
import android.app.Activity
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.lakio.dorsal.AppContainer
import io.lakio.dorsal.FleetWatchService
import io.lakio.dorsal.NotificationTap
import io.lakio.dorsal.ui.addproject.AddProjectScreen
import io.lakio.dorsal.ui.addproject.AddProjectViewModel
import io.lakio.dorsal.ui.approvals.ApprovalsScreen
import io.lakio.dorsal.ui.approvals.ApprovalsViewModel
import io.lakio.dorsal.ui.changes.ChangesScreen
import io.lakio.dorsal.ui.changes.ChangesViewModel
import io.lakio.dorsal.ui.conversation.ConversationScreen
import io.lakio.dorsal.ui.conversation.ConversationViewModel
import io.lakio.dorsal.ui.dashboard.DashboardScreen
import io.lakio.dorsal.ui.drawer.DrawerViewModel
import io.lakio.dorsal.ui.dashboard.DashboardViewModel
import io.lakio.dorsal.ui.navigation.DorsalDestinations
import io.lakio.dorsal.ui.launch.LaunchScreen
import io.lakio.dorsal.ui.launch.LaunchViewModel
import io.lakio.dorsal.ui.pairing.PairingLinkDialog
import io.lakio.dorsal.ui.pairing.PairingSheet
import io.lakio.dorsal.ui.project.ProjectScreen
import io.lakio.dorsal.ui.project.ProjectViewModel
import io.lakio.dorsal.ui.settings.SettingsScreen
import io.lakio.dorsal.ui.settings.SettingsViewModel
import io.lakio.dorsal.ui.theme.DorsalTheme
import io.lakio.dorsal.ui.welcome.WelcomeScreen

/**
 * The app's root composable: the navigation graph of docs/SPEC.md "Screens", started on the welcome
 * until the demo is accepted. The pairing sheet (E.10) rides above the graph — the welcome and the
 * settings both open it — and a pairing link that arrives from outside asks before it pairs.
 */
@Composable
fun DorsalApp(
    container: AppContainer,
    deepLink: Uri? = null,
    notificationTap: NotificationTap? = null,
    onDeepLinkHandled: () -> Unit = {},
    onNotificationTapHandled: () -> Unit = {},
) {
    val settings by container.settings.settings.collectAsState()
    val savedInstances by container.instances.instances.collectAsState()
    var showPairing by remember { mutableStateOf(false) }
    DorsalTheme(themeMode = settings.themeMode) {
        val navController = rememberNavController()
        val start = if (settings.demoAccepted) {
            DorsalDestinations.DASHBOARD
        } else {
            DorsalDestinations.WELCOME
        }

        // Both ways into a pairing end here: the fleet of the instance that was just paired.
        val openPairedFleet = {
            showPairing = false
            navController.navigate(DorsalDestinations.DASHBOARD) {
                popUpTo(DorsalDestinations.WELCOME) { inclusive = true }
                launchSingleTop = true
            }
        }

        // A pairing link handed over by an orca://pair VIEW intent (E.10). Any web page can open
        // one, so it is only read here: the dialog below names its host and asks.
        val linkedInstance = remember(deepLink) { deepLink?.let { container.pairing.preview(it.toString()) } }
        LaunchedEffect(deepLink) {
            if (deepLink != null && linkedInstance == null) {
                Log.w(TAG, "the link handed over is not an Orca pairing offer; nothing is paired")
                onDeepLinkHandled()
            }
        }

        // A notification tap (R-1.6): open what it names — the agent's conversation or the project
        // of its group — the way the dashboard's walk does.
        LaunchedEffect(notificationTap) {
            val tap = notificationTap ?: return@LaunchedEffect
            val route = when (tap) {
                is NotificationTap.Session -> DorsalDestinations.conversation(tap.sessionId)
                is NotificationTap.Project -> DorsalDestinations.project(tap.projectId)
            }
            navController.navigate(route) { launchSingleTop = true }
            onNotificationTapHandled()
        }

        NavHost(navController = navController, startDestination = start) {
            composable(DorsalDestinations.WELCOME) {
                WelcomeScreen(
                    onTryDemo = {
                        container.settings.update { it.copy(demoAccepted = true) }
                        navController.navigate(DorsalDestinations.DASHBOARD) {
                            popUpTo(DorsalDestinations.WELCOME) { inclusive = true }
                        }
                    },
                    onPair = { showPairing = true },
                )
            }
            composable(DorsalDestinations.DASHBOARD) {
                val dashboard: DashboardViewModel = viewModel(factory = DashboardViewModel.factory(container.fleet))
                val drawer: DrawerViewModel = viewModel(factory = DrawerViewModel.factory(container.fleet))
                val state by dashboard.state.collectAsState()
                val drawerState by drawer.state.collectAsState()
                DashboardScreen(
                    state = state,
                    drawer = drawerState,
                    onQueryChange = drawer::setQuery,
                    onToggleStateGroup = dashboard::toggleStateGroup,
                    onSetProject = dashboard::setProject,
                    onOpenApprovals = { navController.navigate(DorsalDestinations.APPROVALS) },
                    onOpenProject = { projectId -> navController.navigate(DorsalDestinations.project(projectId)) },
                    onOpenAgent = { sessionId -> navController.navigate(DorsalDestinations.conversation(sessionId)) },
                    onOpenSettings = { navController.navigate(DorsalDestinations.SETTINGS) },
                )
            }
            composable(DorsalDestinations.PROJECT) { entry ->
                val projectId = entry.arguments?.getString("projectId").orEmpty()
                val project: ProjectViewModel =
                    viewModel(factory = ProjectViewModel.factory(container.fleet, container.settings, projectId))
                val state by project.state.collectAsState()
                ProjectScreen(
                    state = state,
                    onTogglePinned = project::togglePinned,
                    onToggleNotifications = project::toggleNotifications,
                    onSetDefaults = project::setDefaults,
                    onSetBaseBranch = project::setBaseBranch,
                    onInterruptAll = project::interruptAllRunning,
                    onLaunch = { navController.navigate(DorsalDestinations.newAgent(projectId)) },
                    onOpenApprovals = { navController.navigate(DorsalDestinations.APPROVALS) },
                    onOpenAgent = { sessionId -> navController.navigate(DorsalDestinations.conversation(sessionId)) },
                    onOpenChanges = { worktreeId -> navController.navigate(DorsalDestinations.changes(worktreeId)) },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(DorsalDestinations.CONVERSATION) { entry ->
                val sessionId = entry.arguments?.getString("sessionId").orEmpty()
                val conversation: ConversationViewModel =
                    viewModel(factory = ConversationViewModel.factory(container.fleet, sessionId))
                val state by conversation.state.collectAsState()
                ConversationScreen(
                    state = state,
                    onSend = conversation::send,
                    onInterrupt = conversation::interrupt,
                    onRestart = conversation::restart,
                    onRelaunch = conversation::relaunch,
                    onRespondApproval = { itemId, intent -> conversation.respondToApproval(itemId, intent) },
                    onRespondQuestion = { itemId, answer -> conversation.respondToQuestion(itemId, answer) },
                    onOpenChanges = { worktreeId -> navController.navigate(DorsalDestinations.changes(worktreeId)) },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(DorsalDestinations.APPROVALS) {
                val approvals: ApprovalsViewModel = viewModel(factory = ApprovalsViewModel.factory(container.fleet))
                val state by approvals.state.collectAsState()
                ApprovalsScreen(
                    state = state,
                    onRespondApproval = approvals::respondToApproval,
                    onRespondQuestion = approvals::respondToQuestion,
                    onSend = approvals::send,
                    onOpenAgent = { sessionId -> navController.navigate(DorsalDestinations.conversation(sessionId)) },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(DorsalDestinations.NEW_AGENT) { entry ->
                val projectId = entry.arguments?.getString("projectId")
                val launch: LaunchViewModel = viewModel(factory = LaunchViewModel.factory(container.fleet, container.settings, projectId))
                val state by launch.state.collectAsState()
                LaunchScreen(
                    state = state,
                    onToggleProject = launch::toggleProject,
                    onSetAgentType = launch::setAgentType,
                    onSetModel = launch::setModel,
                    onSetKind = launch::setKind,
                    onSetPrompt = launch::setPrompt,
                    onSetCount = launch::setCount,
                    onLaunch = { launch.launch(onLaunched = { navController.popBackStack() }) },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(DorsalDestinations.CHANGES) { entry ->
                val worktreeId = entry.arguments?.getString("worktreeId").orEmpty()
                val changes: ChangesViewModel = viewModel(factory = ChangesViewModel.factory(container.fleet, worktreeId))
                val state by changes.state.collectAsState()
                ChangesScreen(
                    state = state,
                    onSelect = changes::select,
                    onDiscard = changes::discard,
                    onCommitAndPush = changes::commitAndPush,
                    onMerge = changes::mergePullRequest,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(DorsalDestinations.ADD_PROJECT) {
                val addProject: AddProjectViewModel = viewModel(factory = AddProjectViewModel.factory(container.fleet))
                val state by addProject.state.collectAsState()
                AddProjectScreen(
                    state = state,
                    onClone = addProject::clone,
                    onAddFolder = addProject::addFolder,
                    onRename = addProject::rename,
                    onSetHidden = addProject::setHidden,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(DorsalDestinations.SETTINGS) {
                val context = LocalContext.current
                val settingsViewModel: SettingsViewModel = viewModel(
                    factory = SettingsViewModel.factory(
                        container.settings,
                        container.instances,
                        container.credentials,
                        container.fleet,
                        // The background watch reaches the service through this control: the view
                        // model holds no Android (ADR-006), the root package does (R-1.6, N.4).
                        onBackgroundConnectionChanged = { enabled -> FleetWatchService.setEnabled(context, enabled) },
                    ),
                )
                val state by settingsViewModel.state.collectAsState()
                SettingsScreen(
                    state = state,
                    onSetThemeMode = settingsViewModel::setThemeMode,
                    onSetSource = settingsViewModel::setSource,
                    onSetProjectNotifications = settingsViewModel::setProjectNotifications,
                    onSetBackgroundConnection = settingsViewModel::setBackgroundConnection,
                    // The permission ask rides the activity the composable stands on (R-1.6, N.4);
                    // the permission is an API 33 one, and the button only stands on 33+.
                    onRequestNotifications = {
                        val activity = context as? Activity
                        if (activity == null) {
                            Log.w(TAG, "the settings cannot ask for the notification permission without an activity")
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            ActivityCompat.requestPermissions(
                                activity,
                                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                                REQUEST_NOTIFICATIONS,
                            )
                        }
                    },
                    onAddInstance = { showPairing = true },
                    onRenameInstance = settingsViewModel::renameInstance,
                    onEditEndpoint = settingsViewModel::updateEndpoint,
                    onRemoveInstance = settingsViewModel::removeInstance,
                    onOpenAddProject = { navController.navigate(DorsalDestinations.ADD_PROJECT) },
                    onBack = { navController.popBackStack() },
                )
            }
        }

        if (showPairing) {
            PairingSheet(
                onPair = container.pairing::pair,
                onPaired = {
                    Log.i(TAG, "onPaired: the sheet closes and the dashboard opens")
                    openPairedFleet()
                },
                onDismiss = { showPairing = false },
            )
        }

        if (deepLink != null && linkedInstance != null) {
            // Each link gets a dialog of its own: nothing of an earlier link's answer carries over.
            key(deepLink) {
                PairingLinkDialog(
                    instance = linkedInstance,
                    replacedName = savedInstances.singleOrNull { it.id == linkedInstance.id }?.name,
                    onPair = { container.pairing.pair(deepLink.toString()) },
                    onPaired = {
                        openPairedFleet()
                        onDeepLinkHandled()
                    },
                    onDismiss = {
                        Log.i(TAG, "the pairing link was declined; nothing is paired")
                        onDeepLinkHandled()
                    },
                )
            }
        }
    }
}

private const val TAG = "DorsalApp"
private const val REQUEST_NOTIFICATIONS = 41
