package dev.velum.app.platform

import dev.velum.ai.local.LocalModelKind
import dev.velum.ai.local.LocalModelSpec

data class DeviceCapacity(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val freeStorageBytes: Long,
) {
    val totalRamGb: Double get() = totalRamBytes / (1024.0 * 1024.0 * 1024.0)
    val freeStorageGb: Double get() = freeStorageBytes / (1024.0 * 1024.0 * 1024.0)
}

expect fun readDeviceCapacity(): DeviceCapacity

data class LlmHardwareSpec(
    val minRamGb: Int,
    val contextLabel: String,
    val license: String,
)

/**
 * Hardware-fit recommendation policy for Velum's on-device `.litertlm` LLMs (modeled on Vezuna's ModelFitPolicy).
 * Picks the highest-capability local LLM that fits the device's total RAM and 2.2x free storage headroom.
 */
object LocalLlmFitPolicy {
    private val specs: Map<String, LlmHardwareSpec> = mapOf(
        "gemma-4-e4b-gpu" to LlmHardwareSpec(minRamGb = 10, contextLabel = "4K ctx", license = "Apache-2.0"),
        "gemma-4-e4b" to LlmHardwareSpec(minRamGb = 10, contextLabel = "4K ctx", license = "Apache-2.0"),
        "phi-4-mini-instruct" to LlmHardwareSpec(minRamGb = 6, contextLabel = "4K ctx", license = "MIT"),
        "qwen3-4b" to LlmHardwareSpec(minRamGb = 6, contextLabel = "4K ctx", license = "Apache-2.0"),
        "gemma-4-e2b-gpu" to LlmHardwareSpec(minRamGb = 6, contextLabel = "4K ctx", license = "Apache-2.0"),
        "gemma-4-e2b" to LlmHardwareSpec(minRamGb = 6, contextLabel = "4K ctx", license = "Apache-2.0"),
        "deepseek-r1-qwen-1.5b" to LlmHardwareSpec(minRamGb = 4, contextLabel = "4K ctx", license = "MIT"),
        "qwen3-1.7b" to LlmHardwareSpec(minRamGb = 4, contextLabel = "4K ctx", license = "Apache-2.0"),
        "qwen2.5-1.5b-instruct" to LlmHardwareSpec(minRamGb = 4, contextLabel = "4K ctx", license = "Apache-2.0"),
    )

    fun specFor(modelId: String): LlmHardwareSpec? = specs[modelId]

    fun requiredFreeBytes(approxBytes: Long, alreadyInstalled: Boolean): Long =
        if (alreadyInstalled) (approxBytes * 1.2).toLong() else (approxBytes * 2.2).toLong()

    fun fits(spec: LocalModelSpec, capacity: DeviceCapacity, alreadyInstalled: Boolean = false): Boolean {
        val hw = specs[spec.id] ?: return true
        val ramOk = capacity.totalRamBytes <= 0L || capacity.totalRamGb >= hw.minRamGb - 0.5
        val storageOk = capacity.freeStorageBytes <= 0L ||
            capacity.freeStorageBytes >= requiredFreeBytes(spec.approxBytes, alreadyInstalled)
        return ramOk && storageOk
    }

    fun recommendedLlmId(models: List<LocalModelSpec>, capacity: DeviceCapacity): String? {
        val llms = models.filter { it.kind == LocalModelKind.Llm }
        if (llms.isEmpty()) return null
        val fitting = llms.filter { fits(it, capacity, alreadyInstalled = false) }
        if (fitting.isEmpty()) return null
        return fitting.maxWithOrNull(
            compareBy<LocalModelSpec>(
                { specs[it.id]?.minRamGb ?: 0 },
                { if (it.id.endsWith("-gpu")) 1 else 0 },
                { it.approxBytes },
            ),
        )?.id
    }
}
