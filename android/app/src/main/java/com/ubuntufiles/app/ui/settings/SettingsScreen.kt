package com.ubuntufiles.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.ubuntufiles.app.data.AppSettings
import com.ubuntufiles.app.data.BridgeApiClient
import com.ubuntufiles.app.data.SettingsStore
import com.ubuntufiles.app.data.ThemeMode
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settingsStore: SettingsStore,
    api: BridgeApiClient,
    onBack: () -> Unit,
) {
    val settings by settingsStore.settingsFlow.collectAsState(initial = AppSettings())
    val scope = rememberCoroutineScope()

    var host by remember(settings.host) { mutableStateOf(settings.host) }
    var portText by remember(settings.port) { mutableStateOf(settings.port.toString()) }
    var token by remember(settings.token) { mutableStateOf(settings.token) }
    var distro by remember(settings.termuxDistro) { mutableStateOf(settings.termuxDistro) }
    var bridgeDir by remember(settings.termuxBridgeDir) { mutableStateOf(settings.termuxBridgeDir) }
    var showToken by remember { mutableStateOf(false) }

    var testing by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    val parsedPort = portText.toIntOrNull()
    val hostValid = host.trim().lowercase() in setOf("127.0.0.1", "localhost", "::1", "[::1]")
    val portValid = parsedPort != null && parsedPort in 1024..65535

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "Bridge Connection",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            OutlinedTextField(
                value = host,
                onValueChange = { host = it },
                label = { Text("Bridge Host (loopback only)") },
                singleLine = true,
                isError = !hostValid,
                supportingText = if (!hostValid) {
                    { Text("Must be 127.0.0.1, localhost, or ::1") }
                } else null,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = portText,
                onValueChange = { portText = it.filter(Char::isDigit) },
                label = { Text("Bridge Port") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = !portValid,
                supportingText = if (!portValid) {
                    { Text("Port must be between 1024 and 65535") }
                } else null,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("Access Token") },
                singleLine = true,
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showToken = !showToken }) {
                        Icon(
                            if (showToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Toggle token visibility",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    enabled = hostValid && portValid && token.isNotBlank(),
                    onClick = {
                        scope.launch {
                            settingsStore.updateConnection(host, parsedPort!!, token)
                            statusIsError = false
                            statusMessage = "Connection settings saved."
                        }
                    },
                ) {
                    Text("Save")
                }

                OutlinedButton(
                    enabled = hostValid && portValid && token.isNotBlank() && !testing,
                    onClick = {
                        scope.launch {
                            testing = true
                            statusMessage = null
                            try {
                                val probe = settings.copy(
                                    host = host.trim(),
                                    port = parsedPort!!,
                                    token = token.trim(),
                                )
                                val info = api.info(overrideSettings = probe)
                                settingsStore.updateConnection(host, parsedPort, token)
                                statusIsError = false
                                statusMessage = "Connected! ${info.os ?: "Ubuntu"} (mode: ${info.mode}, bridge ${info.version})"
                            } catch (e: Exception) {
                                statusIsError = true
                                statusMessage = e.message ?: "Connection failed"
                            } finally {
                                testing = false
                            }
                        }
                    },
                ) {
                    if (testing) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Save & Test")
                    }
                }
            }

            statusMessage?.let { msg ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (statusIsError) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = msg,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("How to get your token", style = MaterialTheme.typography.labelLarge)
                    Text(
                        "Run inside Ubuntu (proot-distro):",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "python3 -m ubuntu_files_bridge show-token",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            HorizontalDivider()

            Text(
                "Termux Background Auto-Start",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            OutlinedTextField(
                value = distro,
                onValueChange = { distro = it },
                label = { Text("proot-distro name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = bridgeDir,
                onValueChange = { bridgeDir = it },
                label = { Text("Bridge directory inside Ubuntu") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                onClick = {
                    scope.launch {
                        settingsStore.updateTermuxLauncher(distro, bridgeDir)
                        statusIsError = false
                        statusMessage = "Termux auto-start settings saved."
                    }
                },
            ) {
                Text("Save Auto-Start Settings")
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("One-time Termux requirement", style = MaterialTheme.typography.labelLarge)
                    Text(
                        "Add allow-external-apps=true to ~/.termux/termux.properties in Termux, then run termux-reload-settings.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            HorizontalDivider()

            Text(
                "Appearance",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            ThemeMode.entries.forEach { mode ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    RadioButton(
                        selected = settings.themeMode == mode,
                        onClick = { scope.launch { settingsStore.updateThemeMode(mode) } },
                    )
                    Text(
                        text = when (mode) {
                            ThemeMode.SYSTEM -> "Follow system theme"
                            ThemeMode.LIGHT -> "Light theme"
                            ThemeMode.DARK -> "Dark theme"
                        },
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}
