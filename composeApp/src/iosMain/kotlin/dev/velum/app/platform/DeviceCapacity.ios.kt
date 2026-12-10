package dev.velum.app.platform

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSNumber
import platform.Foundation.NSProcessInfo

@OptIn(ExperimentalForeignApi::class)
actual fun readDeviceCapacity(): DeviceCapacity {
    val totalRam = NSProcessInfo.processInfo.physicalMemory.toLong()
    val freeStorage = runCatching {
        val attrs = NSFileManager.defaultManager.attributesOfFileSystemForPath(NSHomeDirectory(), null)
        (attrs?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: 0L
    }.getOrDefault(0L)
    return DeviceCapacity(
        totalRamBytes = totalRam,
        availableRamBytes = totalRam / 2L,
        freeStorageBytes = freeStorage,
    )
}
