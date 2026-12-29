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
 * This scans the focused node's subtree (focused node first, then descendants in tree order),
 * including nodes already claimed by Login/Card/Identity heuristics -- an OTP match there means
 * upstream mis-claimed the code field (e.g. as username), and the detector's password guard
 * keeps real password fields out. If the focused node itself is an editable non-OTP field we
 * do not scan elsewhere, so a login form's popup is never hijacked by an unfocused OTP field.
 * With no focused node at all, the whole structure is scanned.
 */
class TotpAutofillParserHelper(
    private val otpFieldDetector: OtpFieldDetector = OtpFieldDetector(),
) {

    fun parseFocusedTotpPartition(
        structure: AssistStructure,
        claimedAutofillIds: Set<AutofillId>,
        toAutofillViewData: (node: AssistStructure.ViewNode, parentWebsite: String?) -> AutofillView.Data?,
    ): AutofillPartition.Totp? {
        val allNodes = collectNodes(structure)
        val focused = allNodes.firstOrNull { it.node.isFocused && it.node.autofillId != null }
        TotpDebugLog.log(
            "helper focused=${focused?.node?.className} idEntry=${focused?.node?.idEntry} " +
                "htmlTag=${focused?.node?.htmlInfo?.tag} nodes=${allNodes.size} " +
                "claimedCount=${claimedAutofillIds.size}",
        )

        val candidates = when {
            focused == null -> allNodes
            // Focused editable field that is not OTP: leave the normal partition alone.
            focused.isEditableCandidate() &&
                otpFieldDetector.detect(focused.toCandidate(claimedAutofillIds))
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
            val candidate = entry.toCandidate(claimedAutofillIds)
            val result = otpFieldDetector.detect(candidate)
            if (logged < MAX_LOGGED_CANDIDATES) {
                logged++
                TotpDebugLog.log(
                    "helper candidate class=${node.className} idEntry=${node.idEntry} " +
                        "htmlTag=${node.htmlInfo?.tag} attrs=${safeAttrs(candidate.htmlAttributes)} " +
                        "autofillType=${node.autofillType} inputType=${node.inputType} " +
                        "focused=${node.isFocused} claimed=${autofillId in claimedAutofillIds} " +
                        "parentWebsite=${entry.parentWebsite} verdict=$result",
                )
            }
            val match = result as? OtpDetectionResult.Matched ?: continue
            val viewData = toAutofillViewData(node, entry.parentWebsite)
            TotpDebugLog.log(
                "helper matched tier=${match.tier} idEntry=${node.idEntry} " +
                    "viewDataNull=${viewData == null}",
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
    ) {
        fun isInSubtreeOf(ancestor: NodeEntry): Boolean =
            path.contains(ancestor.node)

        fun isEditableCandidate(): Boolean {
            if (node.autofillType != View.AUTOFILL_TYPE_TEXT) return false
            val htmlTag = node.htmlInfo?.tag?.lowercase()
            if (htmlTag == "input") {
                val attrs = node.htmlInfo?.attributes.orEmpty()
                return attrs.none { it.first.equals("readonly", ignoreCase = true) }
            }
            return node.className?.contains("EditText", ignoreCase = true) == true ||
                node.className?.contains("TextInput", ignoreCase = true) == true
        }

        fun toCandidate(claimedAutofillIds: Set<AutofillId>): OtpCandidateNode {
            val attrs = buildMap {
                node.htmlInfo?.attributes?.forEach { pair ->
                    val key = pair.first
                    val value = pair.second
                    if (!key.isNullOrBlank() && value != null) put(key, value)
                }
            }
            return OtpCandidateNode(
                isEditable = isEditableCandidate(),
                isVisible = node.visibility == View.VISIBLE,
                isEnabled = node.isEnabled,
                // Claimed-by-upstream no longer vetoes: Google's code field gets claimed as a
                // login field. Password guard in the detector protects real password fields.
                isAlreadyClaimed = false,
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
            val root = structure.getWindowNodeAt(i).rootViewNode ?: continue
            collectRecursive(root, parentWebsite = null, path = emptyList(), out = out)
        }
        return out
    }

    private fun collectRecursive(
        node: AssistStructure.ViewNode,
        parentWebsite: String?,
        path: List<AssistStructure.ViewNode>,
        out: MutableList<NodeEntry>,
    ) {
        val entryPath = path + node
        out += NodeEntry(node = node, parentWebsite = parentWebsite, path = entryPath)
        val currentWebsite = node.website ?: parentWebsite
        for (i in 0 until node.childCount) {
            val child = node.getChildAt(i) ?: continue
            collectRecursive(child, currentWebsite, entryPath, out)
        }
    }

    private fun safeAttrs(attrs: Map<String, String>): Map<String, String> =
        attrs.filterKeys { it.lowercase() in SAFE_ATTR_KEYS }

    private companion object {
        const val MAX_LOGGED_CANDIDATES = 50
        val SAFE_ATTR_KEYS = setOf(
            "type", "name", "id", "autocomplete", "aria-label", "placeholder",
            "inputmode", "maxlength", "pattern", "readonly",
        )
    }
}
