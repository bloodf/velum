package dev.velum.app.platform

import java.io.File
import java.lang.management.ManagementFactory

actual fun readDeviceCapacity(): DeviceCapacity {
    val totalRam = runCatching {
        val bean = ManagementFactory.getOperatingSystemMXBean()
        val m = bean.javaClass.getMethod("getTotalMemorySize")
        m.isAccessible = true
        (m.invoke(bean) as? Long) ?: 0L
    }.getOrElse { Runtime.getRuntime().maxMemory() }
    val freeRam = runCatching {
        val bean = ManagementFactory.getOperatingSystemMXBean()
        val m = bean.javaClass.getMethod("getFreeMemorySize")
        m.isAccessible = true
        (m.invoke(bean) as? Long) ?: 0L
    }.getOrElse { Runtime.getRuntime().freeMemory() }
    val freeStorage = runCatching {
        File(System.getProperty("user.home")).usableSpace
    }.getOrDefault(0L)
    return DeviceCapacity(
        totalRamBytes = totalRam,
        availableRamBytes = freeRam,
        freeStorageBytes = freeStorage,
    )
}
