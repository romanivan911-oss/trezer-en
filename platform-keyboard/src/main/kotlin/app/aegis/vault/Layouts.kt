package app.aegis.vault

object Layouts {
    val enRows: List<List<Char>> = listOf(
        listOf('q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p'),
        listOf('a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l'),
        listOf('z', 'x', 'c', 'v', 'b', 'n', 'm')
    )
    val digitRows: List<List<Char>> = listOf(
        listOf('1', '2', '3', '4', '5', '6', '7', '8', '9', '0'),
        listOf('-', '/', ':', ';', '(', ')', '$', '&', '@', '"'),
        listOf('.', ',', '?', '!', '\'')
    )
    val symbolRows: List<List<Char>> = listOf(
        listOf('[', ']', '{', '}', '#', '%', '^', '*', '+', '='),
        listOf('_', '\\', '|', '~', '<', '>', '€', '£', '¥', '•'),
        listOf('.', ',', '?', '!', '\'')
    )
    val longPressMap: Map<Char, Char> = emptyMap()

    fun rowsForLayer(layer: KeyboardLayer, uppercase: Boolean = false): List<List<Char>> {
        val base = when (layer) {
            KeyboardLayer.LETTERS_EN -> enRows
            KeyboardLayer.DIGITS -> digitRows
            KeyboardLayer.SYMBOLS -> symbolRows
        }
        return if (!uppercase || layer != KeyboardLayer.LETTERS_EN) base else base.map { r -> r.map { it.uppercaseChar() } }
    }

    fun rowsForMode(mode: PhraseInputMode, rng: RandomSource? = null, uppercase: Boolean = false): List<List<Char>> {
        return if (!uppercase) enRows else enRows.map { r -> r.map { it.uppercaseChar() } }
    }
}
