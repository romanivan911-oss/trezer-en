package app.aegis.vault

import java.text.Normalizer

data class WordlistReport(
    val valid: Boolean,
    val errors: List<String>
)

object WordlistValidator {
    fun validateExact(words: List<String>, expectedCount: Int = Mnemonic.SIZE): WordlistReport {
        require(words.size == expectedCount) {
            "Expected exactly $expectedCount words, got: ${words.size}"
        }
        val report = validate(words, expectedCount)
        require(report.valid) {
            "Wordlist validation failed: ${report.errors.take(5).joinToString("; ")}"
        }
        return report
    }

    fun validate(words: List<String>, expectedCount: Int? = Mnemonic.SIZE): WordlistReport {
        val errors = mutableListOf<String>()
        if (expectedCount != null && words.size != expectedCount) {
            errors.add("Expected exactly $expectedCount words, got: ${words.size}")
        }
        val seenWords = HashSet<String>(words.size)

        for ((idx, w) in words.withIndex()) {
            if (w.length !in 4..7) {
                errors.add("Word #$idx '$w': length ${w.length} outside 4..7")
            }
            if (w != w.lowercase() || w.any { it !in 'a'..'z' }) {
                errors.add("Word #$idx '$w': only lowercase ASCII letters a-z allowed")
            }
            if (!seenWords.add(w)) {
                errors.add("Duplicate word: '$w'")
            }
        }

        for (w in words) {
            for (len in 4 until w.length) {
                val sub = w.substring(0, len)
                if (sub in seenWords) {
                    errors.add("Prefix collision: '$sub' is a prefix of '$w'")
                }
            }
        }
        return WordlistReport(errors.isEmpty(), errors)
    }
}

object Mnemonic {
    const val SIZE = 4096
    const val BITS = 12
    const val WORDS = 7
    const val ENTROPY_BITS = 84
    const val WORD_COUNT = WORDS

    init {
        require(SIZE > 0 && (SIZE and (SIZE - 1)) == 0) {
            "SIZE ($SIZE) must be a power of two"
        }
        require(BITS * WORDS == ENTROPY_BITS) {
            "BITS ($BITS) * WORDS ($WORDS) must equal ENTROPY_BITS ($ENTROPY_BITS)"
        }
    }

    val WORDS_LIST: List<String> by lazy { loadWordlistResource() }
    val BUILTIN_WORDS: List<String> get() = WORDS_LIST

    private val WORD_TO_INDEX: Map<String, Int> by lazy {
        val map = HashMap<String, Int>(WORDS_LIST.size * 2)
        for (i in WORDS_LIST.indices) {
            map[WORDS_LIST[i]] = i
        }
        map
    }

    private val PREFIX4_TO_INDICES: Map<String, IntArray> by lazy {
        val grouped = HashMap<String, MutableList<Int>>(WORDS_LIST.size)
        for (i in WORDS_LIST.indices) {
            val w = WORDS_LIST[i]
            if (w.length >= 4) {
                grouped.getOrPut(w.substring(0, 4)) { ArrayList(2) }.add(i)
            }
        }
        grouped.mapValues { (_, list) -> list.toIntArray() }
    }

    private val PREFIX3_TO_INDICES: Map<String, IntArray> by lazy {
        val grouped = HashMap<String, MutableList<Int>>(WORDS_LIST.size)
        for (i in WORDS_LIST.indices) {
            val w = WORDS_LIST[i]
            if (w.length >= 3) {
                grouped.getOrPut(w.substring(0, 3)) { ArrayList(4) }.add(i)
            }
        }
        grouped.mapValues { (_, list) -> list.toIntArray() }
    }

    private val PREFIX2_TO_INDICES: Map<String, IntArray> by lazy {
        val grouped = HashMap<String, MutableList<Int>>(1024)
        for (i in WORDS_LIST.indices) {
            val w = WORDS_LIST[i]
            if (w.length >= 2) {
                grouped.getOrPut(w.substring(0, 2)) { ArrayList(16) }.add(i)
            }
        }
        grouped.mapValues { (_, list) -> list.toIntArray() }
    }

    private val PREFIX1_TO_INDICES: Map<Char, IntArray> by lazy {
        val grouped = HashMap<Char, MutableList<Int>>(32)
        for (i in WORDS_LIST.indices) {
            val w = WORDS_LIST[i]
            if (w.isNotEmpty()) {
                grouped.getOrPut(w[0]) { ArrayList(256) }.add(i)
            }
        }
        grouped.mapValues { (_, list) -> list.toIntArray() }
    }

