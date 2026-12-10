package dev.velum.core.security

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Properties
import kotlin.io.path.exists
import kotlin.io.path.inputStream

/**
 * Desktop [SecureStore].
 *
 * On macOS when constructed with default arguments and the bundled `velum-macos-helper` binary is
 * available, secrets are stored in the macOS Keychain (`Security.framework`, #30 / S15).
 * When an explicit [file] path is supplied (unit tests) or on non-macOS JVM hosts, falls back to
 * a local properties file under `~/.velum/`.
 */
class DesktopSecureStore private constructor(
    private val file: Path,
    private val keychain: MacosKeychainStore?,
) : SecureStore {
    constructor() : this(
        file = Path.of(System.getProperty("user.home"), ".velum", "secure.properties"),
        keychain = MacosKeychainStore().takeIf { it.isAvailable },
    )

    constructor(file: Path) : this(file = file, keychain = null)

    private val props = Properties()

    init {
        if (keychain == null && file.exists()) {
            file.inputStream().use { props.load(it) }
        }
    }

    private fun flush() {
        val parent = file.parent
        if (parent != null) {
            Files.createDirectories(parent)
            runCatching {
                Files.setPosixFilePermissions(parent, PosixFilePermissions.fromString("rwx------"))
            }
        }
        val tmp = try {
            Files.createTempFile(
                parent ?: Path.of("."),
                "secure-",
                ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")),
            )
        } catch (_: UnsupportedOperationException) {
            Files.createTempFile(parent ?: Path.of("."), "secure-", ".tmp")
        }
        try {
            Files.newOutputStream(tmp).use { props.store(it, "Velum secure settings — do not commit") }
            runCatching {
                Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"))
            }
            try {
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            runCatching { Files.deleteIfExists(tmp) }
            throw t
        }
    }

    override suspend fun putString(key: String, value: String) {
        if (keychain != null) {
            keychain.putString(key, value)
            return
        }
        synchronized(props) {
            props.setProperty(key, value)
            flush()
        }
    }

    override suspend fun getString(key: String): String? {
        if (keychain != null) return keychain.getString(key)
        return synchronized(props) { props.getProperty(key) }
    }

    override suspend fun remove(key: String) {
        if (keychain != null) {
            keychain.remove(key)
            return
        }
        synchronized(props) {
            props.remove(key)
            flush()
        }
    }

    override suspend fun removeWithPrefix(prefix: String) {
        if (keychain != null) {
            keychain.removeWithPrefix(prefix)
            return
        }
        synchronized(props) {
            props.stringPropertyNames().filter { it.startsWith(prefix) }.forEach { props.remove(it) }
            flush()
        }
    }

    override suspend fun contains(key: String): Boolean {
        if (keychain != null) return keychain.contains(key)
        return synchronized(props) { props.containsKey(key) }
    }
}
