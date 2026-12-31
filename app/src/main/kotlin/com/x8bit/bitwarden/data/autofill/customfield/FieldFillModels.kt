package com.x8bit.bitwarden.data.autofill.customfield

import android.view.autofill.AutofillId

/**
 * Semantic category of a non-sensitive Bitwarden Identity field eligible for autofill.
 *
 * Security invariant: SSN, passport number, and driver's license number are deliberately ABSENT
 * from this enum so they can never be resolved, auto-offered, or filled in Phase 2.
 */
enum class IdentityFieldKind(val defaultDisplayLabel: String, val shortClassChipLabel: String) {
    FIRST_NAME("First name", "first"),
    MIDDLE_NAME("Middle name", "middle"),
    LAST_NAME("Last name", "last"),
    FULL_NAME("Full name", "full name"),
    COMPANY("Company", "company"),
    EMAIL("Email", "email"),
    PHONE("Phone", "phone"),
    USERNAME("Username", "username"),
    ADDRESS_1("Address line 1", "street"),
    ADDRESS_2("Address line 2", "line 2"),
    ADDRESS_3("Address line 3", "line 3"),
    FULL_ADDRESS("Street address", "address"),
    CITY("City", "city"),
    STATE("State / Province", "state"),
    POSTAL_CODE("Postal code", "zip"),
    COUNTRY("Country", "country"),
}

/**
 * Class-scoped multi-field Identity fill groups (replaces whole-form harvesting).
 *
 * - [NAME]: first, middle, last, or full name (never mixes split + full name).
 * - [CONTACT]: email, phone.
 * - [ADDRESS]: street lines/full address, city, state, postal code, country, company
 *   (never mixes split lines + full address).
 * - `USERNAME` is excluded from all multi-field classes (single-field only).
 * - Cards are NOT handled here; card fills stay exclusively on upstream's `AutofillPartition.Card`.
 */
enum class IdentityFillClass(
    val displayLabel: String,
    val kinds: Set<IdentityFieldKind>,
) {
    NAME(
        displayLabel = "Name",
        kinds = setOf(
            IdentityFieldKind.FIRST_NAME,
            IdentityFieldKind.MIDDLE_NAME,
            IdentityFieldKind.LAST_NAME,
            IdentityFieldKind.FULL_NAME,
        ),
    ),
    CONTACT(
        displayLabel = "Contact",
        kinds = setOf(
            IdentityFieldKind.EMAIL,
            IdentityFieldKind.PHONE,
        ),
    ),
    ADDRESS(
        displayLabel = "Address",
        kinds = setOf(
            IdentityFieldKind.ADDRESS_1,
            IdentityFieldKind.ADDRESS_2,
            IdentityFieldKind.ADDRESS_3,
            IdentityFieldKind.FULL_ADDRESS,
            IdentityFieldKind.CITY,
            IdentityFieldKind.STATE,
            IdentityFieldKind.POSTAL_CODE,
            IdentityFieldKind.COUNTRY,
            IdentityFieldKind.COMPANY,
        ),
    ),
    ;

    companion object {
        fun forKind(kind: IdentityFieldKind): IdentityFillClass? =
            entries.firstOrNull { kind in it.kinds }
    }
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
     * Points to a `Text` custom field on a vault Identity item by cipher ID, list index, and name.
     * Re-checked at tap time.
     */
    data class IdentityCustomField(
        val cipherId: String,
        val fieldIndex: Int,
        val fieldName: String,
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
