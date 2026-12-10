package com.ubuntufiles.app.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

sealed class TermuxLaunchResult {
    data object Launched : TermuxLaunchResult()
    data object TermuxNotInstalled : TermuxLaunchResult()
    data object PermissionRequired : TermuxLaunchResult()
    data class Failed(val reason: String) : TermuxLaunchResult()
}

object TermuxBridgeLauncher {
    const val TERMUX_PACKAGE = "com.termux"
    const val PERMISSION_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"
    private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
    private const val SERVICE_CLASS = "com.termux.app.RunCommandService"

    private const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    private const val EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION"

    fun isTermuxInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun hasRunCommandPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERMISSION_RUN_COMMAND) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Builds the shell snippet that acquires a Termux wake lock (if available)
     * and starts the supervised Ubuntu Files bridge inside proot-distro.
     */
    internal fun buildStartCommand(distro: String, bridgeDir: String, port: Int): String {
        val safeDistro = distro.trim().ifEmpty { "ubuntu" }.replace("'", "")
        val safeDir = bridgeDir.trim().ifEmpty { "/root/ubu-strg/bridge" }.replace("'", "")
        val safePort = port.coerceIn(1024, 65535)
        return "command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock; " +
            "nohup proot-distro login '$safeDistro' -- bash -lc " +
            "\"exec '$safeDir/scripts/start-bridge-proot.sh' --port $safePort\" " +
            ">/dev/null 2>&1 &"
    }

    /**
     * Fires Termux's official background RunCommandService to start Ubuntu and the bridge
     * without bringing the Termux UI to the foreground.
     */
    fun launchBridgeInBackground(
        context: Context,
        distro: String,
        bridgeDir: String,
        port: Int,
    ): TermuxLaunchResult {
        if (!isTermuxInstalled(context)) {
            return TermuxLaunchResult.TermuxNotInstalled
        }
        if (!hasRunCommandPermission(context)) {
            return TermuxLaunchResult.PermissionRequired
        }

        val cmd = buildStartCommand(distro, bridgeDir, port)
        val intent = Intent(ACTION_RUN_COMMAND).apply {
            component = ComponentName(TERMUX_PACKAGE, SERVICE_CLASS)
            putExtra(EXTRA_COMMAND_PATH, "/data/data/com.termux/files/usr/bin/bash")
            putExtra(EXTRA_ARGUMENTS, arrayOf("-lc", cmd))
            putExtra(EXTRA_WORKDIR, "/data/data/com.termux/files/home")
            putExtra(EXTRA_BACKGROUND, true)
            putExtra(EXTRA_SESSION_ACTION, "0")
        }

        return try {
            ContextCompat.startForegroundService(context, intent)
            TermuxLaunchResult.Launched
        } catch (e: SecurityException) {
            TermuxLaunchResult.Failed(
                "Permission denied by Termux. Ensure 'allow-external-apps=true' is set in ~/.termux/termux.properties and permission is granted."
            )
        } catch (e: Exception) {
            TermuxLaunchResult.Failed(
                e.message ?: "Failed to start Termux in background. Check Termux battery/background restrictions."
            )
        }
    }
}
