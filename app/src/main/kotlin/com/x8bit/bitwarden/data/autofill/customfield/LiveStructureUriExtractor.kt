package com.x8bit.bitwarden.data.autofill.customfield

import android.app.assist.AssistStructure
import android.net.Uri
import android.os.Build
import com.x8bit.bitwarden.data.autofill.model.AutofillAppInfo
import com.x8bit.bitwarden.data.autofill.model.AutofillRequest
import com.x8bit.bitwarden.data.autofill.parser.AutofillParser
import javax.inject.Inject

/**
 * Extracts and validates the URI from an [AssistStructure] inside trampoline/picker Activities
 * where [android.service.autofill.FillRequest] flags are unavailable.
 *
 * NOTE (S5): When invoked from an `AutofillService` `setAuthentication()` callback, Android passes
 * the saved [AssistStructure] snapshot from the original `onFillRequest()`, NOT a freshly
 * captured live post-tap structure.
 *
 * Strategy:
 * 1. Delegates to upstream's [AutofillParser.parse] first to preserve exact `URL_BARS` and
 *    upstream URI rules whenever the structure produces a fillable partition.
 * 2. If upstream returns `Unfillable`, inspects the [AssistStructure] directly for the deepest
 *    focused node's inherited `webDomain`/`webScheme` (failing closed if no node is focused and
 *    multiple conflicting web domains exist), known browser URL bar text strictly for known
 *    browser packages (preventing arbitrary native app URL-bar spoofing), or
 *    `androidapp://<package>`.
 * 3. Rejects blocklisted system and Bitwarden self-URIs.
 */
