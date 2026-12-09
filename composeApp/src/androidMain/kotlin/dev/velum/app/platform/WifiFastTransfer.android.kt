package dev.velum.app.platform

import dev.velum.ble.wifi.AndroidWifiSoftApJoiner
import dev.velum.ble.wifi.AndroidWifiTransferServer
import dev.velum.ble.wifi.WifiFastTransferSession
import dev.velum.ble.wifi.WifiFrameCipher

actual fun createWifiFastTransferFactory(): WifiFastTransferFactory = object : WifiFastTransferFactory {
    override val isSupported: Boolean
        get() = ShareTextHolder.context != null

    override fun create(frameCipher: WifiFrameCipher): WifiFastTransferHandle {
        val context = requireNotNull(ShareTextHolder.context) {
            "Android application context not initialized for SoftAP Wi-Fi transfer"
        }
        val joiner = AndroidWifiSoftApJoiner(context)
        val server = AndroidWifiTransferServer(softApNetwork = { joiner.boundNetwork() })
        val session = WifiFastTransferSession(
            softAp = joiner,
            server = server,
            frameCipher = frameCipher,
        )
        return object : WifiFastTransferHandle {
            override val session: WifiFastTransferSession = session
            override fun bindHost(): String? = joiner.softApHostAddress()
        }
    }
}
