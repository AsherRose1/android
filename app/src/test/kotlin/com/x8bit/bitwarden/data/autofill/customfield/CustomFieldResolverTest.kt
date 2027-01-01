package com.x8bit.bitwarden.data.autofill.customfield

import com.bitwarden.vault.CipherRepromptType
import com.bitwarden.vault.CipherType
import com.bitwarden.vault.CipherView
import com.bitwarden.vault.FieldType
import com.bitwarden.vault.FieldView
import com.bitwarden.vault.LoginView
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class CustomFieldResolverTest {

    private val resolver = CustomFieldResolver()

    private fun mockLoginCipher(
        id: String? = "cipher-1",
        name: String = "Corp Portal",
        type: CipherType = CipherType.LOGIN,
        deletedDate: Instant? = null,
        reprompt: CipherRepromptType = CipherRepromptType.NONE,
        username: String? = "asher@corp.example",
        password: String? = "SuperSecret!99",
        fields: List<FieldView>? = emptyList(),
    ): CipherView {
        val login = mockk<LoginView>(relaxed = true) {
            every { this@mockk.username } returns username
            every { this@mockk.password } returns password
        }
        return mockk(relaxed = true) {
            every { this@mockk.id } returns id
            every { this@mockk.name } returns name
            every { this@mockk.type } returns type
            every { this@mockk.deletedDate } returns deletedDate
            every { this@mockk.archivedDate } returns null
            every { this@mockk.reprompt } returns reprompt
            every { this@mockk.login } returns login
            every { this@mockk.fields } returns fields
        }
    }

    private fun mockField(
        name: String?,
        value: String?,
        type: FieldType,
        linkedId: UInt? = null,
    ): FieldView = mockk {
        every { this@mockk.name } returns name
        every { this@mockk.value } returns value
        every { this@mockk.type } returns type
        every { this@mockk.linkedId } returns linkedId
    }

    @Test
    fun `resolves Text and Linked Username and Linked Password while excluding Hidden Boolean and blanks`() {
        val cipher = mockLoginCipher(
            fields = listOf(
                mockField("Company ID", "ACME-42", FieldType.TEXT),
                mockField("Alt Login", null, FieldType.LINKED, CustomFieldResolver.LINKED_ID_LOGIN_USERNAME),
                mockField("Admin Pass", null, FieldType.LINKED, CustomFieldResolver.LINKED_ID_LOGIN_PASSWORD),
                mockField("API Token", "sk-secret", FieldType.HIDDEN),
                mockField("Remember Me", "true", FieldType.BOOLEAN),
                mockField("Empty Text", "   ", FieldType.TEXT),
                mockField("   ", "orphan", FieldType.TEXT),
                mockField("Unsupported Linked", null, FieldType.LINKED, 300u),
            ),
        )

        val resolved = resolver.resolveLoginCustomFields(cipher)

        assertEquals(3, resolved.size)
        assertEquals("Company ID", resolved[0].label)
        assertEquals("ACME-42", resolved[0].value)
        assertEquals(FillFieldSensitivity.PLAIN_TEXT, resolved[0].sensitivity)

        assertEquals("Alt Login", resolved[1].label)
        assertEquals("asher@corp.example", resolved[1].value)
        assertEquals(FillFieldSensitivity.PLAIN_TEXT, resolved[1].sensitivity)

        assertEquals("Admin Pass", resolved[2].label)
        assertEquals("SuperSecret!99", resolved[2].value)
        assertEquals(FillFieldSensitivity.LINKED_PASSWORD, resolved[2].sensitivity)
        assertFalse(resolved[2].toString().contains("SuperSecret!99"))
    }

    @Test
    fun `excludes reprompt deleted and non-login ciphers`() {
        val textField = listOf(mockField("Company ID", "ACME-42", FieldType.TEXT))

        val repromptCipher = mockLoginCipher(reprompt = CipherRepromptType.PASSWORD, fields = textField)
        val deletedCipher = mockLoginCipher(deletedDate = Instant.now(), fields = textField)
        val secureNoteCipher = mockLoginCipher(type = CipherType.SECURE_NOTE, fields = textField)

        assertTrue(resolver.resolveLoginCustomFields(repromptCipher).isEmpty())
        assertTrue(resolver.resolveLoginCustomFields(deletedCipher).isEmpty())
        assertTrue(resolver.resolveLoginCustomFields(secureNoteCipher).isEmpty())
    }

    @Test
    fun `resolveSpecificField verifies field name and handles index shift when name is unique`() {
        val cipher = mockLoginCipher(
            fields = listOf(
                mockField("Department", "Legal", FieldType.TEXT),
                mockField("Company ID", "ACME-42", FieldType.TEXT),
            ),
        )

        val exact = resolver.resolveSpecificField(
            cipher,
            FillFieldKey.LoginCustomField("cipher-1", fieldIndex = 1, fieldName = "Company ID"),
        )
        assertEquals("ACME-42", exact?.value)

        // Index shifted from 0 -> 1 after a new field was added above it
        val shifted = resolver.resolveSpecificField(
            cipher,
            FillFieldKey.LoginCustomField("cipher-1", fieldIndex = 0, fieldName = "Company ID"),
        )
        assertEquals("ACME-42", shifted?.value)
    }

    @Test
    fun `excludes archived login ciphers (S10)`() {
        val archived = mockLoginCipher(
            fields = listOf(mockField("Company ID", "ACME-42", FieldType.TEXT)),
        )
        every { archived.archivedDate } returns Instant.now()
        assertTrue(resolver.resolveLoginCustomFields(archived).isEmpty())
    }

    @Test
    fun `resolves Identity custom Text fields and excludes Hidden Boolean Linked archived deleted reprompt (B7)`() {
        fun identityCipher(
            reprompt: CipherRepromptType = CipherRepromptType.NONE,
            deletedDate: Instant? = null,
            archivedDate: Instant? = null,
            fields: List<FieldView>,
        ): CipherView = mockk(relaxed = true) {
            every { id } returns "id-1"
            every { name } returns "Personal"
            every { type } returns CipherType.IDENTITY
            every { this@mockk.deletedDate } returns deletedDate
            every { this@mockk.archivedDate } returns archivedDate
            every { this@mockk.reprompt } returns reprompt
            every { this@mockk.fields } returns fields
        }

        val cipher = identityCipher(
            fields = listOf(
                mockField("Father's name", "David", FieldType.TEXT),
                mockField("Secret", "nope", FieldType.HIDDEN),
                mockField("Flag", "true", FieldType.BOOLEAN),
                mockField("LinkedSSN", null, FieldType.LINKED, 15u),
                mockField("Blank", "   ", FieldType.TEXT),
            ),
        )
        val resolved = resolver.resolveIdentityCustomFields(cipher)
        assertEquals(1, resolved.size)
        assertEquals("Father's name", resolved.first().label)
        assertEquals("David", resolved.first().value)
        assertFalse(resolved.first().requiresUriMatch)
        assertEquals(
            FillFieldKey.IdentityCustomField("id-1", 0, "Father's name"),
            resolved.first().key,
        )
        assertEquals(
            "David",
            resolver.resolveSpecificIdentityCustomField(
                cipher,
                FillFieldKey.IdentityCustomField("id-1", 0, "Father's name"),
            )?.value,
        )

        val reprompt = identityCipher(
            reprompt = CipherRepromptType.PASSWORD,
            fields = listOf(mockField("Father's name", "David", FieldType.TEXT)),
        )
        val deleted = identityCipher(
            deletedDate = Instant.now(),
            fields = listOf(mockField("Father's name", "David", FieldType.TEXT)),
        )
        val archived = identityCipher(
            archivedDate = Instant.now(),
            fields = listOf(mockField("Father's name", "David", FieldType.TEXT)),
        )
        assertTrue(resolver.resolveIdentityCustomFields(reprompt).isEmpty())
        assertTrue(resolver.resolveIdentityCustomFields(deleted).isEmpty())
        assertTrue(resolver.resolveIdentityCustomFields(archived).isEmpty())
    }

    @Test
    fun `blocks sensitive Identity custom field labels while preserving benign labels`() {
        val sensitiveLabels = listOf(
            "ssn",
            "SSN",
            "mySSNNumber",
            "social security",
            "SocialSecurityNumber",
            "passport",
            "passportNumber",
            "driver license",
            "Driver's Licence",
            "driversLicense",
            "national_id",
            "nationalId",
            "tax_id",
            "taxID",
            "account_number",
            "accountNumber",
            "Account No.",
            "routing",
            "routingNumber",
            "recovery_code",
            "Recovery Code",
            "recoveryCode",
            "seed phrase",
            "seedPhrase",
            "mnemonic",
            "private_key",
            "privateKey",
            "password",
            "passcode",
            "pin",
            "atm_pin",
            "cvv",
            "cvv2",
            "cvc",
            "csc",
            "card number",
            "cardNumber",
            "bank_account",
            "bankAccount",
            "iban",
            "secret",
            "token",
            "accessToken",
            "api_key",
            "API Key",
            "otp_secret",
            "totpSecret",
            "totp secret",
        )
        val benignLabels = listOf(
            "Father's name",
            "Mother's maiden name",
            "Birthday",
            "Date of birth",
            "Home address",
            "Mailing address",
            "Apartment number",
            "Shipping address",
            "Spouse's name",
            "Pine Street",
            "Opinion",
        )
        val fields = (sensitiveLabels + benignLabels).map { label ->
            mockField(label, "value-for-$label", FieldType.TEXT)
        }
        val cipher: CipherView = mockk(relaxed = true) {
            every { id } returns "id-sensitive"
            every { name } returns "Personal"
            every { type } returns CipherType.IDENTITY
            every { deletedDate } returns null
            every { archivedDate } returns null
            every { reprompt } returns CipherRepromptType.NONE
            every { this@mockk.fields } returns fields
        }

        val resolved = resolver.resolveIdentityCustomFields(cipher)
        assertEquals(benignLabels, resolved.map { it.label })

        sensitiveLabels.forEachIndexed { idx, label ->
            assertTrue(
                resolver.resolveSpecificIdentityCustomField(
                    cipher,
                    FillFieldKey.IdentityCustomField("id-sensitive", idx, label),
                ) == null,
                "Expected sensitive label '$label' to be blocked at fill time",
            )
        }
    }
}
