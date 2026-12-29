package com.x8bit.bitwarden.data.autofill.customfield

import android.view.autofill.AutofillId

/**
 * Semantic category of a non-sensitive Bitwarden Identity field eligible for autofill.
 *
 * Security invariant: SSN, passport number, and driver's license number are deliberately ABSENT
 * from this enum so they can never be resolved, auto-offered, or filled in Phase 2.
 */
enum class IdentityFieldKind(val defaultDisplayLabel: String) {
    FIRST_NAME("First name"),
    MIDDLE_NAME("Middle name"),
    LAST_NAME("Last name"),
    FULL_NAME("Full name"),
    COMPANY("Company"),
    EMAIL("Email"),
    PHONE("Phone"),
    USERNAME("Username"),
    ADDRESS_1("Address line 1"),
    ADDRESS_2("Address line 2"),
    ADDRESS_3("Address line 3"),
    FULL_ADDRESS("Street address"),
    CITY("City"),
    STATE("State / Province"),
    POSTAL_CODE("Postal code"),
    COUNTRY("Country"),
}

/**
 * Rendering format for a card expiry value, chosen from the focused field's semantics
 * (`cc-exp` + MM/YY hint, `cc-exp-month`, `cc-exp-year`, ...). Stored in the fill key so
 * fill-time resolution renders exactly the format the field asked for.
 */
enum class CardExpiryFormat(val defaultDisplayLabel: String) {
    COMBINED_MM_YY("Card expiry"),
    COMBINED_MM_YYYY("Card expiry"),
    MONTH_MM("Card expiry month"),
    YEAR_YYYY("Card expiry year"),
    YEAR_YY("Card expiry year"),
}

/**
 * Sensitivity classification controlling presentation masking and matching strictness.
 */
enum class FillFieldSensitivity {
    /** Plain custom text, linked username, or non-sensitive identity field. */
    PLAIN_TEXT,

    /** Linked Login password: ALWAYS masked in UI and restricted to Tier A exact auto-matching. */
    LINKED_PASSWORD,
}

/**
 * Stable reference to a specific fillable field inside a vault cipher.
 *
 * Stored in-process behind an opaque nonce token — never carries the resolved field value itself.
 */
sealed class FillFieldKey {
    /**
     * Points to a Login custom field (`Text` or `Linked`) by its cipher ID, list index, and name.
     * Re-checked by both index and name at tap time in case the item changed while unlocked.
     */
    data class LoginCustomField(
        val cipherId: String,
        val fieldIndex: Int,
        val fieldName: String,
    ) : FillFieldKey()

    /**
     * Points to a non-sensitive property on a vault Identity item.
     */
    data class IdentityField(
        val cipherId: String,
        val kind: IdentityFieldKind,
    ) : FillFieldKey()

    /**
     * Points to the expiry date on a vault Card item. Only month/year are ever resolved --
     * never the card number or security code.
     */
    data class CardExpiry(
        val cipherId: String,
        val format: CardExpiryFormat,
    ) : FillFieldKey()
}

/**
 * Resolved fillable field ready for either picker presentation (using [label] and [typeLabel],
 * NEVER [value] in external autofill chips) or fill-time dataset construction.
 *
 * Note: [toString] is overridden to prevent accidental value leakage in crash reports or logs.
 */
data class ResolvedFillField(
    val key: FillFieldKey,
    val cipherId: String,
    val itemName: String,
    val label: String,
    val typeLabel: String,
    val value: String,
    val sensitivity: FillFieldSensitivity,
    val requiresUriMatch: Boolean,
) {
    override fun toString(): String =
        "ResolvedFillField(key=$key, itemName=$itemName, label=$label, sensitivity=$sensitivity, value=<redacted>)"
}

/**
 * Presentation-only summary for an auto-offered dataset (contains ZERO field values).
 */
data class AutoOfferFieldDescriptor(
    val key: FillFieldKey,
    val title: String,
    val subtitle: String,
    val sensitivity: FillFieldSensitivity,
    val requiresUriMatch: Boolean,
)

/**
 * Vault item grouping its resolved fillable fields for the manual picker sheet.
 */
data class VaultFillItemGroup(
    val cipherId: String,
    val itemName: String,
    val itemSubtitle: String,
    val isIdentity: Boolean,
    val fields: List<ResolvedFillField>,
)

/**
 * Reusable binding structure for future whole-form autofill: pairs a scanned field's [autofillId]
 * with the [key] that matched it. Single-field Phase 2 uses one binding; whole-form will collect
 * a `List<FieldFillBinding>` across the entire screen.
 */
data class FieldFillBinding(
    val autofillId: AutofillId,
    val key: FillFieldKey,
    val requiresUriMatch: Boolean,
)