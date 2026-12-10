package dev.velum.app.platform

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs

actual fun readDeviceCapacity(): DeviceCapacity {
    val context = ShareTextHolder.context ?: return DeviceCapacity(0L, 0L, 0L)
    val memInfo = ActivityManager.MemoryInfo()
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    am?.getMemoryInfo(memInfo)
    val freeStorage = runCatching {
        val stat = StatFs(context.noBackupFilesDir.absolutePath)
        stat.availableBytes
    }.getOrDefault(0L)
    return DeviceCapacity(
        totalRamBytes = memInfo.totalMem,
        availableRamBytes = memInfo.availMem,
        freeStorageBytes = freeStorage,
    )
}
