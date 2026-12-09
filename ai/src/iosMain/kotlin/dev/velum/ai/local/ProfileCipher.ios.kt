@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, dev.whyoleg.cryptography.DelicateCryptographyApi::class)

package dev.velum.ai.local

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.providers.cryptokit.CryptoKit
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault

/**
 * AES-256-GCM voice profile cipher backed by Apple CryptoKit (#36).
 * Wire format matches [ProfileCipher.jvm.kt]: `12-byte random IV || ciphertext || 16-byte GCM tag`.
 */
actual fun createProfileCipher(keyMaterial: ByteArray): ProfileCipher = CryptoKitAesGcmProfileCipher(keyMaterial)

private class CryptoKitAesGcmProfileCipher(keyMaterial: ByteArray) : ProfileCipher {
    private val cipher = run {
        if (keyMaterial.size != 32) throw VoiceProfileKeyUnavailableException()
        cipherAccess {
            CryptographyProvider.CryptoKit
                .get(AES.GCM)
                .keyDecoder()
                .decodeFromByteArrayBlocking(AES.Key.Format.RAW, keyMaterial)
                .cipher()
        }
    }

    override fun encrypt(plain: ByteArray): ByteArray = cipherAccess {
        val iv = randomBytes(12)
        iv + cipher.encryptWithIvBlocking(iv, plain)
    }

    override fun decrypt(cipher: ByteArray): ByteArray {
        // 12-byte IV + 16-byte GCM authentication tag minimum.
        if (cipher.size < 28) throw ProfileCiphertextUnreadableException()
        val iv = cipher.copyOfRange(0, 12)
        val body = cipher.copyOfRange(12, cipher.size)
        return cipherAccess {
            try {
                this.cipher.decryptWithIvBlocking(iv, body)
            } catch (failure: IllegalStateException) {
                if (failure.message?.startsWith("Dwc call failed:") == true) {
                    throw ProfileCiphertextUnreadableException(failure)
                }
                throw failure
            }
        }
    }
}

private inline fun <T> cipherAccess(block: () -> T): T = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (unreadable: ProfileCiphertextUnreadableException) {
    throw unreadable
} catch (unavailable: VoiceProfileKeyUnavailableException) {
    throw unavailable
} catch (failure: Exception) {
    throw ProfileCipherUnavailableException(failure)
}

private fun randomBytes(size: Int): ByteArray = ByteArray(size).also { bytes ->
    bytes.usePinned {
        check(SecRandomCopyBytes(kSecRandomDefault, bytes.size.toULong(), it.addressOf(0)) == errSecSuccess) {
            "Unable to generate cryptographic random bytes."
        }
    }
}

actual fun generateProfileKey(): ByteArray = randomBytes(32)