class LiveStructureUriExtractor @Inject constructor(
    private val autofillParser: AutofillParser,
) {

    /**
     * Returns the canonical URI for [structure], or `null` if missing or blocklisted.
     */
    fun extractLiveUri(
        context: android.content.Context,
        structure: AssistStructure,
    ): String? {
        val appInfo = AutofillAppInfo(
            context = context.applicationContext,
            packageName = context.packageName,
            sdkInt = Build.VERSION.SDK_INT,
        )
        val parsedUri = when (val parsed = autofillParser.parse(appInfo, structure)) {
            is AutofillRequest.Fillable -> parsed.uri
            AutofillRequest.Unfillable -> null
        }
        val candidate = parsedUri ?: extractFallbackUriFromStructure(structure) ?: return null
        return candidate.takeUnless(::isBlockListedUri)
    }

    /**
     * Returns `true` when [uri] is an `androidapp://` URI pointing to a known web browser package
     * (meaning the actual website domain could not be extracted). Automatic Login custom-field
     * matching MUST be skipped in this case to avoid matching browser-package logins across sites.
     */
    fun isBrowserPackageFallbackUri(uri: String): Boolean {
        if (!uri.startsWith(ANDROID_APP_SCHEME, ignoreCase = true)) return false
        val packageName = uri.removePrefix(ANDROID_APP_SCHEME).trim().lowercase()
        return packageName in KNOWN_BROWSER_PACKAGES
    }

    /**
     * Extracts a compact display label (e.g., `portal.example.com` or `com.example.app`) for the
     * picker sheet header.
     */
    fun formatHostLabel(uri: String): String {
        if (uri.startsWith(ANDROID_APP_SCHEME, ignoreCase = true)) {
            return uri.removePrefix(ANDROID_APP_SCHEME)
        }
        return runCatching { Uri.parse(uri).host }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: uri
    }

    internal fun isBlockListedUri(uri: String): Boolean {
        val lower = uri.lowercase()
        return lower in BLOCK_LISTED_SELF_URIS
    }

    private fun extractFallbackUriFromStructure(structure: AssistStructure): String? {
        val pkg = structure.activityComponent?.packageName?.takeIf { it.isNotBlank() }
        val isKnownBrowser = pkg?.lowercase() in KNOWN_BROWSER_PACKAGES
        val allowedUrlBarIds = pkg?.lowercase()?.let { BROWSER_URL_BAR_IDS[it] }.orEmpty()
        var deepestFocusedWebUri: String? = null
        val distinctWebUris = LinkedHashSet<String>()
        var foundUrlBarText: String? = null
        val visitedCount = intArrayOf(0)

        for (i in 0 until structure.windowNodeCount) {
            if (visitedCount[0] >= MAX_SCANNED_NODES) break
            val root = structure.getWindowNodeAt(i).rootViewNode ?: continue
            scanNodeForUri(
                node = root,
                inheritedDomain = null,
                inheritedScheme = null,
                isKnownBrowser = isKnownBrowser,
                inWebView = isKnownBrowser,
                allowedUrlBarIds = allowedUrlBarIds,
                depth = 0,
                visitedCount = visitedCount,
                onNodeWebUri = { isFocused, uri ->
                    distinctWebUris.add(uri)
                    if (isFocused) {
                        deepestFocusedWebUri = uri
                    }
                },
                onUrlBar = { text -> if (foundUrlBarText == null) foundUrlBarText = text },
            )
        }

        // Prefer the deepest focused node's inherited domain so an unrelated iframe/banner
        // appearing earlier in the DOM cannot spoof the target URI.
        if (deepestFocusedWebUri != null) return deepestFocusedWebUri

        // With no focused web node, accept a webDomain only when all web nodes agree on one origin;
        // multiple conflicting domains fail closed to avoid iframe spoofing.
        if (distinctWebUris.size == 1) return distinctWebUris.first()
        if (distinctWebUris.size > 1) return null

        val normalizedUrlBar = foundUrlBarText?.let(::normalizeUrlBarText)
        if (normalizedUrlBar != null) return normalizedUrlBar

        return pkg?.let { "$ANDROID_APP_SCHEME$it" }
    }

    @Suppress("LongParameterList")
    private fun scanNodeForUri(
        node: AssistStructure.ViewNode,
        inheritedDomain: String?,
        inheritedScheme: String?,
        isKnownBrowser: Boolean,
        inWebView: Boolean,
        allowedUrlBarIds: Set<String>,
        depth: Int,
        visitedCount: IntArray,
        onNodeWebUri: (isFocused: Boolean, uri: String) -> Unit,
        onUrlBar: (String) -> Unit,
    ) {
        if (depth > MAX_TREE_DEPTH || visitedCount[0] >= MAX_SCANNED_NODES) return
        visitedCount[0]++

        val rawNodeDomain = node.webDomain?.takeIf { it.isNotBlank() }
        val isWebViewContext = inWebView || (
            rawNodeDomain != null && (
                runCatching { node.htmlInfo != null }.getOrDefault(false) ||
                    runCatching {
                        node.className?.contains("WebView", ignoreCase = true) == true
                    }.getOrDefault(false)
                )
            )
        val trustedNodeDomain = if (isKnownBrowser || isWebViewContext) rawNodeDomain else null
        val domain = trustedNodeDomain ?: inheritedDomain
        val scheme = node.webScheme?.takeIf { it.isNotBlank() } ?: inheritedScheme
        if (domain != null) {
            sanitizeWebUri(rawDomain = domain, rawScheme = scheme)?.let { sanitized ->
                onNodeWebUri(node.isFocused, sanitized)
            }
        }

        if (allowedUrlBarIds.isNotEmpty()) {
            val idEntry = node.idEntry?.substringAfterLast('/')
            if (idEntry != null && idEntry in allowedUrlBarIds) {
                val text = node.text?.toString()?.trim()
                if (!text.isNullOrBlank()) {
                    onUrlBar(text)
                }
            }
        }

        if (depth >= MAX_TREE_DEPTH || visitedCount[0] >= MAX_SCANNED_NODES) return
        for (i in 0 until node.childCount) {
            if (visitedCount[0] >= MAX_SCANNED_NODES) break
            val child = node.getChildAt(i) ?: continue
            scanNodeForUri(
                node = child,
                inheritedDomain = domain,
                inheritedScheme = scheme,
                isKnownBrowser = isKnownBrowser,
                inWebView = isWebViewContext,
                allowedUrlBarIds = allowedUrlBarIds,
                depth = depth + 1,
                visitedCount = visitedCount,
                onNodeWebUri = onNodeWebUri,
                onUrlBar = onUrlBar,
            )
        }
    }

    internal fun normalizeUrlBarText(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
        if (trimmed.contains('\\') || trimmed.contains('@')) return null
        val withScheme = when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            "://" in trimmed -> return null
            trimmed.contains('.') -> "https://$trimmed"
            else -> return null
        }
        val afterScheme = withScheme.substringAfter("://")
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty() || authority.contains('@')) return null
        val hostPart = if (authority.startsWith('[')) {
            if (!authority.contains(']')) return null
            authority.substringBefore(']') + "]"
        } else {
            val host = authority.substringBefore(':')
            val portStr = authority.substringAfter(':', missingDelimiterValue = "")
            if (portStr.isNotEmpty()) {
                val port = portStr.toIntOrNull() ?: return null
                if (port !in 1..65535) return null
            }
            host
        }
        if (hostPart.isEmpty() || !VALID_HOST_REGEX.matches(hostPart)) return null
        return withScheme
    }

    internal companion object {
        internal const val MAX_TREE_DEPTH = 40
        internal const val MAX_SCANNED_NODES = 2_000
        private const val ANDROID_APP_SCHEME = "androidapp://"
        private val VALID_HOST_REGEX =
            Regex("^(\\[[0-9a-fA-F:]+\\]|[a-zA-Z0-9]([a-zA-Z0-9.-]*[a-zA-Z0-9])?)$")

        /**
         * Validates [rawDomain] against [VALID_HOST_REGEX] and restricts [rawScheme] to `http` or
         * `https` (defaulting null/blank to `https`), returning a canonical `scheme://host` URI or
         * `null` if malformed/disallowed.
         */
        internal fun sanitizeWebUri(rawDomain: String?, rawScheme: String?): String? {
            val domain = rawDomain?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (!VALID_HOST_REGEX.matches(domain)) return null
            val effectiveScheme = rawScheme?.trim()?.takeIf { it.isNotEmpty() }?.lowercase() ?: "https"
            if (effectiveScheme != "http" && effectiveScheme != "https") return null
            return "$effectiveScheme://${domain.lowercase()}"
        }

        private val BLOCK_LISTED_SELF_URIS = setOf(
            "androidapp://android",
            "androidapp://com.android.settings",
            "androidapp://com.oneplus.applocker",
            "androidapp://com.x8bit.bitwarden",
            "androidapp://com.x8bit.bitwarden.dev",
            "androidapp://com.x8bit.bitwarden.beta",
            "androidapp://com.x8bit.bitwarden.fork",
            "androidapp://com.x8bit.bitwarden.fork.dev",
        )

        /**
         * Browser-package-scoped URL bar ID allowlist (mirrors upstream `URL_BARS` scoping so
         * arbitrary native apps cannot spoof a website URI with a view named `url` or
         * `search_box_text`).
         */
        private val BROWSER_URL_BAR_IDS: Map<String, Set<String>> = mapOf(
            "com.android.chrome" to setOf("url_bar"),
            "com.chrome.beta" to setOf("url_bar"),
            "com.chrome.dev" to setOf("url_bar"),
            "com.chrome.canary" to setOf("url_bar"),
            "org.cromite.cromite" to setOf("url_bar"),
            "com.brave.browser" to setOf("url_bar"),
            "com.brave.browser_beta" to setOf("url_bar"),
            "com.brave.browser_nightly" to setOf("url_bar"),
            "com.microsoft.emmx" to setOf("url_bar"),
            "com.sec.android.app.sbrowser" to setOf("location_bar_edit_text"),
            "com.opera.browser" to setOf("url_bar"),
            "com.vivaldi.browser" to setOf("url_bar"),
            "org.mozilla.firefox" to setOf("mozac_browser_toolbar_url_view"),
            "org.mozilla.firefox_beta" to setOf("mozac_browser_toolbar_url_view"),
            "org.mozilla.fenix" to setOf("mozac_browser_toolbar_url_view"),
            "io.github.forkmaintainers.iceraven" to setOf("mozac_browser_toolbar_url_view"),
            "us.spotco.fennec_dos" to setOf("mozac_browser_toolbar_url_view"),
            "com.duckduckgo.mobile.android" to setOf("omnibarTextInput"),
            "app.vanadium.browser" to setOf("url_bar"),
            "com.kiwibrowser.browser" to setOf("url_bar"),
            "com.kiwibrowser.browser.dev" to setOf("url_bar"),
        )

        private val KNOWN_BROWSER_PACKAGES = setOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.chrome.canary",
            "org.cromite.cromite",
            "com.brave.browser",
            "com.brave.browser_beta",
            "com.brave.browser_nightly",
            "org.mozilla.firefox",
            "org.mozilla.firefox_beta",
            "org.mozilla.fenix",
            "io.github.forkmaintainers.iceraven",
            "us.spotco.fennec_dos",
            "com.vivaldi.browser",
            "com.microsoft.emmx",
            "com.sec.android.app.sbrowser",
            "com.opera.browser",
            "com.duckduckgo.mobile.android",
            "app.vanadium.browser",
            "com.kiwibrowser.browser",
            "com.kiwibrowser.browser.dev",
        )
    }
}
