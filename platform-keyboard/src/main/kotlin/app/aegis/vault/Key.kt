package app.aegis.vault

enum class KeyboardLayer { LETTERS_EN, DIGITS, SYMBOLS }

enum class PhraseInputMode {
    Create,
    Enter
}

sealed interface Key {
    data class CharKey(val ch: Char) : Key
    object Backspace : Key
    object LongBackspace : Key
    object Space : Key
    object Shift : Key
    object Submit : Key
    data class SwitchLayer(val layer: KeyboardLayer) : Key
    data class SelectSuggestion(val word: String) : Key
}
