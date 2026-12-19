package app.aegis.vault

import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec


interface Aead {
    
    fun seal(key: ByteArray, nonce: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray

    
    fun verify(key: ByteArray, nonce: ByteArray, cipher: ByteArray, aad: ByteArray): Boolean

    
    fun openOrNull(key: ByteArray, nonce: ByteArray, cipher: ByteArray, aad: ByteArray): ByteArray?
}


class AesGcm : Aead {
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val tagLength = 128

    override fun seal(key: ByteArray, nonce: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
        val secretKey = SecretKeySpec(key, "AES")
        val gcmSpec = GCMParameterSpec(tagLength, nonce)
        
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, gcmSpec)
        cipher.updateAAD(aad)
        
        return cipher.doFinal(plain)
    }

    override fun verify(key: ByteArray, nonce: ByteArray, cipherText: ByteArray, aad: ByteArray): Boolean {
        return try {
            val secretKey = SecretKeySpec(key, "AES")
            val gcmSpec = GCMParameterSpec(tagLength, nonce)
            
            cipher.init(Cipher.DECRYPT_MODE, secretKey, gcmSpec)
            cipher.updateAAD(aad)
            
            val result = cipher.doFinal(cipherText)
            true
        } catch (e: Exception) {
            false
        }
    }

    override fun openOrNull(key: ByteArray, nonce: ByteArray, cipherText: ByteArray, aad: ByteArray): ByteArray? {
        return try {
            val secretKey = SecretKeySpec(key, "AES")
            val gcmSpec = GCMParameterSpec(tagLength, nonce)
            
            cipher.init(Cipher.DECRYPT_MODE, secretKey, gcmSpec)
            cipher.updateAAD(aad)
            
            cipher.doFinal(cipherText)
        } catch (e: Exception) {
            null
        }
    }
}
