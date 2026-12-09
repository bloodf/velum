package dev.velum.core.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class IosSecureStoreTest {
    @Test
    fun keychainStore_roundTripsPutGetContainsRemoveAndPrefixRemove() = runBlocking {
        val store = IosSecureStore(service = "dev.velum.test.securestore")
        try {
            store.remove("k1")
            store.removeWithPrefix("ai.api_key.")

            assertFalse(store.contains("k1"))
            assertNull(store.getString("k1"))

            store.putString("k1", "secret-v1")
            assertTrue(store.contains("k1"))
            assertEquals("secret-v1", store.getString("k1"))

            store.putString("k1", "secret-v2")
            assertEquals("secret-v2", store.getString("k1"))

            store.putString("ai.api_key.p1", "a")
            store.putString("ai.api_key.p2", "b")
            store.removeWithPrefix("ai.api_key.")
            assertNull(store.getString("ai.api_key.p1"))
            assertNull(store.getString("ai.api_key.p2"))
            assertEquals("secret-v2", store.getString("k1"))

            store.remove("k1")
            assertFalse(store.contains("k1"))
            assertNull(store.getString("k1"))
        } finally {
            runCatching { store.remove("k1") }
            runCatching { store.removeWithPrefix("ai.api_key.") }
        }
    }
}
