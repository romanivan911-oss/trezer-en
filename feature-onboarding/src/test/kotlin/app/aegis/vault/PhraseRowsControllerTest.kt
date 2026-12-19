package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PhraseRowsControllerTest {
    @Test
    fun `steps 18Z_14_to_18L_12 three words onboarding and seven words unlock with eye per row and tap to fix`() {
        val phrase = Mnemonic.WORDS_LIST.take(7).map { it.toCharArray() }

        val indices = pickThreeWordIndices(7, FixedRandom(42L))
        assertEquals(3, indices.size)
        assertEquals(3, indices.toSet().size)
        val onboardCtrl = PhraseRowsController(
            displayNumbers = indices.map { it + 1 },
            expectedWords = indices.map { phrase[it] },
            dictionary = Mnemonic.WORDS_LIST
        )
        assertEquals(3, onboardCtrl.rowCount)
        onboardCtrl.toggleVisibility(1)
        assertTrue(onboardCtrl.isRowVisible(1))
        assertFalse(onboardCtrl.isRowVisible(0))

        for (i in 0 until 3) {
            onboardCtrl.selectRow(i)
            for (ch in phrase[indices[i]]) onboardCtrl.onChar(ch)
            assertEquals(RowCheckVisual.ValidGreen, onboardCtrl.rowVisualState(i))
        }
        assertTrue(onboardCtrl.isAllValid())

        val unlockCtrl = PhraseRowsController(displayNumbers = (1..7).toList(), expectedWords = null, dictionary = Mnemonic.WORDS_LIST)
        for (i in 0 until 7) {
            unlockCtrl.selectRow(i)
            val w = if (i == 2) "zzzz" else String(phrase[i])
            for (ch in w) unlockCtrl.onChar(ch)
        }
        assertEquals(RowCheckVisual.ErrorRed, unlockCtrl.rowVisualState(2))
        assertFalse(unlockCtrl.isAllValid())
        unlockCtrl.selectRow(2)
        unlockCtrl.onLongBackspace()
        unlockCtrl.selectRow(2)
        for (ch in phrase[2]) unlockCtrl.onChar(ch)
        assertTrue(unlockCtrl.isAllValid())
    }
}
