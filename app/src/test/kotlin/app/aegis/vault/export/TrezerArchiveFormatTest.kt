package app.aegis.vault.export

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TrezerArchiveFormatTest {
    @Test
    fun `valid archive header passes inspection and extracts salt and iv`() {
        val archive = VaultExport.encryptForTest("secret note".toByteArray(), "abandon ability able".toCharArray())
        val res = TrezerArchiveFormat.inspect(archive)
        assertTrue(res is TrezerArchiveFormat.ValidationResult.Valid)
        val valid = res as TrezerArchiveFormat.ValidationResult.Valid
        assertEquals(1, valid.version)
        assertEquals(TrezerArchiveFormat.SALT_BYTES, valid.salt.size)
        assertEquals(TrezerArchiveFormat.IV_BYTES, valid.iv.size)
        assertEquals(TrezerArchiveFormat.HEADER_BYTES, valid.ciphertextOffset)
    }

    @Test
    fun `corrupt magic truncated file and unsupported version are rejected`() {
        assertTrue(TrezerArchiveFormat.inspect(ByteArray(10)) is TrezerArchiveFormat.ValidationResult.TooShort)

        val badMagic = ByteArray(64) { 0x41 }
        assertTrue(TrezerArchiveFormat.inspect(badMagic) is TrezerArchiveFormat.ValidationResult.InvalidMagic)

        val futureVer = ("TRZEXP02".toByteArray() + ByteArray(60))
        val verRes = TrezerArchiveFormat.inspect(futureVer)
        assertTrue(verRes is TrezerArchiveFormat.ValidationResult.UnsupportedVersion)
        assertEquals("02", (verRes as TrezerArchiveFormat.ValidationResult.UnsupportedVersion).versionTag)
    }
}
