package dev.velum.app

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import dev.velum.ai.pipeline.STALE_PCM_SPILL_AGE_MS
import dev.velum.ai.pipeline.sweepOrphanPcmSpill
import dev.velum.app.di.AppContainer
import dev.velum.app.platform.MacosMeetingDetector
import dev.velum.app.platform.MacosNativeBridge
import dev.velum.app.resources.Res
import dev.velum.app.resources.velum_window_icon
import dev.velum.core.data.DriverFactory
import dev.velum.core.integrations.IntegrationConfig
import dev.velum.core.security.DesktopSecureStore
import org.jetbrains.compose.resources.painterResource

fun main() = application {
    val container = remember {
        AppContainer(
            secureStore = DesktopSecureStore(),
            driverFactory = DriverFactory(),
            integrationConfig = IntegrationConfig.fromEnv { key -> System.getenv(key) },
        )
    }
    val meetingDetector = remember { MacosMeetingDetector() }
    val syncDaemon = remember(container) { dev.velum.app.sync.DesktopSyncDaemon(container.p2pSync) }
    LaunchedEffect(container) {
        // Jobs live in this process: requeue stranded rows and sweep stale spilled PCM dirs on startup.
        container.runDetached {
            sweepOrphanPcmSpill(System.currentTimeMillis() - STALE_PCM_SPILL_AGE_MS)
            container.requeueStrandedRecordings()
        }
        // Only expose LAN TCP + mDNS when the user has at least one active paired peer (#66).
        if (container.p2pSync.peerStore.activePeers().isNotEmpty()) {
            syncDaemon.start(this)
        }
        if (MacosNativeBridge.isAvailable) {
            meetingDetector.start(this)
        }
    }

    var windowVisible by remember { mutableStateOf(true) }
    val windowState = rememberWindowState(width = 1440.dp, height = 900.dp)
    val icon = painterResource(Res.drawable.velum_window_icon)
    val trayState = rememberTrayState()

    Tray(
        state = trayState,
        icon = icon,
        tooltip = "Velum",
        menu = {
            Item(if (windowVisible) "Hide Velum" else "Show Velum") {
                windowVisible = !windowVisible
            }
            if (MacosNativeBridge.isAvailable) {
                Item("Open Screen & Audio Permissions") {
                    MacosNativeBridge.queryPermissions(openSettings = true)
                }
            }
            Separator()
            Item("Quit Velum") {
                meetingDetector.stop()
                syncDaemon.stop()
                exitApplication()
            }
        },
    )

    if (windowVisible) {
        Window(
            onCloseRequest = {
                meetingDetector.stop()
                exitApplication()
            },
            title = "Velum",
            // Wide default so the adaptive list-detail library layout engages.
            state = windowState,
            icon = icon,
        ) {
            App(container)
        }
    }
}
