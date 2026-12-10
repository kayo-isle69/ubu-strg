package com.ubuntufiles.app

import com.ubuntufiles.app.data.TermuxBridgeLauncher
import org.junit.Assert.assertTrue
import org.junit.Test

class TermuxBridgeLauncherTest {

    @Test
    fun buildsSafeProotStartCommand() {
        val cmd = TermuxBridgeLauncher.buildStartCommand(
            distro = "ubuntu",
            bridgeDir = "/root/ubu-strg/bridge",
            port = 8765,
        )
        assertTrue(cmd.contains("proot-distro login 'ubuntu'"))
        assertTrue(cmd.contains("/root/ubu-strg/bridge/scripts/start-bridge-proot.sh"))
        assertTrue(cmd.contains("--port 8765"))
    }
}
