package app.aegis.vault

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec


interface Digest {
    
    fun sha256(input: ByteArray): ByteArray

    
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, len: Int): ByteArray

    
    fun hmacSha256(key: ByteArray, input: ByteArray): ByteArray
}


class Sha256Digest : Digest {
    override fun sha256(input: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(input)
    }

    override fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, len: Int): ByteArray {
        val prk = hmacSha256(salt, ikm)
        
        val output = ByteArray(len)
        var offset = 0
        var counter = 1
        val blockLen = 32
        
        while (offset < len) {
            val mac = Mac.getInstance("HmacSHA256")
            val keySpec = SecretKeySpec(prk, "HmacSHA256")
            mac.init(keySpec)
            
            val data = ByteArray(counter + info.size)
            if (counter > 1) {
                System.arraycopy(output, 0, data, 0, offset)
            }
            System.arraycopy(info, 0, data, offset, info.size)
            data[offset + info.size] = counter.toByte()
            
            val hash = mac.doFinal(data)
            val copyLength = minOf(hash.size, len - offset)
            System.arraycopy(hash, 0, output, offset, copyLength)
            offset += copyLength
            counter++
        }
        
        return output
    }

    override fun hmacSha256(key: ByteArray, input: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        val keySpec = SecretKeySpec(key, "HmacSHA256")
        mac.init(keySpec)
        return mac.doFinal(input)
    }
}
