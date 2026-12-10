package com.ubuntufiles.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.ubuntufiles.app.ui.UbuntuFilesRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as UbuntuFilesApp
        setContent {
            UbuntuFilesRoot(
                settingsStore = app.settingsStore,
                apiClient = app.apiClient,
                phoneStorageRepository = app.phoneStorageRepository,
                transferManager = app.transferManager,
            )
        }
    }
}
