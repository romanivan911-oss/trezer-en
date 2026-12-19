package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SearchFeatureTest {
    private class MemoryIO(totalChunks: Int = 12) : ChunkIO {
        private val map = mutableMapOf<Int, ByteArray>()
        private val size = totalChunks.toLong() * Constants.CHUNK
        override fun readChunk(i: Int): ByteArray = map[i]?.copyOf() ?: ByteArray(Constants.CHUNK)
        override fun writeChunk(i: Int, b: ByteArray) { map[i] = b.copyOf() }
        override fun fsync() {}
        override fun size(): Long = size
    }

    @Test
    fun `search coordinator indexes decrypted vault files and wipes index on lock`() {
        val session = VaultSession(
            io = MemoryIO(),
            hb = ByteArray(Constants.HEADER),
            geomHash = ByteArray(32) { 0x01 },
            baseNonce = ByteArray(12) { 0x02 },
            dek = ByteArray(32) { 0x03 },
            aead = AesGcm(),
            random = FixedRandom(9L),
            allocator = Allocator(12L * Constants.CHUNK, initialUsedChunks = setOf(1, 2)),
            currentIndex = VaultIndex(emptyList(), emptySet()),
            currentIndexChunks = listOf(1, 2),
            seq = 1L,
            activeSbIsA = true
        )

        val files = FilesCoordinator(session, capacityBytes = 16L * 1024 * 1024)
        files.importDocument("contract.txt", "Warehouse lease for one year".toByteArray(Charsets.UTF_8), 100L)
        files.importDocument("list.md", "Buy bread and milk".toByteArray(Charsets.UTF_8), 200L)

        val search = SearchCoordinator(session)
        search.rebuildIndex()

        val hits = search.search("warehouse leases")
        assertEquals(1, hits.size)
        assertEquals("contract.txt", hits.first().name)

        // On container lock the index is completely wiped from memory
        search.onContainerLocked()
        assertTrue(search.search("lease").isEmpty())
    }
}
