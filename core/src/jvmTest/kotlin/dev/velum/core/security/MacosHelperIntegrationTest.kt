package dev.velum.core.security

import dev.velum.core.calendar.CalendarLookupResult
import dev.velum.core.calendar.MacosCalendarEventProvider
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class MacosHelperIntegrationTest {
    @Test
    fun desktopSecureStore_fileFallbackStoresReadsAndRemovesByPrefix() = runBlocking {
        val dir = Files.createTempDirectory("velum-store-test")
        val file = dir.resolve("secure.properties")
        try {
            val store = DesktopSecureStore(file)
            assertFalse(store.contains("api.key"))
            store.putString("api.key", "secret-1")
            store.putString("api.url", "https://example.com")
            store.putString("other.key", "keep")
            assertTrue(store.contains("api.key"))
            assertEquals("secret-1", store.getString("api.key"))
            store.removeWithPrefix("api.")
            assertNull(store.getString("api.key"))
            assertNull(store.getString("api.url"))
            assertEquals("keep", store.getString("other.key"))
        } finally {
            file.toFile().delete()
            dir.toFile().delete()
        }
    }

    @Test
    fun macosKeychainStore_roundTripsWhenHelperBinaryPresent() = runBlocking {
        val bin = MacosHelperLocator.helperBinaryOrNull() ?: return@runBlocking
        assertTrue(bin.canExecute())
        val store = MacosKeychainStore(binaryProvider = { bin })
        val key = "velum_unit_test_${System.nanoTime()}"
        try {
            assertFalse(store.contains(key))
            assertNull(store.getString(key))
            store.putString(key, "synthetic-secret-value")
            assertTrue(store.contains(key))
            assertEquals("synthetic-secret-value", store.getString(key))
            store.remove(key)
            assertFalse(store.contains(key))
            assertNull(store.getString(key))
        } finally {
            runCatching { store.remove(key) }
        }
    }

    @Test
    fun macosCalendarEventProvider_parsesAuthorizedEventAndAttendees() = runBlocking {
        val provider = MacosCalendarEventProvider(
            execCalendar = {
                """{"status":"authorized","found":true,"title":"Weekly Product Sync","startMs":1700000000000,"endMs":1700001800000,"attendees":["Alice","Bob"]}"""
            },
        )
        val lookup = provider.currentOrNextEvent(1700000100000L)
        val ok = assertIs<CalendarLookupResult.Ok>(lookup)
        assertEquals("Weekly Product Sync", ok.currentOrNext?.title)
        val detail = assertNotNull(provider.lookupWithAttendees(1700000100000L))
        assertEquals(listOf("Alice", "Bob"), detail.attendees)
    }

    @Test
    fun macosCalendarEventProvider_mapsDeniedAndNoEventCleanly(): Unit = runBlocking {
        val denied = MacosCalendarEventProvider(execCalendar = { """{"status":"denied","found":false}""" })
        assertEquals(CalendarLookupResult.PermissionDenied, denied.currentOrNextEvent(0L))

        val empty = MacosCalendarEventProvider(execCalendar = { """{"status":"authorized","found":false}""" })
        assertEquals(CalendarLookupResult.Ok(null), empty.currentOrNextEvent(0L))

        val missing = MacosCalendarEventProvider(execCalendar = { null })
        assertIs<CalendarLookupResult.Unavailable>(missing.currentOrNextEvent(0L))
        Unit
    }
}
