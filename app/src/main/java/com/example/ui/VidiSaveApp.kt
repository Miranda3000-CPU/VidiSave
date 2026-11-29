package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.R
import com.example.data.DownloadStatus
import com.example.data.DownloadedMediaEntity
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.OfflinePlayerScreen

const val ROUTE_HOME = "home"
const val ROUTE_HISTORY = "history"
const val ROUTE_ABOUT = "about"
const val ROUTE_PLAYER = "player/{mediaId}"

fun playerRoute(mediaId: Long): String = "player/$mediaId"

@Composable
fun VidiSaveApp(
    sharedIncomingUrl: String?,
    openMediaIdFromNotification: Long?,
    openHistoryFromNotification: Boolean,
    onConsumedExternalIntents: () -> Unit,
    viewModel: MainViewModel = viewModel()
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val urlInput by viewModel.urlInput.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val activeDownloads by viewModel.activeDownloads.collectAsStateWithLifecycle()
    val recentCompleted by viewModel.recentCompleted.collectAsStateWithLifecycle()
    val allMedia by viewModel.allMedia.collectAsStateWithLifecycle()
    val historySections by viewModel.filteredHistorySections.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()

    var pendingDeleteMedia by remember { mutableStateOf<DownloadedMediaEntity?>(null) }

    // Notification permission state for Android 13+ (API 33+)
    var hasNotificationPermission by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        )
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted
    }

    // SAF CreateDocument launcher to export directly to local storage
    val exportDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { destinationUri ->
        viewModel.completeExportToUri(destinationUri)
    }

    val launchExport: (DownloadedMediaEntity) -> Unit = { media ->
        val suggestedName = viewModel.prepareExport(media)
        exportDocumentLauncher.launch(suggestedName)
    }

    val startDownloadWithPermissionCheck: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.startDownload()
    }

    // Handle snackbar events
    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is UiMessageEvent.Snackbar -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    // Handle incoming shared links or notification taps
    LaunchedEffect(sharedIncomingUrl, openMediaIdFromNotification, openHistoryFromNotification) {
        var handled = false
        if (!sharedIncomingUrl.isNullOrBlank()) {
            viewModel.updateUrlInput(sharedIncomingUrl)
            navController.navigate(ROUTE_HOME) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
            }
            handled = true
        }
        if (openMediaIdFromNotification != null && openMediaIdFromNotification > 0L) {
            navController.navigate(playerRoute(openMediaIdFromNotification)) {
                launchSingleTop = true
            }
            handled = true
        } else if (openHistoryFromNotification) {
            navController.navigate(ROUTE_HISTORY) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
            }
            handled = true
        }
        if (handled) {
            onConsumedExternalIntents()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showTopLevelNav = currentRoute == ROUTE_HOME || currentRoute == ROUTE_HISTORY || currentRoute == ROUTE_ABOUT

    val navigateToTab: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val completedCount = remember(allMedia) {
        allMedia.count { it.status == DownloadStatus.COMPLETED }
    }
    val totalOfflineBytes = remember(allMedia) {
        allMedia.filter { it.status == DownloadStatus.COMPLETED }.sumOf { it.fileSizeBytes }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.statusBars,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (showTopLevelNav && !useNavigationRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        NavigationBarItem(
                            selected = currentRoute == ROUTE_HOME,
                            onClick = { navigateToTab(ROUTE_HOME) },
                            icon = {
                                Icon(
                                    imageVector = if (currentRoute == ROUTE_HOME) {
                                        Icons.Rounded.DownloadForOffline
                                    } else {
                                        Icons.Outlined.DownloadForOffline
                                    },
                                    contentDescription = stringResource(R.string.nav_download)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_download)) },
                            modifier = Modifier.testTag("nav_download")
                        )

                        NavigationBarItem(
                            selected = currentRoute == ROUTE_HISTORY,
                            onClick = { navigateToTab(ROUTE_HISTORY) },
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (activeDownloads.isNotEmpty()) {
                                            Badge { Text("${activeDownloads.size}") }
                                        } else if (completedCount > 0) {
                                            Badge(
                                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                            ) {
                                                Text("$completedCount")
                                            }
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (currentRoute == ROUTE_HISTORY) {
                                            Icons.Rounded.VideoLibrary
                                        } else {
                                            Icons.Outlined.VideoLibrary
                                        },
                                        contentDescription = stringResource(R.string.nav_history)
                                    )
                                }
                            },
                            label = { Text(stringResource(R.string.nav_history)) },
                            modifier = Modifier.testTag("nav_history")
                        )

                        NavigationBarItem(
                            selected = currentRoute == ROUTE_ABOUT,
                            onClick = { navigateToTab(ROUTE_ABOUT) },
                            icon = {
                                Icon(
                                    imageVector = if (currentRoute == ROUTE_ABOUT) {
                                        Icons.Rounded.Info
                                    } else {
                                        Icons.Outlined.Info
                                    },
                                    contentDescription = stringResource(R.string.nav_about)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_about)) },
                            modifier = Modifier.testTag("nav_about")
                        )
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (showTopLevelNav && useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxHeight()
                            .windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        NavigationRailItem(
                            selected = currentRoute == ROUTE_HOME,
                            onClick = { navigateToTab(ROUTE_HOME) },
                            icon = {
                                Icon(
                                    imageVector = if (currentRoute == ROUTE_HOME) {
                                        Icons.Rounded.DownloadForOffline
                                    } else {
                                        Icons.Outlined.DownloadForOffline
                                    },
                                    contentDescription = stringResource(R.string.nav_download)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_download)) },
                            modifier = Modifier.testTag("rail_download")
                        )
                        NavigationRailItem(
                            selected = currentRoute == ROUTE_HISTORY,
                            onClick = { navigateToTab(ROUTE_HISTORY) },
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (activeDownloads.isNotEmpty()) {
                                            Badge { Text("${activeDownloads.size}") }
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (currentRoute == ROUTE_HISTORY) {
                                            Icons.Rounded.VideoLibrary
                                        } else {
                                            Icons.Outlined.VideoLibrary
                                        },
                                        contentDescription = stringResource(R.string.nav_history)
                                    )
                                }
                            },
                            label = { Text(stringResource(R.string.nav_history)) },
                            modifier = Modifier.testTag("rail_history")
                        )
                        NavigationRailItem(
                            selected = currentRoute == ROUTE_ABOUT,
                            onClick = { navigateToTab(ROUTE_ABOUT) },
                            icon = {
                                Icon(
                                    imageVector = if (currentRoute == ROUTE_ABOUT) {
                                        Icons.Rounded.Info
                                    } else {
                                        Icons.Outlined.Info
                                    },
                                    contentDescription = stringResource(R.string.nav_about)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_about)) },
                            modifier = Modifier.testTag("rail_about")
                        )
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_HOME,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(ROUTE_HOME) {
                        HomeScreen(
                            urlInput = urlInput,
                            settings = settings,
                            activeDownloads = activeDownloads,
                            recentCompleted = recentCompleted,
                            showNotificationBanner = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !hasNotificationPermission,
                            onRequestNotificationPermission = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onUrlChange = viewModel::updateUrlInput,
                            onPasteEmptyClipboard = {
                                viewModel.emitSnackbar(context.getString(R.string.msg_clipboard_empty))
                            },
                            onQualitySelected = viewModel::setPreferredQuality,
                            onAutoSaveToggle = viewModel::setAutoSaveToGallery,
                            onStartDownload = startDownloadWithPermissionCheck,
                            onCancelDownload = viewModel::cancelDownload,
                            onPlayOffline = { media ->
                                navController.navigate(playerRoute(media.id))
                            },
                            onQuickShare = viewModel::shareMedia,
                            onSaveToGallery = viewModel::saveToGallery,
                            onExportLocal = launchExport,
                            onRetry = viewModel::retryDownload,
                            onDeleteRequest = { pendingDeleteMedia = it },
                            onNavigateToHistory = { navigateToTab(ROUTE_HISTORY) }
                        )
                    }

                    composable(ROUTE_HISTORY) {
                        HistoryScreen(
                            sections = historySections,
                            allMediaCount = completedCount,
                            totalOfflineBytes = totalOfflineBytes,
                            searchQuery = searchQuery,
                            selectedFilter = selectedFilter,
                            onSearchChange = viewModel::updateSearchQuery,
                            onFilterSelected = viewModel::selectFilter,
                            onCancelDownload = viewModel::cancelDownload,
                            onPlayOffline = { media ->
                                navController.navigate(playerRoute(media.id))
                            },
                            onQuickShare = viewModel::shareMedia,
                            onSaveToGallery = viewModel::saveToGallery,
                            onExportLocal = launchExport,
                            onRetry = viewModel::retryDownload,
                            onDeleteRequest = { pendingDeleteMedia = it },
                            onGoToDownload = { navigateToTab(ROUTE_HOME) }
                        )
                    }

                    composable(ROUTE_ABOUT) {
                        AboutScreen()
                    }

                    composable(
                        route = ROUTE_PLAYER,
                        arguments = listOf(navArgument("mediaId") { type = NavType.LongType })
                    ) { backStackEntry ->
                        val mediaId = backStackEntry.arguments?.getLong("mediaId") ?: -1L
                        val media by viewModel.observeMediaById(mediaId)
                            .collectAsStateWithLifecycle(initialValue = null)

                        OfflinePlayerScreen(
                            media = media,
                            onBack = { navController.popBackStack() },
                            onQuickShare = viewModel::shareMedia,
                            onSaveToGallery = viewModel::saveToGallery,
                            onExportLocal = launchExport
                        )
                    }
                }
            }
        }
    }

    pendingDeleteMedia?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteMedia = null },
            title = { Text(stringResource(R.string.delete_confirm_title)) },
            text = { Text(stringResource(R.string.delete_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteMedia(target)
                        pendingDeleteMedia = null
                    },
                    modifier = Modifier.testTag("confirm_delete_button")
                ) {
                    Text(
                        text = stringResource(R.string.confirm_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingDeleteMedia = null },
                    modifier = Modifier.testTag("cancel_delete_button")
                ) {
                    Text(stringResource(R.string.cancel_dialog))
                }
            }
        )
    }
}
