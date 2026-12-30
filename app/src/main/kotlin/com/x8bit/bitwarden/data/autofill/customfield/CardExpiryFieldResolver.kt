package com.x8bit.bitwarden.data.autofill.customfield

import com.bitwarden.vault.CipherRepromptType
import com.bitwarden.vault.CipherType
import com.bitwarden.vault.CipherView
import javax.inject.Inject

/**
 * Extracts ONLY the expiry month/year from active, non-reprompt Card ciphers, rendered in
 * the [CardExpiryFormat] the focused field asked for.
 *
 * Security invariants:
 * - Card number, cardholder name, and security code are NEVER extracted or offered here.
 * - Deleted items and `reprompt != CipherRepromptType.NONE` items are excluded.
 * - Offers are tap-only datasets; the rendered expiry value never appears in chip text.
 */
class CardExpiryFieldResolver @Inject constructor() {

    fun sortCardCiphers(ciphers: List<CipherView>): List<CipherView> =
        ciphers
            .filter(::isEligibleCardCipher)
            .sortedWith(
                compareByDescending<CipherView> { it.favorite }
                    .thenByDescending { it.revisionDate }
                    .thenBy { it.name.lowercase() },
            )

    fun resolveCardExpiry(
        cipherView: CipherView,
        format: CardExpiryFormat,
    ): ResolvedFillField? {
        if (!isEligibleCardCipher(cipherView)) return null
        val cipherId = cipherView.id ?: return null
        val card = cipherView.card ?: return null
        val value = renderExpiry(
            expMonth = card.expMonth,
            expYear = card.expYear,
            format = format,
        ) ?: return null
        return ResolvedFillField(
            key = FillFieldKey.CardExpiry(cipherId = cipherId, format = format),
            cipherId = cipherId,
            itemName = cipherView.name,
            label = format.defaultDisplayLabel,
            typeLabel = TYPE_LABEL_CARD,
            value = value,
            sensitivity = FillFieldSensitivity.PLAIN_TEXT,
            requiresUriMatch = false,
        )
    }

    private fun isEligibleCardCipher(cipherView: CipherView): Boolean =
        cipherView.id != null &&
            cipherView.type == CipherType.CARD &&
            cipherView.deletedDate == null &&
            cipherView.archivedDate == null &&
            cipherView.reprompt == CipherRepromptType.NONE &&
            cipherView.card != null

    internal companion object {
        private const val TYPE_LABEL_CARD = "Card"

        /**
         * Renders expMonth/expYear (stored as free-form strings, e.g. "3"/"2027" or
         * "03"/"27") in [format], or null when either part is missing/unparseable for a
         * format that needs it. Month-only needs only month; year-only only year.
         */
        internal fun renderExpiry(
            expMonth: String?,
            expYear: String?,
            format: CardExpiryFormat,
        ): String? {
            val month = expMonth?.trim()?.toIntOrNull()?.takeIf { it in 1..12 }
            val year4 = normalizeYear(expYear)
            val mm = month?.toString()?.padStart(2, '0')
            val yyyy = year4?.toString()?.padStart(4, '0')
            val yy = year4?.let { (it % 100).toString().padStart(2, '0') }
            // Keep MMYY / MMYYYY (no slash) to match upstream FilledDataBuilderImpl;
            // MM/YY appeared to cause Chrome to reject the card dataset on device.
            return when (format) {
                CardExpiryFormat.COMBINED_MM_YY ->
                    if (mm != null && yy != null) "$mm$yy" else null
                CardExpiryFormat.COMBINED_MM_YYYY ->
                    if (mm != null && yyyy != null) "$mm$yyyy" else null
                CardExpiryFormat.MONTH_MM -> mm
                CardExpiryFormat.YEAR_YYYY -> yyyy
                CardExpiryFormat.YEAR_YY -> yy
            }
        }

        private fun normalizeYear(expYear: String?): Int? {
            val raw = expYear?.trim()?.toIntOrNull() ?: return null
            return when {
                raw in 0..99 -> 2000 + raw
                raw in 1000..9999 -> raw
                else -> null
            }
        }
    }
}
