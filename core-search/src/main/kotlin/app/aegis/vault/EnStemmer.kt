package app.aegis.vault

/**
 * Lightweight suffix stemmer for English full-text BM25 search.
 */
internal object EnStemmer {
    private val suffixes = listOf(
        "ational", "tional", "ization", "fulness", "ousness", "iveness",
        "ement", "ment", "ness", "able", "ible", "ance", "ence", "ally",
        "ing", "edly", "ers", "ies", "ied", "ed", "es", "ly", "er", "s"
    )

    fun stem(word: String): String {
        if (word.length < 4) return word.lowercase()
        val lower = word.lowercase()
        for (suffix in suffixes) {
            if (lower.endsWith(suffix) && lower.length - suffix.length >= 3) {
                return lower.substring(0, lower.length - suffix.length)
            }
        }
        return lower
    }
}
