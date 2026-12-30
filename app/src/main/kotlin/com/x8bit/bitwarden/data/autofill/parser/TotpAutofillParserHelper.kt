package com.x8bit.bitwarden.data.autofill.parser

import android.app.assist.AssistStructure
import android.view.View
import android.view.autofill.AutofillId
import com.x8bit.bitwarden.data.autofill.model.AutofillPartition
import com.x8bit.bitwarden.data.autofill.model.AutofillView
import com.x8bit.bitwarden.data.autofill.totp.TotpDebugLog
import com.x8bit.bitwarden.data.autofill.util.website

/**
 * Parses a single-field [AutofillPartition.Totp].
 *
 * WebView/Chrome reports focus on the WebView container (htmlTag=form, not editable), not on
 * the HTML input inside it, so checking only the focused node misses Google's totpPin field.
 * This scans the focused node's subtree (deepest focused node first, then descendants in tree
 * order). Upstream claims are vetoed EXCEPT when the field is NOT in [hardClaimedAutofillIds]
 * (i.e. only `Login.Username` claims may be overridden for Google's `totpPin` case; Card,
 * Password, Email, and Identity claims are never overridden). The detector's password and card
 * guards still run before explicit hints. If the focused node itself is an editable non-OTP field
 * we do not scan elsewhere, so a login/card form's popup is never hijacked by an unfocused OTP
 * field. With no focused node at all, the whole structure is scanned.
 */