    private fun loadWordlistResource(): List<String> {
        val stream = Mnemonic::class.java.getResourceAsStream("/wordlist_en.txt")
            ?: error("Resource /wordlist_en.txt not found in classpath")
        val lines = stream.bufferedReader(Charsets.UTF_8).use { reader ->
            reader.readLines().filter { it.isNotEmpty() }
        }
        WordlistValidator.validateExact(lines, SIZE)
        return lines
    }

    fun generate(random: RandomSource, wordList: List<String> = WORDS_LIST): List<CharArray> {
        require(wordList.size == SIZE) { "Expected wordlist of size $SIZE, got: ${wordList.size}" }
        val entropy = random.bytes(11)
        try {
            require(entropy.size >= 11) { "Insufficient entropy bytes: ${entropy.size}" }
            val result = ArrayList<CharArray>(WORDS)
            for (wordIdx in 0 until WORDS) {
                val bitOffset = wordIdx * BITS
                var code = 0
                for (b in 0 until BITS) {
                    val globalBit = bitOffset + b
                    val byteVal = entropy[globalBit ushr 3].toInt() and 0xFF
                    val bitInByte = 7 - (globalBit and 7)
                    val bit = (byteVal ushr bitInByte) and 1
                    code = (code shl 1) or bit
                }
                result.add(wordList[code].toCharArray())
            }
            return result
        } finally {
            entropy.fill(0)
        }
    }

    fun indexOf(word: CharArray): Int {
        val norm = normalizeWord(word)
        if (norm.isEmpty()) return -1
        return WORD_TO_INDEX[norm] ?: -1
    }

    fun resolve(prefix: CharArray): List<Int> {
        val norm = normalizeWord(prefix)
        if (norm.isEmpty()) return emptyList()
        return when {
            norm.length >= 4 -> {
                val candidates = PREFIX4_TO_INDICES[norm.substring(0, 4)] ?: return emptyList()
                if (norm.length == 4) {
                    candidates.toList()
                } else {
                    candidates.filter { idx -> WORDS_LIST[idx].startsWith(norm) }
                }
            }
            norm.length == 3 -> PREFIX3_TO_INDICES[norm]?.toList() ?: emptyList()
            norm.length == 2 -> PREFIX2_TO_INDICES[norm]?.toList() ?: emptyList()
            else -> PREFIX1_TO_INDICES[norm[0]]?.toList() ?: emptyList()
        }
    }

    fun normalizeWord(input: CharArray): String {
        if (input.isEmpty()) return ""
        val nfc = Normalizer.normalize(String(input), Normalizer.Form.NFC)
        val sb = StringBuilder(nfc.length)
        for (ch in nfc) {
            if (ch.isWhitespace() || ch == '-') continue
            sb.append(ch.lowercaseChar())
        }
        return sb.toString()
    }

    fun joinWords(words: List<CharArray>): CharArray {
        if (words.isEmpty()) return CharArray(0)
        val totalLen = words.sumOf { it.size } + (words.size - 1)
        val out = CharArray(totalLen)
        var pos = 0
        for (i in words.indices) {
            if (i > 0) out[pos++] = ' '
            System.arraycopy(words[i], 0, out, pos, words[i].size)
            pos += words[i].size
        }
        return out
    }

    fun normalize(input: CharArray): CharArray {
        if (input.isEmpty()) return CharArray(0)
        val nfc = Normalizer.normalize(String(input), Normalizer.Form.NFC)
        val out = ArrayList<Char>(nfc.length)
        var prevSpace = true
        for (ch in nfc) {
            if (ch.isWhitespace()) {
                if (!prevSpace) {
                    out.add(' ')
                    prevSpace = true
                }
            } else if (ch == '-') {
                continue
            } else {
                out.add(ch.lowercaseChar())
                prevSpace = false
            }
        }
        if (out.isNotEmpty() && out.last() == ' ') {
            out.removeAt(out.lastIndex)
        }
        return CharArray(out.size) { out[it] }.also { out.clear() }
    }

    fun wipe(words: List<CharArray>) {
        for (w in words) w.fill(' ')
    }
}
