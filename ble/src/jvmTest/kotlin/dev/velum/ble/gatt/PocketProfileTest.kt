package dev.velum.ble.gatt

import dev.velum.ble.BleTransport
import dev.velum.ble.StubBleTransport
import dev.velum.recorder.pocket.PocketUuids
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

private class CountingTransport(
    private val stub: StubBleTransport = StubBleTransport(),
) : BleTransport by stub {
    var writes = 0
    override suspend fun writeRaw(write: GattWrite) {
        writes++
    }
}

class PocketProfileTest {
    private val pocketChars = listOf(GattProfiles.POCKET_AUDIO_DATA, GattProfiles.POCKET_REPLIES, GattProfiles.POCKET_BATTERY_LEVEL)
    private val commandChars = listOf(
        GattChar(PocketUuids.AUDIO_SERVICE, PocketUuids.AUDIO_WRITE), // vendor app writes here
        GattProfiles.POCKET_REPLIES, // pocket-libre also writes commands here
    )

    @Test
    fun pocketProfile_declaresAllowListedCommandGuard_andAddressedByThePublishedUuids() {
        assertEquals(mapOf(GattProfiles.POCKET_CMD to PocketWriteGuard), GattProfiles.Pocket.writes)
        assertEquals(pocketChars, GattProfiles.Pocket.notify)
        assertEquals("001120a1-2233-4455-6677-889912345678", GattProfiles.POCKET_AUDIO_DATA.characteristic)
        assertEquals("001120a3-2233-4455-6677-889912345678", GattProfiles.POCKET_REPLIES.characteristic)
    }

    @Test
    fun pocketLink_allowsSafeAppCommands_andRejectsDestructiveOrOtherCharacteristics() = runTest {
        val t = CountingTransport()
        val link = GuardedLink(t, GattProfiles.Pocket)
        // Safe allow-listed commands pass on POCKET_CMD.
        link.write(GattProfiles.POCKET_CMD, "APP&SK&0123456789abcdef".encodeToByteArray(), withoutResponse = false)
        link.write(GattProfiles.POCKET_CMD, "APP&BAT".encodeToByteArray(), withoutResponse = false)
        assertEquals(2, t.writes)

        // Destructive/unknown commands and writes to non-command chars are blocked.
        val forbidden = listOf("APP&DEL&1", "APP&FMT", "APP&RST", "APP&OTA", "RAW_GARBAGE")
        for (cmd in forbidden) {
            assertFailsWith<IllegalArgumentException>(cmd) {
                link.write(GattProfiles.POCKET_CMD, cmd.encodeToByteArray(), withoutResponse = false)
            }
        }
        for (char in listOf(GattProfiles.POCKET_AUDIO_DATA, GattProfiles.POCKET_BATTERY_LEVEL, GattProfiles.PLAUD_WRITE)) {
            assertFailsWith<IllegalArgumentException>("$char") {
                link.write(char, "APP&BAT".encodeToByteArray(), withoutResponse = false)
            }
        }
        assertEquals(2, t.writes)
    }

    @Test
    fun otherProfiles_cannotWriteToPocketCharacteristics() = runTest {
        val t = CountingTransport()
        for (profile in listOf(GattProfiles.Plaud, GattProfiles.Omi)) {
            val link = GuardedLink(t, profile)
            for (char in pocketChars + commandChars) {
                assertFailsWith<IllegalArgumentException> { link.write(char, byteArrayOf(1), withoutResponse = true) }
            }
        }
        assertEquals(0, t.writes)
    }
}
