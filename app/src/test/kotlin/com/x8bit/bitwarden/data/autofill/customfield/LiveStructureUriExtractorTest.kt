package com.x8bit.bitwarden.data.autofill.customfield

import android.app.assist.AssistStructure
import android.content.Context
import com.x8bit.bitwarden.data.autofill.model.AutofillRequest
import com.x8bit.bitwarden.data.autofill.parser.AutofillParser
import io.mockk.every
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
    fun `rejects all Bitwarden self-URIs including fork variants and system URIs`() {
        assertTrue(extractor.isBlockListedUri("androidapp://android"))
        assertTrue(extractor.isBlockListedUri("androidapp://com.android.settings"))
        assertTrue(extractor.isBlockListedUri("androidapp://com.oneplus.applocker"))
        assertTrue(extractor.isBlockListedUri("androidapp://com.x8bit.bitwarden"))
        assertTrue(extractor.isBlockListedUri("androidapp://com.x8bit.bitwarden.fork"))
        assertTrue(extractor.isBlockListedUri("androidapp://com.x8bit.bitwarden.fork.dev"))
        assertFalse(extractor.isBlockListedUri("https://vault.example.com"))
    }

    @Test
    fun `normalizes browser URL bar text safely and rejects spoofing syntax`() {
        assertEquals("https://portal.example.com/login", extractor.normalizeUrlBarText("portal.example.com/login"))
        assertEquals("http://localhost:8080", extractor.normalizeUrlBarText("http://localhost:8080"))
        assertNull(extractor.normalizeUrlBarText("search query with spaces"))
        assertNull(extractor.normalizeUrlBarText("notadomain"))
        assertNull(extractor.normalizeUrlBarText("https://evil.com@bank.example.com"))
        assertNull(extractor.normalizeUrlBarText("javascript:alert(1)"))
        assertNull(extractor.normalizeUrlBarText("file:///etc/passwd"))
        assertNull(extractor.normalizeUrlBarText("https://bank.example.com\\@evil.com"))
        assertNull(extractor.normalizeUrlBarText("https://bank.example.com:99999"))
    }

    @Test
    fun `native app URL bar text cannot spoof a web URI (Neon S2)`() {
        val parser: AutofillParser = mockk {
            every { parse(any(), any<AssistStructure>()) } returns AutofillRequest.Unfillable
        }
        val localExtractor = LiveStructureUriExtractor(parser)
        val context: Context = mockk(relaxed = true) {
            every { applicationContext } returns this
            every { packageName } returns "com.x8bit.bitwarden.fork"
        }
        val fakeUrlBar: AssistStructure.ViewNode = mockk {
            every { webDomain } returns null
            every { webScheme } returns null
            every { isFocused } returns false
            every { idEntry } returns "url_bar"
            every { text } returns "bank.example.com"
            every { childCount } returns 0
        }
        val structure: AssistStructure = mockk {
            every { activityComponent } returns mockk {
                every { packageName } returns "com.evil.nativeapp"
            }
            every { windowNodeCount } returns 1
            every { getWindowNodeAt(0) } returns mockk {
                every { rootViewNode } returns fakeUrlBar
            }
        }
        assertEquals("androidapp://com.evil.nativeapp", localExtractor.extractLiveUri(context, structure))
    }

    @Test
    fun `focused iframe domain wins over earlier banner domain and conflicting unfocused domains fail closed (Neon S2)`() {
        val parser: AutofillParser = mockk {
            every { parse(any(), any<AssistStructure>()) } returns AutofillRequest.Unfillable
        }
        val localExtractor = LiveStructureUriExtractor(parser)
        val context: Context = mockk(relaxed = true) {
            every { applicationContext } returns this
            every { packageName } returns "com.x8bit.bitwarden.fork"
        }
        fun webNode(
            domain: String,
            focused: Boolean,
            children: List<AssistStructure.ViewNode> = emptyList(),
        ): AssistStructure.ViewNode = mockk {
            every { webDomain } returns domain
            every { webScheme } returns "https"
            every { isFocused } returns focused
            every { idEntry } returns null
            every { text } returns null
            every { childCount } returns children.size
            children.forEachIndexed { idx, child -> every { getChildAt(idx) } returns child }
        }
        val rootWithFocus: AssistStructure.ViewNode = webNode(
            domain = "ads.evil.example",
            focused = false,
            children = listOf(webNode(domain = "bank.example.com", focused = true)),
        )
        val focusedStructure: AssistStructure = mockk {
            every { activityComponent } returns mockk { every { packageName } returns "com.android.chrome" }
            every { windowNodeCount } returns 1
            every { getWindowNodeAt(0) } returns mockk { every { rootViewNode } returns rootWithFocus }
        }
        assertEquals("https://bank.example.com", localExtractor.extractLiveUri(context, focusedStructure))

        val rootConflictingUnfocused: AssistStructure.ViewNode = webNode(
            domain = "site-a.example",
            focused = false,
            children = listOf(webNode(domain = "site-b.example", focused = false)),
        )
        val conflictingStructure: AssistStructure = mockk {
            every { activityComponent } returns mockk { every { packageName } returns "com.android.chrome" }
            every { windowNodeCount } returns 1
            every { getWindowNodeAt(0) } returns mockk { every { rootViewNode } returns rootConflictingUnfocused }
        }
        assertNull(localExtractor.extractLiveUri(context, conflictingStructure))
    }

    @Test
    fun `sanitizeWebUri validates host and restricts scheme to http or https`() {
        assertEquals("https://bank.example.com", LiveStructureUriExtractor.sanitizeWebUri("Bank.Example.COM", null))
        assertEquals("http://localhost", LiveStructureUriExtractor.sanitizeWebUri("localhost", "HTTP"))
        assertNull(LiveStructureUriExtractor.sanitizeWebUri("evil.com@bank.example.com", "https"))
        assertNull(LiveStructureUriExtractor.sanitizeWebUri("bank.example.com/path", "https"))
        assertNull(LiveStructureUriExtractor.sanitizeWebUri("bank.example.com evil", "https"))
        assertNull(LiveStructureUriExtractor.sanitizeWebUri("bank.example.com", "javascript"))
        assertNull(LiveStructureUriExtractor.sanitizeWebUri("bank.example.com", "file"))
    }

    @Test
    fun `non-browser native app cannot spoof webDomain without WebView context and deep trees cap safely`() {
        val parser: AutofillParser = mockk {
            every { parse(any(), any<AssistStructure>()) } returns AutofillRequest.Unfillable
        }
        val localExtractor = LiveStructureUriExtractor(parser)
        val context: Context = mockk(relaxed = true) {
            every { applicationContext } returns this
            every { packageName } returns "com.x8bit.bitwarden.fork"
        }

        // Malicious native EditText setting webDomain directly -> ignored, falls back to androidapp://.
        val spoofedNativeNode: AssistStructure.ViewNode = mockk {
            every { webDomain } returns "bank.example.com"
            every { webScheme } returns "https"
            every { isFocused } returns true
            every { htmlInfo } returns null
            every { className } returns "android.widget.EditText"
            every { idEntry } returns null
            every { text } returns null
            every { childCount } returns 0
        }
        val nativeStructure: AssistStructure = mockk {
            every { activityComponent } returns mockk { every { packageName } returns "com.evil.nativeapp" }
            every { windowNodeCount } returns 1
            every { getWindowNodeAt(0) } returns mockk { every { rootViewNode } returns spoofedNativeNode }
        }
        assertEquals("androidapp://com.evil.nativeapp", localExtractor.extractLiveUri(context, nativeStructure))

        // Legitimate in-app WebView inside a native app still resolves its sanitized webDomain.
        val webViewNode: AssistStructure.ViewNode = mockk {
            every { webDomain } returns "oauth.example.com"
            every { webScheme } returns "https"
            every { isFocused } returns true
            every { htmlInfo } returns null
            every { className } returns "android.webkit.WebView"
            every { idEntry } returns null
            every { text } returns null
            every { childCount } returns 0
        }
        val webViewStructure: AssistStructure = mockk {
            every { activityComponent } returns mockk { every { packageName } returns "com.legit.nativeapp" }
            every { windowNodeCount } returns 1
            every { getWindowNodeAt(0) } returns mockk { every { rootViewNode } returns webViewNode }
        }
        assertEquals("https://oauth.example.com", localExtractor.extractLiveUri(context, webViewStructure))

        // Malformed webDomain in browser is rejected (falls back to androidapp://com.android.chrome).
        val badDomainNode: AssistStructure.ViewNode = mockk {
            every { webDomain } returns "evil.com@bank.example.com"
            every { webScheme } returns "https"
            every { isFocused } returns true
            every { idEntry } returns null
            every { text } returns null
            every { childCount } returns 0
        }
        val badDomainStructure: AssistStructure = mockk {
            every { activityComponent } returns mockk { every { packageName } returns "com.android.chrome" }
            every { windowNodeCount } returns 1
            every { getWindowNodeAt(0) } returns mockk { every { rootViewNode } returns badDomainNode }
        }
        assertEquals("androidapp://com.android.chrome", localExtractor.extractLiveUri(context, badDomainStructure))

        // Deep tree beyond MAX_TREE_DEPTH terminates without StackOverflowError.
        var deepNode: AssistStructure.ViewNode = mockk {
            every { webDomain } returns "deep.example.com"
            every { webScheme } returns "https"
            every { isFocused } returns true
            every { idEntry } returns null
            every { text } returns null
            every { childCount } returns 0
        }
        repeat(LiveStructureUriExtractor.MAX_TREE_DEPTH + 10) {
            val child = deepNode
            deepNode = mockk {
                every { webDomain } returns null
                every { webScheme } returns null
                every { isFocused } returns false
                every { idEntry } returns null
                every { text } returns null
                every { childCount } returns 1
                every { getChildAt(0) } returns child
            }
        }
        val deepStructure: AssistStructure = mockk {
            every { activityComponent } returns mockk { every { packageName } returns "com.android.chrome" }
            every { windowNodeCount } returns 1
            every { getWindowNodeAt(0) } returns mockk { every { rootViewNode } returns deepNode }
        }
        assertEquals("androidapp://com.android.chrome", localExtractor.extractLiveUri(context, deepStructure))
    }
}
