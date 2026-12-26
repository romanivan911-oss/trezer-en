package app.aegis.vault

import java.security.MessageDigest

data class Header(
    val magic: ByteArray,
    val version: Int,
    val geomHash: ByteArray,
    val salt: ByteArray,
    val argon2Params: Argon2Params,
    val encryptedKey: ByteArray
) {
    companion object {
        private const val MAGIC_LENGTH = 4
        private const val VERSION_LENGTH = 4
        private const val GEOM_HASH_LENGTH = 32
        private const val SALT_LENGTH = 16
        private const val ARGON2_PARAMS_LENGTH = 12
        private const val ENCRYPTED_KEY_LENGTH = 32

        fun fromBytes(bytes: ByteArray): Header {
            require(bytes.size >= Constants.HEADER) { "Header must be at least ${Constants.HEADER} bytes" }
            
            val magic = bytes.copyOfRange(0, MAGIC_LENGTH)
            require(String(magic) == Constants.MAGIC) { "Invalid magic number" }
            
            val version = bytes.getInt(4)
            require(version == Constants.VERSION) { "Unsupported version" }
            
            val geomHash = bytes.copyOfRange(24, 56)
            val salt = bytes.copyOfRange(56, 72)
            val argon2Params = Argon2Params(
                bytes.getInt(72),
                bytes.getInt(76),
                bytes.getInt(80)
            )
            val encryptedKey = bytes.copyOfRange(84, 116)
            
            return Header(magic, version, geomHash, salt, argon2Params, encryptedKey)
        }
        
        fun toBytes(header: Header): ByteArray {
            val result = ByteArray(Constants.HEADER)
            
            // MAGIC
            System.arraycopy(header.magic, 0, result, 0, MAGIC_LENGTH)
            
            // VERSION
            result.putInt(4, header.version)
            
            
            // salt
            System.arraycopy(header.salt, 0, result, 56, SALT_LENGTH)
            
            // argon2Params
            result.putInt(72, header.argon2Params.mKib)
            result.putInt(76, header.argon2Params.t)
            result.putInt(80, header.argon2Params.p)
            
            // encryptedKey
            System.arraycopy(header.encryptedKey, 0, result, 84, ENCRYPTED_KEY_LENGTH)
            
            return result
        }
        
        fun readCreatedSeq(header: ByteArray): Long {
            if (header.size < 24) return 0L
            return java.nio.ByteBuffer.wrap(header, 16, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).long
        }

        fun writeCreatedSeq(header: ByteArray, seq: Long) {
            if (header.size >= 24) {
                java.nio.ByteBuffer.wrap(header, 16, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(seq)
            }
        }

        fun calculateGeomHash(header: ByteArray): ByteArray {
            require(header.size >= Constants.HEADER) { "Header must be at least ${Constants.HEADER} bytes" }
            
            // P0-5: createdSeq (bytes 16..24) is outside the geometry — changing it must not break opening.
            val prefix = header.copyOfRange(0, 16)
            val suffix = header.copyOfRange(88, 128)
            
            val combined = prefix + suffix
            
            return MessageDigest.getInstance("SHA-256").digest(combined)
        }
        
        fun testGeomHashBehavior() {
            val baseHeader = Header(
                magic = Constants.MAGIC.toByteArray(Charsets.UTF_8),
                version = Constants.VERSION,
                geomHash = ByteArray(32) { 0 },
                salt = ByteArray(16) { 1 },
                argon2Params = Argon2Params(1024, 2, 1),
                encryptedKey = ByteArray(32) { 2 }
            )
            
            val headerWithDifferentBucket = baseHeader.copy(
                argon2Params = Argon2Params(2048, 2, 1)
            )
            
            val bytes1 = toBytes(baseHeader)
            val bytes2 = toBytes(headerWithDifferentBucket)
            
            val geomHash1 = calculateGeomHash(bytes1)
            val geomHash2 = calculateGeomHash(bytes2)
            
            assert(geomHash1.contentEquals(geomHash2)) { "Changing bucketMiB must not alter geomHash" }
            
            val headerWithDifferentSalt = baseHeader.copy(
                salt = ByteArray(16) { 3 }
            )
            
            val bytes3 = toBytes(baseHeader)
            val bytes4 = toBytes(headerWithDifferentSalt)
            
            val geomHash3 = calculateGeomHash(bytes3)
            val geomHash4 = calculateGeomHash(bytes4)
            
            assert(!geomHash3.contentEquals(geomHash4)) { "Changing salt must change geomHash" }
            
            val headerWithDifferentSlot = baseHeader.copy(
                encryptedKey = ByteArray(32) { 4 }
            )
            
            val bytes5 = toBytes(baseHeader)
            val bytes6 = toBytes(headerWithDifferentSlot)
            
            val geomHash5 = calculateGeomHash(bytes5)
            val geomHash6 = calculateGeomHash(bytes6)
            
            assert(geomHash5.contentEquals(geomHash6)) { "Changing slot must not alter geomHash" }
            
            val headerWithDifferentNonce = baseHeader.copy(
                argon2Params = Argon2Params(1024, 3, 1)
            )
            
            val bytes7 = toBytes(baseHeader)
            val bytes8 = toBytes(headerWithDifferentNonce)
            
            val geomHash7 = calculateGeomHash(bytes7)
            val geomHash8 = calculateGeomHash(bytes8)
            
            assert(!geomHash7.contentEquals(geomHash8)) { "Changing baseNonce must change geomHash" }
        }
    }
    
    fun toBytes(): ByteArray {
        return Header.toBytes(this)
    }
}

private fun ByteArray.getInt(index: Int): Int {
    return (this[index].toInt() and 0xff) or
           ((this[index + 1].toInt() and 0xff) shl 8) or
           ((this[index + 2].toInt() and 0xff) shl 16) or
           ((this[index + 3].toInt() and 0xff) shl 24)
}

private fun ByteArray.putInt(index: Int, value: Int) {
    this[index] = (value and 0xff).toByte()
    this[index + 1] = (value shr 8 and 0xff).toByte()
    this[index + 2] = (value shr 16 and 0xff).toByte()
    this[index + 3] = (value shr 24 and 0xff).toByte()
}
