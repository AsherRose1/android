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
 * Also exposes [scanAllEditableNodes] for class-scoped identity fill planning.
 */
class AutofillNodeScanner @Inject constructor() {

    /**
     * Locates the single focused, visible, enabled, editable node in [structure].
     *
     * Priority rule: if the directly focused editable node is in [claimedAutofillIds] and NOT in
     * [allowedClaimedAutofillIds], returns `null` immediately so upstream Login, Card, or Fill
     * Assist are never overridden. Claimed nodes in [allowedClaimedAutofillIds] are returned
     * flagged via [FocusedEditableMatch.isClaimedByUpstream] so the caller can gate them narrowly.
     * The WebView container descendant fallback stays strictly unclaimed-only.
     */
    fun findFocusedEditableNode(
        structure: AssistStructure,
        claimedAutofillIds: Set<AutofillId>,
        allowedClaimedAutofillIds: Set<AutofillId> = emptySet(),
        allowClaimedContainerFallback: Boolean = false,
    ): FocusedEditableMatch? {
        val nodeLookup = HashMap<AutofillId, AssistStructure.ViewNode>()
        val structurePackage = structure.activityComponent?.packageName?.takeIf { it.isNotBlank() }
        val visitedCount = intArrayOf(0)
        val roots = buildList {
            for (i in 0 until structure.windowNodeCount) {
                if (visitedCount[0] >= MAX_SCANNED_NODES) break
                val root = structure.getWindowNodeAt(i).rootViewNode ?: continue
                snapshotTree(
                    node = root,
                    inheritedWebDomain = null,
                    inheritedWebScheme = null,
                    ancestorVisible = true,
                    windowIndex = i,
                    structurePackage = structurePackage,
                    nodeLookup = nodeLookup,
                    depth = 0,
                    visitedCount = visitedCount,
                )?.let(::add)
            }
        }
        val matched = findFocusedEditableInTrees(
            roots = roots,
            claimedAutofillIds = claimedAutofillIds,
            allowedClaimedAutofillIds = allowedClaimedAutofillIds,
            allowClaimedContainerFallback = allowClaimedContainerFallback,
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
    internal fun findFocusedEditableInTrees(
        roots: List<AutofillScannedNode>,
        claimedAutofillIds: Set<AutofillId>,
        allowedClaimedAutofillIds: Set<AutofillId> = emptySet(),
        allowClaimedContainerFallback: Boolean = false,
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
            // upstream Login/Card/Identity/Fill Assist, do not hijack this form — EXCEPT when the
            // caller explicitly allow-listed a narrow set (e.g. login email/phone fallback in an
            // iframe where Chrome puts isFocused on the iframe container) and exactly one editable
            // descendant matches that allow-list.
            val unclaimed = descendants.filter { node ->
                val id = node.autofillId
                id != null && id !in claimedAutofillIds
            }
            if (unclaimed.isEmpty()) {
                if (allowClaimedContainerFallback &&
                    allowedClaimedAutofillIds.isNotEmpty() &&
                    descendants.size == 1
                ) {
                    val only = descendants.single()
                    val id = only.autofillId
                    if (id != null && id in allowedClaimedAutofillIds) {
                        return only
                    }
                }
                return null
            }

            // Prefer an editable descendant that is NOT a generic search/URL bar and carries
            // explicit autofill hints or HTML input attributes; otherwise take the first unclaimed
            // editable descendant in DOM order.
            return unclaimed.firstOrNull { it.hasStrongInputSignals() } ?: unclaimed.first()
        }

        return null
    }

    /** All hierarchy-visible, enabled editable nodes in [structure]. */
    fun scanAllEditableNodes(structure: AssistStructure): List<AutofillScannedNode> {
        val nodeLookup = HashMap<AutofillId, AssistStructure.ViewNode>()
        val structurePackage = structure.activityComponent?.packageName?.takeIf { it.isNotBlank() }
        val visitedCount = intArrayOf(0)
        val roots = buildList {
            for (i in 0 until structure.windowNodeCount) {
                if (visitedCount[0] >= MAX_SCANNED_NODES) break
                val root = structure.getWindowNodeAt(i).rootViewNode ?: continue
                snapshotTree(
                    node = root,
                    inheritedWebDomain = null,
                    inheritedWebScheme = null,
                    ancestorVisible = true,
                    windowIndex = i,
                    structurePackage = structurePackage,
                    nodeLookup = nodeLookup,
                    depth = 0,
                    visitedCount = visitedCount,
                )?.let(::add)
            }
        }
        val results = mutableListOf<AutofillScannedNode>()
        roots.forEach { collectEditableDescendants(it, results, depth = 0) }
        return results.distinctBy { it.autofillId }
    }

    private fun collectFocusedNodes(
        node: AutofillScannedNode,
        out: MutableList<AutofillScannedNode>,
        depth: Int = 0,
    ) {
        if (depth > MAX_TREE_DEPTH) return
        if (node.isFocused) {
            out.add(node)
        }
        node.children.forEach { child -> collectFocusedNodes(child, out, depth + 1) }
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

    @Suppress("LongParameterList")
    private fun snapshotTree(
        node: AssistStructure.ViewNode,
        inheritedWebDomain: String?,
        inheritedWebScheme: String?,
        ancestorVisible: Boolean,
        windowIndex: Int,
        structurePackage: String?,
        nodeLookup: MutableMap<AutofillId, AssistStructure.ViewNode>,
        depth: Int,
        visitedCount: IntArray,
    ): AutofillScannedNode? {
        if (depth > MAX_TREE_DEPTH || visitedCount[0] >= MAX_SCANNED_NODES) return null
        visitedCount[0]++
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

        val children = if (depth < MAX_TREE_DEPTH && visitedCount[0] < MAX_SCANNED_NODES) {
            buildList {
                for (i in 0 until node.childCount) {
                    if (visitedCount[0] >= MAX_SCANNED_NODES) break
                    val child = node.getChildAt(i) ?: continue
                    snapshotTree(
                        node = child,
                        inheritedWebDomain = currentDomain,
                        inheritedWebScheme = currentScheme,
                        ancestorVisible = isVisibleInHierarchy,
                        windowIndex = windowIndex,
                        structurePackage = effectivePackage,
                        nodeLookup = nodeLookup,
                        depth = depth + 1,
                        visitedCount = visitedCount,
                    )?.let(::add)
                }
            }
        } else {
            emptyList()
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
        val htmlType = htmlAttrs.entries
            .firstOrNull { it.key.equals("type", ignoreCase = true) }
            ?.value
            ?.lowercase()
        if (htmlTag == "select" || htmlType in NON_TEXT_HTML_TYPES) return false
        if (htmlTag == "input") {
            return htmlAttrs.keys.none { it.equals("readonly", ignoreCase = true) }
        }
        if (htmlTag == "textarea") {
            return htmlAttrs.keys.none { it.equals("readonly", ignoreCase = true) }
        }
        return node.className?.contains("EditText", ignoreCase = true) == true ||
            node.inputType != 0
    }

    internal companion object {
        internal const val MAX_TREE_DEPTH = 40
        internal const val MAX_SCANNED_NODES = 2_000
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
            "select-one",
            "select-multiple",
        )
    }
}