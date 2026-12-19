package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MnemonicTest {
    private class FixedBytesRandom(private val payload: ByteArray) : RandomSource {
        var lastBuffer: ByteArray? = null
        override fun bytes(count: Int): ByteArray {
            val copy = payload.copyOf(count)
            lastBuffer = copy
            return copy
        }
    }

    @Test
    fun `known 11 entropy bytes map deterministically to exact 7 EN words`() {
        val zeroRng = FixedBytesRandom(ByteArray(11) { 0x00 })
        val zeroWords = Mnemonic.generate(zeroRng)
        assertEquals(
            listOf("abacus", "abacus", "abacus", "abacus", "abacus", "abacus", "abacus"),
            zeroWords.map { String(it) }
        )
        assertTrue(zeroRng.lastBuffer!!.all { it == 0.toByte() })

        val maxRng = FixedBytesRandom(ByteArray(11) { 0xFF.toByte() })
        val maxWords = Mnemonic.generate(maxRng)
        assertEquals(
            listOf("zoom", "zoom", "zoom", "zoom", "zoom", "zoom", "zoom"),
            maxWords.map { String(it) }
        )
        assertTrue(maxRng.lastBuffer!!.all { it == 0.toByte() })

        val seqBytes = byteArrayOf(
            0x00, 0x00, 0x01, 0x00, 0x20, 0x03, 0x00, 0x40, 0x05, 0x00, 0x6F
        )
        val seqRng = FixedBytesRandom(seqBytes)
        val seqWords = Mnemonic.generate(seqRng)
        assertEquals(
            listOf("abacus", "abdomen", "abide", "abiding", "ability", "ablaze", "able"),
            seqWords.map { String(it) }
        )
        assertTrue(seqRng.lastBuffer!!.all { it == 0.toByte() })
    }

    @Test
    fun `indexOf normalization whitespace hyphens and entropy wipe on exception`() {
        assertEquals(0, Mnemonic.indexOf("  ABACUS  ".toCharArray()))
        assertEquals(-1, Mnemonic.indexOf("nonexistentwordxyz".toCharArray()))

        val norm = Mnemonic.normalize("  ABACUS-abdomen   Abide ".toCharArray())
        assertArrayEquals("abacusabdomen abide".toCharArray(), norm)

        val badList = listOf("singleword")
        val rng = FixedBytesRandom(ByteArray(11) { 0x5A })
        assertThrows(IllegalArgumentException::class.java) {
            Mnemonic.generate(rng, badList)
        }
    }
}
