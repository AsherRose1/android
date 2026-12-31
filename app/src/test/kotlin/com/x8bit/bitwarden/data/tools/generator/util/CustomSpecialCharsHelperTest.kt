package com.x8bit.bitwarden.data.tools.generator.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.SecureRandom

class CustomSpecialCharsHelperTest {

    @Test
    fun `sanitize strips letters, digits, whitespace, control chars, and non-ASCII and deduplicates`() {
        val raw = "aZ09 !@!# \t\n\r _-+=~é€😀#@"
        assertEquals("!@#_-+=~", CustomSpecialCharsHelper.sanitize(raw))
    }

    @Test
    fun `sanitize returns empty string for blank or non-symbol input`() {
        assertEquals("", CustomSpecialCharsHelper.sanitize(""))
        assertEquals("", CustomSpecialCharsHelper.sanitize("   \t\n"))
        assertEquals("", CustomSpecialCharsHelper.sanitize("abcXYZ123456"))
    }

    @Test
    fun `effectiveSet falls back to default SDK special chars when sanitized input is empty`() {
        assertEquals(
            CustomSpecialCharsHelper.DEFAULT_SDK_SPECIAL_CHARS,
            CustomSpecialCharsHelper.effectiveSet(""),
        )
        assertEquals(
            CustomSpecialCharsHelper.DEFAULT_SDK_SPECIAL_CHARS,
            CustomSpecialCharsHelper.effectiveSet("abc123   "),
        )
        assertEquals(
            "_-?",
            CustomSpecialCharsHelper.effectiveSet("a_b-c?_-"),
        )
    }

    @Test
    fun `applyCustomSpecialChars preserves sdkPassword verbatim when custom set is blank`() {
        val sdkPassword = "Ab3!@#xY9\$%^&*"
        assertEquals(
            sdkPassword,
            CustomSpecialCharsHelper.applyCustomSpecialChars(
                sdkPassword = sdkPassword,
                rawCustomSpecialChars = "",
            ),
        )
        assertEquals(
            sdkPassword,
            CustomSpecialCharsHelper.applyCustomSpecialChars(
                sdkPassword = sdkPassword,
                rawCustomSpecialChars = "abc 123",
            ),
        )
    }

    @Test
    fun `applyCustomSpecialChars replaces only default special chars with allowed symbols and preserves length`() {
        val sdkPassword = "Ab3!@#xY9\$%^&*zQ0"
        val allowed = "_-+"
        val result = CustomSpecialCharsHelper.applyCustomSpecialChars(
            sdkPassword = sdkPassword,
            rawCustomSpecialChars = "_-+a1 ",
            secureRandom = SecureRandom(),
        )

        assertEquals(sdkPassword.length, result.length)
        // Non-special characters remain untouched at the exact same positions.
        for (i in sdkPassword.indices) {
            val orig = sdkPassword[i]
            if (orig !in CustomSpecialCharsHelper.DEFAULT_SDK_SPECIAL_CHARS) {
                assertEquals(orig, result[i])
            } else {
                assertTrue(
                    result[i] in allowed,
                    "Expected '${result[i]}' at index $i to be in '$allowed'",
                )
            }
        }
    }

    @Test
    fun `applyCustomSpecialChars works with single-symbol allowed set`() {
        val sdkPassword = "!@#\$%^&*Ab1"
        val result = CustomSpecialCharsHelper.applyCustomSpecialChars(
            sdkPassword = sdkPassword,
            rawCustomSpecialChars = "~",
        )
        assertEquals("~~~~~~~~Ab1", result)
    }

    @Test
    fun `applyCustomSpecialChars replaces any non-alphanumeric SDK symbol even outside default set`() {
        val sdkPassword = "Ab1~-?+!xY9"
        val result = CustomSpecialCharsHelper.applyCustomSpecialChars(
            sdkPassword = sdkPassword,
            rawCustomSpecialChars = "_",
        )
        assertEquals("Ab1_____xY9", result)
    }
}
