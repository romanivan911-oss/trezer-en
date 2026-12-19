package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class EditorFeatureTest {
    private class MemoryIO(totalChunks: Int = 10) : ChunkIO {
        private val map = mutableMapOf<Int, ByteArray>()
        private val size = totalChunks.toLong() * Constants.CHUNK
        override fun readChunk(i: Int): ByteArray = map[i]?.copyOf() ?: ByteArray(Constants.CHUNK)
        override fun writeChunk(i: Int, b: ByteArray) { map[i] = b.copyOf() }
        override fun fsync() {}
        override fun size(): Long = size
    }

    private fun createSession(): VaultSession = VaultSession(
        io = MemoryIO(),
        hb = ByteArray(Constants.HEADER),
        geomHash = ByteArray(32) { 0x01 },
        baseNonce = ByteArray(12) { 0x02 },
        dek = ByteArray(32) { 0x03 },
        aead = AesGcm(),
        random = FixedRandom(5L),
        allocator = Allocator(10L * Constants.CHUNK, initialUsedChunks = setOf(1, 2)),
        currentIndex = VaultIndex(emptyList(), emptySet()),
        currentIndexChunks = listOf(1, 2),
        seq = 1L,
        activeSbIsA = true
    )

    @Test
    fun `markdown blocks dirty back guard and explicit save work properly`() {
        val session = createSession()
        val editor = EditorCoordinator(session, "plan.md", Format.MD, "Item 1\nItem 2")

        assertEquals(EditorBackDecision.CloseEditor, editor.onBack())

        editor.onTextChanged("Item 1\nItem 2", selStart = 0, selEnd = 13)
        editor.applyBlockStyle(BlockStyle.BULLET_LIST)
        val afterList = editor.currentState() as EditorState.Editing
        assertEquals("- Item 1\n- Item 2", afterList.text)
        assertTrue(afterList.dirty)
        assertEquals(EditorBackDecision.ConfirmDiscard, editor.onBack())

        assertTrue(editor.save(nowMs = 5000L))
        val saved = editor.currentState() as EditorState.Editing
        assertFalse(saved.dirty)
        assertEquals(EditorBackDecision.CloseEditor, editor.onBack())
        assertEquals("- Item 1\n- Item 2", session.readFile("plan.md")!!.toString(Charsets.UTF_8))
    }
}
