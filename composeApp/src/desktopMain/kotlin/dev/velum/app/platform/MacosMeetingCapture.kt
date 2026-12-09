package dev.velum.app.platform

import dev.velum.core.security.MacosHelperLocator
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class MacosPermissionsState(
    val micStatus: String,
    val screenAudioGranted: Boolean,
    val calendarStatus: String,
)

data class MacosAudioInputDevice(
    val id: String,
    val name: String,
    val isDefault: Boolean,
)

data class MacosMeetingStatus(
    val active: Boolean,
    val micActive: Boolean,
    val appName: String,
)

/**
 * macOS native bridge around `velum-macos-helper` for ScreenCaptureKit system audio + mic
 * dual-channel capture, TCC permissions, CoreAudio device enumeration, and meeting detection (#30, #32, #33).
 */
object MacosNativeBridge {
    private val json = Json { ignoreUnknownKeys = true }

    val isAvailable: Boolean
        get() = MacosHelperLocator.helperBinaryOrNull() != null

    fun queryPermissions(requestMic: Boolean = false, requestScreen: Boolean = false, openSettings: Boolean = false): MacosPermissionsState? {
        val args = mutableListOf("permissions")
        if (requestMic) args += "--request-mic"
        if (requestScreen) args += "--request-screen"
        if (openSettings) args += "--open-settings"
        val res = MacosHelperLocator.run(args) ?: return null
        if (res.exitCode != 0) return null
        return runCatching {
            val obj = json.parseToJsonElement(res.stdout.decodeToString().trim()).jsonObject
            MacosPermissionsState(
                micStatus = obj["mic"]?.jsonPrimitive?.content ?: "unknown",
                screenAudioGranted = obj["screenAudio"]?.jsonPrimitive?.booleanOrNull == true,
                calendarStatus = obj["calendar"]?.jsonPrimitive?.content ?: "unknown",
            )
        }.getOrNull()
    }

    fun listInputDevices(): List<MacosAudioInputDevice> {
        val res = MacosHelperLocator.run(listOf("audio-devices")) ?: return emptyList()
        if (res.exitCode != 0) return emptyList()
        return runCatching {
            json.parseToJsonElement(res.stdout.decodeToString().trim()).jsonArray.mapNotNull { el ->
                val obj = el.jsonObject
                val id = obj["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val name = obj["name"]?.jsonPrimitive?.content ?: id
                val isDef = obj["isDefault"]?.jsonPrimitive?.booleanOrNull == true
                MacosAudioInputDevice(id = id, name = name, isDefault = isDef)
            }
        }.getOrDefault(emptyList())
    }

    fun detectActiveMeeting(): MacosMeetingStatus? {
        val res = MacosHelperLocator.run(listOf("detect-meeting")) ?: return null
        if (res.exitCode != 0) return null
        return runCatching {
            val obj = json.parseToJsonElement(res.stdout.decodeToString().trim()).jsonObject
            MacosMeetingStatus(
                active = obj["active"]?.jsonPrimitive?.booleanOrNull == true,
                micActive = obj["micActive"]?.jsonPrimitive?.booleanOrNull == true,
                appName = obj["app"]?.jsonPrimitive?.content.orEmpty(),
            )
        }.getOrNull()
    }

    /**
     * Launches dual-channel ScreenCaptureKit + microphone capture writing a 2-channel 16 kHz PCM16 WAV
     * (L = Mic / You, R = System Audio / Remote).
     */
    fun startDualChannelCapture(outputWavPath: String, micOnly: Boolean = false): MacosCaptureProcess? {
        val bin = MacosHelperLocator.helperBinaryOrNull() ?: return null
        val args = mutableListOf(bin.absolutePath, "capture", "--output", outputWavPath)
        if (micOnly) args += "--mic-only"
        val process = runCatching {
            ProcessBuilder(args).redirectErrorStream(false).start()
        }.getOrNull() ?: return null
        val reader = BufferedReader(InputStreamReader(process.inputStream))
        val writer = BufferedWriter(OutputStreamWriter(process.outputStream))
        val firstLine = runCatching { reader.readLine() }.getOrNull().orEmpty()
        val parsed = runCatching { json.parseToJsonElement(firstLine).jsonObject }.getOrNull()
        val event = parsed?.get("event")?.jsonPrimitive?.content
        if (event != "started") {
            val perm = parsed?.get("permissionRequired")?.jsonPrimitive?.booleanOrNull == true
            val msg = parsed?.get("message")?.jsonPrimitive?.content ?: "macOS capture failed to start"
            process.destroyForcibly()
            return MacosCaptureProcess(
                process = null,
                writer = null,
                outputWavPath = outputWavPath,
                errorMessage = msg,
                permissionRequired = perm,
            )
        }
        return MacosCaptureProcess(
            process = process,
            writer = writer,
            outputWavPath = outputWavPath,
            errorMessage = null,
            permissionRequired = false,
        )
    }
}

class MacosCaptureProcess internal constructor(
    private val process: Process?,
    private val writer: BufferedWriter?,
    val outputWavPath: String,
    val errorMessage: String?,
    val permissionRequired: Boolean,
) {
    val isStarted: Boolean get() = process != null && errorMessage == null

    fun pause() {
        runCatching {
            writer?.write("pause\n")
            writer?.flush()
        }
    }

    fun resume() {
        runCatching {
            writer?.write("resume\n")
            writer?.flush()
        }
    }

    fun stopAndWait(timeoutSeconds: Long = 5L): File? {
        val p = process ?: return null
        runCatching {
            writer?.write("stop\n")
            writer?.flush()
            writer?.close()
        }
        if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            p.destroyForcibly()
        }
        val f = File(outputWavPath)
        return f.takeIf { it.isFile && it.length() > 44L }
    }
}
