package dev.velum.core.security

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Locates or extracts the bundled `velum-macos-helper` binary on macOS.
 * Never logs secret payloads; callers pass secrets only over stdin/stdout.
 *
 * Security: never resolves CWD-relative binaries in production (prevents CWD binary hijacking
 * when launched from an untrusted directory). Extracts into a 0700 directory with 0700 mode
 * and verifies SHA-256 against the bundled classpath resource before execution.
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
            if (f.isAbsolute && f.isFile && f.canExecute()) {
                cachedBinary = f
                return f
            }
        }

        // 2. Opt-in dev workspace paths only when explicitly enabled via JVM property.
        if (System.getProperty("velum.dev.helper") == "true") {
            val candidates = listOf(
                File("build/macos-helper/velum-macos-helper"),
                File("../build/macos-helper/velum-macos-helper"),
                File("composeApp/build/macos-helper/velum-macos-helper"),
            )
            candidates.firstOrNull { it.isFile && it.canExecute() }?.let { found ->
                cachedBinary = found
                return found
            }
        }

        // 3. Extract from classpath resource (`macos/velum-macos-helper`) into 0700 ~/.velum/bin/.
        val bytes = MacosHelperLocator::class.java.classLoader
            ?.getResourceAsStream("macos/velum-macos-helper")
            ?.use { it.readBytes() }
            ?: return null
        val expectedSha = sha256(bytes)

        return runCatching {
            val velumDir = File(System.getProperty("user.home"), ".velum").toPath()
            val binDir = velumDir.resolve("bin")
            Files.createDirectories(binDir)
            runCatching {
                val ownerOnlyDir = PosixFilePermissions.fromString("rwx------")
                Files.setPosixFilePermissions(velumDir, ownerOnlyDir)
                Files.setPosixFilePermissions(binDir, ownerOnlyDir)
            }
            val target = binDir.resolve("velum-macos-helper")
            if (Files.isRegularFile(target) && !Files.isSymbolicLink(target)) {
                val existingSha = runCatching { sha256(Files.readAllBytes(target)) }.getOrNull()
                if (existingSha != null && existingSha.contentEquals(expectedSha)) {
                    runCatching { Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rwx------")) }
                    val file = target.toFile()
                    if (file.canExecute()) {
                        cachedBinary = file
                        return@runCatching file
                    }
                }
            }
            val tmp = Files.createTempFile(
                binDir,
                "velum-macos-helper-",
                ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")),
            )
            try {
                Files.write(tmp, bytes)
                val writtenSha = sha256(Files.readAllBytes(tmp))
                check(writtenSha.contentEquals(expectedSha)) { "Extracted helper SHA-256 mismatch" }
                try {
                    Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: Exception) {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
                }
                val file = target.toFile()
                cachedBinary = file
                file
            } catch (t: Throwable) {
                runCatching { Files.deleteIfExists(tmp) }
                throw t
            }
        }.getOrNull()
    }

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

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
