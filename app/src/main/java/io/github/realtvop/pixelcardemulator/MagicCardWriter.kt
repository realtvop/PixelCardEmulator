package io.github.realtvop.pixelcardemulator

import android.nfc.Tag
import android.nfc.tech.MifareClassic
import java.io.IOException

internal const val DefaultSector0KeyHex = "FFFFFFFFFFFF"
internal const val ManufacturerBlockSize = 16

internal enum class UidWriteFailure {
    NotMifareClassic,
    UnsupportedCardUid,
    UnsupportedTargetUid,
    InvalidKey,
    AuthenticationFailed,
    NotWritable,
    VerificationFailed,
    ConnectionFailed,
}

internal sealed interface UidWriteResult {
    data object Written : UidWriteResult
    data class Failed(val reason: UidWriteFailure) : UidWriteResult
}

/** Writes a 4-byte UID to the manufacturer block of a Gen2/CUID MIFARE Classic magic card. */
internal object MagicCardWriter {
    fun write(tag: Tag, targetUid: ByteArray, sectorKeyHex: String): UidWriteResult {
        val card = MifareClassic.get(tag) ?: return UidWriteResult.Failed(UidWriteFailure.NotMifareClassic)
        if (tag.id.size != 4) return UidWriteResult.Failed(UidWriteFailure.UnsupportedCardUid)
        val key = parseSectorKey(sectorKeyHex) ?: return UidWriteResult.Failed(UidWriteFailure.InvalidKey)
        if (!canWriteUidToMagicCard(targetUid)) {
            return UidWriteResult.Failed(UidWriteFailure.UnsupportedTargetUid)
        }

        return try {
            card.connect()
            val unlocked = card.authenticateSectorWithKeyA(0, key) ||
                card.authenticateSectorWithKeyB(0, key)
            if (!unlocked) return UidWriteResult.Failed(UidWriteFailure.AuthenticationFailed)

            val original = card.readBlock(0)
            val updated = buildManufacturerBlock(original, targetUid)
            try {
                card.writeBlock(0, updated)
            } catch (_: IOException) {
                return UidWriteResult.Failed(UidWriteFailure.NotWritable)
            }

            val readBack = try {
                card.readBlock(0)
            } catch (_: IOException) {
                return UidWriteResult.Failed(UidWriteFailure.VerificationFailed)
            }
            if (readBack.contentEquals(updated)) UidWriteResult.Written
            else UidWriteResult.Failed(UidWriteFailure.VerificationFailed)
        } catch (_: IOException) {
            UidWriteResult.Failed(UidWriteFailure.ConnectionFailed)
        } finally {
            runCatching { card.close() }
        }
    }
}

// A 4-byte NFC-A UID cannot start with the cascade tag, which would make readers expect more UID bytes.
internal fun canWriteUidToMagicCard(uid: ByteArray): Boolean =
    uid.size == 4 && uid[0] != 0x88.toByte()

internal fun parseSectorKey(value: String): ByteArray? {
    val hex = value.uppercase()
    if (hex.length != 12 || !hex.all { it in "0123456789ABCDEF" }) return null
    return hex.hexToBytes()
}

/**
 * Builds the manufacturer block for [originalBlock0] with [uid] at bytes 0-3 and a fresh BCC at byte 4.
 * SAK, ATQA, and the manufacturer bytes stay as read from the target card so the card remains discoverable.
 */
internal fun buildManufacturerBlock(originalBlock0: ByteArray, uid: ByteArray): ByteArray {
    require(originalBlock0.size == ManufacturerBlockSize) { "Manufacturer block must be 16 bytes" }
    require(canWriteUidToMagicCard(uid)) { "UID must be 4 bytes and not start with 0x88" }

    val block = originalBlock0.copyOf()
    uid.copyInto(block, destinationOffset = 0)
    block[4] = (uid[0].toInt() xor uid[1].toInt() xor uid[2].toInt() xor uid[3].toInt()).toByte()
    return block
}
