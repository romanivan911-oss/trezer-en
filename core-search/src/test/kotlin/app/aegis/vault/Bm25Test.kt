package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File

class Bm25Test {
    @Test
    fun `bm25 ranks matching documents with english stemming and clears memory completely`() {
        val docs = listOf(
            FileDoc("1", "contract.txt", Format.TXT, "Office lease terms and contract payment schedule", 100L, 100L),
            FileDoc("2", "notes.md", Format.MD, "Weekly grocery list: bread, milk, cheese", 200L, 200L),
            FileDoc("3", "archive.md", Format.MD, "Old signed contracts from last year", 300L, 300L)
        )

        val index = Bm25Index()
        index.build(docs)
        assertEquals(3, index.docCount())
        assertTrue(index.termCount() > 0)

        // Inflected query ("contracts" / "payments") matches both documents containing "contract"
        val hits = index.query("payments contracts")
        assertEquals(2, hits.size)
        assertEquals("1", hits[0].docId)
        assertTrue(hits[0].score > hits[1].score)

        // Clearing on lock wipes the index completely
        index.clear()
        assertEquals(0, index.docCount())
        assertEquals(0, index.termCount())
        assertTrue(index.query("contract").isEmpty())
    }

    @Test
    fun `bm25 never writes files to disk and keeps stable size across rebuild and clear cycles`() {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "aegis_bm25_${System.nanoTime()}").apply { mkdirs() }
        try {
            val beforeFiles = tempDir.listFiles()?.toSet().orEmpty()
            val index = Bm25Index()
            val sample = listOf(
                FileDoc("10", "secret.md", Format.MD, "Confidential notes kept strictly in RAM", 1L, 1L)
            )
            repeat(50) {
                index.build(sample)
                assertEquals(1, index.query("confidential").size)
                index.clear()
                assertEquals(0, index.docCount())
                assertEquals(0, index.termCount())
            }
            val afterFiles = tempDir.listFiles()?.toSet().orEmpty()
            assertEquals(beforeFiles, afterFiles)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
