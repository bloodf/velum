package dev.velum.ble.client

import dev.velum.ble.fake.FakeOmiTransport
import dev.velum.ble.fake.FakePocketTransport
import dev.velum.ble.fake.FakeSoundcoreTransport
import dev.velum.ble.gatt.GattProfiles
import dev.velum.ble.gatt.GuardedLink
import dev.velum.ble.gatt.SoundcoreWriteGuard
import dev.velum.recorder.RecorderDriverRegistry
import dev.velum.recorder.omi.OmiButtonEvent
import dev.velum.recorder.omi.OmiCodec
import dev.velum.recorder.omi.OmiRecorderDriver
import dev.velum.recorder.pocket.PocketProtocol
import dev.velum.recorder.soundcore.SoundcoreProtocol
import dev.velum.recorder.soundcore.SoundcoreRecorderDriver
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

class CommunityRecorderDriversTest {
    @Test
    fun omiAndDiyXiaoFirmwareVariantsMatchAndStreamPcmMuLawBatteryAndButtons() = runBlocking {
        // #16 DIY ESP32 / XIAO Friend firmware variants match OmiRecorderDriver.
        for (name in listOf("Omi", "Friend", "OpenGlass", "XIAO-nRF52840-Friend", "ESP32-S3-Audio", "Seeed-XIAO")) {
            val match = RecorderDriverRegistry.matchAdvertisement(name = name)
            assertNotNull(match, "Expected Omi match for $name")
            assertEquals("omi", match.driver.id)
        }
        assertEquals("DIY Friend (ESP32 / XIAO)", OmiRecorderDriver.capabilitiesForAdvertisement("XIAO-S3").productLabel)

        // #15 live stream capture with MuLaw decoding, battery, and button events.
        val transport = FakeOmiTransport(codec = OmiCodec.MuLaw16, batteryPercent = 88)
        transport.connect("fake-omi-1", GattProfiles.Omi)
        val client = OmiBleSessionClient(transport)
        try {
            assertEquals(OmiCodec.MuLaw16, client.initialize())
            client.startCapture()
            delay(30)
            transport.emitAudioPacket(packetNum = 0, fragmentIndex = 0, payload = byteArrayOf(0x7F, 0xFF.toByte()))
            transport.emitAudioPacket(packetNum = 1, fragmentIndex = 0, payload = byteArrayOf(0x00, 0x80.toByte()))
            transport.emitButton(OmiButtonEvent.DoubleTap)
            delay(50)
            val pcm = client.stopCapture()
            assertEquals(8, pcm.size, "4 u-law samples decode to 8 PCM16 bytes")
            assertEquals(88, client.batteryPercent.value)
            assertEquals(OmiButtonEvent.DoubleTap, client.lastButtonEvent.value)
        } finally {
            client.close()
        }
    }

    @Test
    fun pocketAuthenticatesListsAndCapturesMp3Stream() = runBlocking {
        val mp3 = PocketProtocol.MP3_FRAME_HEADER + ByteArray(64) { (it + 1).toByte() }
        val transport = FakePocketTransport(expectedSessionKey = "0123456789abcdef", mp3Stream = mp3, batteryPercent = 73)
        transport.connect("fake-pocket-1", GattProfiles.Pocket)
        val client = PocketBleSessionClient(transport)
        try {
            client.startObserving()
            assertTrue(client.authenticate("0123456789abcdef"))
            assertFalse(client.authenticate("wrong-key-000000"))
            val rows = client.listRecordings()
            assertEquals(1, rows.size)
            assertEquals("20261209", rows.first().date)
            client.startAudioCapture()
            delay(40)
            val captured = client.stopAudioCapture()
            assertContentEquals(mp3, captured)
            assertEquals(73, client.batteryPercent.value)
        } finally {
            client.close()
        }
    }

    @Test
    fun soundcoreGuardBlocksDestructiveOpcodesAndClientListsAndDownloadsFile() = runBlocking {
        val match = RecorderDriverRegistry.matchAdvertisement(name = "Soundcore Work D3200")
        assertNotNull(match)
        assertEquals(SoundcoreRecorderDriver.id, match.driver.id)

        // Deny-by-default write guard checks (#432).
        val forbidden = listOf(
            SoundcoreProtocol.encodeFrame(SoundcoreProtocol.FORBIDDEN_DELETE_GROUP, SoundcoreProtocol.FORBIDDEN_DELETE_ID),
            SoundcoreProtocol.encodeFrame(SoundcoreProtocol.FORBIDDEN_UNBIND_GROUP, 0x01),
            SoundcoreProtocol.encodeFrame(SoundcoreProtocol.FORBIDDEN_FACTORY_WIPE_GROUP, SoundcoreProtocol.FORBIDDEN_FACTORY_WIPE_ID),
            SoundcoreProtocol.encodeFrame(SoundcoreProtocol.FORBIDDEN_OTA_GROUP, 0x01),
            SoundcoreProtocol.encodeFrame(0x99, 0x99),
            byteArrayOf(0x01, 0x02),
        )
        for (frame in forbidden) {
            assertFailsWith<IllegalArgumentException> { SoundcoreWriteGuard.check(frame) }
        }

        val payload = byteArrayOf(0x4F, 0x67, 0x67, 0x53) + ByteArray(124) { it.toByte() }
        val transport = FakeSoundcoreTransport(sessionId = 4242L, fileBytes = payload, batteryPercent = 91)
        transport.connect("fake-soundcore-1", GattProfiles.Soundcore)
        val link = GuardedLink(transport, GattProfiles.Soundcore)
        assertFailsWith<IllegalArgumentException> {
            link.write(
                GattProfiles.SOUNDCORE_CMD_WRITE,
                SoundcoreProtocol.encodeFrame(SoundcoreProtocol.FORBIDDEN_DELETE_GROUP, SoundcoreProtocol.FORBIDDEN_DELETE_ID),
                withoutResponse = false,
            )
        }
        val client = SoundcoreBleSessionClient(transport)
        try {
            client.startObserving()
            assertEquals(91, client.readBattery())
            val files = client.listFiles()
            assertEquals(1, files.size)
            assertEquals(4242L, files.first().sessionId)
            val downloaded = client.downloadFile(4242L, payload.size.toLong())
            assertContentEquals(payload, downloaded)
        } finally {
            client.close()
        }
    }
}
