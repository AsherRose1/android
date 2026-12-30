package com.x8bit.bitwarden.data.autofill.customfield

import javax.inject.Inject

import com.bitwarden.vault.CipherRepromptType
import com.bitwarden.vault.CipherType
import com.bitwarden.vault.CipherView
import com.bitwarden.vault.FieldType
import com.bitwarden.vault.FieldView

/**
 * Extracts fillable custom fields from active, non-reprompt ciphers:
 * - Login ciphers: `FieldType.TEXT` and `FieldType.LINKED` (`100u` Username, `101u` Password).
 * - Identity ciphers (B7): `FieldType.TEXT` only (never `LINKED` on Identity, preventing
 *   accidental exposure of SSN/passport/license via Identity linked IDs).
 *
 * Strictly excludes:
 * - `FieldType.HIDDEN` and `FieldType.BOOLEAN`
 * - Deleted items (`deletedDate != null`) and archived items (`archivedDate != null`, S10)
 * - Master-password reprompt items (`reprompt != CipherRepromptType.NONE`)
 * - Fields with blank names or blank resolved values
 */
class CustomFieldResolver @Inject constructor() {

    /**
     * Resolves all eligible custom fields on [cipherView]. Returns an empty list if the cipher is
     * ineligible or has no fillable Text/Linked fields.
     */
    fun resolveLoginCustomFields(cipherView: CipherView): List<ResolvedFillField> {
        val cipherId = cipherView.id ?: return emptyList()
        if (cipherView.type != CipherType.LOGIN) return emptyList()
        if (cipherView.deletedDate != null || cipherView.archivedDate != null) return emptyList()
        if (cipherView.reprompt != CipherRepromptType.NONE) return emptyList()

        val rawFields = cipherView.fields.orEmpty()
        if (rawFields.isEmpty()) return emptyList()

        return buildList {
            rawFields.forEachIndexed { index, fieldView ->
                resolveField(
                    cipherId = cipherId,
                    cipherView = cipherView,
                    index = index,
                    fieldView = fieldView,
                )?.let(::add)
            }
        }
    }

    /**
     * Resolves all eligible `Text` custom fields on an Identity [cipherView] (B7).
     * Excludes `HIDDEN`, `BOOLEAN`, `LINKED`, deleted, archived, reprompt, and blank fields.
     */
    fun resolveIdentityCustomFields(cipherView: CipherView): List<ResolvedFillField> {
        val cipherId = cipherView.id ?: return emptyList()
        if (cipherView.type != CipherType.IDENTITY) return emptyList()
        if (cipherView.deletedDate != null || cipherView.archivedDate != null) return emptyList()
        if (cipherView.reprompt != CipherRepromptType.NONE) return emptyList()

        val rawFields = cipherView.fields.orEmpty()
        if (rawFields.isEmpty()) return emptyList()

        return buildList {
            rawFields.forEachIndexed { index, fieldView ->
                if (fieldView.type != FieldType.TEXT) return@forEachIndexed
                val fieldName = fieldView.name?.trim().orEmpty()
                if (fieldName.isEmpty()) return@forEachIndexed
                val value = fieldView.value?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
                add(
                    ResolvedFillField(
                        key = FillFieldKey.IdentityCustomField(
                            cipherId = cipherId,
                            fieldIndex = index,
                            fieldName = fieldName,
                        ),
                        cipherId = cipherId,
                        itemName = cipherView.name,
                        label = fieldName,
                        typeLabel = TYPE_LABEL_IDENTITY_CUSTOM_TEXT,
                        value = value,
                        sensitivity = FillFieldSensitivity.PLAIN_TEXT,
                        requiresUriMatch = false,
                    ),
                )
            }
        }
    }

    /**
     * Resolves one specific [FillFieldKey.IdentityCustomField] at fill time, verifying the field
     * name still matches to guard against mid-session item edits.
     */
    fun resolveSpecificIdentityCustomField(
        cipherView: CipherView,
        key: FillFieldKey.IdentityCustomField,
    ): ResolvedFillField? {
        val all = resolveIdentityCustomFields(cipherView)
        val byIndex = all.firstOrNull { resolved ->
            val resolvedKey = resolved.key as? FillFieldKey.IdentityCustomField
                ?: return@firstOrNull false
            resolvedKey.fieldIndex == key.fieldIndex &&
                resolvedKey.fieldName.equals(key.fieldName, ignoreCase = true)
        }
        if (byIndex != null) return byIndex

        val byName = all.filter { it.label.equals(key.fieldName, ignoreCase = true) }
        return if (byName.size == 1) byName.first() else null
    }

