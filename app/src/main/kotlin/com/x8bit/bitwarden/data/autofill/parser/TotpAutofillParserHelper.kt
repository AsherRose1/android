package com.x8bit.bitwarden.data.autofill.parser

import android.app.assist.AssistStructure
import android.view.View
import android.view.autofill.AutofillId
import com.x8bit.bitwarden.data.autofill.model.AutofillPartition
import com.x8bit.bitwarden.data.autofill.model.AutofillView
import com.x8bit.bitwarden.data.autofill.totp.TotpDebugLog
import com.x8bit.bitwarden.data.autofill.util.website

/**
 * Parses a focused single-field [AutofillPartition.Totp] ONLY when the focused node is not
 * already claimed by Fill Assist, Login, Card, or Identity parsers.
 */
class TotpAutofillParserHelper(
    private val otpFieldDetector: OtpFieldDetector = OtpFieldDetector(),
) {

    fun parseFocusedTotpPartition(
        structure: AssistStructure,
        claimedAutofillIds: Set<AutofillId>,
        toAutofillViewData: (node: AssistStructure.ViewNode, parentWebsite: String?) -> AutofillView.Data?,
    ): AutofillPartition.Totp? {
        val found = findFocusedNode(structure)
        if (found == null) {
            TotpDebugLog.log("helper: no focused node windows=${structure.windowNodeCount}")
            return null
        }
        val (focusedNode, parentWebsite) = found
        val autofillId = focusedNode.autofillId
        TotpDebugLog.log(
            "helper focused class=${focusedNode.className} autofillType=${focusedNode.autofillType} " +
                "visibility=${focusedNode.visibility} enabled=${focusedNode.isEnabled} " +
                "idEntry=${focusedNode.idEntry} htmlTag=${focusedNode.htmlInfo?.tag} " +
                "parentWebsite=$parentWebsite claimedCount=${claimedAutofillIds.size} " +
                "claimed=${autofillId != null && autofillId in claimedAutofillIds}",
        )
        if (autofillId == null) return null
        if (autofillId in claimedAutofillIds) return null

        val candidate = focusedNode.toOtpCandidateNode(isAlreadyClaimed = false)
        val match = otpFieldDetector.detect(candidate) as? OtpDetectionResult.Matched
            ?: return null
        val viewData = toAutofillViewData(focusedNode, parentWebsite)
        TotpDebugLog.log("helper matched tier=${match.tier} viewDataNull=${viewData == null}")
        if (viewData == null) return null

        return AutofillPartition.Totp(
            view = AutofillView.Totp(
                data = viewData,
                detectionTier = match.tier,
            ),
        )
    }

    private fun findFocusedNode(
        structure: AssistStructure,
    ): Pair<AssistStructure.ViewNode, String?>? {
        for (i in 0 until structure.windowNodeCount) {
            val root = structure.getWindowNodeAt(i).rootViewNode ?: continue
            findFocusedNodeRecursive(node = root, parentWebsite = null)?.let { return it }
        }
        return null
    }

    private fun findFocusedNodeRecursive(
        node: AssistStructure.ViewNode,
        parentWebsite: String?,
    ): Pair<AssistStructure.ViewNode, String?>? {
        if (node.isFocused && node.autofillId != null) return node to parentWebsite
        val currentWebsite = node.website ?: parentWebsite
        for (i in 0 until node.childCount) {
            val child = node.getChildAt(i) ?: continue
            findFocusedNodeRecursive(
                node = child,
                parentWebsite = currentWebsite,
            )?.let { return it }
        }
        return null
    }

    private fun AssistStructure.ViewNode.toOtpCandidateNode(
        isAlreadyClaimed: Boolean,
    ): OtpCandidateNode {
        val attrs = buildMap {
            htmlInfo?.attributes?.forEach { pair ->
                val key = pair.first
                val value = pair.second
                if (!key.isNullOrBlank() && value != null) put(key, value)
            }
        }
        return OtpCandidateNode(
            isEditable = isEditableNode(this, attrs),
            isVisible = visibility == View.VISIBLE,
            isEnabled = isEnabled,
            isAlreadyClaimed = isAlreadyClaimed,
            inputType = inputType,
            maxTextLength = maxTextLength,
            autofillHints = autofillHints?.filterNotNull().orEmpty(),
            idEntry = idEntry,
            hint = hint,
            contentDescription = contentDescription?.toString(),
            htmlTag = htmlInfo?.tag,
            htmlAttributes = attrs,
        )
    }

    private fun isEditableNode(
        node: AssistStructure.ViewNode,
        htmlAttrs: Map<String, String>,
    ): Boolean {
        if (node.autofillType != View.AUTOFILL_TYPE_TEXT) return false
        val htmlTag = node.htmlInfo?.tag?.lowercase()
        if (htmlTag == "input") {
            return htmlAttrs.keys.none { it.equals("readonly", ignoreCase = true) }
        }
        return node.className?.contains("EditText", ignoreCase = true) == true ||
            node.className?.contains("TextInput", ignoreCase = true) == true
    }
}
