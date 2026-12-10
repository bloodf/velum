package dev.velum.app.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.velum.core.sync.PairedPeerStore
import dev.velum.core.sync.SyncEngine
import dev.velum.core.sync.SyncMergeReport
import dev.velum.core.sync.TcpSyncClient
import java.util.concurrent.TimeUnit

actual fun isLanP2pSyncSupported(): Boolean = true

internal actual suspend fun syncPeerOverLan(
    host: String,
    port: Int,
    peerStore: PairedPeerStore,
    engine: SyncEngine,
    expectedPeerPublicKey: ByteArray?,
    displayName: String,
): SyncMergeReport = TcpSyncClient.syncWith(
    host = host,
    port = port,
    peerStore = peerStore,
    engine = engine,
    expectedPeerPublicKey = expectedPeerPublicKey,
    displayName = displayName,
)

/**
 * Android NSD (mDNS) discovery wrapper for `_velum-sync._tcp.` (#66).
 */
class AndroidNsdDiscovery(context: Context) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var listener: NsdManager.DiscoveryListener? = null

    fun startDiscovery(onServiceFound: (serviceName: String, host: String, port: Int) -> Unit) {
        val mgr = nsd ?: return
        stopDiscovery()
        val dl = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { stopDiscovery() }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                mgr.resolveService(
                    service,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val host = serviceInfo.host?.hostAddress ?: return
                            if (serviceInfo.port > 0) {
                                onServiceFound(serviceInfo.serviceName, host, serviceInfo.port)
                            }
                        }
                    },
                )
            }
        }
        listener = dl
        runCatching { mgr.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, dl) }
    }

    fun stopDiscovery() {
        val mgr = nsd ?: return
        val dl = listener ?: return
        listener = null
        runCatching { mgr.stopServiceDiscovery(dl) }
    }

    companion object {
        const val SERVICE_TYPE = "_velum-sync._tcp."
    }
}

/**
 * Opportunistic Android WorkManager background P2P sync (#70).
 * Constrained to unmetered Wi-Fi + battery-not-low, and only scheduled when at least one active paired peer exists.
 */
object P2pSyncScheduler {
    private const val WORK_NAME = "velum_p2p_sync"

    fun updateSchedule(context: Context, hasActivePeers: Boolean) {
        val wm = WorkManager.getInstance(context.applicationContext)
        if (!hasActivePeers) {
            wm.cancelUniqueWork(WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<P2pSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

class P2pSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        // Respects Android 14+ background limits: exits immediately if no coordinator/paired peer is reachable.
        val coordinator = P2pSyncWorkerBridge.coordinatorProvider?.invoke() ?: return Result.success()
        val peers = coordinator.peerStore.activePeers().filter { !it.lastAddress.isNullOrBlank() }
        if (peers.isEmpty()) return Result.success()
        for (peer in peers) {
            coordinator.syncWithPeer(peer.peerId)
        }
        return Result.success()
    }
}

object P2pSyncWorkerBridge {
    @Volatile
    var coordinatorProvider: (() -> P2pSyncCoordinator?)? = null
}
