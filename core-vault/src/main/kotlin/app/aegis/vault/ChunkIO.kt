package app.aegis.vault

interface ChunkIO : java.io.Closeable {
    override fun close() {}
    fun readChunk(i: Int): ByteArray
    fun writeChunk(i: Int, b: ByteArray)
    fun fsync()
    fun size(): Long
    /** P0-3: the I/O layer reports a corrupted container, not an empty one. */
    fun isCorrupt(): Boolean = false
}
