package com.ubuntufiles.app

import android.app.Application
import com.ubuntufiles.app.data.BridgeApiClient
import com.ubuntufiles.app.data.SettingsStore

class UbuntuFilesApp : Application() {
    lateinit var settingsStore: SettingsStore
        private set

    lateinit var apiClient: BridgeApiClient
        private set

    override fun onCreate() {
        super.onCreate()
        settingsStore = SettingsStore(this)
        apiClient = BridgeApiClient { settingsStore.current() }
    }
}
