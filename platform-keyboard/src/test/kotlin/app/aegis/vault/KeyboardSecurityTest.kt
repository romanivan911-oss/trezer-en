package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class KeyboardSecurityTest {
    @Test
    fun `step 21_9 seven slots autocomplete submit guard unknown word and long backspace`() {
        val ctrl = PhraseSlotController(dictionary = Mnemonic.WORDS_LIST)
        assertEquals(7, ctrl.slotCount)
        val words = (0 until 7).map { Mnemonic.WORDS_LIST[it] }

        for (ch in words[0].take(4)) ctrl.onKey(Key.CharKey(ch))
        assertEquals(listOf(words[0]), ctrl.suggestions(limit = 4))

        ctrl.onKey(Key.SelectSuggestion(words[0]))
        assertEquals(SlotVisualState.ValidGreen, ctrl.slotState(0))
        assertEquals(1, ctrl.activeSlotIndex())
        assertFalse(ctrl.isReadyToSubmit())

        for (ch in "zzzz") ctrl.onKey(Key.CharKey(ch))
        assertEquals(SlotVisualState.UnknownRed, ctrl.slotState(1))
        assertNotNull(ctrl.errorMessage())
        assertFalse(ctrl.onKey(Key.Submit))

        ctrl.onKey(Key.LongBackspace)
        assertEquals(0, ctrl.slotLength(1))

        for (i in 1 until 7) ctrl.onKey(Key.SelectSuggestion(words[i]))
        assertEquals(6, ctrl.activeSlotIndex())
        assertTrue(ctrl.isReadyToSubmit())
        assertTrue(ctrl.onKey(Key.Submit))
    }

    @Test
    fun `step 21_10 buffers wiped to zeroes after submit and wipe`() {
        val ctrl = PhraseSlotController(dictionary = Mnemonic.WORDS_LIST)
        for (i in 0 until 7) ctrl.onKey(Key.SelectSuggestion(Mnemonic.WORDS_LIST[i]))
        val exported = ctrl.exportWords()
        ctrl.wipe()
        Mnemonic.wipe(exported)
        for (i in 0 until 7) {
            assertEquals(0, ctrl.slotLength(i))
            assertTrue(exported[i].all { it == ' ' })
        }
    }

    @Test
    fun `step 18H create and enter modes share fixed 26-letter QWERTY layout`() {
        assertEquals(Layouts.enRows, Layouts.rowsForMode(PhraseInputMode.Enter))
        assertEquals(Layouts.enRows, Layouts.rowsForMode(PhraseInputMode.Create, FixedRandom(99L)))
        assertEquals(26, Layouts.enRows.flatten().toSet().size)
    }
}
