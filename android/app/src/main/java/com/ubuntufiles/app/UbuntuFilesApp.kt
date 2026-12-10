package com.ubuntufiles.app

import android.app.Application
import com.ubuntufiles.app.data.BridgeApiClient
import com.ubuntufiles.app.data.SettingsStore
import com.ubuntufiles.app.data.phone.PhoneStorageRepository
import com.ubuntufiles.app.data.transfer.TransferManager

class UbuntuFilesApp : Application() {
    lateinit var settingsStore: SettingsStore
        private set

    lateinit var apiClient: BridgeApiClient
        private set

    lateinit var phoneStorageRepository: PhoneStorageRepository
        private set

    lateinit var transferManager: TransferManager
        private set

    override fun onCreate() {
        super.onCreate()
        settingsStore = SettingsStore(this)
        apiClient = BridgeApiClient { settingsStore.current() }
        phoneStorageRepository = PhoneStorageRepository(this)
        transferManager = TransferManager(apiClient, phoneStorageRepository)
    }
}
