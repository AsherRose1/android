package com.x8bit.bitwarden.data.autofill.parser

import android.app.assist.AssistStructure
import android.view.View
import android.view.autofill.AutofillId
import javax.inject.Inject

/**
 * Framework-independent snapshot of a single node in an [AssistStructure] tree, enabling pure
 * JUnit 5 testing of native views and nested Chromium/Android WebView virtual hierarchies.
 */
data class AutofillScannedNode(
    val autofillId: AutofillId?,
    val isFocused: Boolean,
    val isEditable: Boolean,
    val isVisible: Boolean,
    val isEnabled: Boolean,
    val autofillType: Int,
    val inputType: Int,
    val maxTextLength: Int,
    val className: String?,
    val autofillHints: List<String>,
    val idEntry: String?,
    val hint: String?,
    val contentDescription: String?,
    val htmlTag: String?,
    val htmlAttributes: Map<String, String>,
    val inheritedWebDomain: String?,
    val inheritedWebScheme: String?,
    val children: List<AutofillScannedNode> = emptyList(),
    val width: Int = UNKNOWN_DIMENSION,
    val height: Int = UNKNOWN_DIMENSION,
    val alpha: Float = 1f,
    val windowIndex: Int = 0,
    val appPackage: String? = null,
) {
    internal companion object {
        const val UNKNOWN_DIMENSION = -1
    }
    /**
     * Looks up an HTML attribute case-insensitively.
     */
    fun htmlAttribute(key: String): String? =
        htmlAttributes.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

    /**
     * Converts this scanned node into [OtpCandidateNode] for Phase 1's [OtpFieldDetector].
     */
    fun toOtpCandidateNode(isAlreadyClaimed: Boolean): OtpCandidateNode = OtpCandidateNode(
        isEditable = isEditable,
        isVisible = isVisible,
        isEnabled = isEnabled,
        isAlreadyClaimed = isAlreadyClaimed,
        inputType = inputType,
        maxTextLength = maxTextLength,
        autofillHints = autofillHints,
        idEntry = idEntry,
        hint = hint,
        contentDescription = contentDescription,
        htmlTag = htmlTag,
        htmlAttributes = htmlAttributes,
    )
}

/**
 * Result pairing the framework-independent [node] with the live [AssistStructure.ViewNode]
 * needed to construct upstream's `AutofillView.Data`.
 */
data class FocusedEditableMatch(
    val scannedNode: AutofillScannedNode,
    val viewNode: AssistStructure.ViewNode,
    /** True when upstream Login/Card/Identity/Fill Assist already claimed this focused node. */
    val isClaimedByUpstream: Boolean = false,
)

/**
 * Shared node scanner for Phase 1 (TOTP) and Phase 2 (Custom & Identity fields).
 *
 * Handles both standard native views (where `isFocused == true` sits directly on the `EditText`)
 * and WebView/Chromium virtual trees (where `isFocused == true` often sits on the WebView or a
 * wrapper container while the active `<input>` is an editable descendant).
 *
 * Also exposes [scanAllUnclaimedEditableNodes] as the future entry point for whole-form autofill.
 */
class AutofillNodeScanner @Inject constructor() {

    /**
     * Locates the single focused, visible, enabled, editable node in [structure] that is NOT
     * already in [claimedAutofillIds].
     *
     * Priority rule: if the directly focused editable node IS in [claimedAutofillIds], returns
     * `null` immediately so Fill Assist, Login, Card, or upstream Identity are never overridden.
     */
    fun findFocusedUnclaimedEditableNode(
        structure: AssistStructure,
        claimedAutofillIds: Set<AutofillId>,
    ): FocusedEditableMatch? = findFocusedEditableNode(
        structure = structure,
        claimedAutofillIds = claimedAutofillIds,
        allowClaimedFocused = false,
    )

    /**
     * Like [findFocusedUnclaimedEditableNode], but when [allowClaimedFocused] is true a
     * DIRECTLY focused editable node is returned even if upstream claimed it, flagged via
     * [FocusedEditableMatch.isClaimedByUpstream]. The caller must gate claimed nodes narrowly
     * (Phase 2.2: identity email/phone and card expiry only -- never username/password).
     * The WebView container descendant fallback stays unclaimed-only: with no directly focused
     * editable node there is no evidence which claimed descendant the user is actually in.
     */
    fun findFocusedEditableNode(
        structure: AssistStructure,
        claimedAutofillIds: Set<AutofillId>,
        allowClaimedFocused: Boolean,
        allowedClaimedAutofillIds: Set<AutofillId> = emptySet(),
    ): FocusedEditableMatch? {
        val nodeLookup = HashMap<AutofillId, AssistStructure.ViewNode>()
        val structurePackage = structure.activityComponent?.packageName?.takeIf { it.isNotBlank() }
        val roots = buildList {
            for (i in 0 until structure.windowNodeCount) {
                val root = structure.getWindowNodeAt(i).rootViewNode ?: continue
                add(
                    snapshotTree(
                        node = root,
                        inheritedWebDomain = null,
                        inheritedWebScheme = null,
                        ancestorVisible = true,
                        windowIndex = i,
                        structurePackage = structurePackage,
                        nodeLookup = nodeLookup,
                    ),
                )
            }
        }
        val matched = findFocusedEditableInTrees(
            roots = roots,
            claimedAutofillIds = claimedAutofillIds,
            allowClaimedFocused = allowClaimedFocused,
            allowedClaimedAutofillIds = allowedClaimedAutofillIds,
        ) ?: return null
        val id = matched.autofillId ?: return null
        val viewNode = nodeLookup[id] ?: return null
        return FocusedEditableMatch(
            scannedNode = matched,
            viewNode = viewNode,
            isClaimedByUpstream = id in claimedAutofillIds,
        )
    }

