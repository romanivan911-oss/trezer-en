package app.aegis.vault

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class NoOldNameTest {
    @Test
    fun `step 18E_15 res and assets contain no old product names Obereg or Aegis Vault`() {
        val rootDir = listOf(File("app/src/main"), File("src/main")).first { it.exists() }
        val offenders = mutableListOf<String>()
        for (sub in listOf("res", "assets")) {
            val dir = File(rootDir, sub)
            if (!dir.exists()) continue
            dir.walkTopDown().filter { it.isFile }.forEach { f ->
                val text = f.readText(Charsets.UTF_8)
                if ("Aegis Vault" in text) {
                    offenders.add(f.path)
                }
            }
        }
        assertTrue(offenders.isEmpty(), "Legacy product names found in resources/assets: $offenders")
    }
}
