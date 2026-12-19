package app.aegis.vault

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

class AndroidKeystorePoolKeyProvider(private val alias: String = "trezer_pool_hmac_v3") : PoolKeyProvider {
    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        // setUserAuthenticationRequired(false): background wipe and header rotation on duress
        // must complete even immediately after the screen locks.
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setKeySize(256)
            .setUserAuthenticationRequired(false)
            .build()
        kg.init(spec)
        return kg.generateKey()
    }

    override fun hmacSha256(data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(getOrCreateKey()) }.doFinal(data)

    override fun securityLevel(): String = runCatching {
        val key = getOrCreateKey()
        val info = SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java) as? KeyInfo
        if (info == null) "UNKNOWN"
        else if (Build.VERSION.SDK_INT >= 31) when (info.securityLevel) {
            KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
            KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TEE"
            else -> "SOFTWARE"
        } else @Suppress("DEPRECATION") if (info.isInsideSecureHardware) "HARDWARE" else "SOFTWARE"
    }.getOrDefault("UNKNOWN")
}
