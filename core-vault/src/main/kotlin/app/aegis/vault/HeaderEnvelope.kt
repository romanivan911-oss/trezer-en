package app.aegis.vault

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

interface PoolKeyProvider {
    fun hmacSha256(data: ByteArray): ByteArray
    fun securityLevel(): String = "SOFTWARE"
}

class SoftwarePoolKeyProvider(private val masterSeed: ByteArray) : PoolKeyProvider {
    override fun hmacSha256(data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(masterSeed, "HmacSHA256"))
        return mac.doFinal(data)
    }
}

object HeaderEnvelope {
    private val AAD_PREFIX = "trezer-hdr".toByteArray(StandardCharsets.UTF_8)
    private val IKM_LABEL = "trezer-pool-mask-ikm-v1".toByteArray(StandardCharsets.UTF_8)
    private val HKDF_INFO = "trezer-header-aead-v3".toByteArray(StandardCharsets.UTF_8)

    fun deriveMaskKey(provider: PoolKeyProvider): ByteArray {
        val ikm = provider.hmacSha256(IKM_LABEL)
        return try {
            val prkMac = Mac.getInstance("HmacSHA256")
            prkMac.init(SecretKeySpec(ByteArray(32), "HmacSHA256"))
            val prk = prkMac.doFinal(ikm)
            try {
                val okmMac = Mac.getInstance("HmacSHA256")
                okmMac.init(SecretKeySpec(prk, "HmacSHA256"))
                okmMac.update(HKDF_INFO)
                okmMac.update(0x01.toByte())
                okmMac.doFinal()
            } finally { prk.fill(0) }
        } finally { ikm.fill(0) }
    }

    fun deriveSlotTag(provider: PoolKeyProvider, saltGlobal: ByteArray, domain: String, normUtf8: ByteArray): ByteArray {
        val buf = ByteArray(saltGlobal.size + domain.length + normUtf8.size)
        System.arraycopy(saltGlobal, 0, buf, 0, saltGlobal.size)
        val dom = domain.toByteArray(StandardCharsets.UTF_8)
        System.arraycopy(dom, 0, buf, saltGlobal.size, dom.size)
        System.arraycopy(normUtf8, 0, buf, saltGlobal.size + dom.size, normUtf8.size)
        return try { provider.hmacSha256(buf) } finally { buf.fill(0) }
    }

    fun aadForIndex(fileIndex: Int): ByteArray =
        ByteBuffer.allocate(AAD_PREFIX.size + 4).order(ByteOrder.LITTLE_ENDIAN).put(AAD_PREFIX).putInt(fileIndex).array()

    fun scrubUnusedZones(hb: ByteArray, random: RandomSource) {
        for (slotIdx in 0 until Constants.SLOT_COUNT) {
            val off = 128 + slotIdx * Constants.SLOT_SIZE
            if ((hb[off].toInt() and 0xFF) == 0) {
                val noise = random.bytes(Constants.SLOT_SIZE)
                noise[0] = 0
                System.arraycopy(noise, 0, hb, off, Constants.SLOT_SIZE)
            } else {
                System.arraycopy(random.bytes(3), 0, hb, off + 1, 3)
                System.arraycopy(random.bytes(8), 0, hb, off + 120, 8)
            }
        }
        System.arraycopy(random.bytes(384), 0, hb, 640, 384)
        System.arraycopy(random.bytes(Constants.CRC_AT - 2048), 0, hb, 2048, Constants.CRC_AT - 2048)
    }

    fun seal(plainHeader8192: ByteArray, fileIndex: Int, provider: PoolKeyProvider, aead: Aead, random: RandomSource): ByteArray {
        val key = deriveMaskKey(provider)
        return try { sealWithKey(plainHeader8192, fileIndex, key, aead, random) } finally { key.fill(0) }
    }

    fun sealWithKey(plainHeader8192: ByteArray, fileIndex: Int, maskKey: ByteArray, aead: Aead, random: RandomSource): ByteArray {
        val pt = plainHeader8192.copyOf(Constants.HEADER)
        scrubUnusedZones(pt, random)
        Vault.writeHeaderCrc(pt)
        val nonce = random.bytes(Constants.ENVELOPE_NONCE_SIZE)
        return try {
            val ctAndTag = aead.seal(maskKey, nonce, pt, aadForIndex(fileIndex))
            ByteArray(Constants.ENVELOPE_TOTAL_SIZE).apply {
                System.arraycopy(nonce, 0, this, 0, Constants.ENVELOPE_NONCE_SIZE)
                System.arraycopy(ctAndTag, 0, this, Constants.ENVELOPE_NONCE_SIZE, ctAndTag.size)
            }
        } finally {
            pt.fill(0)
        }
    }

    fun openOrNull(envelope8232: ByteArray, fileIndex: Int, provider: PoolKeyProvider, aead: Aead): ByteArray? {
        if (envelope8232.size < Constants.ENVELOPE_TOTAL_SIZE) return null
        val nonce = envelope8232.copyOfRange(0, Constants.ENVELOPE_NONCE_SIZE)
        val ctAndTag = envelope8232.copyOfRange(Constants.ENVELOPE_NONCE_SIZE, Constants.ENVELOPE_TOTAL_SIZE)
        val key = deriveMaskKey(provider)
        return try {
            val plain = aead.openOrNull(key, nonce, ctAndTag, aadForIndex(fileIndex)) ?: return null
            if (plain.size != Constants.HEADER || !Vault.verifyHeaderCrc(plain)) {
                plain.fill(0); null
            } else plain
        } finally {
            key.fill(0)
        }
    }
}
