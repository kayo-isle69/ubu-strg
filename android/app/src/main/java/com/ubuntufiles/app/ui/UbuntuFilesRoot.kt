package com.ubuntufiles.app.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ubuntufiles.app.data.AppSettings
import com.ubuntufiles.app.data.BridgeApiClient
import com.ubuntufiles.app.data.SettingsStore
import com.ubuntufiles.app.data.phone.PhoneStorageRepository
import com.ubuntufiles.app.data.transfer.TransferManager
import com.ubuntufiles.app.ui.browser.BrowserViewModel
import com.ubuntufiles.app.ui.browser.DualStorageScreen
import com.ubuntufiles.app.ui.browser.PhoneBrowserViewModel
import com.ubuntufiles.app.ui.editor.EditorScreen
import com.ubuntufiles.app.ui.editor.EditorViewModel
import com.ubuntufiles.app.ui.settings.SettingsScreen
import com.ubuntufiles.app.ui.theme.UbuntuFilesTheme
import com.ubuntufiles.app.ui.transfers.TransferManagerScreen

@Composable
fun UbuntuFilesRoot(
    settingsStore: SettingsStore,
    apiClient: BridgeApiClient,
    phoneStorageRepository: PhoneStorageRepository,
    transferManager: TransferManager,
) {
    val settings by settingsStore.settingsFlow.collectAsState(initial = AppSettings())
    val navController = rememberNavController()

    val browserViewModel: BrowserViewModel = viewModel {
        BrowserViewModel(settingsStore, apiClient, transferManager)
    }

    val phoneBrowserViewModel: PhoneBrowserViewModel = viewModel {
        PhoneBrowserViewModel(settingsStore, phoneStorageRepository, transferManager)
    }

    // Automatically reconnect Ubuntu bridge and refresh Phone permissions when the user returns.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        browserViewModel.onAppResumed()
        phoneBrowserViewModel.refreshAccessAndRoots()
    }

    UbuntuFilesTheme(themeMode = settings.themeMode) {
        NavHost(navController = navController, startDestination = "browser") {
            composable("browser") {
                DualStorageScreen(
                    ubuntuViewModel = browserViewModel,
                    phoneViewModel = phoneBrowserViewModel,
                    phoneRepo = phoneStorageRepository,
                    transferManager = transferManager,
                    onOpenUbuntuFile = { filePath ->
                        val encoded = Uri.encode(filePath)
                        navController.navigate("editor/$encoded")
                    },
                    onOpenTransfers = { navController.navigate("transfers") },
                    onOpenSettings = { navController.navigate("settings") },
                )
            }

            composable("transfers") {
                TransferManagerScreen(
                    transferManager = transferManager,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(
                route = "editor/{path}",
                arguments = listOf(navArgument("path") { type = NavType.StringType }),
            ) { backStackEntry ->
                val encoded = backStackEntry.arguments?.getString("path").orEmpty()
                val filePath = Uri.decode(encoded)
                val editorViewModel: EditorViewModel = viewModel(
                    key = "editor:$filePath",
                ) {
                    EditorViewModel(filePath, apiClient, settingsStore)
                }
                EditorScreen(
                    viewModel = editorViewModel,
                    themeMode = settings.themeMode,
                    onBack = { navController.popBackStack() },
                )
            }

            composable("settings") {
                SettingsScreen(
                    settingsStore = settingsStore,
                    api = apiClient,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}
