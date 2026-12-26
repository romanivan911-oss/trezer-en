package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

/** P0-1 / P0-5 / P0-3 / P0-4 / P1-6 / P1-7 acceptance tests. */
class P0FixesTest {

    // ------------------------------------------------------------ P0-1
    @Test
    fun `P0-1 pin is not readable from settings`() {
        val salt = ByteArray(32) { (it + 1).toByte() }
        val tag = ByteArray(32) { (it + 0x40).toByte() }
        val verifier = PinVerifier.format(salt, tag)
        val s = VaultSettings(pinVerifier = verifier)
        val encoded = String(VaultSettings.encode(s), Charsets.UTF_8)
        assertFalse(encoded.contains("pinCode="), "legacy plaintext pinCode must not be written")
        assertTrue(encoded.contains("pinVerifier=v1:"))
        val decoded = VaultSettings.decode(VaultSettings.encode(s))
        assertEquals(verifier, decoded.pinVerifier)
        assertEquals("", decoded.legacyPinCode)
        // the PIN itself never reaches the settings string
        val pin = "407318"
        assertFalse(encoded.contains(pin))
    }

    @Test
    fun `P0-1 legacy pinCode migrates once and is cleared`() {
        val legacy = "textSize=1\npinCode=407318".toByteArray(Charsets.UTF_8)
        val decoded = VaultSettings.decode(legacy)
        assertEquals("407318", decoded.legacyPinCode)
        assertEquals("", decoded.pinVerifier)
        val migrated = decoded.copy(pinVerifier = PinVerifier.format(ByteArray(32), ByteArray(32)), legacyPinCode = "")
        val out = String(VaultSettings.encode(migrated), Charsets.UTF_8)
        assertFalse(out.contains("407318"))
        assertFalse(out.contains("pinCode="))
    }

    @Test
    fun `P0-1 verifier parse rejects garbage`() {
        assertNull(PinVerifier.parse("v1:zz:zz"))
        assertNull(PinVerifier.parse("v2:00:00"))
        assertNull(PinVerifier.parse(""))
        val ok = PinVerifier.parse(PinVerifier.format(ByteArray(32) { 1 }, ByteArray(32) { 2 }))
        assertNotNull(ok)
        assertEquals(32, ok!!.first.size)
        assertEquals(32, ok.second.size)
    }

    // ------------------------------------------------------------ P0-5
    @Test
    fun `P0-5 createdSeq is outside geomHash`() {
        val hb = ByteArray(Constants.HEADER)
        System.arraycopy(Constants.MAGIC.toByteArray(Charsets.UTF_8), 0, hb, 0, 4)
        java.nio.ByteBuffer.wrap(hb).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(4, Constants.VERSION)
        for (i in 56 until 88) hb[i] = (i and 0xFF).toByte()
        Header.writeCreatedSeq(hb, 111L)
        val g1 = Header.calculateGeomHash(hb)
        Header.writeCreatedSeq(hb, 222L)
        val g2 = Header.calculateGeomHash(hb)
        assertArrayEquals(g1, g2, "changing createdSeq must not change geomHash")
    }

    // ------------------------------------------------------------ P0-3
    @Test
    fun `P0-3 empty slot is not corrupt and garbage is corrupt`() {
        val provider = SoftwarePoolKeyProvider(ByteArray(32) { 0x11 })
        val aead = AesGcm()
        val random = Csprng()

        class MemIo(private val chunk0: ByteArray) : ChunkIO {
            override fun readChunk(i: Int): ByteArray = if (i == 0) chunk0.copyOf() else ByteArray(Constants.CHUNK)
            override fun writeChunk(i: Int, b: ByteArray) {}
            override fun fsync() {}
            override fun size(): Long = Constants.CHUNK.toLong()
        }

        val empty = PoolChunkIO(MemIo(ByteArray(Constants.CHUNK)), 0, provider, aead, random)
        empty.readChunk(0)
        assertFalse(empty.isCorrupt(), "an empty slot is silence")

        val garbage = ByteArray(Constants.CHUNK) { 0x5A }
        val corrupt = PoolChunkIO(MemIo(garbage), 0, provider, aead, random)
        corrupt.readChunk(0)
        assertTrue(corrupt.isCorrupt(), "a non-empty slot without an envelope is corrupt")

        val truncated = PoolChunkIO(MemIo(ByteArray(100) { 1 }), 0, provider, aead, random)
        truncated.readChunk(0)
        assertTrue(truncated.isCorrupt(), "a truncated container is corrupt")
    }

