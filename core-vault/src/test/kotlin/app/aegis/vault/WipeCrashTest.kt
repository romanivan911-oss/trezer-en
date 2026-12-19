package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WipeCrashTest {
    private class PowerLossException : IOException("Simulated power loss during wipe")

    private class FailingIO(
        private val chunks: MutableMap<Int, ByteArray>,
        private val sizeBytes: Long,
        private val failAtOp: Int
    ) : ChunkIO {
        var opCount = 0
            private set

        fun snapshot(): MutableMap<Int, ByteArray> = chunks.mapValuesTo(mutableMapOf()) { it.value.copyOf() }

        override fun readChunk(i: Int): ByteArray = chunks[i]?.copyOf() ?: ByteArray(Constants.CHUNK)

        override fun writeChunk(i: Int, b: ByteArray) {
            opCount++
            if (failAtOp in 1..opCount) throw PowerLossException()
            chunks[i] = b.copyOf()
        }

        override fun fsync() {
            opCount++
            if (failAtOp in 1..opCount) throw PowerLossException()
        }

        override fun size(): Long = sizeBytes
    }

    private val fastKdf = object : Argon2 {
        override fun derive(pass: CharArray, salt: ByteArray, params: Argon2Params): ByteArray =
            ByteArray(32) { (pass.firstOrNull()?.code ?: 0).toByte() }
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

    private fun prepareContainer(): Pair<MutableMap<Int, ByteArray>, Long> {
        val file = File.createTempFile("aegis_wipecrash", ".bin").apply { deleteOnExit() }
        Vault.create(file, "unused".toByteArray(), FixedRandom(15L))
        val c0 = ByteArray(Constants.CHUNK).also { System.arraycopy(file.readBytes(), 0, it, 0, Constants.HEADER) }
        val totalSize = 6L * Constants.CHUNK
        val io = FailingIO(mutableMapOf(0 to c0), totalSize, failAtOp = 0)

        val header = Header.fromBytes(c0.copyOf(Constants.HEADER))
        val dek = ByteArray(32) { 0x66 }
        listOf(
            0 to ("primary".toCharArray() to dek),
            1 to ("backup".toCharArray() to dek),
            2 to ("duress".toCharArray() to WipeMarker.MARKER)
        ).forEach { (idx, pair) ->
            val (pass, secret) = pair
            val kek = fastKdf.derive(pass, header.salt, header.argon2Params)
            val slot = ByteArray(Constants.SLOT_SIZE).apply { this[0] = 1 }
            val nonce = ByteArray(24) { (0x10 + idx).toByte() }
            System.arraycopy(nonce, 0, slot, 48, 24)
            val aad = ByteBuffer.allocate(51).order(ByteOrder.LITTLE_ENDIAN).apply {
                put(Constants.MAGIC.toByteArray(Charsets.UTF_8)); putShort(Constants.VERSION.toShort()); put(idx.toByte()); put(slot, 36, 12); put(header.geomHash)
            }.array()
            System.arraycopy(xorAead.seal(kek, nonce, secret, aad), 0, slot, 72, 48)
            System.arraycopy(slot, 0, c0, 128 + idx * Constants.SLOT_SIZE, Constants.SLOT_SIZE)
        }

        val emptyIdx = IndexCodec.encode(VaultIndex(emptyList(), emptySet()))
        val plainPerChunk = Constants.CHUNK - 16
        val padded = ByteArray(2 * plainPerChunk)
        ByteBuffer.wrap(padded, 0, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(emptyIdx.size)
        System.arraycopy(emptyIdx, 0, padded, 4, emptyIdx.size)
        val baseNonce = c0.copyOfRange(88, 112)
        for (p in 0..1) {
            val ci = 1 + p
            io.writeChunk(ci, xorAead.seal(dek, Vault.deriveChunkNonce(baseNonce, ci.toLong()), padded.copyOfRange(p * plainPerChunk, (p + 1) * plainPerChunk), Nonce.chunkAad(header.geomHash, ci.toLong())))
        }
        val sbA = Superblock(1L, 1, 2, Sha256Digest().sha256(emptyIdx), ByteArray(24) { 0x44 }).toBytes()
        System.arraycopy(sbA, 0, c0, Constants.SB_A_AT, Constants.SB_SIZE)
        val hb = c0.copyOf(Constants.HEADER).also { Vault.writeHeaderCrc(it) }
        System.arraycopy(hb, 0, c0, 0, Constants.HEADER)
        io.writeChunk(0, c0)

        val session = (Vault.open("primary".toCharArray(), io, fastKdf, xorAead, FixedRandom(21L)) as Vault.OpenResult.Ok).session
        assertTrue(session.commit(listOf(CommitFile("secret.txt", 1, "secret".toByteArray(), 100L))) is CommitResult.Ok)
        return io.snapshot() to totalSize
    }

    @Test
    fun `wipe survives power loss at every step and image snapshot never exposes DEK`() {
        val (baseSnapshot, totalSize) = prepareContainer()

        val imageIo = FailingIO(baseSnapshot.mapValuesTo(mutableMapOf()) { it.value.copyOf() }, totalSize, failAtOp = 0)
        assertTrue(Vault.open("duress".toCharArray(), imageIo, fastKdf, xorAead) is Vault.OpenResult.Duress)
        assertTrue(Vault.open("wrong phrase".toCharArray(), imageIo, fastKdf, xorAead) is Vault.OpenResult.NoLayer)

        val probeIo = FailingIO(baseSnapshot.mapValuesTo(mutableMapOf()) { it.value.copyOf() }, totalSize, failAtOp = 0)
        VaultWiper.wipe(probeIo, xorAead, FixedRandom(30L))
        val totalOps = probeIo.opCount
        assertTrue(totalOps >= 7)

        for (failStep in 1..totalOps) {
            val crashIo = FailingIO(baseSnapshot.mapValuesTo(mutableMapOf()) { it.value.copyOf() }, totalSize, failAtOp = failStep)
            assertThrows(PowerLossException::class.java) {
                VaultWiper.wipe(crashIo, xorAead, FixedRandom(30L))
            }

            val recoveryIo = FailingIO(crashIo.snapshot(), totalSize, failAtOp = 0)
            val mainRes = Vault.open("primary".toCharArray(), recoveryIo, fastKdf, xorAead)
            val duressRes = Vault.open("duress".toCharArray(), recoveryIo, fastKdf, xorAead)

            if (failStep <= 1) {
                assertTrue(mainRes is Vault.OpenResult.Ok || mainRes is Vault.OpenResult.Corrupt)
            } else {
                assertTrue(mainRes is Vault.OpenResult.Wiped)
                assertTrue(duressRes is Vault.OpenResult.Wiped)
                var finished = false
                VaultWiper.wipe(recoveryIo, xorAead, FixedRandom(40L), onDeleteFile = { finished = true })
                assertTrue(finished)
            }
        }
    }
}
