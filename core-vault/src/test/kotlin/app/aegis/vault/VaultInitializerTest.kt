package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class VaultInitializerTest {
    private class MemoryIO : ChunkIO {
        private val chunks = mutableMapOf<Int, ByteArray>()
        private var sizeBytes = 0L
        override fun readChunk(i: Int): ByteArray = chunks[i]?.copyOf() ?: ByteArray(Constants.CHUNK)
        override fun writeChunk(i: Int, b: ByteArray) {
            chunks[i] = b.copyOf()
            val end = (i + 1).toLong() * Constants.CHUNK
            if (end > sizeBytes) sizeBytes = end
        }
        override fun fsync() {}
        override fun size(): Long = sizeBytes
    }

    private val fastKdf = object : Argon2 {
        override fun derive(pass: CharArray, salt: ByteArray, params: Argon2Params): ByteArray =
            ByteArray(32) { idx -> ((pass.getOrNull(idx % pass.size)?.code ?: 0) xor salt[idx % salt.size].toInt()).toByte() }
    }

    private val xorAead = object : Aead {
        override fun seal(key: ByteArray, nonce: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
            val out = ByteArray(plain.size + 16)
            for (i in plain.indices) out[i] = (plain[i].toInt() xor key[i % key.size].toInt() xor nonce[i % nonce.size].toInt()).toByte()
            val tag = Sha256Digest().hmacSha256(key, nonce + aad + out.copyOf(plain.size))
            System.arraycopy(tag, 0, out, plain.size, 16)
            return out
        }
        override fun verify(key: ByteArray, nonce: ByteArray, cipher: ByteArray, aad: ByteArray): Boolean = openOrNull(key, nonce, cipher, aad) != null
        override fun openOrNull(key: ByteArray, nonce: ByteArray, cipher: ByteArray, aad: ByteArray): ByteArray? {
            if (cipher.size < 16) return null
            val bodyLen = cipher.size - 16
            if (!Sha256Digest().hmacSha256(key, nonce + aad + cipher.copyOf(bodyLen)).copyOf(16).contentEquals(cipher.copyOfRange(bodyLen, cipher.size))) return null
            return ByteArray(bodyLen) { i -> (cipher[i].toInt() xor key[i % key.size].toInt() xor nonce[i % nonce.size].toInt()).toByte() }
        }
    }

    @Test
    fun `initialize creates valid 16MiB container openable by primary and secondary pass and duress triggers Duress`() {
        val io = MemoryIO()
        val primary = "abacus abdomen abide abiding ability ablaze able".toCharArray()
        val backup = "aboard abolish abound about above absent absorb".toCharArray()
        val duress = "abstract absurd abuse academic academy accent accept".toCharArray()
        val progress = mutableListOf<Int>()

        VaultInitializer.initialize(
            io = io, primaryPass = primary, kdf = fastKdf, aead = xorAead,
            random = FixedRandom(42L), bucketMiB = 16, secondaryPass = backup, duressPass = duress,
            onProgress = { progress.add(it) }
        )

        assertEquals(16L * 1024L * 1024L, io.size())
        assertEquals(100, progress.last())

        val ok1 = Vault.open(primary, io, fastKdf, xorAead, FixedRandom(1L))
        assertTrue(ok1 is Vault.OpenResult.Ok)
        assertEquals(1L, (ok1 as Vault.OpenResult.Ok).seq)
        assertTrue(Vault.open(backup, io, fastKdf, xorAead, FixedRandom(2L)) is Vault.OpenResult.Ok)
        assertTrue(Vault.open(duress, io, fastKdf, xorAead, FixedRandom(3L)) is Vault.OpenResult.Duress)
    }
}
