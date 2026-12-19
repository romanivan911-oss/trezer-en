package app.aegis.vault

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer

object VaultName {
    private val PREFIX = "trezer-name".toByteArray(StandardCharsets.UTF_8)
    private val DURESS_PREFIX = "trezer-duress-v1".toByteArray(StandardCharsets.UTF_8)

    fun normalizePhrase(input: CharArray): CharArray {
        if (input.isEmpty()) return CharArray(0)
        val nfc = Normalizer.normalize(String(input), Normalizer.Form.NFC)
        val out = ArrayList<Char>(nfc.length)
        var prevSpace = true
        for (ch in nfc) {
            if (ch.isWhitespace()) {
                if (!prevSpace) { out.add(' '); prevSpace = true }
            } else if (ch != '-') {
                val c = ch.lowercaseChar()
                out.add(c)
                prevSpace = false
            }
        }
        if (out.isNotEmpty() && out.last() == ' ') out.removeAt(out.lastIndex)
        return CharArray(out.size) { out[it] }.also { out.clear() }
    }

    fun fileNameForPhrase(phrase: CharArray): String {
        val norm = normalizePhrase(phrase)
        val bb = StandardCharsets.UTF_8.encode(CharBuffer.wrap(norm))
        val utf8 = ByteArray(bb.remaining()).also { bb.get(it) }
        try {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(PREFIX)
            md.update(utf8)
            val digest = md.digest()
            val sb = StringBuilder(20)
            for (i in 0 until 8) sb.append(String.format("%02x", digest[i].toInt() and 0xFF))
            return sb.append(".bin").toString()
        } finally {
            norm.fill('\u0000')
            utf8.fill(0)
        }
    }

    fun duressVerifier(saltGlobal: ByteArray, phrase: CharArray): ByteArray {
        val norm = normalizePhrase(phrase)
        val bb = StandardCharsets.UTF_8.encode(CharBuffer.wrap(norm))
        val utf8 = ByteArray(bb.remaining()).also { bb.get(it) }
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(DURESS_PREFIX)
            md.update(saltGlobal)
            md.update(utf8)
            md.digest()
        } finally {
            norm.fill('\u0000')
            utf8.fill(0)
        }
    }

    fun fileNameForWords(words: List<CharArray>): String {
        val joined = Mnemonic.joinWords(words)
        return try { fileNameForPhrase(joined) } finally { joined.fill('\u0000') }
    }

    fun normalizedUtf8(phrase: CharArray): ByteArray {
        val norm = normalizePhrase(phrase)
        val bb = StandardCharsets.UTF_8.encode(CharBuffer.wrap(norm))
        return try {
            ByteArray(bb.remaining()).also { bb.get(it) }
        } finally {
            norm.fill('\u0000')
        }
    }

    fun slotTag(provider: PoolKeyProvider, saltGlobal: ByteArray, isDuress: Boolean, phrase: CharArray): ByteArray {
        val utf8 = normalizedUtf8(phrase)
        return try {
            HeaderEnvelope.deriveSlotTag(provider, saltGlobal, if (isDuress) "dur" else "in", utf8)
        } finally {
            utf8.fill(0)
        }
    }
}
