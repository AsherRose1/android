package com.x8bit.bitwarden.data.autofill.customfield

import android.app.assist.AssistStructure
import android.net.Uri
import android.os.Build
import com.x8bit.bitwarden.data.autofill.model.AutofillAppInfo
import com.x8bit.bitwarden.data.autofill.model.AutofillRequest
import com.x8bit.bitwarden.data.autofill.parser.AutofillParser
import javax.inject.Inject

/**
 * Extracts and validates the live URI from an [AssistStructure] inside trampoline/picker
 * Activities where [android.service.autofill.FillRequest] flags are unavailable.
 *
 * Strategy:
 * 1. Delegates to upstream's [AutofillParser.parse] first to preserve exact `URL_BARS` and
 *    upstream URI rules whenever the structure produces a fillable partition.
 * 2. If upstream returns `Unfillable` (expected for hintless fields invoked via manual request
 *    once re-parsed without `FLAG_MANUAL_REQUEST`), scans the [AssistStructure] directly for
 *    inherited `webDomain`/`webScheme`, known browser URL bar text, or `androidapp://<package>`.
 * 3. Rejects any blocklisted Bitwarden self-URI.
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
        var foundWebUri: String? = null
        var foundUrlBarText: String? = null

        for (i in 0 until structure.windowNodeCount) {
            val root = structure.getWindowNodeAt(i).rootViewNode ?: continue
            scanNodeForUri(
                node = root,
                onWebUri = { uri -> if (foundWebUri == null) foundWebUri = uri },
                onUrlBar = { text -> if (foundUrlBarText == null) foundUrlBarText = text },
            )
            if (foundWebUri != null) break
        }

        if (foundWebUri != null) return foundWebUri

        val normalizedUrlBar = foundUrlBarText?.let(::normalizeUrlBarText)
        if (normalizedUrlBar != null) return normalizedUrlBar

        val pkg = structure.activityComponent?.packageName?.takeIf { it.isNotBlank() }
            ?: return null
        return "$ANDROID_APP_SCHEME$pkg"
    }

    private fun scanNodeForUri(
        node: AssistStructure.ViewNode,
        onWebUri: (String) -> Unit,
        onUrlBar: (String) -> Unit,
    ) {
        val domain = node.webDomain?.takeIf { it.isNotBlank() }
        if (domain != null) {
            val scheme = node.webScheme?.takeIf { it.isNotBlank() } ?: "https"
            onWebUri("$scheme://$domain")
        }

        val idEntry = node.idEntry?.substringAfterLast('/')
        if (idEntry != null && idEntry in KNOWN_URL_BAR_IDS) {
            val text = node.text?.toString()?.trim()
            if (!text.isNullOrBlank()) {
                onUrlBar(text)
            }
        }

        for (i in 0 until node.childCount) {
            scanNodeForUri(node.getChildAt(i), onWebUri, onUrlBar)
        }
    }

    internal fun normalizeUrlBarText(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.contains(' ')) return null
        val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else if (trimmed.contains('.')) {
            "https://$trimmed"
        } else {
            return null
        }
        return withScheme
    }

    internal companion object {
        private const val ANDROID_APP_SCHEME = "androidapp://"

        private val BLOCK_LISTED_SELF_URIS = setOf(
            "androidapp://com.x8bit.bitwarden",
            "androidapp://com.x8bit.bitwarden.dev",
            "androidapp://com.x8bit.bitwarden.beta",
            "androidapp://com.x8bit.bitwarden.fork",
            "androidapp://com.x8bit.bitwarden.fork.dev",
        )

        private val KNOWN_URL_BAR_IDS = setOf(
            "url_bar",
            "mozac_browser_toolbar_url_view",
            "url_field",
            "location_bar_edit_text",
            "search_box_text",
            "addressbarEdit",
            "url",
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