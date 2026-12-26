package app.aegis.vault.export

object TrezerArchiveFormat {
    const val MAGIC_PREFIX = "TRZEXP"
    const val VERSION: Int = 1
    const val MAGIC_STRING = "TRZEXP01"
    val MAGIC_BYTES: ByteArray = MAGIC_STRING.toByteArray(Charsets.UTF_8)
    const val SALT_BYTES = 16
    const val IV_BYTES = 12
    const val TAG_BYTES = 16
    const val HEADER_BYTES = 8 + SALT_BYTES + IV_BYTES // 36 bytes
    const val MIN_TOTAL_BYTES = HEADER_BYTES + TAG_BYTES // 52 bytes

    sealed interface ValidationResult {
        data class Valid(val version: Int, val salt: ByteArray, val iv: ByteArray, val ciphertextOffset: Int) : ValidationResult
        data object TooShort : ValidationResult
        data object InvalidMagic : ValidationResult
        data class UnsupportedVersion(val versionTag: String) : ValidationResult
    }

    fun inspect(bytes: ByteArray): ValidationResult {
        if (bytes.size < MIN_TOTAL_BYTES) return ValidationResult.TooShort
        val prefix = String(bytes, 0, 6, Charsets.UTF_8)
        if (prefix != MAGIC_PREFIX) return ValidationResult.InvalidMagic
        val verTag = String(bytes, 6, 2, Charsets.UTF_8)
        val ver = verTag.toIntOrNull() ?: return ValidationResult.UnsupportedVersion(verTag)
        if (ver != VERSION) return ValidationResult.UnsupportedVersion(verTag)
        val salt = bytes.copyOfRange(8, 8 + SALT_BYTES)
        val iv = bytes.copyOfRange(8 + SALT_BYTES, HEADER_BYTES)
        return ValidationResult.Valid(ver, salt, iv, HEADER_BYTES)
    }
}
