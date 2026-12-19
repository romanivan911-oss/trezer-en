package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CrashTest {
    private class PowerLossException : IOException("Simulated power loss")

    private class FailingIO(
        private val chunks: MutableMap<Int, ByteArray>,
        private var sizeBytes: Long,
        private val failAtOp: Int
    ) : ChunkIO {
        var opCount = 0
            private set

        fun snapshot(): Pair<MutableMap<Int, ByteArray>, Long> =
            chunks.mapValuesTo(mutableMapOf()) { it.value.copyOf() } to sizeBytes

        override fun readChunk(i: Int): ByteArray = chunks[i]?.copyOf() ?: ByteArray(Constants.CHUNK)

        override fun writeChunk(i: Int, b: ByteArray) {
            opCount++
            if (failAtOp in 1..opCount) throw PowerLossException()
            chunks[i] = b.copyOf()
            val end = (i + 1).toLong() * Constants.CHUNK
            if (end > sizeBytes) sizeBytes = end
        }

        override fun fsync() {
            opCount++
            if (failAtOp in 1..opCount) throw PowerLossException()
        }

        override fun size(): Long = sizeBytes
    }

    private val fastKdf = object : Argon2 {
        override fun derive(pass: CharArray, salt: ByteArray, params: Argon2Params): ByteArray = ByteArray(32) { 0x33 }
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

    private fun createBaseVault(pass: CharArray): FailingIO {
        val file = File.createTempFile("aegis_crash", ".bin").apply { deleteOnExit() }
        Vault.create(file, "unused".toByteArray(), FixedRandom(11L))
        val c0 = ByteArray(Constants.CHUNK).also {
            val raw = file.readBytes()
            System.arraycopy(raw, 0, it, 0, minOf(raw.size, Constants.CHUNK))
        }
        val io = FailingIO(mutableMapOf(0 to c0), 16L * Constants.CHUNK, failAtOp = 0)
        val header = Header.fromBytes(c0.copyOf(Constants.HEADER))
        val kek = fastKdf.derive(pass, header.salt, header.argon2Params)
        val dek = ByteArray(32) { 0x77 }

        val slot = ByteArray(Constants.SLOT_SIZE).apply { this[0] = 1 }
        val slotNonce = ByteArray(24) { 0x12 }
        System.arraycopy(slotNonce, 0, slot, 48, 24)
        val aad = ByteBuffer.allocate(51).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(Constants.MAGIC.toByteArray(Charsets.UTF_8)); putShort(Constants.VERSION.toShort()); put(0.toByte()); put(slot, 36, 12); put(header.geomHash)
        }.array()
        System.arraycopy(xorAead.seal(kek, slotNonce, dek, aad), 0, slot, 72, 48)
        System.arraycopy(slot, 0, c0, 128, Constants.SLOT_SIZE)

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
        val sbA = Superblock(1L, 1, 2, Sha256Digest().sha256(emptyIdx), ByteArray(24) { 0x55 }).toBytes()
        System.arraycopy(sbA, 0, c0, Constants.SB_A_AT, Constants.SB_SIZE)
        val hb = c0.copyOf(Constants.HEADER).also { Vault.writeHeaderCrc(it) }
        System.arraycopy(hb, 0, c0, 0, Constants.HEADER)
        io.writeChunk(0, c0)

        val s1 = (Vault.open(pass, io, fastKdf, xorAead, FixedRandom(20L)) as Vault.OpenResult.Ok).session
        assertTrue(s1.commit(listOf(CommitFile("v1.txt", 1, "version-one".toByteArray(), 100L))) is CommitResult.Ok)
        return io
    }

    @Test
    fun commitSurvivesPowerLossAtEveryWriteAndFsyncStep() {
        val pass = "crash test phrase".toCharArray()
        val baseIo = createBaseVault(pass)
        val (baseChunks, baseSize) = baseIo.snapshot()

        val probeIo = FailingIO(baseChunks.mapValuesTo(mutableMapOf()) { it.value.copyOf() }, baseSize, failAtOp = 0)
        val probeSession = (Vault.open(pass, probeIo, fastKdf, xorAead, FixedRandom(30L)) as Vault.OpenResult.Ok).session
        val totalOps = probeIo.opCount.let { before ->
            probeSession.commit(listOf(CommitFile("v2.txt", 1, "version-two".toByteArray(), 200L)), deletedNames = setOf("v1.txt"))
            probeIo.opCount - before
        }
        assertTrue(totalOps >= 6)

        for (failStep in 1..totalOps) {
            val crashIo = FailingIO(baseChunks.mapValuesTo(mutableMapOf()) { it.value.copyOf() }, baseSize, failAtOp = Int.MAX_VALUE)
            val session = (Vault.open(pass, crashIo, fastKdf, xorAead, FixedRandom(30L)) as Vault.OpenResult.Ok).session
            val opsBeforeCommit = crashIo.opCount
            val limitedIo = FailingIO(crashIo.snapshot().first, baseSize, failAtOp = failStep)
            val sessionWithLimit = (Vault.open(pass, limitedIo, fastKdf, xorAead, FixedRandom(30L)) as Vault.OpenResult.Ok).session
            assertEquals(opsBeforeCommit, limitedIo.opCount)

            var crashed = false
            try {
                sessionWithLimit.commit(listOf(CommitFile("v2.txt", 1, "version-two".toByteArray(), 200L)), deletedNames = setOf("v1.txt"))
            } catch (_: PowerLossException) {
                crashed = true
            }
            assertTrue(crashed, "Expected PowerLossException at step $failStep")

            val recoveryIo = FailingIO(limitedIo.snapshot().first, baseSize, failAtOp = 0)
            val reopened = Vault.open(pass, recoveryIo, fastKdf, xorAead, FixedRandom(40L))
            assertTrue(reopened is Vault.OpenResult.Ok, "Vault became unreadable at step $failStep: $reopened")
            val ok = reopened as Vault.OpenResult.Ok
            if (ok.seq == 2L) {
                assertArrayEquals("version-one".toByteArray(), ok.session.readFile("v1.txt"))
                assertNull(ok.session.readFile("v2.txt"))
            } else {
                assertEquals(3L, ok.seq)
                assertNull(ok.session.readFile("v1.txt"))
                assertArrayEquals("version-two".toByteArray(), ok.session.readFile("v2.txt"))
            }
        }
    }

    @Test
    fun partialSuperblockWriteFallsBackToPreviousCopy() {
        val pass = "crash test phrase".toCharArray()
        val baseIo = createBaseVault(pass)
        val (chunks, size) = baseIo.snapshot()
        val c0 = chunks[0]!!
        val brokenSbA = Superblock(3L, 10, 2, ByteArray(32) { 0x09 }, ByteArray(24) { 0x08 }).toBytes().also {
            it[508] = (it[508].toInt() xor 0xFF).toByte()
        }
        System.arraycopy(brokenSbA, 0, c0, Constants.SB_A_AT, Constants.SB_SIZE)
        val hb = c0.copyOf(Constants.HEADER).also { Vault.writeHeaderCrc(it) }
        System.arraycopy(hb, 0, c0, 0, Constants.HEADER)

        val io = FailingIO(chunks, size, failAtOp = 0)
        val reopened = Vault.open(pass, io, fastKdf, xorAead, FixedRandom(50L))
        assertTrue(reopened is Vault.OpenResult.Ok)
        val ok = reopened as Vault.OpenResult.Ok
        assertEquals(2L, ok.seq)
        assertArrayEquals("version-one".toByteArray(), ok.session.readFile("v1.txt"))
    }
}
