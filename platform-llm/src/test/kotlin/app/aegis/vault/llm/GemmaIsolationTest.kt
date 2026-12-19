package app.aegis.vault.llm

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File

class GemmaIsolationTest {
    @Test
    fun `step 21_5 llm manifest has no INTERNET and service is isolated and non-exported`() {
        val manifest = listOf(
            File("platform-llm/src/main/AndroidManifest.xml"),
            File("src/main/AndroidManifest.xml")
        ).first { it.exists() }.readText(Charsets.UTF_8)

        assertFalse("android.permission.INTERNET" in manifest, "Module :llm must not request INTERNET")
        assertTrue(manifest.contains("app.aegis.vault.llm.GemmaService"))
        assertTrue(manifest.contains("exported=\"false\""))
        assertTrue(manifest.contains("process=\":llm\""))
    }

    @Test
    fun `step 21_4 memory budget guard verifies actual native heap delta plus 400 MB headroom`() {
        val mb = 1024L * 1024L
        assertTrue(
            MemoryBudgetGuard.isNativeHeapWithinBudget(
                availableRamBeforeBytes = 2300L * mb,
                nativeHeapBeforeBytes = 100L * mb,
                nativeHeapAfterBytes = 1900L * mb
            )
        )
        assertFalse(
            MemoryBudgetGuard.isNativeHeapWithinBudget(
                availableRamBeforeBytes = 2100L * mb,
                nativeHeapBeforeBytes = 100L * mb,
                nativeHeapAfterBytes = 1900L * mb
            )
        )
    }
}
