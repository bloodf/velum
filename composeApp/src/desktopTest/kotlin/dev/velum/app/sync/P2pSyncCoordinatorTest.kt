package dev.velum.app.sync

import dev.velum.core.data.DriverFactory
import dev.velum.core.data.createDatabase
import dev.velum.core.db.VelumDatabase
import dev.velum.core.security.InMemorySecureStore
import dev.velum.core.sync.SyncEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class P2pSyncCoordinatorTest {
    private fun newDb(): VelumDatabase = createDatabase(DriverFactory()).database

    @Test
    fun coordinator_pairsRenamesRevokesAndSyncsOverDesktopDaemon(): Unit = runBlocking {
        var now = 1_700_000_500_000L
        val dbDesktop = newDb()
        val dbMobile = newDb()
        val desktop = P2pSyncCoordinator(dbDesktop, InMemorySecureStore(), "Velum Desktop", nowMs = { now })
        val mobile = P2pSyncCoordinator(dbMobile, InMemorySecureStore(), "Velum Phone", nowMs = { now })

        val daemon = DesktopSyncDaemon(desktop, port = 0)
        daemon.start(this)
        // Wait briefly for server socket bind
        var tries = 0
        while (daemon.boundPort <= 0 && tries++ < 50) {
            kotlinx.coroutines.delay(20)
        }
        assertTrue(daemon.boundPort > 0)

        try {
            val ticketDesktop = desktop.generatePairingTicket(host = "127.0.0.1", port = daemon.boundPort)
            val ticketMobile = mobile.generatePairingTicket()
            val pairedDesktop = mobile.pairFromUri(ticketDesktop.toUri()).getOrThrow()
            desktop.pairFromUri(ticketMobile.toUri()).getOrThrow()

            mobile.renamePeer(pairedDesktop.peerId, "Studio Mac")
            assertEquals("Studio Mac", mobile.state.value.peers.first().displayName)

            desktop.engine().recordLocalMutation(
                SyncEngine.ENTITY_RECORDING,
                "rec-daemon-1",
                mapOf("title" to "Desktop Meeting", "summary_markdown" to "## Key Decisions"),
            )

            val res = mobile.syncWithPeer(pairedDesktop.peerId)
            assertTrue(res.isSuccess, "LAN sync should succeed: ${res.exceptionOrNull()}")
            assertTrue(mobile.state.value.status is P2pSyncStatus.Synced)
            assertEquals("Desktop Meeting", mobile.engine().loadRecord(SyncEngine.ENTITY_RECORDING, "rec-daemon-1")?.value("title"))

            // Revoke blocks subsequent sync
            desktop.revokePeer(mobile.state.value.localNodeId)
            val afterRevoke = mobile.syncWithPeer(pairedDesktop.peerId)
            assertTrue(afterRevoke.isFailure)
            assertTrue(mobile.state.value.status is P2pSyncStatus.Error)
        } finally {
            daemon.stop()
        }
        Unit
    }
}
