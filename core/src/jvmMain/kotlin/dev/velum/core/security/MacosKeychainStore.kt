package dev.velum.core.security

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * macOS Keychain-backed [SecureStore] using `velum-macos-helper keychain` (`Security.framework`, #30 / S15).
 * Secrets travel exclusively via process stdin/stdout, never command-line arguments or disk files.
 */
class MacosKeychainStore(
    private val binaryProvider: () -> File? = { MacosHelperLocator.helperBinaryOrNull() },
) : SecureStore {
    val isAvailable: Boolean get() = binaryProvider() != null

    override suspend fun putString(key: String, value: String) {
        withContext(Dispatchers.IO) {
            val res = MacosHelperLocator.run(
                args = listOf("keychain", "set", key),
                stdin = value.encodeToByteArray(),
                binary = binaryProvider(),
            )
            if (res == null || res.exitCode != 0) {
                throw SecureStoreUnavailableException(IllegalStateException("macOS Keychain write failed (exit=${res?.exitCode})"))
            }
        }
    }

    override suspend fun getString(key: String): String? = withContext(Dispatchers.IO) {
        val res = MacosHelperLocator.run(
            args = listOf("keychain", "get", key),
            binary = binaryProvider(),
        ) ?: throw SecureStoreUnavailableException(IllegalStateException("macOS Keychain helper unavailable"))
        when (res.exitCode) {
            0 -> res.stdout.decodeToString()
            3 -> null // errSecItemNotFound
            else -> throw SecureStoreUnavailableException(IllegalStateException("macOS Keychain read failed (exit=${res.exitCode})"))
        }
    }

    override suspend fun remove(key: String) {
        withContext(Dispatchers.IO) {
            val res = MacosHelperLocator.run(
                args = listOf("keychain", "delete", key),
                binary = binaryProvider(),
            )
            if (res == null || res.exitCode != 0) {
                throw SecureStoreUnavailableException(IllegalStateException("macOS Keychain delete failed (exit=${res?.exitCode})"))
            }
        }
    }

    override suspend fun removeWithPrefix(prefix: String) {
        withContext(Dispatchers.IO) {
            val res = MacosHelperLocator.run(
                args = listOf("keychain", "remove-prefix", prefix),
                binary = binaryProvider(),
            )
            if (res == null || res.exitCode != 0) {
                throw SecureStoreUnavailableException(IllegalStateException("macOS Keychain prefix delete failed (exit=${res?.exitCode})"))
            }
        }
    }

    override suspend fun contains(key: String): Boolean = withContext(Dispatchers.IO) {
        val res = MacosHelperLocator.run(
            args = listOf("keychain", "contains", key),
            binary = binaryProvider(),
        ) ?: throw SecureStoreUnavailableException(IllegalStateException("macOS Keychain helper unavailable"))
        when (res.exitCode) {
            0 -> true
            3 -> false
            else -> throw SecureStoreUnavailableException(IllegalStateException("macOS Keychain check failed (exit=${res.exitCode})"))
        }
    }
}
