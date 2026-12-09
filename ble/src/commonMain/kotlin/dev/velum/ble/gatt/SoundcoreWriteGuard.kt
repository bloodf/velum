package dev.velum.ble.gatt

import dev.velum.recorder.soundcore.SoundcoreProtocol

/**
 * Strict deny-by-default write guard for Soundcore Work D3200 (#432).
 *
 * Explicitly forbids delete file (0x1A 0x10), unbind (0x87), factory wipe (0x01 0xB8),
 * and OTA (0x05), and allows only safe read-only info/battery/handshake/file-sync opcodes.
 */
object SoundcoreWriteGuard : WriteGuard {
    private val ALLOWED_COMMANDS: Set<Pair<Int, Int>> = setOf(
        SoundcoreProtocol.CMD_GROUP_INFO to SoundcoreProtocol.CMD_ID_INFO,
        SoundcoreProtocol.CMD_GROUP_INFO to SoundcoreProtocol.CMD_ID_BATTERY,
        SoundcoreProtocol.CMD_GROUP_HANDSHAKE to SoundcoreProtocol.CMD_ID_ECDH_INIT,
        SoundcoreProtocol.CMD_GROUP_FILE to SoundcoreProtocol.CMD_ID_LIST_FILES,
        SoundcoreProtocol.CMD_GROUP_FILE to SoundcoreProtocol.CMD_ID_PULL_FILE,
        SoundcoreProtocol.CMD_GROUP_FILE to SoundcoreProtocol.CMD_ID_STOP_PULL,
    )

    override fun check(plaintext: ByteArray) {
        val frame = SoundcoreProtocol.decodeFrame(plaintext)
            ?: throw IllegalArgumentException("Soundcore write guard rejected malformed frame")
        require(!(frame.group == SoundcoreProtocol.FORBIDDEN_DELETE_GROUP && frame.commandId == SoundcoreProtocol.FORBIDDEN_DELETE_ID)) {
            "Soundcore write guard blocked forbidden delete-file opcode (0x1A 0x10)"
        }
        require(frame.group != SoundcoreProtocol.FORBIDDEN_UNBIND_GROUP) {
            "Soundcore write guard blocked forbidden unbind opcode (0x87)"
        }
        require(!(frame.group == SoundcoreProtocol.FORBIDDEN_FACTORY_WIPE_GROUP && frame.commandId == SoundcoreProtocol.FORBIDDEN_FACTORY_WIPE_ID)) {
            "Soundcore write guard blocked forbidden factory-wipe opcode (0x01 0xB8)"
        }
        require(frame.group != SoundcoreProtocol.FORBIDDEN_OTA_GROUP) {
            "Soundcore write guard blocked forbidden OTA opcode (0x05)"
        }
        require((frame.group to frame.commandId) in ALLOWED_COMMANDS) {
            "Soundcore write guard rejected unapproved opcode (0x${frame.group.toString(16)} 0x${frame.commandId.toString(16)})"
        }
    }
}
