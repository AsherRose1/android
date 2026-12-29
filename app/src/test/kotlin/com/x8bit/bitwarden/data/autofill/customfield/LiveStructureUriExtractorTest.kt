package com.x8bit.bitwarden.data.autofill.customfield

import com.x8bit.bitwarden.data.autofill.parser.AutofillParser
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LiveStructureUriExtractorTest {

    private val extractor = LiveStructureUriExtractor(autofillParser = mockk(relaxed = true))

    @Test
    fun `detects known browser package fallback URIs and ignores native app or web URIs`() {
        assertTrue(extractor.isBrowserPackageFallbackUri("androidapp://org.cromite.cromite"))
        assertTrue(extractor.isBrowserPackageFallbackUri("androidapp://org.mozilla.firefox"))
        assertTrue(extractor.isBrowserPackageFallbackUri("androidapp://com.brave.browser"))
        assertFalse(extractor.isBrowserPackageFallbackUri("androidapp://com.example.banking"))
        assertFalse(extractor.isBrowserPackageFallbackUri("https://portal.example.com"))
    }

    @Test
    fun `rejects all Bitwarden self-URIs including fork variants`() {
        assertTrue(extractor.isBlockListedUri("androidapp://com.x8bit.bitwarden"))
        assertTrue(extractor.isBlockListedUri("androidapp://com.x8bit.bitwarden.fork"))
        assertTrue(extractor.isBlockListedUri("androidapp://com.x8bit.bitwarden.fork.dev"))
        assertFalse(extractor.isBlockListedUri("https://vault.example.com"))
    }

    @Test
    fun `normalizes browser URL bar text safely`() {
        assertEquals("https://portal.example.com/login", extractor.normalizeUrlBarText("portal.example.com/login"))
        assertEquals("http://localhost:8080", extractor.normalizeUrlBarText("http://localhost:8080"))
        assertNull(extractor.normalizeUrlBarText("search query with spaces"))
        assertNull(extractor.normalizeUrlBarText("notadomain"))
    }
}