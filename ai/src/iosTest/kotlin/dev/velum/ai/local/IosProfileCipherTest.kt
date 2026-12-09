package dev.velum.ai.local

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class IosProfileCipherTest {
    @Test
    fun encryptDecrypt_roundTripsAndRejectsWrongKeyOrTamper() {
        val key = generateProfileKey()
        val otherKey = generateProfileKey()
        val cipher = createProfileCipher(key)
        val plain = "speaker-embedding-vector-payload".encodeToByteArray()

        val encrypted = cipher.encrypt(plain)
        assertFalse(encrypted.contentEquals(plain))
        assertContentEquals(plain, cipher.decrypt(encrypted))

        assertFailsWith<ProfileCiphertextUnreadableException> {
            createProfileCipher(otherKey).decrypt(encrypted)
        }

        val tampered = encrypted.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        assertFailsWith<ProfileCiphertextUnreadableException> {
            cipher.decrypt(tampered)
        }

        assertFailsWith<VoiceProfileKeyUnavailableException> {
            createProfileCipher(ByteArray(16))
        }
    }
}
