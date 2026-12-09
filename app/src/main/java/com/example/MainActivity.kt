package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FolderShared
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.Security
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.screens.NetworkSharesScreen
import com.example.ui.screens.ShareServerScreen
import com.example.ui.screens.VaultSecurityScreen
import com.example.ui.theme.CardSurface
import com.example.ui.theme.DeepSlateSurface
import com.example.ui.theme.VenuShareTheme
import com.example.viewmodel.MainViewModel

private const val ROUTE_SERVER = "share_server"
private const val ROUTE_NETWORK = "network_shares"
private const val ROUTE_VAULT = "vault_security"

private data class NavDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val destinations = listOf(
    NavDestination(
        route = ROUTE_SERVER,
        labelRes = R.string.nav_share_server,
        selectedIcon = Icons.Rounded.FolderShared,
        unselectedIcon = Icons.Outlined.FolderShared,
        testTag = "nav_tab_server"
    ),
    NavDestination(
        route = ROUTE_NETWORK,
        labelRes = R.string.nav_smb_client,
        selectedIcon = Icons.Rounded.Dns,
        unselectedIcon = Icons.Outlined.Dns,
        testTag = "nav_tab_network"
    ),
    NavDestination(
        route = ROUTE_VAULT,
        labelRes = R.string.nav_security,
        selectedIcon = Icons.Rounded.Security,
        unselectedIcon = Icons.Outlined.Security,
        testTag = "nav_tab_vault"
    )
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VenuShareTheme {
                VenuShareApp()
            }
        }
    }
}

@Composable
fun VenuShareApp(
    viewModel: MainViewModel = viewModel()
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_SERVER

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val serverStatus by viewModel.serverStatus.collectAsStateWithLifecycle()
    val transferLogs by viewModel.transferLogs.collectAsStateWithLifecycle()
    val localPath by viewModel.localBrowserPath.collectAsStateWithLifecycle()
    val localItems by viewModel.localBrowserItems.collectAsStateWithLifecycle()
    val discoveredHosts by viewModel.discoveredHosts.collectAsStateWithLifecycle()
    val isScanningLan by viewModel.isScanningLan.collectAsStateWithLifecycle()
    val smbUiState by viewModel.smbUiState.collectAsStateWithLifecycle()
    val snackbarMsg by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(snackbarMsg) {
        if (snackbarMsg != null) {
            snackbarHostState.showSnackbar(snackbarMsg!!)
            viewModel.consumeSnackbar()
        }
    }

    val navigateTo: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(containerColor = DeepSlateSurface) {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            val label = stringResource(dest.labelRes)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(dest.testTag)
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
                if (useRail) {
                    NavigationRail(containerColor = CardSurface) {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            val label = stringResource(dest.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_SERVER,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(ROUTE_SERVER) {
                        ShareServerScreen(
                            settings = settings,
                            serverStatus = serverStatus,
                            browserPath = localPath,
                            browserItems = localItems,
                            onPickFolder = viewModel::addSharedFolder,
                            onSelectActiveFolder = viewModel::selectActiveFolder,
                            onRemoveFolder = viewModel::removeSharedFolder,
                            onToggleServer = viewModel::toggleServer,
                            onRegeneratePin = viewModel::regeneratePin,
                            onBrowsePath = viewModel::refreshLocalBrowser,
                            onUploadFiles = viewModel::importFilesToSharedFolder,
                            onCreateSubfolder = viewModel::createLocalSubfolder,
                            onDeleteLocalItem = viewModel::deleteLocalItem,
                            onShowMessage = viewModel::showMessage
                        )
                    }
                    composable(ROUTE_NETWORK) {
                        NetworkSharesScreen(
                            savedProfiles = settings.smbProfiles,
                            discoveredHosts = discoveredHosts,
                            isScanningLan = isScanningLan,
                            smbState = smbUiState,
                            hasActiveLocalFolder = settings.sharedFolders.isNotEmpty(),
                            onScanLan = viewModel::scanLanForSmb,
                            onSaveAndConnect = viewModel::saveAndConnectSmb,
                            onConnectProfile = viewModel::connectSmbProfile,
                            onDeleteProfile = viewModel::deleteSmbProfile,
                            onDisconnect = viewModel::disconnectSmb,
                            onBrowsePath = viewModel::browseSmbPath,
                            onCreateFolder = viewModel::createSmbFolder,
                            onDeleteItem = viewModel::deleteSmbItem,
                            onUploadUri = viewModel::uploadUriToSmb,
                            onDownloadToUri = viewModel::downloadSmbFileToUri,
                            onSyncToSharedFolder = viewModel::downloadSmbFileToActiveSharedFolder
                        )
                    }
                    composable(ROUTE_VAULT) {
                        VaultSecurityScreen(
                            settings = settings,
                            serverStatus = serverStatus,
                            transferLogs = transferLogs,
                            onToggleE2ee = viewModel::setE2eeEnabled,
                            onToggleAutoRotatePin = viewModel::setAutoRotatePin,
                            onRegeneratePin = viewModel::regeneratePin,
                            onSetCustomPin = viewModel::setCustomPin,
                            onSetServerPort = viewModel::setServerPort,
                            onClearLogs = viewModel::clearLogs
                        )
                    }
                }
            }
        }
    }
}
