package dev.velum.ble.wifi

import android.net.Network
import android.util.Log
import java.net.Socket

/**
 * Phone-side **WebSocket** server on **:8081** — Plaud APK parity (RFC-6455 binary WebSocket).
 *
 * Prefer [bindHost] = SoftAP link address from [AndroidWifiSoftApJoiner.softApHostAddress].
 * When a SoftAP [Network] is provided, [Network.bindSocket] is attempted on each accepted client
 * socket (socket-level only — never process-wide bind). On real Android that call is expected to
 * throw for an already connected socket, so it is best effort and failures go to [onBindFailure];
 * see docs/protocol/WIFI_FAST_PATH.md.
 *
 * Uses [Rfc6455WifiTransferServer] so trailing frames sent immediately before peer close/EOF are
 * always decoded and delivered before [WifiTransferServer.PEER_CLOSED_FRAME] (#357).
 */
class AndroidWifiTransferServer(
    softApNetwork: () -> Network? = { null },
    /** Called when binding an accepted socket to the SoftAP network fails (class only, never data). */
    onBindFailure: (Throwable) -> Unit = { Log.w(TAG, "SoftAP socket bind failed (${it::class.simpleName})") },
) : Rfc6455WifiTransferServer(
    defaultHost = null,
    onSocketAccepted = { socket -> bindClientToSoftAp(socket, softApNetwork(), onBindFailure) },
    onBindError = { ex -> Log.w(TAG, "Wi-Fi transfer listener failed to start (${ex::class.simpleName})") },
) {
    companion object {
        private const val TAG = "AndroidWifiServer"
        const val MAX_FRAME_BYTES: Int = Rfc6455WifiTransferServer.MAX_FRAME_BYTES
        const val BIND_FAILURE_CODE: String = Rfc6455WifiTransferServer.BIND_FAILURE_CODE

        private fun bindClientToSoftAp(
            socket: Socket,
            network: Network?,
            onBindFailure: (Throwable) -> Unit,
        ) {
            if (network == null) return
            // Report outside the try so a throwing callback is never invoked twice.
            val failure: Throwable? = try {
                network.bindSocket(socket)
                null
            } catch (t: Throwable) {
                t
            }
            if (failure != null) onBindFailure(failure)
        }
    }
}
