package com.x8bit.bitwarden.data.autofill.customfield

import com.bitwarden.vault.CipherRepromptType
import com.bitwarden.vault.CipherType
import com.bitwarden.vault.CipherView
import com.bitwarden.vault.IdentityView
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class IdentityFieldResolverTest {

    private val resolver = IdentityFieldResolver()

    private fun mockIdentityCipher(
        id: String = "id-1",
        name: String = "Personal",
        favorite: Boolean = false,
        revisionDate: Instant = Instant.parse("2026-12-01T00:00:00Z"),
        reprompt: CipherRepromptType = CipherRepromptType.NONE,
        deletedDate: Instant? = null,
        firstName: String? = "Asher",
        middleName: String? = null,
        lastName: String? = "Rose",
        company: String? = "Acme",
        email: String? = "asher@example.com",
        phone: String? = "555-0100",
        username: String? = "asher_r",
        address1: String? = "123 Main St",
        address2: String? = "Apt 4",
        address3: String? = null,
        city: String? = "Lakewood",
        state: String? = "NJ",
        postalCode: String? = "08701",
        country: String? = "US",
        ssn: String? = "123-45-6789",
        passportNumber: String? = "P9999999",
        licenseNumber: String? = "DL-88888",
    ): CipherView {
        val identityView = mockk<IdentityView>(relaxed = true) {
            every { this@mockk.firstName } returns firstName
            every { this@mockk.middleName } returns middleName
            every { this@mockk.lastName } returns lastName
            every { this@mockk.company } returns company
            every { this@mockk.email } returns email
            every { this@mockk.phone } returns phone
            every { this@mockk.username } returns username
            every { this@mockk.address1 } returns address1
            every { this@mockk.address2 } returns address2
            every { this@mockk.address3 } returns address3
            every { this@mockk.city } returns city
            every { this@mockk.state } returns state
            every { this@mockk.postalCode } returns postalCode
            every { this@mockk.country } returns country
            every { this@mockk.ssn } returns ssn
            every { this@mockk.passportNumber } returns passportNumber
            every { this@mockk.licenseNumber } returns licenseNumber
        }
        return mockk(relaxed = true) {
            every { this@mockk.id } returns id
            every { this@mockk.name } returns name
            every { this@mockk.type } returns CipherType.IDENTITY
            every { this@mockk.favorite } returns favorite
            every { this@mockk.revisionDate } returns revisionDate
            every { this@mockk.reprompt } returns reprompt
            every { this@mockk.deletedDate } returns deletedDate
            every { this@mockk.archivedDate } returns null
            every { this@mockk.identity } returns identityView
        }
    }

    @Test
    fun `extracts non-sensitive identity fields including synthesized fullName and fullAddress and NEVER includes SSN passport or license`() {
        val cipher = mockIdentityCipher()
        val fields = resolver.resolveAllIdentityFields(cipher)
        val byKind = fields.associate { (it.key as FillFieldKey.IdentityField).kind to it.value }

        assertEquals("Asher", byKind[IdentityFieldKind.FIRST_NAME])
        assertEquals("Rose", byKind[IdentityFieldKind.LAST_NAME])
        assertEquals("Asher Rose", byKind[IdentityFieldKind.FULL_NAME])
        assertEquals("123 Main St, Apt 4", byKind[IdentityFieldKind.FULL_ADDRESS])
        assertEquals("08701", byKind[IdentityFieldKind.POSTAL_CODE])
        assertEquals("asher@example.com", byKind[IdentityFieldKind.EMAIL])
        assertFalse(byKind.containsKey(IdentityFieldKind.MIDDLE_NAME))
        assertFalse(byKind.containsKey(IdentityFieldKind.ADDRESS_3))

        // Sensitive values must NEVER appear anywhere in resolved fields
        val allValues = fields.map { it.value }
        assertFalse(allValues.contains("123-45-6789"))
        assertFalse(allValues.contains("P9999999"))
        assertFalse(allValues.contains("DL-88888"))
    }

    @Test
    fun `sorts multiple identity items by favorite desc then revisionDate desc then name asc`() {
        val olderFav = mockIdentityCipher(
            id = "id-fav-old",
            name = "Work",
            favorite = true,
            revisionDate = Instant.parse("2026-10-01T00:00:00Z"),
        )
        val newerFav = mockIdentityCipher(
            id = "id-fav-new",
            name = "Personal",
            favorite = true,
            revisionDate = Instant.parse("2026-12-20T00:00:00Z"),
        )
        val nonFavA = mockIdentityCipher(
            id = "id-a",
            name = "Alpha",
            favorite = false,
            revisionDate = Instant.parse("2026-12-25T00:00:00Z"),
        )
        val nonFavB = mockIdentityCipher(
            id = "id-b",
            name = "Beta",
            favorite = false,
            revisionDate = Instant.parse("2026-12-25T00:00:00Z"),
        )
        val reprompted = mockIdentityCipher(
            id = "id-reprompt",
            name = "Locked",
            favorite = true,
            reprompt = CipherRepromptType.PASSWORD,
        )

        val sorted = resolver.sortIdentityCiphers(listOf(nonFavB, olderFav, reprompted, nonFavA, newerFav))

        assertEquals(
            listOf("id-fav-new", "id-fav-old", "id-a", "id-b"),
            sorted.map { it.id },
        )
    }

    @Test
    fun `returns empty for deleted archived or reprompt identity items`() {
        val deleted = mockIdentityCipher(deletedDate = Instant.now())
        val archived = mockIdentityCipher()
        every { archived.archivedDate } returns Instant.now()
        val reprompted = mockIdentityCipher(reprompt = CipherRepromptType.PASSWORD)

        assertTrue(resolver.resolveAllIdentityFields(deleted).isEmpty())
        assertTrue(resolver.resolveAllIdentityFields(archived).isEmpty())
        assertTrue(resolver.resolveAllIdentityFields(reprompted).isEmpty())
    }
}
