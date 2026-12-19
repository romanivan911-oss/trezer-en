package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SlotChangeTest {
    private class SnapshotChunkIO(private val chunkCount: Int) : ChunkIO {
        private val chunks = Array(chunkCount) { ByteArray(Constants.CHUNK) }
        var recordSnapshots = false
        val writeSnapshots = mutableListOf<Array<ByteArray>>()
        var failOnWriteNumber: Int = -1
        private var writeCounter: Int = 0

        override fun readChunk(i: Int): ByteArray = chunks[i].copyOf()

        override fun writeChunk(i: Int, b: ByteArray) {
            writeCounter++
            if (failOnWriteNumber == writeCounter) {
                throw RuntimeException("Simulated power loss on write #$writeCounter")
            }
            chunks[i] = b.copyOf()
            if (recordSnapshots) writeSnapshots.add(Array(chunkCount) { idx -> chunks[idx].copyOf() })
        }

        override fun fsync() = Unit
        override fun size(): Long = chunkCount.toLong() * Constants.CHUNK

        fun restoreFrom(snap: Array<ByteArray>): ChunkIO = object : ChunkIO {
            override fun readChunk(i: Int): ByteArray = snap[i].copyOf()
            override fun writeChunk(i: Int, b: ByteArray) = Unit
            override fun fsync() = Unit
            override fun size(): Long = chunkCount.toLong() * Constants.CHUNK
        }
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
    fun `step 22_7 power loss during atomic slot change always opens with either old or new phrase`() {
        val totalChunks = (16 * 1024 * 1024) / Constants.CHUNK
        val io = SnapshotChunkIO(totalChunks)
        val oldPass = "abacus abdomen abide abiding ability ablaze able".toCharArray()
        val newPass = "aboard abolish abound about above absent absorb".toCharArray()

        VaultInitializer.initialize(io, oldPass, fastKdf, xorAead, FixedRandom(100L), bucketMiB = 16)
        val opened = Vault.open(oldPass, io, fastKdf, xorAead, FixedRandom(101L)) as Vault.OpenResult.Ok
        val session = opened.session

        io.recordSnapshots = true
        val beforeChangeSnapIdx = io.writeSnapshots.size
        val res = session.changePrimaryPassphrase(oldPass, newPass, fastKdf)
        assertEquals(VaultSession.SlotOpResult.Ok, res)

        val changeSnapshots = io.writeSnapshots.subList(beforeChangeSnapIdx, io.writeSnapshots.size)
        assertEquals(3, changeSnapshots.size)

        for ((stepIdx, snap) in changeSnapshots.withIndex()) {
            val snapIo = io.restoreFrom(snap)
            val byOld = Vault.open(oldPass, snapIo, fastKdf, xorAead, FixedRandom(200L + stepIdx))
            val byNew = Vault.open(newPass, snapIo, fastKdf, xorAead, FixedRandom(300L + stepIdx))
            assertTrue(
                byOld is Vault.OpenResult.Ok || byNew is Vault.OpenResult.Ok,
                "At intermediate step ${stepIdx + 1} container must open with old or new passphrase"
            )
            (byOld as? Vault.OpenResult.Ok)?.session?.close()
            (byNew as? Vault.OpenResult.Ok)?.session?.close()
        }
        session.close()
    }

    @Test
    fun `step 22_5 setting duress phrase equal to primary phrase by KEK is rejected`() {
        val totalChunks = (16 * 1024 * 1024) / Constants.CHUNK
        val io = SnapshotChunkIO(totalChunks)
        val primaryPass = "abacus abdomen abide abiding ability ablaze able".toCharArray()

        VaultInitializer.initialize(io, primaryPass, fastKdf, xorAead, FixedRandom(10L), bucketMiB = 16)
        val opened = Vault.open(primaryPass, io, fastKdf, xorAead, FixedRandom(11L)) as Vault.OpenResult.Ok
        val session = opened.session

        val res = session.setDuressPassphrase(primaryPass, primaryPass.copyOf(), fastKdf)
        assertEquals(VaultSession.SlotOpResult.SameAsPrimary, res)
        assertFalse(session.isSlotConfigured(2))
        session.close()
    }
}
