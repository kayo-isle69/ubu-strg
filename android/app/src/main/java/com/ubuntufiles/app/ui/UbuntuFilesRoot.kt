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
import com.ubuntufiles.app.ui.browser.BrowserScreen
import com.ubuntufiles.app.ui.browser.BrowserViewModel
import com.ubuntufiles.app.ui.editor.EditorScreen
import com.ubuntufiles.app.ui.editor.EditorViewModel
import com.ubuntufiles.app.ui.settings.SettingsScreen
import com.ubuntufiles.app.ui.theme.UbuntuFilesTheme

@Composable
fun UbuntuFilesRoot(
    settingsStore: SettingsStore,
    apiClient: BridgeApiClient,
) {
    val settings by settingsStore.settingsFlow.collectAsState(initial = AppSettings())
    val navController = rememberNavController()

    val browserViewModel: BrowserViewModel = viewModel {
        BrowserViewModel(settingsStore, apiClient)
    }

    // Automatically reconnect when the user returns to the app.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        browserViewModel.onAppResumed()
    }

    UbuntuFilesTheme(themeMode = settings.themeMode) {
        NavHost(navController = navController, startDestination = "browser") {
            composable("browser") {
                BrowserScreen(
                    viewModel = browserViewModel,
                    onOpenFile = { filePath ->
                        val encoded = Uri.encode(filePath)
                        navController.navigate("editor/$encoded")
                    },
                    onOpenSettings = { navController.navigate("settings") },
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
