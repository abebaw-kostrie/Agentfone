package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.di.AppContainer
import com.example.ui.screens.BiometricLockScreen
import com.example.ui.screens.ConsoleScreen
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.SessionsScreen
import com.example.ui.screens.SetupScreen
import com.example.ui.screens.WorkspaceScreen
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.ObsidianBorderSubtle
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianSurface
import com.example.ui.viewmodel.ConsoleViewModel
import com.example.ui.viewmodel.LoginAuthState
import com.example.ui.viewmodel.LoginViewModel
import com.example.ui.viewmodel.SessionsViewModel
import com.example.ui.viewmodel.SetupViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class WidgetLaunchRequest(
    val action: String,
    val sessionId: String = "",
    val previewUrl: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
)

const val ROUTE_SESSIONS = "sessions"
const val ROUTE_CONSOLE = "console"
const val ROUTE_WORKSPACE = "workspace"
const val ROUTE_FILES = "files"
const val ROUTE_DIFF = "diff"
const val ROUTE_SETUP = "setup"

private data class NavTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val NAV_TABS = listOf(
    NavTab(ROUTE_SESSIONS, "Chats", Icons.Filled.Forum, Icons.Outlined.Forum),
    NavTab(ROUTE_CONSOLE, "Agent", Icons.Filled.Terminal, Icons.Outlined.Terminal),
    NavTab(ROUTE_WORKSPACE, "Workspace", Icons.Filled.FolderOpen, Icons.Outlined.FolderOpen),
    NavTab(ROUTE_SETUP, "Setup", Icons.Filled.Settings, Icons.Outlined.Settings),
)

@Composable
fun EnvoAppRoot(
    container: AppContainer,
    widgetLaunchFlow: StateFlow<WidgetLaunchRequest?> = remember { MutableStateFlow(null) },
    onConsumeWidgetLaunch: () -> Unit = {},
) {
    val context = LocalContext.current
    val loginVm: LoginViewModel = viewModel(factory = container.viewModelFactory)
    val loginState by loginVm.uiState.collectAsStateWithLifecycle()

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = {},
    )
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    if (!loginState.onboardingCompleted) {
        OnboardingScreen(onFinish = loginVm::completeOnboarding)
        return
    }

    val authState = loginState.authState
    if (authState !is LoginAuthState.Authenticated) {
        LoginScreen(viewModel = loginVm)
        return
    }

    // Key composition and ViewModels by uid so signing out or switching Google accounts tears down cleanly.
    key(authState.uid) {
        AuthenticatedEnvoShell(
            container = container,
            authenticatedUser = authState,
            widgetLaunchFlow = widgetLaunchFlow,
            onConsumeWidgetLaunch = onConsumeWidgetLaunch,
            onSignOut = { loginVm.signOut(context) },
            onReplayOnboarding = loginVm::replayOnboarding,
        )
    }
}

