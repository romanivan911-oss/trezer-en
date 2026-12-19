package app.aegis.vault

object VaultWiper {
    fun isWipedFlagSet(headerBytes: ByteArray): Boolean = false

    fun wipe(
        io: ChunkIO,
        aead: Aead,
        random: RandomSource,
        activeDek: ByteArray? = null,
        onProgress: (Float) -> Unit = {},
        onDeleteFile: () -> Unit = {}
    ) {
        val totalChunks = (io.size() / Constants.CHUNK).toInt().coerceAtLeast(1)
        val dataChunks = (totalChunks - 1).coerceAtLeast(1)
        try {
            io.writeChunk(0, random.bytes(Constants.CHUNK))
            io.fsync()

            for (idx in 1 until totalChunks) {
                io.writeChunk(idx, random.bytes(Constants.CHUNK))
                onProgress(idx.toFloat() / dataChunks.toFloat())
            }
            io.fsync()
        } finally {
            activeDek?.fill(0)
        }
        onDeleteFile()
    }
}
