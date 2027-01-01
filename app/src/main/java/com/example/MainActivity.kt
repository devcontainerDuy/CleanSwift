package com.example

import android.content.ActivityNotFoundException
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.SystemShortcutType
import com.example.model.AppTab
import com.example.model.CleanSubTab
import com.example.model.ThemeMode
import com.example.ui.CleanerViewModel
import com.example.ui.components.CleanResultDialog
import com.example.ui.components.RefreshRateHudOverlay
import com.example.ui.components.rememberDisplayRefreshInfo
import com.example.ui.screens.CleanScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.MonitorScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.TinhGonAppTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: CleanerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            // Observe only themeMode at root so 2.5s telemetry ticks don't recompose the entire theme tree
            val themeModeFlow = remember(viewModel) {
                viewModel.uiState
                    .map { it.preferences.themeMode }
                    .distinctUntilChanged()
            }
            val themeMode by themeModeFlow.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            TinhGonAppTheme(darkTheme = darkTheme) {
                TinhGonApp(viewModel = viewModel)
            }
        }
    }
}

private data class NavDestination(
    val tab: AppTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val Destinations = listOf(
    NavDestination(
        tab = AppTab.DASHBOARD,
        labelRes = R.string.nav_dashboard,
        selectedIcon = Icons.Rounded.Speed,
        unselectedIcon = Icons.Outlined.Speed,
        testTag = "nav_dashboard"
    ),
    NavDestination(
        tab = AppTab.MONITOR,
        labelRes = R.string.nav_monitor,
        selectedIcon = Icons.AutoMirrored.Rounded.ShowChart,
        unselectedIcon = Icons.AutoMirrored.Outlined.ShowChart,
        testTag = "nav_monitor"
    ),
    NavDestination(
        tab = AppTab.CLEAN,
        labelRes = R.string.nav_clean,
        selectedIcon = Icons.Rounded.CleaningServices,
        unselectedIcon = Icons.Outlined.CleaningServices,
        testTag = "nav_clean"
    ),
    NavDestination(
        tab = AppTab.SETTINGS,
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Rounded.Tune,
        unselectedIcon = Icons.Outlined.Tune,
        testTag = "nav_settings"
    )
)

@Composable
private fun TinhGonApp(viewModel: CleanerViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val refreshInfo = rememberDisplayRefreshInfo()
    var cleanSubTab by rememberSaveable { mutableStateOf(CleanSubTab.STORAGE) }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val shortcutUnavailableMsg = stringResource(R.string.shortcut_unavailable)

    // Pause background metric polling immediately when the app leaves the foreground
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onStart()
                Lifecycle.Event.ON_STOP -> viewModel.onStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onStop()
        }
    }

    // Show transient messages via snackbar
    LaunchedEffect(state.snackMessage) {
        val msg = state.snackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearSnackMessage()
    }

    // Return to Dashboard when pressing system Back from secondary tabs
    BackHandler(enabled = state.activeTab != AppTab.DASHBOARD) {
        viewModel.selectTab(AppTab.DASHBOARD)
    }

    val openIntentSafe: (android.content.Intent) -> Unit = { intent ->
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            scope.launch { snackbarHostState.showSnackbar(shortcutUnavailableMsg) }
        } catch (_: Exception) {
            scope.launch { snackbarHostState.showSnackbar(shortcutUnavailableMsg) }
        }
    }

    val openShortcut: (SystemShortcutType) -> Unit = { type ->
        openIntentSafe(viewModel.buildShortcutIntent(type))
    }

    val queueDoneMsg = stringResource(R.string.app_cache_queue_done)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        Destinations.forEach { dest ->
                            val selected = state.activeTab == dest.tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(dest.tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                if (useRail) {
                    NavigationRail(
                        modifier = Modifier
                            .fillMaxHeight()
                            .windowInsetsPadding(WindowInsets.navigationBars),
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        Destinations.forEach { dest ->
                            val selected = state.activeTab == dest.tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(dest.tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    if (state.isInitialLoading) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 640.dp)
                        ) {
                            when (state.activeTab) {
                                AppTab.DASHBOARD -> DashboardScreen(
                                    snapshot = state.snapshot,
                                    preferences = state.preferences,
                                    isCleaning = state.isCleaning,
                                    isScanning = state.isScanning,
                                    cleanProgressLabel = state.cleanProgressLabel,
                                    onQuickClean = viewModel::runQuickClean,
                                    onRescan = { viewModel.refreshSnapshot(showSpinner = true) },
                                    onBoostRam = { viewModel.runTargetedClean(includeRam = true) },
                                    onCleanStorage = {
                                        cleanSubTab = CleanSubTab.STORAGE
                                        viewModel.selectTab(AppTab.CLEAN)
                                    },
                                    onOptimizeCpu = { viewModel.runTargetedClean(includeCpu = true) },
                                    onOpenCleanSubTab = { subTab ->
                                        cleanSubTab = subTab
                                        viewModel.selectTab(AppTab.CLEAN)
                                    },
                                    onOpenMonitor = { viewModel.selectTab(AppTab.MONITOR) }
                                )

                                AppTab.MONITOR -> MonitorScreen(
                                    snapshot = state.snapshot,
                                    samples = state.telemetrySamples,
                                    refreshInfo = refreshInfo,
                                    refreshHudEnabled = state.preferences.showRefreshRateHud,
                                    refreshHudPosition = state.preferences.refreshRateHudPosition,
                                    onToggleRefreshHud = viewModel::setShowRefreshRateHud,
                                    batteryHealthHistory = state.preferences.batteryHealthHistory,
                                    chargeSessions = state.preferences.batteryChargeSessions,
                                    ultraLiteMode = state.preferences.ultraLiteMode,
                                    chargeChartMode = state.chargeChartMode,
                                    onSelectChargeChartMode = viewModel::setChargeChartMode,
                                    onSaveDesignCapacityMah = viewModel::setCustomDesignCapacityMah,
                                    onResetBatteryCalibration = viewModel::resetBatteryCalibration,
                                    onResetCharts = viewModel::clearTelemetrySamples
                                )

                                AppTab.CLEAN -> CleanScreen(
                                    snapshot = state.snapshot,
                                    selection = state.selection,
                                    hasSafFolder = !state.preferences.selectedSafUri.isNullOrBlank(),
                                    showHiddenFiles = state.preferences.showHiddenFiles,
                                    ultraLiteMode = state.preferences.ultraLiteMode,
                                    isCleaning = state.isCleaning,
                                    appCacheState = state.appCacheState,
                                    appCacheFilter = state.appCacheFilter,
                                    selectedAppCachePackages = state.selectedAppCachePackages,
                                    pendingAppQueue = state.pendingAppQueue,
                                    sessionCacheFreedBytes = state.sessionCacheFreedBytes,
                                    taskManagerState = state.taskManagerState,
                                    activeSubTab = cleanSubTab,
                                    onSelectSubTab = { cleanSubTab = it },
                                    onToggleAppCache = viewModel::toggleAppCacheSelection,
                                    onToggleSafJunk = viewModel::toggleSafJunkSelection,
                                    onToggleSafApk = viewModel::toggleSafApkSelection,
                                    onToggleSafResidual = viewModel::toggleSafResidualSelection,
                                    onToggleSafLarge = viewModel::toggleSafLargeSelection,
                                    onToggleShowHiddenFiles = viewModel::setShowHiddenFiles,
                                    onToggleCleanItem = viewModel::toggleCleanItem,
                                    onSafFolderPicked = viewModel::onSafFolderPicked,
                                    onClearSafFolder = viewModel::clearSafFolder,
                                    onCleanStorageOnly = viewModel::runStorageClean,
                                    onBoostRamOnly = { viewModel.runTargetedClean(includeRam = true) },
                                    onOptimizeCpuOnly = { viewModel.runTargetedClean(includeCpu = true) },
                                    onOpenUsageAccess = { openIntentSafe(viewModel.buildUsageAccessIntent()) },
                                    onOpenSystemStorage = { openShortcut(SystemShortcutType.STORAGE) },
                                    onRescanAppCache = viewModel::refreshInstalledAppsCache,
                                    onSelectAppCacheFilter = viewModel::setAppCacheFilter,
                                    onToggleSelectAllAppCache = viewModel::toggleSelectAllAppCache,
                                    onToggleAppCachePackage = viewModel::toggleAppCachePackage,
                                    onStartAppCacheQueue = {
                                        val firstPkg = viewModel.startAppCacheQueue()
                                        if (firstPkg != null) {
                                            openIntentSafe(viewModel.buildAppDetailsIntent(firstPkg))
                                        }
                                    },
                                    onOpenNextQueuedApp = {
                                        val nextPkg = viewModel.popNextQueuedApp()
                                        if (nextPkg != null) {
                                            openIntentSafe(viewModel.buildAppDetailsIntent(nextPkg))
                                        } else {
                                            viewModel.showSnackMessage(queueDoneMsg)
                                        }
                                    },
                                    onCancelAppCacheQueue = viewModel::cancelAppCacheQueue,
                                    onOpenSingleAppInfo = { pkg ->
                                        openIntentSafe(viewModel.buildAppDetailsIntent(pkg))
                                    },
                                    onRefreshTaskManager = viewModel::refreshTaskManager,
                                    onEndTask = viewModel::endTask,
                                    onEndAllTasks = viewModel::endAllTasks,
                                    onOpenShortcut = openShortcut
                                )

                                AppTab.SETTINGS -> SettingsScreen(
                                    snapshot = state.snapshot,
                                    preferences = state.preferences,
                                    refreshInfo = refreshInfo,
                                    onToggleUltraLite = viewModel::setUltraLiteMode,
                                    onToggleAutoTrim = viewModel::setAutoTrimOnLaunch,
                                    onToggleRefreshRateHud = viewModel::setShowRefreshRateHud,
                                    onSelectRefreshRateHudPosition = viewModel::setRefreshRateHudPosition,
                                    onToggleSmartAlerts = viewModel::setSmartAlertsEnabled,
                                    onToggleChargeAlert = viewModel::setChargeAlertEnabled,
                                    onSelectChargeTarget = viewModel::setChargeAlertTarget,
                                    onToggleWeakChargerAlert = viewModel::setWeakChargerAlertEnabled,
                                    onShowMessage = viewModel::showSnackMessage,
                                    onSelectTheme = viewModel::setThemeMode,
                                    onClearHistory = viewModel::clearHistory
                                )
                            }
                        }
                    }
                }
            }

            // In-app draggable refresh rate HUD pill (zero permissions, stays inside Scaffold safe area)
            RefreshRateHudOverlay(
                visible = state.preferences.showRefreshRateHud,
                position = state.preferences.refreshRateHudPosition,
                refreshInfo = refreshInfo,
                ultraLiteMode = state.preferences.ultraLiteMode,
                onPositionChanged = viewModel::setRefreshRateHudPosition,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
    }

    if (state.showResultDialog) {
        state.latestResult?.let { result ->
            CleanResultDialog(
                result = result,
                onDismiss = viewModel::dismissResultDialog
            )
        }
    }
}