    /**
     * Pure tree search entry point (unit-tested directly without Android [AssistStructure]).
     */
    internal fun findFocusedUnclaimedEditableInTrees(
        roots: List<AutofillScannedNode>,
        claimedAutofillIds: Set<AutofillId>,
    ): AutofillScannedNode? = findFocusedEditableInTrees(
        roots = roots,
        claimedAutofillIds = claimedAutofillIds,
        allowClaimedFocused = false,
    )

    internal fun findFocusedEditableInTrees(
        roots: List<AutofillScannedNode>,
        claimedAutofillIds: Set<AutofillId>,
        allowClaimedFocused: Boolean,
        allowedClaimedAutofillIds: Set<AutofillId> = emptySet(),
    ): AutofillScannedNode? {
        val focusedNodes = mutableListOf<AutofillScannedNode>()
        roots.forEach { root -> collectFocusedNodes(root, focusedNodes) }
        if (focusedNodes.isEmpty()) return null

        // 1. Deepest focused node wins when both an ancestor WebView container and a nested
        //    virtual <input> report isFocused == true.
        val focusedDirectEditable = focusedNodes.lastOrNull { it.isCandidateEditable() }
        if (focusedDirectEditable != null) {
            val id = focusedDirectEditable.autofillId ?: return null
            val isBlockedByClaim = id in claimedAutofillIds &&
                !allowClaimedFocused &&
                id !in allowedClaimedAutofillIds
            return if (isBlockedByClaim) {
                null
            } else {
                focusedDirectEditable
            }
        }

        // 2. WebView descendant-scan fallback: a non-editable container (e.g., WebView or wrapper
        //    div) has isFocused == true. Inspect its visible editable descendants (deepest focused
        //    container first).
        for (focusedContainer in focusedNodes.asReversed()) {
            val descendants = mutableListOf<AutofillScannedNode>()
            collectEditableDescendants(focusedContainer, descendants, depth = 0)
            if (descendants.isEmpty()) continue

            // If every editable descendant in the focused WebView subtree is already claimed by
            // upstream Login/Card/Identity/Fill Assist, do not hijack this form.
            val unclaimed = descendants.filter { node ->
                val id = node.autofillId
                id != null && id !in claimedAutofillIds
            }
            if (unclaimed.isEmpty()) return null

            // Prefer an editable descendant that is NOT a generic search/URL bar and carries
            // explicit autofill hints or HTML input attributes; otherwise take the first unclaimed
            // editable descendant in DOM order.
            return unclaimed.firstOrNull { it.hasStrongInputSignals() } ?: unclaimed.first()
        }

        return null
    }

    /**
     * Scans all visible, enabled, unclaimed editable nodes across [roots].
     *
     * Reserved for the future whole-form fill increment so whole-form autofill reuses the exact
     * same visibility, editability, claimed-ID, and WebView-domain rules.
     */
    /** All hierarchy-visible, enabled editable nodes in [structure]. */
    fun scanAllEditableNodes(structure: AssistStructure): List<AutofillScannedNode> {
        val nodeLookup = HashMap<AutofillId, AssistStructure.ViewNode>()
        val structurePackage = structure.activityComponent?.packageName?.takeIf { it.isNotBlank() }
        val roots = buildList {
            for (i in 0 until structure.windowNodeCount) {
                val root = structure.getWindowNodeAt(i).rootViewNode ?: continue
                add(
                    snapshotTree(
                        node = root,
                        inheritedWebDomain = null,
                        inheritedWebScheme = null,
                        ancestorVisible = true,
                        windowIndex = i,
                        structurePackage = structurePackage,
                        nodeLookup = nodeLookup,
                    ),
                )
            }
        }
        val results = mutableListOf<AutofillScannedNode>()
        roots.forEach { collectEditableDescendants(it, results, depth = 0) }
        return results.distinctBy { it.autofillId }
    }

    internal fun scanAllUnclaimedEditableNodes(
        roots: List<AutofillScannedNode>,
        claimedAutofillIds: Set<AutofillId>,
    ): List<AutofillScannedNode> {
        val results = mutableListOf<AutofillScannedNode>()
        roots.forEach { root ->
            collectEditableDescendants(root, results, depth = 0)
        }
        return results.filter { node ->
            val id = node.autofillId
            id != null && id !in claimedAutofillIds
        }
    }