    // ------------------------------------------------------------ P1-6
    @Test
    fun `P1-6 usb guard locks only on data modes`() {
        assertFalse(UsbGuard.shouldLock(mapOf("connected" to true, "configured" to true)), "charging must not lock")
        assertTrue(UsbGuard.shouldLock(mapOf("connected" to true, "mtp" to true)))
        assertTrue(UsbGuard.shouldLock(mapOf("ptp" to true)))
        assertTrue(UsbGuard.shouldLock(mapOf("adb" to true)))
        assertTrue(UsbGuard.shouldLock(mapOf("rndis" to true)))
        assertFalse(UsbGuard.shouldLock(mapOf("mtp" to false, "adb" to false)))
        assertFalse(UsbGuard.shouldLock(emptyMap()))
        assertFalse(UsbGuard.isAdbEnabled(0))
        assertTrue(UsbGuard.isAdbEnabled(1))
    }

    // ------------------------------------------------------------ P1-7
    @Test
    fun `P1-7 truncated guard falls back to backup and is not silently empty`() {
        val dir = Files.createTempDirectory("trezer_seq_guard").toFile()
        try {
            val pool = File(dir, "pool").apply { mkdirs() }
            val slot = File(pool, "slot_0.bin").apply { writeBytes(ByteArray(16)) }
            val storage = MultiVaultStorage(pool, keyProvider = SoftwarePoolKeyProvider(ByteArray(32) { 7 }), slotMiB = 16)
            storage.recordSeqForFile(slot, 5L)
            storage.recordSeqForFile(slot, 6L)
            val guard = File(dir, ".trezer_seq_guard")
            assertTrue(guard.isFile)
            assertEquals(6L, storage.expectedSeqForSlot(0))

            // truncate the main file — .bak must be used, not "empty"
            guard.writeText(guard.readText().take(1))
            assertEquals(5L, storage.expectedSeqForSlot(0), "a truncated guard must not disable the check")
            assertFalse(storage.seqGuardCorrupt)
            assertTrue(guard.readText().isNotBlank(), "the guard was restored from the backup")
            assertEquals(5L, storage.expectedSeqForSlot(0))

            // truncate the backup too — an honest "corrupted", not a silent "empty"
            File(dir, ".trezer_seq_guard.bak").writeText("x")
            guard.writeText("x")
            assertEquals(-1L, storage.expectedSeqForSlot(0))
            assertTrue(storage.seqGuardCorrupt)
        } finally { dir.deleteRecursively() }
    }

    // ------------------------------------------------------------ P0-1 (verifier round-trip)
    @Test
    fun `P0-1 verifier export and restore keeps pin working`() {
        val fakeKdf = object : Argon2 {
            override fun derive(pass: CharArray, salt: ByteArray, params: Argon2Params): ByteArray =
                java.security.MessageDigest.getInstance("SHA-256").digest(String(pass).toByteArray() + salt)
        }
        val v = ScreenLockVerifier(kdf = fakeKdf, random = Csprng())
        assertTrue(v.setPin("407318".toCharArray()))
        val exported = v.exportVerifier()
        assertNotNull(exported)
        assertFalse(exported!!.contains("407318"), "the PIN must not be part of the verifier")
        val v2 = ScreenLockVerifier(kdf = fakeKdf, random = Csprng())
        assertTrue(v2.restoreVerifier(exported))
        assertEquals(ScreenLockVerifier.VerifyOutcome.Valid, v2.verify("407318".toCharArray()))
        assertTrue(v2.verify("999999".toCharArray()) is ScreenLockVerifier.VerifyOutcome.Invalid)
        assertFalse(v2.restoreVerifier("v1:00:00"))
    }
}
