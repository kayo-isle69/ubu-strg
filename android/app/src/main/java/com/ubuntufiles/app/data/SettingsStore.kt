package com.ubuntufiles.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "ubuntu_files_settings"
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class SortField(val apiValue: String, val label: String) {
    NAME("name", "Name"),
    SIZE("size", "Size"),
    MTIME("mtime", "Modified"),
    TYPE("type", "Type");

    companion object {
        fun fromApi(value: String?): SortField =
            entries.firstOrNull { it.apiValue == value } ?: NAME
    }
}

enum class SortOrder(val apiValue: String, val label: String) {
    ASC("asc", "Ascending"),
    DESC("desc", "Descending");

    companion object {
        fun fromApi(value: String?): SortOrder =
            entries.firstOrNull { it.apiValue == value } ?: ASC
    }
}

data class AppSettings(
    val host: String = "127.0.0.1",
    val port: Int = 8765,
    val token: String = "",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val showHidden: Boolean = true,
    val sortField: SortField = SortField.NAME,
    val sortOrder: SortOrder = SortOrder.ASC,
    val dirsFirst: Boolean = true,
    val editorWordWrap: Boolean = false,
    val editorFontSizeSp: Int = 13,
    val termuxDistro: String = "ubuntu",
    val termuxBridgeDir: String = "/root/ubu-strg/bridge",
) {
    val baseUrl: String
        get() {
            val cleanHost = host.trim().ifEmpty { "127.0.0.1" }
            val formattedHost = if (cleanHost.contains(":") && !cleanHost.startsWith("[")) {
                "[$cleanHost]"
            } else {
                cleanHost
            }
            return "http://$formattedHost:$port"
        }

    val isConfigured: Boolean
        get() = token.isNotBlank() && port in 1024..65535
}

class SettingsStore(private val context: Context) {

    private object Keys {
        val HOST = stringPreferencesKey("bridge_host")
        val PORT = intPreferencesKey("bridge_port")
        val TOKEN = stringPreferencesKey("bridge_token")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val SHOW_HIDDEN = booleanPreferencesKey("show_hidden")
        val SORT_FIELD = stringPreferencesKey("sort_field")
        val SORT_ORDER = stringPreferencesKey("sort_order")
        val DIRS_FIRST = booleanPreferencesKey("dirs_first")
        val EDITOR_WORD_WRAP = booleanPreferencesKey("editor_word_wrap")
        val EDITOR_FONT_SIZE = intPreferencesKey("editor_font_size")
        val TERMUX_DISTRO = stringPreferencesKey("termux_distro")
        val TERMUX_BRIDGE_DIR = stringPreferencesKey("termux_bridge_dir")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            host = prefs[Keys.HOST] ?: "127.0.0.1",
            port = prefs[Keys.PORT] ?: 8765,
            token = prefs[Keys.TOKEN] ?: "",
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM),
            showHidden = prefs[Keys.SHOW_HIDDEN] ?: true,
            sortField = SortField.fromApi(prefs[Keys.SORT_FIELD]),
            sortOrder = SortOrder.fromApi(prefs[Keys.SORT_ORDER]),
            dirsFirst = prefs[Keys.DIRS_FIRST] ?: true,
            editorWordWrap = prefs[Keys.EDITOR_WORD_WRAP] ?: false,
            editorFontSizeSp = prefs[Keys.EDITOR_FONT_SIZE] ?: 13,
            termuxDistro = prefs[Keys.TERMUX_DISTRO] ?: "ubuntu",
            termuxBridgeDir = prefs[Keys.TERMUX_BRIDGE_DIR] ?: "/root/ubu-strg/bridge",
        )
    }

    suspend fun current(): AppSettings = settingsFlow.first()

    suspend fun updateConnection(host: String, port: Int, token: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.HOST] = host.trim().ifEmpty { "127.0.0.1" }
            prefs[Keys.PORT] = port.coerceIn(1024, 65535)
            prefs[Keys.TOKEN] = token.trim()
        }
    }

    suspend fun updateThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun updateShowHidden(show: Boolean) {
        context.settingsDataStore.edit { it[Keys.SHOW_HIDDEN] = show }
    }

    suspend fun updateSort(field: SortField, order: SortOrder, dirsFirst: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SORT_FIELD] = field.apiValue
            prefs[Keys.SORT_ORDER] = order.apiValue
            prefs[Keys.DIRS_FIRST] = dirsFirst
        }
    }

    suspend fun updateEditorPrefs(wordWrap: Boolean, fontSizeSp: Int) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.EDITOR_WORD_WRAP] = wordWrap
            prefs[Keys.EDITOR_FONT_SIZE] = fontSizeSp.coerceIn(10, 24)
        }
    }

    suspend fun updateTermuxLauncher(distro: String, bridgeDir: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.TERMUX_DISTRO] = distro.trim().ifEmpty { "ubuntu" }
            prefs[Keys.TERMUX_BRIDGE_DIR] = bridgeDir.trim().ifEmpty { "/root/ubu-strg/bridge" }
        }
    }
}
