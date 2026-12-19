package app.aegis.vault

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.File

class NameRulesTest {

    @Test
    fun `rejects forbidden file names`() {
        val forbiddenNames = listOf(
            "/",
            "../",
            "..",
            "a/b.txt",
            "a\\b.txt",
            "a\\b",
            "a/b",
            "\u0000",
            "\u0001",
            "\u0002",
            "\u0003",
            "\u0004"
        )

        for (name in forbiddenNames) {
            assertThrows<IllegalArgumentException> {
                NameRules.validate(name)
            }
        }
    }

    @Test
    fun `accepts valid file names`() {
        val allowedNames = listOf(
            "contract (copy).txt",
            "notes 14.12.md",
            "file.txt",
            "test.md",
            "a",
            "a.txt",
            "file with spaces.txt",
            "file-with-dashes.txt",
            "file_with_underscores.txt",
            "file.with.dots.txt",
            "file123.txt",
            "file-123.md"
        )

        for (name in allowedNames) {
            NameRules.validate(name)
        }
    }

    @Test
    fun `enforces maximum file name length`() {
        val longName = "a".repeat(256)
        assertThrows<IllegalArgumentException> {
            NameRules.validate(longName)
        }

        val validName = "a".repeat(255)
        NameRules.validate(validName)
    }
}
