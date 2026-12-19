package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File

class WelcomeTextTest {
    @Test
    fun `step 18E_14 welcome strings exist in strings_xml and contain no forbidden hype words`() {
        val stringsFile = listOf(
            File("app/src/main/res/values/strings.xml"),
            File("src/main/res/values/strings.xml")
        ).first { it.exists() }.readText(Charsets.UTF_8)

        assertTrue(stringsFile.contains("<string name=\"app_name\">TREZER EN</string>"))
        assertTrue(stringsFile.contains("Offline encrypted vault"))
        assertTrue(stringsFile.contains("If the passphrase is lost, the container cannot be opened by anyone."))
        assertTrue(stringsFile.contains("XChaCha20-Poly1305"))
        assertTrue(stringsFile.contains("Argon2id"))

        val lower = stringsFile.lowercase()
        assertFalse("military" in lower)
        assertFalse("unbreakable" in lower)
        assertFalse("100 %" in lower || "100%" in lower)
    }
}