@Composable
private fun AuthenticatedEnvoShell(
    container: AppContainer,
    authenticatedUser: LoginAuthState.Authenticated,
    widgetLaunchFlow: StateFlow<WidgetLaunchRequest?>,
    onConsumeWidgetLaunch: () -> Unit,
    onSignOut: () -> Unit,
    onReplayOnboarding: () -> Unit,
) {
    val uid = authenticatedUser.uid
    val savedConfig by container.repository.serverConfigFlow.collectAsStateWithLifecycle(initialValue = null)
    val resolvedConfig = savedConfig
    if (resolvedConfig == null) {
        Box(
            modifier = Modifier.fillMaxSize().background(ObsidianCanvas),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = InkPrimary)
        }
        return
    }

    // Enforce biometric lock on cold launch and after returning from background (>3s grace so system pickers don't re-lock).
    var isBiometricUnlocked by remember(uid) { mutableStateOf(!resolvedConfig.biometricLockEnabled) }
    var backgroundedAtMs by remember(uid) { mutableLongStateOf(0L) }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(resolvedConfig.biometricLockEnabled) {
        if (!resolvedConfig.biometricLockEnabled) {
            isBiometricUnlocked = true
        }
    }

    DisposableEffect(lifecycleOwner, resolvedConfig.biometricLockEnabled) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (resolvedConfig.biometricLockEnabled && isBiometricUnlocked) {
                        backgroundedAtMs = System.currentTimeMillis()
                    }
                }
                Lifecycle.Event.ON_START -> {
                    if (resolvedConfig.biometricLockEnabled && backgroundedAtMs > 0L) {
                        val elapsed = System.currentTimeMillis() - backgroundedAtMs
                        if (elapsed > 3_000L) {
                            isBiometricUnlocked = false
                        }
                        backgroundedAtMs = 0L
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (resolvedConfig.biometricLockEnabled && !isBiometricUnlocked) {
        BiometricLockScreen(
            onUnlocked = { isBiometricUnlocked = true },
            onSignOut = onSignOut,
        )
        return
    }

    val setupVm: SetupViewModel = viewModel(key = "setup_$uid", factory = container.viewModelFactory)
    val sessionsVm: SessionsViewModel = viewModel(key = "sessions_$uid", factory = container.viewModelFactory)
    val consoleVm: ConsoleViewModel = viewModel(key = "console_$uid", factory = container.viewModelFactory)
    // Observe ONLY narrow connectionState here so root shell & NavHost never recompose during chat streaming
    val connectionState by consoleVm.connectionState.collectAsStateWithLifecycle()

    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val startDestination = remember(uid) {
        if (resolvedConfig.serverUrl.isBlank()) ROUTE_SETUP else ROUTE_SESSIONS
    }
    val currentRoute = backStack?.destination?.route ?: startDestination

    fun navigateTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    val pendingWidgetLaunch by widgetLaunchFlow.collectAsStateWithLifecycle()
    LaunchedEffect(pendingWidgetLaunch) {
        val req = pendingWidgetLaunch ?: return@LaunchedEffect
        val targetSid = req.sessionId.ifBlank { resolvedConfig.lastSessionId }
        consoleVm.triggerWidgetAction(req.action, targetSid.ifBlank { null })
        if (resolvedConfig.serverUrl.isNotBlank()) {
            navigateTab(ROUTE_CONSOLE)
        }
        onConsumeWidgetLaunch()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(ObsidianCanvas)) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = ObsidianCanvas,
            bottomBar = {
                if (!useNavigationRail) {
                    Column {
                        HorizontalDivider(color = ObsidianBorderSubtle)
                        NavigationBar(
                            containerColor = ObsidianSurface,
                            tonalElevation = 0.dp,
                        ) {
                            NAV_TABS.forEach { tab ->
                                val selected = currentRoute == tab.route
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTab(tab.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label,
                                        )
                                    },
                                    label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = EmeraldBright,
                                        selectedTextColor = EmeraldBright,
                                        indicatorColor = EmeraldContainer,
                                        unselectedIconColor = InkMuted,
                                        unselectedTextColor = InkMuted,
                                    ),
                                    modifier = Modifier.testTag("nav_tab_${tab.route}"),
                                )
                            }
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = ObsidianSurface,
                        modifier = Modifier.fillMaxHeight(),
                    ) {
                        NAV_TABS.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = EmeraldBright,
                                    selectedTextColor = EmeraldBright,
                                    indicatorColor = EmeraldContainer,
                                    unselectedIconColor = InkMuted,
                                    unselectedTextColor = InkMuted,
                                ),
                                modifier = Modifier.testTag("nav_rail_${tab.route}"),
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = startDestination,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                ) {
                    composable(ROUTE_SESSIONS) {
                        SessionsScreen(
                            viewModel = sessionsVm,
                            connectionState = connectionState,
                            onOpenSession = { sessionId ->
                                consoleVm.openSession(sessionId)
                                navigateTab(ROUTE_CONSOLE)
                            },
                            onGoToSetup = { navigateTab(ROUTE_SETUP) },
                        )
                    }
                    composable(ROUTE_CONSOLE) {
                        ConsoleScreen(
                            viewModel = consoleVm,
                            onGoToSessions = { navigateTab(ROUTE_SESSIONS) },
                        )
                    }
                    composable(ROUTE_WORKSPACE) {
                        WorkspaceScreen(viewModel = consoleVm)
                    }
                    composable(ROUTE_SETUP) {
                        SetupScreen(
                            viewModel = setupVm,
                            signedInDisplayName = authenticatedUser.displayName,
                            signedInEmail = authenticatedUser.email,
                            onContinueToSessions = {
                                sessionsVm.refreshSessions()
                                navigateTab(ROUTE_SESSIONS)
                            },
                            onSignOutAndLock = onSignOut,
                            onReplayOnboarding = onReplayOnboarding,
                        )
                    }
                }
            }
        }
    }
}
