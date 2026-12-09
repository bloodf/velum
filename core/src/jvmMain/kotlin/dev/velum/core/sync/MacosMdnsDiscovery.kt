package dev.velum.core.sync

import java.io.File

/**
 * macOS mDNS service advertiser (`_velum-sync._tcp.`) using system `/usr/bin/dns-sd` (zero extra deps, #66).
 */
class MacosMdnsAdvertiser {
    private var process: Process? = null

    val isAvailable: Boolean
        get() = System.getProperty("os.name").orEmpty().contains("mac", ignoreCase = true) &&
            File("/usr/bin/dns-sd").canExecute()

    fun start(instanceName: String, port: Int): Boolean {
        if (!isAvailable || port <= 0) return false
        stop()
        val proc = runCatching {
            ProcessBuilder(
                "/usr/bin/dns-sd",
                "-R",
                instanceName.take(48),
                SERVICE_TYPE,
                "local.",
                port.toString(),
            ).redirectErrorStream(true).start()
        }.getOrNull() ?: return false
        process = proc
        return proc.isAlive
    }

    fun stop() {
        process?.let { p ->
            runCatching { p.destroy() }
            runCatching { p.destroyForcibly() }
        }
        process = null
    }

    companion object {
        const val SERVICE_TYPE = "_velum-sync._tcp"
    }
}
