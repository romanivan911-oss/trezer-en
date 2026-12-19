package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FilesFeatureTest {
    private class MemoryIO(totalChunks: Int = 12) : ChunkIO {
        private val map = mutableMapOf<Int, ByteArray>()
        private val size = totalChunks.toLong() * Constants.CHUNK
        override fun readChunk(i: Int): ByteArray = map[i]?.copyOf() ?: ByteArray(Constants.CHUNK)
        override fun writeChunk(i: Int, b: ByteArray) { map[i] = b.copyOf() }
        override fun fsync() {}
        override fun size(): Long = size
    }

    private fun openEmptySession(): VaultSession = VaultSession(
        io = MemoryIO(),
        hb = ByteArray(Constants.HEADER),
        geomHash = ByteArray(32) { 0x01 },
        baseNonce = ByteArray(12) { 0x02 },
        dek = ByteArray(32) { 0x03 },
        aead = AesGcm(),
        random = FixedRandom(7L),
        allocator = Allocator(12L * Constants.CHUNK, initialUsedChunks = setOf(1, 2)),
        currentIndex = VaultIndex(emptyList(), emptySet()),
        currentIndexChunks = listOf(1, 2),
        seq = 1L,
        activeSbIsA = true
    )

    @Test
    fun `import rename delete and stale banner work with validation`() {
        val session = openEmptySession()
        val coordinator = FilesCoordinator(session, capacityBytes = 16L * 1024 * 1024, initialStale = true)

        assertTrue(coordinator.state().showStaleBanner)
        coordinator.dismissStaleBanner()
        assertFalse(coordinator.state().showStaleBanner)

        assertTrue(coordinator.importDocument("photo.jpg", "abc".toByteArray(), 100L) is FileOpResult.ValidationError)
        assertTrue(coordinator.importDocument("bad.txt", byteArrayOf(0xFF.toByte(), 0xFE.toByte()), 100L) is FileOpResult.ValidationError)

        val body = "# Heading\nDocument text".toByteArray(Charsets.UTF_8)
        assertTrue(coordinator.importDocument("note.md", body, 200L) is FileOpResult.Success)
        assertEquals(1, coordinator.state().files.size)
        assertEquals(Format.MD, coordinator.state().files.first().format)

        assertTrue(coordinator.renameDocument("note.md", "../hack.md", 300L) is FileOpResult.ValidationError)
        assertTrue(coordinator.renameDocument("note.md", "renamed.txt", 300L) is FileOpResult.Success)
        assertNull(session.readFile("note.md"))
        assertArrayEquals(body, session.readFile("renamed.txt"))

        assertTrue(coordinator.deleteDocument("renamed.txt") is FileOpResult.Success)
        assertTrue(coordinator.state().files.isEmpty())
    }
}
