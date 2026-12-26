package app.aegis.vault

class PoolChunkIO(
    val base: ChunkIO,
    val fileIndex: Int,
    private val provider: PoolKeyProvider,
    private val aead: Aead,
    private val random: RandomSource,
    private val onHeaderWritten: () -> Unit = {}
) : ChunkIO {
    @Volatile private var corruptHeader: Boolean = false

    override fun size(): Long = base.size()

    override fun isCorrupt(): Boolean = corruptHeader

    override fun readChunk(index: Int): ByteArray {
        val raw = base.readChunk(index)
        if (index != 0) return raw
        // P0-3. An empty slot (all zeros) is "empty": silence, not an error.
        if (raw.isNotEmpty() && raw.all { it == 0.toByte() }) { corruptHeader = false; return raw }
        // The slot is not empty but carries no header envelope — "corrupted".
        if (raw.size < Constants.ENVELOPE_TOTAL_SIZE || raw.size < Constants.CHUNK) { corruptHeader = true; return raw }
        val env = raw.copyOfRange(0, Constants.ENVELOPE_TOTAL_SIZE)
        val plainHdr = try {
            HeaderEnvelope.openOrNull(env, fileIndex, provider, aead)
        } catch (e: Exception) {
            env.fill(0); raw.fill(0); throw e
        }
        if (plainHdr == null) { corruptHeader = true; env.fill(0); return raw }
        corruptHeader = false
        return try {
            val out = ByteArray(Constants.CHUNK)
            System.arraycopy(plainHdr, 0, out, 0, Constants.HEADER)
            System.arraycopy(raw, Constants.HEADER, out, Constants.HEADER, Constants.CHUNK - Constants.HEADER)
            out
        } finally {
            plainHdr.fill(0)
            env.fill(0)
            raw.fill(0)
        }
    }

    override fun writeChunk(index: Int, data: ByteArray) {
        if (index != 0) {
            base.writeChunk(index, data)
            return
        }
        val env = HeaderEnvelope.seal(data.copyOfRange(0, Constants.HEADER), fileIndex, provider, aead, random)
        val wrapped = ByteArray(Constants.CHUNK)
        try {
            System.arraycopy(env, 0, wrapped, 0, Constants.ENVELOPE_TOTAL_SIZE)
            val tail = random.bytes(Constants.CHUNK - Constants.ENVELOPE_TOTAL_SIZE)
            System.arraycopy(tail, 0, wrapped, Constants.ENVELOPE_TOTAL_SIZE, tail.size)
            base.writeChunk(0, wrapped)
            corruptHeader = false
            onHeaderWritten()
        } finally {
            env.fill(0)
            wrapped.fill(0)
        }
    }

    override fun fsync() = base.fsync()
    override fun close() { (base as? java.io.Closeable)?.close() }
}
