package dev.velum.core.security

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

/**
 * Locates or extracts the bundled `velum-macos-helper` binary on macOS.
 * Never logs secret payloads; callers pass secrets only over stdin/stdout.
 */
object MacosHelperLocator {
    @Volatile
    private var cachedBinary: File? = null

    fun isMacOs(): Boolean =
        System.getProperty("os.name").orEmpty().contains("mac", ignoreCase = true)

    fun helperBinaryOrNull(): File? {
        if (!isMacOs()) return null
        cachedBinary?.takeIf { it.isFile && it.canExecute() }?.let { return it }

        // 1. Explicit override (e.g. packaged .app Resources or CI/dev env).
        System.getenv("VELUM_MACOS_HELPER")?.takeIf { it.isNotBlank() }?.let { path ->
            val f = File(path)
            if (f.isFile && f.canExecute()) {
                cachedBinary = f
                return f
            }
        }

        // 2. Local build output in repo workspace during desktopRun / tests.
        val candidates = listOf(
            File("build/macos-helper/velum-macos-helper"),
            File("../build/macos-helper/velum-macos-helper"),
            File("composeApp/build/macos-helper/velum-macos-helper"),
        )
        candidates.firstOrNull { it.isFile && it.canExecute() }?.let { found ->
            cachedBinary = found
            return found
        }

        // 3. Extract from classpath resource (`macos/velum-macos-helper`) into ~/.velum/bin/.
        val stream = MacosHelperLocator::class.java.classLoader
            ?.getResourceAsStream("macos/velum-macos-helper")
            ?: return null
        return runCatching {
            val dir = File(System.getProperty("user.home"), ".velum/bin").apply { mkdirs() }
            val target = File(dir, "velum-macos-helper")
            val tmp = File(dir, "velum-macos-helper.${System.nanoTime()}.tmp")
            stream.use { input ->
                Files.copy(input, tmp.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            tmp.setExecutable(true, true)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            cachedBinary = target
            target
        }.getOrNull()
    }

    data class HelperExecResult(
        val exitCode: Int,
        val stdout: ByteArray,
    )

    fun run(
        args: List<String>,
        stdin: ByteArray? = null,
        timeoutSeconds: Long = 10L,
        binary: File? = helperBinaryOrNull(),
    ): HelperExecResult? {
        val bin = binary ?: return null
        return runCatching {
            val process = ProcessBuilder(listOf(bin.absolutePath) + args)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            if (stdin != null) {
                process.outputStream.use { it.write(stdin) }
            } else {
                process.outputStream.close()
            }
            val output = process.inputStream.readBytes()
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return null
            }
            HelperExecResult(process.exitValue(), output)
        }.getOrNull()
    }
}
