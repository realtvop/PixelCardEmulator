package io.github.realtvop.pixelcardemulator

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MagicCardWriterTest {
    private val originalBlock = byteArrayOf(
        0x01, 0x02, 0x03, 0x04, 0x04, 0x08, 0x04, 0x00,
        0x62, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69,
    )

    @Test
    fun block0ReplacesUidAndRecomputesBcc() {
        val uid = byteArrayOf(0xA1.toByte(), 0xB2.toByte(), 0xC3.toByte(), 0xD4.toByte())
        val block = buildManufacturerBlock(originalBlock, uid)

        assertArrayEquals(uid, block.copyOfRange(0, 4))
        assertEquals(0x04, block[4].toInt())
        assertArrayEquals(originalBlock.copyOfRange(5, 16), block.copyOfRange(5, 16))
        assertArrayEquals(
            byteArrayOf(
                0x01, 0x02, 0x03, 0x04, 0x04, 0x08, 0x04, 0x00,
                0x62, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69,
            ),
            originalBlock,
        )
    }

    @Test
    fun block0PreservesTargetSakAtqaAndManufacturerData() {
        val uid = byteArrayOf(0x12, 0x34, 0x56, 0x78)
        val block = buildManufacturerBlock(originalBlock, uid)

        assertEquals(0x08, block[5].toInt())
        assertEquals(0x04, block[6].toInt())
        assertEquals(0x00, block[7].toInt())
        assertArrayEquals(originalBlock.copyOfRange(8, 16), block.copyOfRange(8, 16))
    }

    @Test
    fun block0AcceptsOnlyFourByteUidWithoutCascadeTag() {
        assertFalse(canWriteUidToMagicCard(byteArrayOf(1, 2, 3)))
        assertFalse(canWriteUidToMagicCard(ByteArray(7)))
        assertFalse(canWriteUidToMagicCard(byteArrayOf(0x88.toByte(), 2, 3, 4)))
        assertTrue(canWriteUidToMagicCard(byteArrayOf(1, 2, 3, 4)))

        assertThrows(IllegalArgumentException::class.java) {
            buildManufacturerBlock(originalBlock, ByteArray(7))
        }
        assertThrows(IllegalArgumentException::class.java) {
            buildManufacturerBlock(originalBlock, byteArrayOf(0x88.toByte(), 2, 3, 4))
        }
        assertThrows(IllegalArgumentException::class.java) {
            buildManufacturerBlock(ByteArray(15), byteArrayOf(1, 2, 3, 4))
        }
    }

    @Test
    fun sectorKeyMustBeTwelveHexDigits() {
        assertArrayEquals(
            byteArrayOf(
                0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
                0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            ),
            parseSectorKey("ffffffffffff"),
        )
        assertNull(parseSectorKey(""))
        assertNull(parseSectorKey("FFFFFFFF"))
        assertNull(parseSectorKey("FFFFFFFFFFFFF"))
        assertNull(parseSectorKey("GGGGGGGGGGGG"))
    }
}
