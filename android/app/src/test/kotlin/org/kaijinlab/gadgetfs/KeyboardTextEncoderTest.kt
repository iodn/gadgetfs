package org.kaijinlab.gadgetfs

import org.junit.Assert.*
import org.junit.Test

class KeyboardTextEncoderTest {
    @Test fun usPunctuationKeepsTheExpectedModifiersAndUsages() {
        val expected = mapOf(
            '"' to KeyStroke(2, 0x34), '\'' to KeyStroke(0, 0x34),
            '|' to KeyStroke(2, 0x31), '\\' to KeyStroke(0, 0x31),
            '@' to KeyStroke(2, 0x1f), '#' to KeyStroke(2, 0x20))
        for ((char, stroke) in expected) {
            assertEquals(listOf(listOf(stroke)), KeyboardTextEncoder.encode(char.toString(), 0))
        }
    }

    @Test fun spanishAltGrHasNoControlModifier() {
        val expected = mapOf(
            '@' to 0x1f, '|' to 0x1e, '\\' to 0x35, '[' to 0x2f,
            ']' to 0x30, '{' to 0x34, '}' to 0x31, '#' to 0x20, '\u20ac' to 0x08)
        for ((char, usage) in expected) {
            val stroke = KeyboardTextEncoder.encode(char.toString(), 12).single().single()
            assertEquals(KeyStroke(0x40, usage), stroke)
            assertEquals(0, stroke.modifiers and 1)
        }
    }

    @Test fun allNineteenLayoutsCoverPrintableAsciiWithoutSilentSkipping() {
        val ascii = (32..126).map(Int::toChar).joinToString("")
        assertEquals(19, KeyboardLayout.getAllLayouts().size)
        for ((layout, _) in KeyboardLayout.getAllLayouts()) {
            val groups = KeyboardTextEncoder.encode(ascii, layout)
            assertEquals(ascii.length, groups.size)
            assertTrue(groups.all { it.isNotEmpty() })
            val reports = KeyboardTextEncoder.reports(groups.flatten())
            assertTrue(reports.all { it.size == 8 })
            assertArrayEquals(ByteArray(8), reports.last())
        }
    }

    @Test fun literalKeywordsAndLeadingTrailingWhitespaceAreText() {
        val groups = KeyboardTextEncoder.encode("  ENTER \t\r\n", 0)
        assertEquals(10, groups.size)
        assertEquals(0x2c, groups[0].single().keyCode)
        assertEquals(0x08, groups[2].single().keyCode)
        assertEquals(2, groups[2].single().modifiers)
        assertEquals(0x2b, groups[8].single().keyCode)
        assertEquals(0x28, groups[9].single().keyCode)
    }

    @Test fun literalDeadKeysUseSpaceButComposedAccentsDoNot() {
        val literal = KeyboardTextEncoder.encode("\u00b4", 12).single().single()
        assertEquals(0x2c, literal.terminatorKeyCode)
        val composed = KeyboardTextEncoder.encode("\u00e1", 12).single()
        assertEquals(listOf(KeyStroke(0, 0x34), KeyStroke(0, 0x04)), composed)
        assertEquals(composed, KeyboardTextEncoder.encode("a\u0301", 12).single())
        val reports = KeyboardTextEncoder.reports(listOf(literal))
        assertEquals(5, reports.size)
        assertArrayEquals(byteArrayOf(0, 0, 0x2c, 0, 0, 0, 0, 0), reports[3])
        assertArrayEquals(ByteArray(8), reports[4])
    }

    @Test fun unsupportedCharactersFailTheWholeEncodingInsteadOfDroppingData() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            KeyboardTextEncoder.encode("valid text \uD83D\uDE00", 0)
        }
        assertTrue(error.message!!.contains("No text was sent"))
        assertThrows(IllegalArgumentException::class.java) {
            KeyboardTextEncoder.encode("text", 999)
        }
        assertThrows(IllegalArgumentException::class.java) {
            KeyboardTextEncoder.encode("a".repeat(8193), 0)
        }
    }

    @Test fun layoutSpecificLetterPositionsAreNotHardcodedUs() {
        assertEquals(0x14, KeyboardTextEncoder.encode("a", 10).single().single().keyCode)
        assertEquals(0x1d, KeyboardTextEncoder.encode("y", 14).single().single().keyCode)
    }
}
