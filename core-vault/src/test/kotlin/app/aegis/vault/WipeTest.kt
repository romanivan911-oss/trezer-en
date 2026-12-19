package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WipeTest {
    private class MemoryIO(totalChunks: Int = 6) : ChunkIO {
        private val map = mutableMapOf<Int, ByteArray>()
        private val size = totalChunks.toLong() * Constants.CHUNK
        override fun readChunk(i: Int): ByteArray = map[i]?.copyOf() ?: ByteArray(Constants.CHUNK)
        override fun writeChunk(i: Int, b: ByteArray) { map[i] = b.copyOf() }
        override fun fsync() {}
        override fun size(): Long = size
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

    private fun sealSlot(c0: ByteArray, slotIdx: Int, pass: CharArray, secret32: ByteArray) {
        val header = Header.fromBytes(c0.copyOf(Constants.HEADER))
        val kek = fastKdf.derive(pass, header.salt, header.argon2Params)
        val slot = ByteArray(Constants.SLOT_SIZE).apply { this[0] = 1 }
        val nonce = ByteArray(24) { (0x20 + slotIdx).toByte() }
        System.arraycopy(nonce, 0, slot, 48, 24)
        val aad = ByteBuffer.allocate(51).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(Constants.MAGIC.toByteArray(Charsets.UTF_8)); putShort(Constants.VERSION.toShort()); put(slotIdx.toByte()); put(slot, 36, 12); put(header.geomHash)
        }.array()
        System.arraycopy(xorAead.seal(kek, nonce, secret32, aad), 0, slot, 72, 48)
        System.arraycopy(slot, 0, c0, 128 + slotIdx * Constants.SLOT_SIZE, Constants.SLOT_SIZE)
    }

    @Test
    fun `duress slot triggers Duress result and wipe destroys slots and returns Wiped`() {
        val file = File.createTempFile("aegis_wipe", ".bin").apply { deleteOnExit() }
        Vault.create(file, "unused".toByteArray(), FixedRandom(1L))
        val io = MemoryIO(totalChunks = 6)
        val c0 = ByteArray(Constants.CHUNK).also { System.arraycopy(file.readBytes(), 0, it, 0, Constants.HEADER) }

        val mainPass = "primary passphrase".toCharArray()
        val duressPass = "duress passphrase".toCharArray()
        sealSlot(c0, 0, mainPass, ByteArray(32) { 0x77 })
        sealSlot(c0, 2, duressPass, WipeMarker.MARKER)
        val hb = c0.copyOf(Constants.HEADER).also { Vault.writeHeaderCrc(it) }
        System.arraycopy(hb, 0, c0, 0, Constants.HEADER)
        io.writeChunk(0, c0)

        assertTrue(Vault.open(duressPass, io, fastKdf, xorAead) is Vault.OpenResult.Duress)

        var deleted = false
        val progressSteps = mutableListOf<Float>()
        val dek = ByteArray(32) { 0x77 }
        VaultWiper.wipe(
            io = io,
            aead = xorAead,
            random = FixedRandom(99L),
            activeDek = dek,
            onProgress = { progressSteps.add(it) },
            onDeleteFile = { deleted = true }
        )

        assertTrue(deleted)
        assertEquals(1.0f, progressSteps.last())
        assertTrue(dek.all { it == 0.toByte() })

        assertTrue(Vault.open(mainPass, io, fastKdf, xorAead) is Vault.OpenResult.Wiped)
        assertTrue(Vault.open(duressPass, io, fastKdf, xorAead) is Vault.OpenResult.Wiped)
    }
}
