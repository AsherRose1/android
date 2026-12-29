package com.x8bit.bitwarden.data.autofill.customfield

import android.app.assist.AssistStructure
import android.view.autofill.AutofillId
import com.x8bit.bitwarden.data.autofill.model.AutofillPartition
import com.x8bit.bitwarden.data.autofill.model.AutofillView
import com.x8bit.bitwarden.data.autofill.parser.AutofillNodeScanner
import javax.inject.Inject

/**
 * Fallback parser producing [AutofillPartition.CustomField] ONLY when Fill Assist, upstream
 * Login/Card/Identity, AND Phase 1 [AutofillPartition.Totp] have all declined the focused node.
 *
 * Uses [AutofillNodeScanner] so WebView descendant scanning works identically to Phase 1.
 */
class CustomFieldParserHelper @Inject constructor(
    private val nodeScanner: AutofillNodeScanner = AutofillNodeScanner(),
) {

    fun parseFocusedCustomFieldPartition(
        structure: AssistStructure,
        claimedAutofillIds: Set<AutofillId>,
        isManualRequest: Boolean,
        toAutofillViewData: (AssistStructure.ViewNode, String?) -> AutofillView.Data?,
    ): AutofillPartition.CustomField? {
        val focusedMatch = nodeScanner.findFocusedUnclaimedEditableNode(
            structure = structure,
            claimedAutofillIds = claimedAutofillIds,
        ) ?: return null

        val parentWebsite = focusedMatch.scannedNode.inheritedWebDomain?.let { domain ->
            val scheme = focusedMatch.scannedNode.inheritedWebScheme ?: "https"
            "$scheme://$domain"
        }
        val viewData = toAutofillViewData(focusedMatch.viewNode, parentWebsite) ?: return null
        return AutofillPartition.CustomField(
            view = AutofillView.CustomField(
                data = viewData,
                scannedNode = focusedMatch.scannedNode,
                isManualRequest = isManualRequest,
            ),
        )
    }
}