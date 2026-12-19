package app.aegis.vault

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

object Utf8 {
    fun decode(bytes: ByteArray): String {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val byteBuffer = ByteBuffer.wrap(bytes)
        val charBuffer = CharBuffer.allocate(bytes.size)

        val result = decoder.decode(byteBuffer, charBuffer, true)
        if (result.isError) {
            val pos = byteBuffer.position()
            throw IllegalArgumentException("Invalid UTF-8 sequence at position: $pos")
        }
        val flushResult = decoder.flush(charBuffer)
        if (flushResult.isError) {
            throw IllegalArgumentException("Incomplete UTF-8 sequence at position: ${byteBuffer.position()}")
        }
        charBuffer.flip()
        return charBuffer.toString()
    }
}
