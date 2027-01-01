package com.x8bit.bitwarden.data.autofill.customfield

import javax.inject.Inject

import com.bitwarden.vault.CipherRepromptType
import com.bitwarden.vault.CipherType
import com.bitwarden.vault.CipherView
import com.bitwarden.vault.IdentityView

/**
 * Extracts non-sensitive Identity fields from active, non-reprompt Identity ciphers and orders
 * multiple Identity items deterministically (`favorite` desc → `revisionDate` desc → `name` asc).
 *
 * Security invariants:
 * - `ssn`, `passportNumber`, and `licenseNumber` are NEVER extracted or offered.
 * - Deleted items and `reprompt != CipherRepromptType.NONE` items are excluded.
 */
class IdentityFieldResolver @Inject constructor() {

    /**
     * Sorts [ciphers] into deterministic offer order: favorites first, then most recently revised,
     * then alphabetical by name.
     */
    fun sortIdentityCiphers(ciphers: List<CipherView>): List<CipherView> =
        ciphers
            .filter(::isEligibleIdentityCipher)
            .sortedWith(
                compareByDescending<CipherView> { it.favorite }
                    .thenByDescending { it.revisionDate }
                    .thenBy { it.name.lowercase() },
            )

    /**
     * Resolves all non-blank, non-sensitive identity fields for [cipherView].
     */
    fun resolveAllIdentityFields(cipherView: CipherView): List<ResolvedFillField> {
        if (!isEligibleIdentityCipher(cipherView)) return emptyList()
        val cipherId = cipherView.id ?: return emptyList()
        val identity = cipherView.identity ?: return emptyList()

        return IdentityFieldKind.entries.mapNotNull { kind ->
            val value = extractValue(identity, kind) ?: return@mapNotNull null
            ResolvedFillField(
                key = FillFieldKey.IdentityField(cipherId = cipherId, kind = kind),
                cipherId = cipherId,
                itemName = cipherView.name,
                label = kind.defaultDisplayLabel,
                typeLabel = TYPE_LABEL_IDENTITY,
                value = value,
                sensitivity = FillFieldSensitivity.PLAIN_TEXT,
                requiresUriMatch = false,
            )
        }
    }

    /**
     * Resolves a single requested [kind] on [cipherView], or `null` if blank/ineligible.
     */
    fun resolveIdentityField(
        cipherView: CipherView,
        kind: IdentityFieldKind,
    ): ResolvedFillField? {
        if (!isEligibleIdentityCipher(cipherView)) return null
        val cipherId = cipherView.id ?: return null
        val identity = cipherView.identity ?: return null
        val value = extractValue(identity, kind) ?: return null
        return ResolvedFillField(
            key = FillFieldKey.IdentityField(cipherId = cipherId, kind = kind),
            cipherId = cipherId,
            itemName = cipherView.name,
            label = kind.defaultDisplayLabel,
            typeLabel = TYPE_LABEL_IDENTITY,
            value = value,
            sensitivity = FillFieldSensitivity.PLAIN_TEXT,
            requiresUriMatch = false,
        )
    }

    /**
     * Returns a short subtitle for an Identity item in the manual picker (e.g., full name or email),
     * avoiding sensitive IDs.
     */
    fun buildItemSubtitle(cipherView: CipherView): String {
        val identity = cipherView.identity ?: return ""
        return extractValue(identity, IdentityFieldKind.FULL_NAME)
            ?: extractValue(identity, IdentityFieldKind.EMAIL)
            ?: ""
    }

    private fun isEligibleIdentityCipher(cipherView: CipherView): Boolean =
        cipherView.id != null &&
            cipherView.type == CipherType.IDENTITY &&
            cipherView.deletedDate == null &&
            cipherView.archivedDate == null &&
            cipherView.reprompt == CipherRepromptType.NONE &&
            cipherView.identity != null

    private fun extractValue(
        identity: IdentityView,
        kind: IdentityFieldKind,
    ): String? = when (kind) {
        IdentityFieldKind.FIRST_NAME -> identity.firstName.cleanOrNull()
        IdentityFieldKind.MIDDLE_NAME -> identity.middleName.cleanOrNull()
        IdentityFieldKind.LAST_NAME -> identity.lastName.cleanOrNull()
        IdentityFieldKind.FULL_NAME -> listOfNotNull(
            identity.firstName.cleanOrNull(),
            identity.middleName.cleanOrNull(),
            identity.lastName.cleanOrNull(),
        ).joinToString(" ").ifBlank { null }

        IdentityFieldKind.COMPANY -> identity.company.cleanOrNull()
        IdentityFieldKind.EMAIL -> identity.email.cleanOrNull()
        IdentityFieldKind.PHONE -> identity.phone.cleanOrNull()
        IdentityFieldKind.USERNAME -> identity.username.cleanOrNull()
        IdentityFieldKind.ADDRESS_1 -> identity.address1.cleanOrNull()
        IdentityFieldKind.ADDRESS_2 -> identity.address2.cleanOrNull()
        IdentityFieldKind.ADDRESS_3 -> identity.address3.cleanOrNull()
        IdentityFieldKind.FULL_ADDRESS -> listOfNotNull(
            identity.address1.cleanOrNull(),
            identity.address2.cleanOrNull(),
            identity.address3.cleanOrNull(),
        ).joinToString(", ").ifBlank { null }

        IdentityFieldKind.CITY -> identity.city.cleanOrNull()
        IdentityFieldKind.STATE -> identity.state.cleanOrNull()
        IdentityFieldKind.POSTAL_CODE -> identity.postalCode.cleanOrNull()
        IdentityFieldKind.COUNTRY -> identity.country.cleanOrNull()
    }

    private fun String?.cleanOrNull(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

    private companion object {
        private const val TYPE_LABEL_IDENTITY = "Identity"
    }
}
