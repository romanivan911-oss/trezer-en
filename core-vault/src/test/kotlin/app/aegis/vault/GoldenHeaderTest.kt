package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class GoldenHeaderTest {
    @Test
    fun headerLayoutAndGeomHashAreFrozen() {
        val baseHeader = Header(
            magic = Constants.MAGIC.toByteArray(Charsets.UTF_8),
            version = Constants.VERSION,
            geomHash = ByteArray(32) { 0 },
            salt = ByteArray(16) { (it + 1).toByte() },
            argon2Params = Argon2Params(65536, 3, 1),
            encryptedKey = ByteArray(32) { (it + 0x10).toByte() }
        )

        val headerBytes = baseHeader.toBytes()
        assertEquals(Constants.HEADER, headerBytes.size)
        assertEquals("AEGS", String(headerBytes.copyOfRange(0, 4), Charsets.UTF_8))

        val parsed = Header.fromBytes(headerBytes)
        assertEquals(Constants.VERSION, parsed.version)
        assertArrayEquals(baseHeader.salt, parsed.salt)
        assertArrayEquals(headerBytes, parsed.toBytes())

        val geomHash = Header.calculateGeomHash(headerBytes)
        assertEquals(32, geomHash.size)

        val withSlotAndSb = headerBytes.copyOf().also {
            for (i in 128 until 640) it[i] = 0x5A.toByte()
            for (i in 1024 until 2048) it[i] = 0x3C.toByte()
        }
        assertArrayEquals(geomHash, Header.calculateGeomHash(withSlotAndSb))
    }
}