    private fun collectFocusedNodes(
        node: AutofillScannedNode,
        out: MutableList<AutofillScannedNode>,
    ) {
        if (node.isFocused) {
            out.add(node)
        }
        node.children.forEach { child -> collectFocusedNodes(child, out) }
    }

    private fun collectEditableDescendants(
        node: AutofillScannedNode,
        out: MutableList<AutofillScannedNode>,
        depth: Int,
    ) {
        if (depth > MAX_DESCENDANT_SCAN_DEPTH) return
        if (node.isCandidateEditable()) {
            out.add(node)
        }
        node.children.forEach { child ->
            collectEditableDescendants(child, out, depth + 1)
        }
    }

    private fun AutofillScannedNode.isCandidateEditable(): Boolean =
        autofillId != null && isEditable && isVisible && isEnabled

    private fun AutofillScannedNode.hasStrongInputSignals(): Boolean =
        autofillHints.isNotEmpty() ||
            !htmlAttribute("autocomplete").isNullOrBlank() ||
            !htmlAttribute("id").isNullOrBlank() ||
            !htmlAttribute("name").isNullOrBlank() ||
            !htmlAttribute("aria-label").isNullOrBlank() ||
            !idEntry.isNullOrBlank()

    private fun snapshotTree(
        node: AssistStructure.ViewNode,
        inheritedWebDomain: String?,
        inheritedWebScheme: String?,
        ancestorVisible: Boolean,
        windowIndex: Int,
        structurePackage: String?,
        nodeLookup: MutableMap<AutofillId, AssistStructure.ViewNode>,
    ): AutofillScannedNode {
        val currentDomain = node.webDomain?.takeIf { it.isNotBlank() } ?: inheritedWebDomain
        val currentScheme = node.webScheme?.takeIf { it.isNotBlank() } ?: inheritedWebScheme
        val isVisibleInHierarchy = ancestorVisible && node.visibility == View.VISIBLE
        val effectivePackage = structurePackage
            ?: node.idPackage?.takeUnless { it.isBlank() || it == "android" }
        val autofillId = node.autofillId
        if (autofillId != null) {
            nodeLookup[autofillId] = node
        }

        val attrs = buildMap {
            node.htmlInfo?.attributes?.forEach { pair ->
                val key = pair.first
                val value = pair.second
                if (!key.isNullOrBlank() && value != null) {
                    put(key, value)
                }
            }
        }

        val children = buildList(node.childCount) {
            for (i in 0 until node.childCount) {
                add(
                    snapshotTree(
                        node = node.getChildAt(i),
                        inheritedWebDomain = currentDomain,
                        inheritedWebScheme = currentScheme,
                        ancestorVisible = isVisibleInHierarchy,
                        windowIndex = windowIndex,
                        structurePackage = effectivePackage,
                        nodeLookup = nodeLookup,
                    ),
                )
            }
        }

        return AutofillScannedNode(
            autofillId = autofillId,
            isFocused = node.isFocused,
            isEditable = isEditableNode(node, attrs),
            isVisible = isVisibleInHierarchy,
            isEnabled = node.isEnabled,
            autofillType = node.autofillType,
            inputType = node.inputType,
            maxTextLength = node.maxTextLength,
            className = node.className,
            autofillHints = node.autofillHints?.filterNotNull().orEmpty(),
            idEntry = node.idEntry,
            hint = node.hint,
            contentDescription = node.contentDescription?.toString(),
            htmlTag = node.htmlInfo?.tag,
            htmlAttributes = attrs,
            inheritedWebDomain = currentDomain,
            inheritedWebScheme = currentScheme,
            children = children,
            width = node.width,
            height = node.height,
            alpha = node.alpha,
            windowIndex = windowIndex,
            appPackage = effectivePackage,
        )
    }

    private fun isEditableNode(
        node: AssistStructure.ViewNode,
        htmlAttrs: Map<String, String>,
    ): Boolean {
        if (node.autofillType != View.AUTOFILL_TYPE_TEXT) return false
        val htmlTag = node.htmlInfo?.tag?.lowercase()
        if (htmlTag == "input") {
            val htmlType = htmlAttrs.entries
                .firstOrNull { it.key.equals("type", ignoreCase = true) }
                ?.value
                ?.lowercase()
            if (htmlType in NON_TEXT_HTML_TYPES) return false
            return htmlAttrs.keys.none { it.equals("readonly", ignoreCase = true) }
        }
        if (htmlTag == "textarea") {
            return htmlAttrs.keys.none { it.equals("readonly", ignoreCase = true) }
        }
        return node.className?.contains("EditText", ignoreCase = true) == true ||
            node.inputType != 0
    }

    private companion object {
        private const val MAX_DESCENDANT_SCAN_DEPTH = 32
        private val NON_TEXT_HTML_TYPES = setOf(
            "hidden",
            "submit",
            "button",
            "reset",
            "checkbox",
            "radio",
            "file",
            "image",
        )
    }
}