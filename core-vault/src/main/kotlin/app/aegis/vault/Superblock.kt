package app.aegis.vault

import java.util.zip.CRC32

data class Superblock(
    val seq: Long,
    val indexAt: Int,
    val indexLen: Int,
    val bitmapHash: ByteArray,
    val nonce: ByteArray,
    val nonce1: ByteArray = ByteArray(24)
) {
    fun toBytes(): ByteArray {
        val bytes = ByteArray(512)
        
        bytes[0] = (seq and 0xFF).toByte()
        bytes[1] = ((seq shr 8) and 0xFF).toByte()
        bytes[2] = ((seq shr 16) and 0xFF).toByte()
        bytes[3] = ((seq shr 24) and 0xFF).toByte()
        bytes[4] = ((seq shr 32) and 0xFF).toByte()
        bytes[5] = ((seq shr 40) and 0xFF).toByte()
        bytes[6] = ((seq shr 48) and 0xFF).toByte()
        bytes[7] = ((seq shr 56) and 0xFF).toByte()
        
        bytes[8] = (indexAt.toLong() and 0xFF).toByte()
        bytes[9] = ((indexAt shr 8) and 0xFF).toByte()
        bytes[10] = ((indexAt shr 16) and 0xFF).toByte()
        bytes[11] = ((indexAt shr 24) and 0xFF).toByte()
        bytes[12] = 0.toByte() // padding
        bytes[13] = 0.toByte() // padding
        bytes[14] = 0.toByte() // padding
        bytes[15] = 0.toByte() // padding
        
        bytes[16] = (indexLen and 0xFF).toByte()
        bytes[17] = ((indexLen shr 8) and 0xFF).toByte()
        bytes[18] = ((indexLen shr 16) and 0xFF).toByte()
        bytes[19] = ((indexLen shr 24) and 0xFF).toByte()
        
        System.arraycopy(bitmapHash, 0, bytes, 20, 32)
        
        System.arraycopy(nonce, 0, bytes, 52, 24)
        if (nonce1.size == 24) System.arraycopy(nonce1, 0, bytes, 76, 24)
        
        val crc = CRC32()
        crc.update(bytes, 0, 508)
        val crcValue = crc.value
        
        bytes[508] = (crcValue and 0xFF).toByte()
        bytes[509] = ((crcValue shr 8) and 0xFF).toByte()
        bytes[510] = ((crcValue shr 16) and 0xFF).toByte()
        bytes[511] = ((crcValue shr 24) and 0xFF).toByte()
        
        return bytes
    }
    
    companion object {
        fun fromBytesOrNull(bytes: ByteArray): Superblock? {
            if (bytes.size != 512) return null
            
            val crc = CRC32()
            crc.update(bytes, 0, 508)
            val actualCrc = crc.value
            val expectedCrc = bytes.readIntBe(508).toLong() and 0xFFFFFFFFL
            
            if (actualCrc != expectedCrc) return null
            
            val seq = bytes.readLongBe(0)
            val indexAt = bytes.readIntBe(8)
            val indexLen = bytes.readIntBe(16)
            
            val bitmapHash = ByteArray(32)
            System.arraycopy(bytes, 20, bitmapHash, 0, 32)
            
            val nonce = ByteArray(24)
            System.arraycopy(bytes, 52, nonce, 0, 24)
            val nonce1 = ByteArray(24)
            System.arraycopy(bytes, 76, nonce1, 0, 24)
            
            return Superblock(seq, indexAt, indexLen, bitmapHash, nonce, nonce1)
        }
        
        fun pickLatest(sbA: ByteArray, sbB: ByteArray): Superblock? {
            val superblockA = fromBytesOrNull(sbA)
            val superblockB = fromBytesOrNull(sbB)
            
            when {
                superblockA != null && superblockB != null -> {
                    return if (superblockA.seq >= superblockB.seq) superblockA else superblockB
                }
                superblockA != null -> {
                    return superblockA
                }
                superblockB != null -> {
                    return superblockB
                }
                else -> {
                    return null
                }
            }
        }
    }
}

private fun ByteArray.readIntBe(offset: Int): Int {
    return (this[offset].toInt() and 0xff) or
           ((this[offset + 1].toInt() and 0xff) shl 8) or
           ((this[offset + 2].toInt() and 0xff) shl 16) or
           ((this[offset + 3].toInt() and 0xff) shl 24)
}

private fun ByteArray.readLongBe(offset: Int): Long {
    return (this[offset].toLong() and 0xFF) or
           ((this[offset + 1].toLong() and 0xFF) shl 8) or
           ((this[offset + 2].toLong() and 0xFF) shl 16) or
           ((this[offset + 3].toLong() and 0xFF) shl 24) or
           ((this[offset + 4].toLong() and 0xFF) shl 32) or
           ((this[offset + 5].toLong() and 0xFF) shl 40) or
           ((this[offset + 6].toLong() and 0xFF) shl 48) or
           ((this[offset + 7].toLong() and 0xFF) shl 56)
}
