package dev.velum.app.platform

import dev.velum.ble.wifi.WifiFastTransferSession
import dev.velum.ble.wifi.WifiFrameCipher
import dev.velum.ble.wifi.WifiTransferServer

interface WifiFastTransferHandle {
    val session: WifiFastTransferSession
    val port: Int get() = WifiTransferServer.DEFAULT_PORT
    fun bindHost(): String? = null
}

interface WifiFastTransferFactory {
    val isSupported: Boolean
    fun create(frameCipher: WifiFrameCipher): WifiFastTransferHandle
}

object UnsupportedWifiFastTransferFactory : WifiFastTransferFactory {
    override val isSupported: Boolean = false
    override fun create(frameCipher: WifiFrameCipher): WifiFastTransferHandle =
        error("Wi-Fi SoftAP fast transfer is not supported on this platform")
}

expect fun createWifiFastTransferFactory(): WifiFastTransferFactory
