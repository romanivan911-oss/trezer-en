package app.aegis.vault

enum class RowCheckVisual { Empty, Typing, ValidGreen, ErrorRed }

class PhraseRowsController(
    val displayNumbers: List<Int>,
    private val expectedWords: List<CharArray>? = null,
    private val dictionary: List<String> = Mnemonic.WORDS_LIST
) {
    val rowCount: Int = displayNumbers.size
    private val buffers = Array(rowCount) { CharArray(16) }
    private val lens = IntArray(rowCount)
    private val visibleFlags = BooleanArray(rowCount)
    private var focusedIndex: Int = 0
    private var rev: Int = 0

    fun activeRow(): Int = focusedIndex
    fun revision(): Int = rev
    fun isRowVisible(index: Int): Boolean = visibleFlags[index]
    fun rowLength(index: Int): Int = lens[index]

    fun toggleVisibility(index: Int) {
        if (index in 0 until rowCount) { visibleFlags[index] = !visibleFlags[index]; rev++ }
    }

    fun selectRow(index: Int) {
        if (index in 0 until rowCount) { focusedIndex = index; rev++ }
    }

    fun moveNext() { focusedIndex = (focusedIndex + 1) % rowCount; rev++ }
    fun rowChars(index: Int): CharArray = buffers[index].copyOf(lens[index])

    fun exportAllWords(): List<CharArray> = List(rowCount) { i ->
        val raw = rowChars(i)
        try { Mnemonic.normalize(raw) } finally { raw.fill('\u0000') }
    }

    private fun isInDictionary(norm: CharArray): Boolean =
        if (dictionary === Mnemonic.WORDS_LIST) Mnemonic.indexOf(norm) >= 0 else dictionary.contains(String(norm))

    fun rowVisualState(index: Int): RowCheckVisual {
        if (lens[index] == 0) return RowCheckVisual.Empty
        val raw = rowChars(index)
        return try {
            val norm = Mnemonic.normalize(raw)
            try {
                val expected = expectedWords?.getOrNull(index)
                when {
                    expected != null && norm.contentEquals(expected) -> RowCheckVisual.ValidGreen
                    expected == null && isInDictionary(norm) -> RowCheckVisual.ValidGreen
                    Suggestions.filterWords(dictionary, norm, limit = 1).isEmpty() -> RowCheckVisual.ErrorRed
                    else -> RowCheckVisual.Typing
                }
            } finally { norm.fill('\u0000') }
        } finally { raw.fill('\u0000') }
    }

    fun rowErrorMessage(index: Int): String? {
        if (lens[index] == 0) return null
        val raw = rowChars(index)
        return try {
            val norm = Mnemonic.normalize(raw)
            try {
                val expected = expectedWords?.getOrNull(index)
                if (expected != null && norm.contentEquals(expected)) return null
                val inDict = isInDictionary(norm)
                val hasPrefix = Suggestions.filterWords(dictionary, norm, limit = 1).isNotEmpty()
                when {
                    !hasPrefix && !inDict -> "Word is not in the wordlist"
                    expected != null && inDict -> "Does not match word #${displayNumbers[index]}"
                    else -> null
                }
            } finally { norm.fill('\u0000') }
        } finally { raw.fill('\u0000') }
    }

    fun validCount(): Int = (0 until rowCount).count { rowVisualState(it) == RowCheckVisual.ValidGreen }
    fun isAllValid(): Boolean = validCount() == rowCount
    fun hasAnyInput(): Boolean = lens.any { it > 0 }

    fun onChar(ch: Char) {
        val idx = focusedIndex
        val len = lens[idx]
        if (len < buffers[idx].size) {
            buffers[idx][len] = ch; lens[idx] = len + 1
            if (rowVisualState(idx) == RowCheckVisual.ValidGreen) {
                val next = (0 until rowCount).firstOrNull { it != idx && rowVisualState(it) != RowCheckVisual.ValidGreen }
                if (next != null) focusedIndex = next
            }
            rev++
        }
    }

    fun onBackspace() {
        val idx = focusedIndex
        if (lens[idx] > 0) { lens[idx]--; buffers[idx][lens[idx]] = '\u0000'; rev++ }
        else if (idx > 0) { focusedIndex = idx - 1; rev++ }
    }

    fun onLongBackspace() {
        val idx = focusedIndex
        buffers[idx].fill('\u0000'); lens[idx] = 0
        if (idx > 0) focusedIndex = idx - 1
        rev++
    }

    fun wipe() {
        for (i in 0 until rowCount) { buffers[i].fill('\u0000'); lens[i] = 0; visibleFlags[i] = false }
        focusedIndex = 0; rev++
    }

    fun filledRowCount(): Int = (0 until rowCount).count { val r = rowChars(it); try { r.isNotEmpty() } finally { r.fill('\u0000') } }
}