    /**
     * Resolves one specific [FillFieldKey.LoginCustomField] at fill time, verifying the field name
     * still matches to guard against mid-session item edits.
     */
    fun resolveSpecificField(
        cipherView: CipherView,
        key: FillFieldKey.LoginCustomField,
    ): ResolvedFillField? {
        val all = resolveLoginCustomFields(cipherView)
        val byIndex = all.firstOrNull { resolved ->
            val resolvedKey = resolved.key as? FillFieldKey.LoginCustomField ?: return@firstOrNull false
            resolvedKey.fieldIndex == key.fieldIndex &&
                resolvedKey.fieldName.equals(key.fieldName, ignoreCase = true)
        }
        if (byIndex != null) return byIndex

        // Fallback if another custom field was inserted/deleted above it while name stayed unique.
        val byName = all.filter { it.label.equals(key.fieldName, ignoreCase = true) }
        return if (byName.size == 1) byName.first() else null
    }

    private fun resolveField(
        cipherId: String,
        cipherView: CipherView,
        index: Int,
        fieldView: FieldView,
    ): ResolvedFillField? {
        val fieldName = fieldView.name?.trim().orEmpty()
        if (fieldName.isEmpty()) return null

        return when (fieldView.type) {
            FieldType.TEXT -> {
                val value = fieldView.value?.takeIf { it.isNotBlank() } ?: return null
                ResolvedFillField(
                    key = FillFieldKey.LoginCustomField(
                        cipherId = cipherId,
                        fieldIndex = index,
                        fieldName = fieldName,
                    ),
                    cipherId = cipherId,
                    itemName = cipherView.name,
                    label = fieldName,
                    typeLabel = TYPE_LABEL_TEXT,
                    value = value,
                    sensitivity = FillFieldSensitivity.PLAIN_TEXT,
                    requiresUriMatch = true,
                )
            }

            FieldType.LINKED -> resolveLinkedField(
                cipherId = cipherId,
                cipherView = cipherView,
                index = index,
                fieldName = fieldName,
                linkedId = fieldView.linkedId,
            )

            // Deferred in Phase 2 by design.
            FieldType.HIDDEN,
            FieldType.BOOLEAN,
            -> null
        }
    }

    private fun resolveLinkedField(
        cipherId: String,
        cipherView: CipherView,
        index: Int,
        fieldName: String,
        linkedId: UInt?,
    ): ResolvedFillField? {
        val login = cipherView.login ?: return null
        return when (linkedId) {
            LINKED_ID_LOGIN_USERNAME -> {
                val username = login.username?.takeIf { it.isNotBlank() } ?: return null
                ResolvedFillField(
                    key = FillFieldKey.LoginCustomField(
                        cipherId = cipherId,
                        fieldIndex = index,
                        fieldName = fieldName,
                    ),
                    cipherId = cipherId,
                    itemName = cipherView.name,
                    label = fieldName,
                    typeLabel = TYPE_LABEL_LINKED_USERNAME,
                    value = username,
                    sensitivity = FillFieldSensitivity.PLAIN_TEXT,
                    requiresUriMatch = true,
                )
            }

            LINKED_ID_LOGIN_PASSWORD -> {
                val password = login.password?.takeIf { it.isNotBlank() } ?: return null
                ResolvedFillField(
                    key = FillFieldKey.LoginCustomField(
                        cipherId = cipherId,
                        fieldIndex = index,
                        fieldName = fieldName,
                    ),
                    cipherId = cipherId,
                    itemName = cipherView.name,
                    label = fieldName,
                    typeLabel = TYPE_LABEL_LINKED_PASSWORD,
                    value = password,
                    sensitivity = FillFieldSensitivity.LINKED_PASSWORD,
                    requiresUriMatch = true,
                )
            }

            else -> null
        }
    }

    companion object {
        // Standard Bitwarden vault linked field IDs (bitwarden_vault::LinkedIdType).
        const val LINKED_ID_LOGIN_USERNAME: UInt = 100u
        const val LINKED_ID_LOGIN_PASSWORD: UInt = 101u

        private const val TYPE_LABEL_TEXT = "Custom text"
        private const val TYPE_LABEL_IDENTITY_CUSTOM_TEXT = "Identity custom text"
        private const val TYPE_LABEL_LINKED_USERNAME = "Linked • Username"
        private const val TYPE_LABEL_LINKED_PASSWORD = "Linked • Password"
    }
}