package app.aegis.vault

enum class SlotVisualState {
    Empty,
    Typing,
    ValidGreen,
    UnknownRed
}

class SecureKeyBuffer(capacity: Int = 256) {
    private val buf = CharArray(capacity)
    private var len = 0
    val length: Int get() = len

    fun currentWordPrefix(): CharArray {
        if (len == 0) return CharArray(0)
        var start = len
        while (start > 0 && buf[start - 1] != ' ') start--
        return buf.copyOfRange(start, len)
    }

    fun onKey(key: Key): Boolean {
        when (key) {
            is Key.CharKey -> if (len < buf.size) buf[len++] = key.ch
            is Key.Space -> if (len < buf.size) buf[len++] = ' '
            is Key.Backspace -> if (len > 0) { len--; buf[len] = '\u0000' }
            is Key.LongBackspace -> {
                while (len > 0 && buf[len - 1] == ' ') { len--; buf[len] = '\u0000' }
                while (len > 0 && buf[len - 1] != ' ') { len--; buf[len] = '\u0000' }
            }
            is Key.SelectSuggestion -> {
                while (len > 0 && buf[len - 1] != ' ') { len--; buf[len] = '\u0000' }
                for (ch in key.word) if (len < buf.size) buf[len++] = ch
                if (len < buf.size) buf[len++] = ' '
            }
            is Key.Shift, is Key.SwitchLayer -> Unit
            is Key.Submit -> return true
        }
        return false
    }

    fun copyToCharArray(): CharArray = buf.copyOf(len)
    fun wipe() { buf.fill('\u0000'); len = 0 }
}

class PhraseSlotController(
    private val dictionary: List<String> = Mnemonic.WORDS_LIST,
    val slotCount: Int = Mnemonic.WORDS
) {
    private val slots = Array(slotCount) { CharArray(12) }
    private val lengths = IntArray(slotCount)
    private var activeSlot = 0
    private var errorText: String? = null

    fun activeSlotIndex(): Int = activeSlot
    fun errorMessage(): String? = errorText

    fun slotLength(index: Int): Int = lengths[index]

    fun slotChars(index: Int): CharArray = slots[index].copyOf(lengths[index])

    fun slotState(index: Int): SlotVisualState {
        val len = lengths[index]
        if (len == 0) return SlotVisualState.Empty
        val word = slotChars(index)
        return try {
            if (isWordInDictionary(word)) {
                SlotVisualState.ValidGreen
            } else if (index == activeSlot && Suggestions.filterWords(dictionary, word, limit = 1).isNotEmpty()) {
                SlotVisualState.Typing
            } else {
                SlotVisualState.UnknownRed
            }
        } finally {
            word.fill('\u0000')
        }
    }

    fun suggestions(limit: Int = 4): List<String> {
        val prefix = slotChars(activeSlot)
        return try {
            Suggestions.filterWords(dictionary, prefix, limit)
        } finally {
            prefix.fill('\u0000')
        }
    }

    fun isReadyToSubmit(): Boolean {
        for (i in 0 until slotCount) {
            if (lengths[i] == 0) return false
            val w = slotChars(i)
            val ok = try { isWordInDictionary(w) } finally { w.fill('\u0000') }
            if (!ok) return false
        }
        return true
    }

    fun onKey(key: Key): Boolean {
        errorText = null
        when (key) {
            is Key.CharKey -> {
                val curLen = lengths[activeSlot]
                if (curLen < slots[activeSlot].size) {
                    slots[activeSlot][curLen] = key.ch
                    lengths[activeSlot] = curLen + 1
                    validateActivePrefix()
                }
            }
            is Key.SelectSuggestion -> {
                setSlotWord(activeSlot, key.word)
                advanceOrComplete()
            }
            is Key.Space -> {
                val cur = slotChars(activeSlot)
                val valid = try { isWordInDictionary(cur) } finally { cur.fill('\u0000') }
                if (valid) {
                    advanceOrComplete()
                } else {
                    errorText = "Unknown word in slot ${activeSlot + 1}"
                }
            }
            is Key.Backspace -> {
                val curLen = lengths[activeSlot]
                if (curLen > 0) {
                    lengths[activeSlot] = curLen - 1
                    slots[activeSlot][curLen - 1] = '\u0000'
                    validateActivePrefix()
                } else if (activeSlot > 0) {
                    activeSlot--
                    val prevLen = lengths[activeSlot]
                    if (prevLen > 0) {
                        lengths[activeSlot] = prevLen - 1
                        slots[activeSlot][prevLen - 1] = '\u0000'
                    }
                }
            }
            is Key.LongBackspace -> {
                if (lengths[activeSlot] > 0) {
                    clearSlot(activeSlot)
                } else if (activeSlot > 0) {
                    activeSlot--
                    clearSlot(activeSlot)
                }
            }
            is Key.Submit -> return isReadyToSubmit()
            is Key.Shift, is Key.SwitchLayer -> Unit
        }
        return false
    }

    fun exportWords(): List<CharArray> = List(slotCount) { idx ->
        val raw = slotChars(idx)
        try {
            Mnemonic.normalizeWord(raw).toCharArray()
        } finally {
            raw.fill('\u0000')
        }
    }

    fun wipe() {
        for (i in 0 until slotCount) {
            clearSlot(i)
        }
        activeSlot = 0
        errorText = null
    }

    private fun setSlotWord(index: Int, word: String) {
        clearSlot(index)
        val count = word.length.coerceAtMost(slots[index].size)
        for (i in 0 until count) {
            slots[index][i] = word[i]
        }
        lengths[index] = count
    }

    private fun clearSlot(index: Int) {
        slots[index].fill('\u0000')
        lengths[index] = 0
    }

    private fun advanceOrComplete() {
        if (activeSlot < slotCount - 1) {
            activeSlot++
        }
    }

    private fun validateActivePrefix() {
        val cur = slotChars(activeSlot)
        try {
            if (cur.isEmpty()) return
            val hasMatch = Suggestions.filterWords(dictionary, cur, limit = 1).isNotEmpty()
            if (!hasMatch && !isWordInDictionary(cur)) {
                errorText = "Word is not in the wordlist"
            }
        } finally {
            cur.fill('\u0000')
        }
    }

    private fun isWordInDictionary(word: CharArray): Boolean {
        if (dictionary === Mnemonic.WORDS_LIST) {
            return Mnemonic.indexOf(word) >= 0
        }
        val norm = Mnemonic.normalizeWord(word)
        return norm.isNotEmpty() && dictionary.contains(norm)
    }
}
