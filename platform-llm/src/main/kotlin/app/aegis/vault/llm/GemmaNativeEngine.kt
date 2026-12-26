package app.aegis.vault.llm

import java.nio.ByteBuffer

interface LlmBackend {
    fun loadModel(path: String): Long
    fun transcribePcm(directBuffer: ByteBuffer, lengthBytes: Int, prompt: String): String
    fun unloadModel()
}

object GemmaNativeEngine : LlmBackend {
    @Volatile
    private var libraryLoaded: Boolean = false

    init {
        libraryLoaded = runCatching {
            System.loadLibrary("whisper_jni")
            true
        }.getOrDefault(false)
    }

    fun isNativeLibraryAvailable(): Boolean = libraryLoaded

    override fun loadModel(path: String): Long {
        if (!libraryLoaded) return -100L
        return nativeLoadModel(path)
    }

    override fun transcribePcm(directBuffer: ByteBuffer, lengthBytes: Int, prompt: String): String {
        if (!libraryLoaded) return ""
        return nativeTranscribePcm(directBuffer, lengthBytes, prompt)
    }

    override fun unloadModel() {
        if (libraryLoaded) {
            nativeUnloadModel()
        }
    }

    private external fun nativeLoadModel(path: String): Long
    private external fun nativeTranscribePcm(directBuffer: ByteBuffer, lengthBytes: Int, prompt: String): String
    private external fun nativeUnloadModel()
}
