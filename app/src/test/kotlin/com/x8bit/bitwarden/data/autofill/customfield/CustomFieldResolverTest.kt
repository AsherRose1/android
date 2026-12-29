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
}