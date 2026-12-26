package app.aegis.vault

/**
 * P0-1. Serialization of the screen PIN verifier: "v1:<salt hex>:<tag hex>".
 * The PIN itself is never stored in container settings — only salt and the Argon2id tag.
 */
object PinVerifier {
    private const val PREFIX = "v1"
    private const val SALT_LEN = 32
    private const val TAG_LEN = 32

    fun format(salt: ByteArray, tag: ByteArray): String = PREFIX + ":" + hex(salt) + ":" + hex(tag)

    fun parse(s: String): Pair<ByteArray, ByteArray>? {
        val parts = s.split(':')
        if (parts.size != 3 || parts[0] != PREFIX) return null
        val salt = unhex(parts[1]) ?: return null
        val tag = unhex(parts[2]) ?: return null
        if (salt.size != SALT_LEN || tag.size != TAG_LEN) { salt.fill(0); tag.fill(0); return null }
        return salt to tag
    }

    fun hex(b: ByteArray): String {
        val out = StringBuilder(b.size * 2)
        for (x in b) {
            val v = x.toInt() and 0xFF
            out.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0x0F])
        }
        return out.toString()
    }

    fun unhex(s: String): ByteArray? {
        if (s.length % 2 != 0) return null
        val out = ByteArray(s.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(s[i * 2], 16)
            val lo = Character.digit(s[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) { out.fill(0); return null }
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
