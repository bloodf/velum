package dev.velum.ble.wifi

/**
 * Phone-side WebSocket server on :8081 — Plaud APK parity (RFC-6455 binary WebSocket).
 *
 * Uses [Rfc6455WifiTransferServer] so every frame received before a peer close or EOF is
 * decoded and delivered in order before [WifiTransferServer.PEER_CLOSED_FRAME] (#357).
 */
class JavaWebsocketTransferServer : Rfc6455WifiTransferServer(defaultHost = "127.0.0.1") {
    companion object {
        const val MAX_FRAME_BYTES: Int = Rfc6455WifiTransferServer.MAX_FRAME_BYTES
        const val BIND_FAILURE_CODE: String = Rfc6455WifiTransferServer.BIND_FAILURE_CODE
    }
}
