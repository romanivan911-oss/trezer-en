package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class TamperTest {
    private class MemoryChunkIO(initial: ByteArray = ByteArray(0), totalChunks: Int = 12) : ChunkIO {
        private val chunks = mutableMapOf<Int, ByteArray>()
        private var sizeBytes = totalChunks.toLong() * Constants.CHUNK
        init {
            if (initial.isNotEmpty()) {
                val c0 = ByteArray(Constants.CHUNK)
                System.arraycopy(initial, 0, c0, 0, minOf(initial.size, Constants.CHUNK))
                chunks[0] = c0
            }
        }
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

    private fun initContainer(pass: CharArray, totalChunks: Int = 12): MemoryChunkIO {
        val file = File.createTempFile("aegis_test", ".bin").apply { deleteOnExit() }
        Vault.create(file, "unused".toByteArray(), FixedRandom(10L))
        val io = MemoryChunkIO(file.readBytes(), totalChunks)
        val c0 = io.readChunk(0)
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
        return io
    }

    @Test
    fun tamperHeaderAndSuperblocksReturnCorrupt() {
        val pass = "test passphrase".toCharArray()
        val io1 = initContainer(pass)
        val c0 = io1.readChunk(0).also { it[10] = (it[10].toInt() xor 0x01).toByte() }
        io1.writeChunk(0, c0)
        assertTrue(Vault.open(pass, io1, fastKdf, xorAead, FixedRandom(1L)) is Vault.OpenResult.Corrupt)

        val io2 = initContainer(pass)
        val c0Sb = io2.readChunk(0).also { it[Constants.SB_A_AT + 12] = (it[Constants.SB_A_AT + 12].toInt() xor 0xFF).toByte() }
        val hb = c0Sb.copyOf(Constants.HEADER).also { Vault.writeHeaderCrc(it) }
        System.arraycopy(hb, 0, c0Sb, 0, Constants.HEADER)
        io2.writeChunk(0, c0Sb)
        assertTrue(Vault.open(pass, io2, fastKdf, xorAead, FixedRandom(2L)) is Vault.OpenResult.Corrupt)
    }

    @Test
    fun commitRoundTripOutOfSpaceAndChunkTamper() {
        val pass = "test passphrase".toCharArray()
        val io = initContainer(pass, totalChunks = 6)
        val ok = Vault.open(pass, io, fastKdf, xorAead, FixedRandom(3L)) as Vault.OpenResult.Ok

        val bigData = ByteArray(Constants.CHUNK + 100) { 0x2A }
        assertTrue(ok.session.commit(listOf(CommitFile("big.txt", 1, bigData, 1000L))) is CommitResult.OutOfSpace)
        assertEquals(1L, ok.session.seq)

        val msg = "Hello, TREZER EN!".toByteArray(Charsets.UTF_8)
        val res = ok.session.commit(listOf(CommitFile("note.md", 2, msg, 2000L)))
        assertEquals(2L, (res as CommitResult.Ok).seq)
        assertArrayEquals(msg, ok.session.readFile("note.md"))

        val reopened = Vault.open(pass, io, fastKdf, xorAead, FixedRandom(4L)) as Vault.OpenResult.Ok
        assertEquals(2L, reopened.seq)
        assertArrayEquals(msg, reopened.session.readFile("note.md"))

        val c0 = io.readChunk(0)
        val sbB = Superblock.fromBytesOrNull(c0.copyOfRange(Constants.SB_B_AT, Constants.SB_B_AT + Constants.SB_SIZE))!!
        io.writeChunk(sbB.indexAt, io.readChunk(sbB.indexAt).also { it[0] = (it[0].toInt() xor 0x01).toByte() })
        assertTrue(Vault.open(pass, io, fastKdf, xorAead, FixedRandom(5L)) is Vault.OpenResult.Corrupt)
    }
}
