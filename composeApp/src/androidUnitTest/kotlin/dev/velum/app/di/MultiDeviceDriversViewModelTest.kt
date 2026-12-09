package dev.velum.app.di

import androidx.lifecycle.ViewModelStore
import dev.velum.app.ui.DeviceViewModel
import dev.velum.ble.fake.FakeOmiTransport
import dev.velum.ble.fake.FakePocketTransport
import dev.velum.ble.fake.FakeSoundcoreTransport
import dev.velum.recorder.omi.OmiButtonEvent
import dev.velum.recorder.omi.OmiCodec
import dev.velum.recorder.pocket.PocketProtocol
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * End-to-end ViewModel tests for community-tested multi-device drivers (#15, #16, #17, #432).
 */
class MultiDeviceDriversViewModelTest {
    @Test
    fun omiDiyXiao_connectsLiveCapturesWavAndReportsBatteryAndButtons() = runBlocking {
        val transport = FakeOmiTransport(codec = OmiCodec.MuLaw16, batteryPercent = 84)
        val saved = ByteArrayOutputStream()
        val owner = ViewModelStore()
        try {
            val vm = DeviceViewModel(
                ble = transport,
                persistDownloadedSession = { downloaded ->
                    downloaded.writeDecryptedAudio { saved.write(it) }
                    "rec-omi-1"
                },
                localeTag = { "en" },
            )
            owner.put("device", vm)
            vm.connect(transport.device.id)
            withTimeout(10_000) { while (!vm.sessionUi.value.communityTested) delay(20) }
            assertEquals("omi", vm.sessionUi.value.recorderDriverId)
            assertTrue(vm.sessionUi.value.supportsLiveCapture)
            withTimeout(5_000) { while (vm.sessionUi.value.batteryPercent == null) delay(10) }
            assertEquals(84, vm.sessionUi.value.batteryPercent)

            vm.startLiveCapture()
            assertTrue(vm.sessionUi.value.liveCapturing)
            delay(30)
            transport.emitAudioPacket(0, 0, byteArrayOf(0x7F, 0xFF.toByte()))
            transport.emitAudioPacket(1, 0, byteArrayOf(0x00, 0x80.toByte()))
            transport.emitButton(OmiButtonEvent.SingleTap)
            withTimeout(5_000) { while (vm.sessionUi.value.lastButtonEvent == null) delay(10) }
            assertEquals("SingleTap", vm.sessionUi.value.lastButtonEvent)

            vm.stopLiveCapture()
            withTimeout(10_000) { while (vm.sessionUi.value.lastDownloadedRecordingId == null) delay(20) }
            assertEquals("rec-omi-1", vm.sessionUi.value.lastDownloadedRecordingId)
            assertFalse(vm.sessionUi.value.liveCapturing)
            val wav = saved.toByteArray()
            assertEquals("RIFF", wav.decodeToString(0, 4))
            assertEquals("WAVE", wav.decodeToString(8, 12))
            assertEquals(44 + 8, wav.size)
        } finally {
            owner.clear()
        }
    }

    @Test
    fun pocket_connectsCapturesMp3StreamAndPersistsToLibrary() = runBlocking {
        val mp3 = PocketProtocol.MP3_FRAME_HEADER + ByteArray(128) { (it + 5).toByte() }
        val transport = FakePocketTransport(mp3Stream = mp3, batteryPercent = 71)
        val saved = ByteArrayOutputStream()
        val owner = ViewModelStore()
        try {
            val vm = DeviceViewModel(
                ble = transport,
                persistDownloadedSession = { downloaded ->
                    downloaded.writeDecryptedAudio { saved.write(it) }
                    "rec-pocket-1"
                },
                localeTag = { "en" },
            )
            owner.put("device", vm)
            vm.connect(transport.device.id)
            withTimeout(10_000) { while (!vm.sessionUi.value.communityTested) delay(20) }
            assertEquals("pocket", vm.sessionUi.value.recorderDriverId)
            assertTrue(vm.sessionUi.value.supportsLiveCapture)
            withTimeout(5_000) { while (vm.sessionUi.value.batteryPercent == null) delay(10) }
            assertEquals(71, vm.sessionUi.value.batteryPercent)

            vm.startLiveCapture()
            withTimeout(5_000) { while (vm.sessionUi.value.liveCapturedBytes < mp3.size) delay(15) }
            vm.stopLiveCapture()
            withTimeout(10_000) { while (vm.sessionUi.value.lastDownloadedRecordingId == null) delay(20) }
            assertEquals("rec-pocket-1", vm.sessionUi.value.lastDownloadedRecordingId)
            assertContentEquals(mp3, saved.toByteArray())
        } finally {
            owner.clear()
        }
    }

    @Test
    fun soundcore_connectsListsSessionsAndDownloadsOggFile() = runBlocking {
        val ogg = byteArrayOf(0x4F, 0x67, 0x67, 0x53) + ByteArray(196) { (it and 0xFF).toByte() }
        val transport = FakeSoundcoreTransport(sessionId = 99001L, fileBytes = ogg, batteryPercent = 92)
        val saved = ByteArrayOutputStream()
        val owner = ViewModelStore()
        try {
            val vm = DeviceViewModel(
                ble = transport,
                persistDownloadedSession = { downloaded ->
                    downloaded.writeDecryptedAudio { saved.write(it) }
                    "rec-soundcore-1"
                },
                localeTag = { "en" },
            )
            owner.put("device", vm)
            vm.connect(transport.device.id)
            withTimeout(10_000) { while (vm.sessionUi.value.sessions.isEmpty()) delay(20) }
            assertTrue(vm.sessionUi.value.communityTested)
            assertEquals("soundcore", vm.sessionUi.value.recorderDriverId)
            assertEquals(92, vm.sessionUi.value.batteryPercent)
            assertEquals(99001L, vm.sessionUi.value.sessions.first().sessionId)

            vm.downloadSession(99001L)
            withTimeout(10_000) { while (vm.sessionUi.value.lastDownloadedRecordingId == null) delay(20) }
            assertEquals("rec-soundcore-1", vm.sessionUi.value.lastDownloadedRecordingId)
            assertContentEquals(ogg, saved.toByteArray())
        } finally {
            owner.clear()
        }
    }
}
