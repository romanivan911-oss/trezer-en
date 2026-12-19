package app.aegis.vault

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SuperblockIndexTest {

    @Test
    fun `pickLatest chooses superblock with higher seq when both valid`() {
        val sbA = Superblock(
            seq = 10L,
            indexAt = 0,
            indexLen = 100,
            bitmapHash = ByteArray(32) { 0x01 },
            nonce = ByteArray(24) { 0x02 }
        ).toBytes()

        val sbB = Superblock(
            seq = 20L,
            indexAt = 100,
            indexLen = 150,
            bitmapHash = ByteArray(32) { 0x03 },
            nonce = ByteArray(24) { 0x04 }
        ).toBytes()

        val picked = Superblock.pickLatest(sbA, sbB)
        assertNotNull(picked)
        assertEquals(20L, picked!!.seq)
        assertEquals(100, picked.indexAt)
        assertEquals(150, picked.indexLen)
    }

    @Test
    fun `pickLatest falls back to valid superblock when other has broken CRC32`() {
        val sbValid = Superblock(
            seq = 15L,
            indexAt = 5,
            indexLen = 256,
            bitmapHash = ByteArray(32) { 0x0A },
            nonce = ByteArray(24) { 0x0B }
        ).toBytes()

        val sbCorrupted = sbValid.copyOf()
        sbCorrupted[8] = (sbCorrupted[8].toInt() xor 0xFF).toByte()

        val pickedFirst = Superblock.pickLatest(sbValid, sbCorrupted)
        assertNotNull(pickedFirst)
        assertEquals(15L, pickedFirst!!.seq)

        val pickedSecond = Superblock.pickLatest(sbCorrupted, sbValid)
        assertNotNull(pickedSecond)
        assertEquals(15L, pickedSecond!!.seq)
    }

    @Test
    fun `pickLatest returns null when both superblocks are corrupted`() {
        val sbA = ByteArray(512) { 0x00 }
        val sbB = ByteArray(512) { 0x7F }

        assertNull(Superblock.pickLatest(sbA, sbB))
    }

    @Test
    fun `indexCodec round trip preserves entries and usedChunks`() {
        val index = VaultIndex(
            entries = listOf(
                VaultEntry(
                    id = 1L,
                    name = "note_en_unicode.md",
                    format = 1,
                    chunks = listOf(1, 2, 3),
                    sizeBytes = 1024L,
                    updatedAt = 1700000000000L,
                    deleted = false
                ),
                VaultEntry(
                    id = 2L,
                    name = "archive.bin",
                    format = 2,
                    chunks = listOf(4, 5),
                    sizeBytes = 2048L,
                    updatedAt = 1700000005000L,
                    deleted = true
                )
            ),
            usedChunks = setOf(1, 2, 3, 4, 5)
        )

        val encoded = IndexCodec.encode(index)
        val decoded = IndexCodec.decodeOrNull(encoded)

        assertNotNull(decoded)
        assertEquals(index, decoded)
    }

    @Test
    fun `indexCodec round trip works for empty index`() {
        val empty = VaultIndex(emptyList(), emptySet())

        val encoded = IndexCodec.encode(empty)
        val decoded = IndexCodec.decodeOrNull(encoded)

        assertNotNull(decoded)
        assertTrue(decoded!!.entries.isEmpty())
        assertTrue(decoded.usedChunks.isEmpty())
    }

    @Test
    fun `indexCodec decodeOrNull returns null on invalid magic version or truncated payload`() {
        val index = VaultIndex(
            entries = listOf(
                VaultEntry(
                    id = 42L,
                    name = "secret.txt",
                    format = 1,
                    chunks = listOf(0, 1),
                    sizeBytes = 512L,
                    updatedAt = 1700000010000L
                )
            ),
            usedChunks = setOf(0, 1)
        )
        val encoded = IndexCodec.encode(index)

        val badMagic = encoded.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
        assertNull(IndexCodec.decodeOrNull(badMagic))

        val badVersion = encoded.copyOf().also { it[4] = 99.toByte() }
        assertNull(IndexCodec.decodeOrNull(badVersion))

        val badNameLen = encoded.copyOf().also {
            it[17] = 0xFF.toByte()
            it[18] = 0x7F.toByte()
        }
        assertNull(IndexCodec.decodeOrNull(badNameLen))

        val truncated = encoded.copyOf(encoded.size - 1)
        assertNull(IndexCodec.decodeOrNull(truncated))

        val trailingGarbage = encoded + byteArrayOf(0x01)
        assertNull(IndexCodec.decodeOrNull(trailingGarbage))
    }
}
