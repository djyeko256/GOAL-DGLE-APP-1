package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.core.configureAppCheck
import com.example.data.ai.GoalEdgeAiService
import com.example.data.local.AppThemeMode
import com.example.data.local.GoalEdgeDatabase
import com.example.data.local.PreferencesRepository
import com.example.data.remote.EspnSoccerApi
import com.example.data.remote.FirestoreSyncRepository
import com.example.data.remote.authStateFlow
import com.example.data.repository.TipsRepository
import com.example.ui.screens.AnalyzeMatchScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.BetSlipScreen
import com.example.ui.screens.MatchDetailScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TodayTipsScreen
import com.example.ui.screens.TrackerScreen
import com.example.ui.screens.signOutUser
import com.example.ui.theme.GoalEdgeTheme
import com.example.ui.viewmodel.GoalEdgeViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

const val ROUTE_TODAY = "today"
const val ROUTE_ANALYZE = "analyze"
const val ROUTE_SLIP = "slip"
const val ROUTE_TRACKER = "tracker"
const val ROUTE_SETTINGS = "settings"
const val ROUTE_DETAIL = "detail/{tipId}"

private data class TopLevelDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val TOP_LEVEL_DESTINATIONS = listOf(
    TopLevelDestination(
        route = ROUTE_TODAY,
        labelRes = R.string.nav_today,
        selectedIcon = Icons.Filled.AutoAwesome,
        unselectedIcon = Icons.Outlined.AutoAwesome,
        testTag = "nav_today"
    ),
    TopLevelDestination(
        route = ROUTE_ANALYZE,
        labelRes = R.string.nav_analyze,
        selectedIcon = Icons.Filled.Analytics,
        unselectedIcon = Icons.Outlined.Analytics,
        testTag = "nav_analyze"
    ),
    TopLevelDestination(
        route = ROUTE_SLIP,
        labelRes = R.string.nav_slip,
        selectedIcon = Icons.Filled.ReceiptLong,
        unselectedIcon = Icons.Outlined.ReceiptLong,
        testTag = "nav_slip"
    ),
    TopLevelDestination(
        route = ROUTE_TRACKER,
        labelRes = R.string.nav_tracker,
        selectedIcon = Icons.Filled.Bookmark,
        unselectedIcon = Icons.Outlined.BookmarkBorder,
        testTag = "nav_tracker"
    ),
    TopLevelDestination(
        route = ROUTE_SETTINGS,
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_settings"
    )
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check before Compose UI or ViewModels initialize.
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            val prefsRepository = remember { PreferencesRepository(applicationContext) }
            val prefs by prefsRepository.preferences.collectAsStateWithLifecycle(
                initialValue = com.example.data.local.UserPreferences()
            )
            val currentUser by remember { Firebase.auth.authStateFlow() }
                .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

            GoalEdgeTheme(themeMode = prefs.themeMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val user = currentUser
                    if (user == null) {
                        AuthScreen(
                            onAuthSuccess = { /* AuthStateListener drives navigation */ }
                        )
                    } else {
                        key(user.uid) {
                            AuthenticatedGoalEdgeRoot(
                                currentUser = user,
                                prefsRepository = prefsRepository
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthenticatedGoalEdgeRoot(
    currentUser: FirebaseUser,
    prefsRepository: PreferencesRepository
) {
    val uid = currentUser.uid
    val viewModel: GoalEdgeViewModel = viewModel(
        key = uid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val firestoreDb = FirebaseFirestore.getInstance(databaseId)
                val firestoreSync = FirestoreSyncRepository(firestoreDb)
                val localDb = GoalEdgeDatabase.getInstance(app)
                val tipsRepository = TipsRepository(
                    api = EspnSoccerApi.create(),
                    aiService = GoalEdgeAiService(),
                    dao = localDb.dao(),
                    firestoreSync = firestoreSync
                )
                GoalEdgeViewModel(
                    repository = tipsRepository,
                    prefsRepository = prefsRepository,
                    firestoreSync = firestoreSync,
                    currentUserId = uid
                )
            }
        }
    )

    GoalEdgeAppShell(
        currentUser = currentUser,
        viewModel = viewModel
    )
}

@Composable
private fun GoalEdgeAppShell(
    currentUser: FirebaseUser,
    viewModel: GoalEdgeViewModel
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val isTopLevel = currentDestination?.route in TOP_LEVEL_DESTINATIONS.map { it.route }

    val dailyTips by viewModel.dailyTips.collectAsStateWithLifecycle()
    val slipPicks by viewModel.slipPicks.collectAsStateWithLifecycle()
    val slipIds = remember(slipPicks) { slipPicks.map { it.tipId }.toSet() }
    val trackedTips by viewModel.trackedTips.collectAsStateWithLifecycle()
    val customAnalyses by viewModel.customAnalyses.collectAsStateWithLifecycle()
    val selectedDateOffset by viewModel.selectedDateOffset.collectAsStateWithLifecycle()
    val selectedLeague by viewModel.selectedLeague.collectAsStateWithLifecycle()
    val selectedMarketFocus by viewModel.selectedMarketFocus.collectAsStateWithLifecycle()
    val bankerOnly by viewModel.bankerOnlyFilter.collectAsStateWithLifecycle()
    val refreshState by viewModel.refreshState.collectAsStateWithLifecycle()
    val customAnalyzeState by viewModel.customAnalyzeState.collectAsStateWithLifecycle()
    val preferences by viewModel.userPreferences.collectAsStateWithLifecycle()
    val cloudSyncState by viewModel.cloudSyncState.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    val onNavigateTopLevel: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 840.dp

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useNavRail && isTopLevel) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        TOP_LEVEL_DESTINATIONS.forEach { dest ->
                            val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
                            val label = stringResource(dest.labelRes)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { onNavigateTopLevel(dest.route) },
                                modifier = Modifier.testTag(dest.testTag),
                                icon = {
                                    DestinationIcon(
                                        dest = dest,
                                        selected = selected,
                                        slipCount = slipPicks.size,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label, maxLines = 1) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail && isTopLevel) {
                    NavigationRail(
                        modifier = Modifier.fillMaxHeight(),
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        TOP_LEVEL_DESTINATIONS.forEach { dest ->
                            val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
                            val label = stringResource(dest.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { onNavigateTopLevel(dest.route) },
                                modifier = Modifier.testTag(dest.testTag),
                                icon = {
                                    DestinationIcon(
                                        dest = dest,
                                        selected = selected,
                                        slipCount = slipPicks.size,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label, maxLines = 1) }
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_TODAY,
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 760.dp)
                    ) {
                        composable(ROUTE_TODAY) {
                            TodayTipsScreen(
                                tips = dailyTips,
                                slipPicks = slipPicks,
                                selectedDateOffset = selectedDateOffset,
                                selectedLeague = selectedLeague,
                                selectedMarketFocus = selectedMarketFocus,
                                bankerOnly = bankerOnly,
                                refreshState = refreshState,
                                onSelectDateOffset = viewModel::selectDateOffset,
                                onSelectLeague = viewModel::selectLeague,
                                onSelectMarketFocus = viewModel::selectMarketFocus,
                                onToggleBankerOnly = viewModel::toggleBankerOnlyFilter,
                                onRefreshTips = viewModel::refreshDailyTips,
                                onAutoBuildBankerSlip = viewModel::buildAutoBankerSlip,
                                onOpenTipDetail = { tipId ->
                                    navController.navigate("detail/$tipId")
                                },
                                onToggleSlip = viewModel::toggleSlipPick,
                                onToggleBookmark = viewModel::toggleBookmark,
                                onNavigateToAnalyze = { onNavigateTopLevel(ROUTE_ANALYZE) }
                            )
                        }

                        composable(ROUTE_ANALYZE) {
                            AnalyzeMatchScreen(
                                analyzeState = customAnalyzeState,
                                recentAnalyses = customAnalyses,
                                slipIds = slipIds,
                                onRunAnalysis = viewModel::runCustomAnalysis,
                                onAddToSlip = viewModel::addCustomAnalysisToSlip,
                                onDeleteAnalysis = viewModel::deleteCustomAnalysis
                            )
                        }

                        composable(ROUTE_SLIP) {
                            BetSlipScreen(
                                slipPicks = slipPicks,
                                preferences = preferences,
                                onUpdateStake = viewModel::updateStakeAmount,
                                onUpdateCurrency = viewModel::updateCurrencySymbol,
                                onRemovePick = viewModel::removeSlipPick,
                                onClearSlip = viewModel::clearSlip,
                                onAutoBuildBankerSlip = viewModel::buildAutoBankerSlip
                            )
                        }

                        composable(ROUTE_TRACKER) {
                            TrackerScreen(
                                trackedTips = trackedTips,
                                onOpenSettings = { onNavigateTopLevel(ROUTE_SETTINGS) },
                                onUpdateOutcome = viewModel::updateOutcome,
                                onOpenTipDetail = { tipId ->
                                    navController.navigate("detail/$tipId")
                                }
                            )
                        }

                        composable(ROUTE_SETTINGS) {
                            SettingsScreen(
                                preferences = preferences,
                                userDisplayName = currentUser.displayName.orEmpty(),
                                userEmail = currentUser.email.orEmpty(),
                                cloudSyncState = cloudSyncState,
                                onSignOut = {
                                    signOutUser(
                                        context = context,
                                        scope = scope,
                                        onBeforeSignOut = {
                                            viewModel.clearLocalSessionDataOnSignOut()
                                        }
                                    )
                                },
                                onSetThemeMode = viewModel::setThemeMode,
                                onUpdateCurrency = viewModel::updateCurrencySymbol,
                                onUpdateStake = viewModel::updateStakeAmount,
                                onSetDefaultLeague = viewModel::setDefaultLeague,
                                onSetDefaultMarketFocus = viewModel::setDefaultMarketFocus,
                                onSetBankerThreshold = viewModel::setBankerThreshold,
                                onSetBankerOnlyDefault = viewModel::setBankerOnlyDefault,
                                onClearDailyCache = viewModel::clearCachedDailyTips,
                                onClearCustomHistory = viewModel::clearCustomAnalyses,
                                onClearSlip = viewModel::clearSlip,
                                onShowMessage = viewModel::showMessage
                            )
                        }

                        composable(
                            route = ROUTE_DETAIL,
                            arguments = listOf(navArgument("tipId") { type = NavType.StringType })
                        ) { entry ->
                            val tipId = entry.arguments?.getString("tipId").orEmpty()
                            val tip by remember(tipId) { viewModel.observeTipDetail(tipId) }
                                .collectAsStateWithLifecycle()
                            MatchDetailScreen(
                                tip = tip,
                                slipIds = slipIds,
                                onBack = { navController.popBackStack() },
                                onToggleSlip = viewModel::toggleSlipPick,
                                onToggleBookmark = viewModel::toggleBookmark
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DestinationIcon(
    dest: TopLevelDestination,
    selected: Boolean,
    slipCount: Int,
    contentDescription: String
) {
    val icon = if (selected) dest.selectedIcon else dest.unselectedIcon
    if (dest.route == ROUTE_SLIP && slipCount > 0) {
        BadgedBox(
            badge = {
                Badge {
                    Text(slipCount.toString())
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = contentDescription)
        }
    } else {
        Icon(imageVector = icon, contentDescription = contentDescription)
    }
}