class TotpAutofillParserHelper(
    private val otpFieldDetector: OtpFieldDetector = OtpFieldDetector(),
) {

    fun parseFocusedTotpPartition(
        structure: AssistStructure,
        claimedAutofillIds: Set<AutofillId>,
        toAutofillViewData: (node: AssistStructure.ViewNode, parentWebsite: String?) -> AutofillView.Data?,
        hardClaimedAutofillIds: Set<AutofillId> = emptySet(),
    ): AutofillPartition.Totp? {
        val allNodes = collectNodes(structure)
        // B4: pick the deepest focused node when both an ancestor WebView container and a nested
        // password/text input report isFocused == true.
        val focused = allNodes.lastOrNull { it.node.isFocused && it.node.autofillId != null }
        TotpDebugLog.log(
            "helper focused=${focused != null} htmlTag=${focused?.node?.htmlInfo?.tag} " +
                "nodes=${allNodes.size} claimedCount=${claimedAutofillIds.size} " +
                "hardClaimedCount=${hardClaimedAutofillIds.size}",
        )

        val candidates = when {
            focused == null -> allNodes
            // Focused editable field that is not OTP: leave the normal partition alone.
            focused.isEditableCandidate() &&
                otpFieldDetector.detect(focused.toCandidate(hardClaimedAutofillIds))
                    !is OtpDetectionResult.Matched -> {
                TotpDebugLog.log("helper focused editable non-OTP, not scanning descendants")
                return null
            }
            else -> allNodes.filter { it.isInSubtreeOf(focused) }
                .sortedByDescending { it.node === focused.node }
        }

        var logged = 0
        for (entry in candidates) {
            val node = entry.node
            val autofillId = node.autofillId ?: continue
            if (!entry.isEditableCandidate() && node !== focused?.node) continue
            val candidate = entry.toCandidate(hardClaimedAutofillIds)
            val result = otpFieldDetector.detect(candidate)
            if (logged < MAX_LOGGED_CANDIDATES) {
                logged++
                TotpDebugLog.log(
                    "helper candidate htmlTag=${node.htmlInfo?.tag} " +
                        "autofillType=${node.autofillType} inputType=${node.inputType} " +
                        "focused=${node.isFocused} claimed=${autofillId in claimedAutofillIds} " +
                        "hardClaimed=${autofillId in hardClaimedAutofillIds} " +
                        "hasParentWebsite=${entry.parentWebsite != null} verdict=$result",
                )
            }
            val match = result as? OtpDetectionResult.Matched ?: continue
            val viewData = toAutofillViewData(node, entry.parentWebsite)
            TotpDebugLog.log(
                "helper matched tier=${match.tier} viewDataNull=${viewData == null}",
            )
            if (viewData == null) continue
            return AutofillPartition.Totp(
                view = AutofillView.Totp(
                    data = viewData,
                    detectionTier = match.tier,
                ),
            )
        }
        TotpDebugLog.log("helper no OTP candidate matched candidates=${candidates.size}")
        return null
    }

    private data class NodeEntry(
        val node: AssistStructure.ViewNode,
        val parentWebsite: String?,
        val path: List<AssistStructure.ViewNode>,
        val isVisibleInHierarchy: Boolean,
    ) {
        fun isInSubtreeOf(ancestor: NodeEntry): Boolean =
            path.contains(ancestor.node)

        fun isEditableCandidate(): Boolean {
            if (node.autofillType != View.AUTOFILL_TYPE_TEXT) return false
            val htmlTag = node.htmlInfo?.tag?.lowercase()
            if (htmlTag == "input") {
                val attrs = node.htmlInfo?.attributes.orEmpty()
                val htmlType = attrs
                    .firstOrNull { it.first.equals("type", ignoreCase = true) }
                    ?.second
                    ?.lowercase()
                if (htmlType in NON_TEXT_HTML_TYPES) return false
                return attrs.none { it.first.equals("readonly", ignoreCase = true) }
            }
            if (htmlTag == "textarea") return false
            return node.className?.contains("EditText", ignoreCase = true) == true ||
                node.className?.contains("TextInput", ignoreCase = true) == true
        }

        fun toCandidate(hardClaimedAutofillIds: Set<AutofillId>): OtpCandidateNode {
            val attrs = buildMap {
                node.htmlInfo?.attributes?.forEach { pair ->
                    val key = pair.first
                    val value = pair.second
                    if (!key.isNullOrBlank() && value != null) put(key, value)
                }
            }
            val id = node.autofillId
            return OtpCandidateNode(
                isEditable = isEditableCandidate(),
                isVisible = isVisibleInHierarchy,
                isEnabled = node.isEnabled,
                // S3: only Login.Username claims (not in hardClaimedAutofillIds) may be rescued;
                // Card, Password, Email, and Identity claims are never overridden.
                isAlreadyClaimed = id != null && id in hardClaimedAutofillIds,
                inputType = node.inputType,
                maxTextLength = node.maxTextLength,
                autofillHints = node.autofillHints?.filterNotNull().orEmpty(),
                idEntry = node.idEntry,
                hint = node.hint,
                contentDescription = node.contentDescription?.toString(),
                htmlTag = node.htmlInfo?.tag,
                htmlAttributes = attrs,
            )
        }
    }

    private fun collectNodes(structure: AssistStructure): List<NodeEntry> {
        val out = mutableListOf<NodeEntry>()
        for (i in 0 until structure.windowNodeCount) {
            if (out.size >= MAX_SCANNED_NODES) break
            val root = structure.getWindowNodeAt(i).rootViewNode ?: continue
            collectRecursive(
                node = root,
                parentWebsite = null,
                parentVisible = true,
                path = emptyList(),
                out = out,
                depth = 0,
            )
        }
        return out
    }

    @Suppress("LongParameterList")
    private fun collectRecursive(
        node: AssistStructure.ViewNode,
        parentWebsite: String?,
        parentVisible: Boolean,
        path: List<AssistStructure.ViewNode>,
        out: MutableList<NodeEntry>,
        depth: Int,
    ) {
        if (depth > MAX_TREE_DEPTH || out.size >= MAX_SCANNED_NODES) return
        val entryPath = path + node
        val isVisibleInHierarchy = parentVisible && node.visibility == View.VISIBLE
        out += NodeEntry(
            node = node,
            parentWebsite = parentWebsite,
            path = entryPath,
            isVisibleInHierarchy = isVisibleInHierarchy,
        )
        if (depth >= MAX_TREE_DEPTH || out.size >= MAX_SCANNED_NODES) return
        val currentWebsite = node.website ?: parentWebsite
        for (i in 0 until node.childCount) {
            if (out.size >= MAX_SCANNED_NODES) break
            val child = node.getChildAt(i) ?: continue
            collectRecursive(child, currentWebsite, isVisibleInHierarchy, entryPath, out, depth + 1)
        }
    }

    internal companion object {
        internal const val MAX_TREE_DEPTH = 40
        internal const val MAX_SCANNED_NODES = 2_000
        const val MAX_LOGGED_CANDIDATES = 50
        val NON_TEXT_HTML_TYPES = setOf(
            "hidden", "submit", "button", "reset", "checkbox", "radio", "file", "image",
        )
    }
}
