package com.x8bit.bitwarden.data.autofill.customfield

import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IdentityClassFillPlannerTest {

    private val planner = IdentityClassFillPlanner()

    private fun node(
        id: AutofillId = mockk(),
        name: String? = null,
        autocomplete: String? = null,
        isVisible: Boolean = true,
        isEnabled: Boolean = true,
        isEditable: Boolean = true,
        width: Int = 200,
        height: Int = 48,
        alpha: Float = 1f,
        windowIndex: Int = 0,
        domain: String? = "shop.example.com",
        scheme: String? = "https",
        appPackage: String? = "com.android.chrome",
    ): AutofillScannedNode {
        val attrs = buildMap {
            if (name != null) put("name", name)
            if (autocomplete != null) put("autocomplete", autocomplete)
        }
        return AutofillScannedNode(
            autofillId = id,
            isFocused = false,
            isEditable = isEditable,
            isVisible = isVisible,
            isEnabled = isEnabled,
            autofillType = View.AUTOFILL_TYPE_TEXT,
            inputType = InputType.TYPE_CLASS_TEXT,
            maxTextLength = -1,
            className = "android.widget.EditText",
            autofillHints = emptyList(),
            idEntry = name,
            hint = null,
            contentDescription = null,
            htmlTag = "input",
            htmlAttributes = attrs,
            inheritedWebDomain = domain,
            inheritedWebScheme = scheme,
            width = width,
            height = height,
            alpha = alpha,
            windowIndex = windowIndex,
            appPackage = appPackage,
        )
    }

    private fun identityField(
        cipherId: String = "id-1",
        itemName: String = "Personal",
        kind: IdentityFieldKind,
        value: String = "val-$kind",
    ) = ResolvedFillField(
        key = FillFieldKey.IdentityField(cipherId, kind),
        cipherId = cipherId,
        itemName = itemName,
        label = kind.defaultDisplayLabel,
        typeLabel = "Identity",
        value = value,
        sensitivity = FillFieldSensitivity.PLAIN_TEXT,
        requiresUriMatch = false,
    )

    private fun offerFor(
        kind: IdentityFieldKind,
        cipherId: String = "id-1",
        itemName: String = "Personal",
    ) = AutoOfferFieldDescriptor(
        key = FillFieldKey.IdentityField(cipherId, kind),
        title = kind.defaultDisplayLabel,
        subtitle = itemName,
        sensitivity = FillFieldSensitivity.PLAIN_TEXT,
        requiresUriMatch = false,
    )

    @Test
    fun `NAME class binds only name fields and labels chip honestly`() {
        val firstId: AutofillId = mockk()
        val lastId: AutofillId = mockk()
        val fullNameId: AutofillId = mockk()
        val emailId: AutofillId = mockk()
        val cityId: AutofillId = mockk()
        val userId: AutofillId = mockk()

        val focused = node(id = firstId, autocomplete = "given-name").copy(isFocused = true)
        val formNodes = listOf(
            focused,
            node(id = lastId, autocomplete = "family-name"),
            node(id = fullNameId, autocomplete = "name"),
            node(id = emailId, autocomplete = "email"),
            node(id = cityId, autocomplete = "address-level2"),
            node(id = userId, autocomplete = "username"),
        )
        val fields = listOf(
            identityField(kind = IdentityFieldKind.FIRST_NAME, value = "Asher"),
            identityField(kind = IdentityFieldKind.LAST_NAME, value = "Rose"),
            identityField(kind = IdentityFieldKind.FULL_NAME, value = "Asher Rose"),
            identityField(kind = IdentityFieldKind.EMAIL, value = "asher@example.com"),
            identityField(kind = IdentityFieldKind.CITY, value = "Lakewood"),
            identityField(kind = IdentityFieldKind.USERNAME, value = "asher_r"),
        )

        val plan = planner.plan(offerFor(IdentityFieldKind.FIRST_NAME), focused, formNodes, emptySet(), fields)
        assertNotNull(plan)
        assertEquals(IdentityFillClass.NAME, plan!!.fillClass)
        assertEquals(listOf(IdentityFieldKind.FIRST_NAME, IdentityFieldKind.LAST_NAME), plan.boundKinds)
        assertEquals(listOf(firstId, lastId), plan.bindings.map { it.autofillId })
        assertEquals("Name", plan.chipTitle)
        assertEquals("Personal · fills first, last", plan.chipSubtitle)
    }

    @Test
    fun `CONTACT class binds email and phone only`() {
        val emailId: AutofillId = mockk()
        val phoneId: AutofillId = mockk()
        val firstId: AutofillId = mockk()

        val focused = node(id = emailId, autocomplete = "email").copy(isFocused = true)
        val formNodes = listOf(
            focused,
            node(id = phoneId, autocomplete = "tel"),
            node(id = firstId, autocomplete = "given-name"),
        )
        val fields = listOf(
            identityField(kind = IdentityFieldKind.EMAIL),
            identityField(kind = IdentityFieldKind.PHONE),
            identityField(kind = IdentityFieldKind.FIRST_NAME),
        )

        val plan = planner.plan(offerFor(IdentityFieldKind.EMAIL), focused, formNodes, emptySet(), fields)!!
        assertEquals(IdentityFillClass.CONTACT, plan.fillClass)
        assertEquals(listOf(IdentityFieldKind.EMAIL, IdentityFieldKind.PHONE), plan.boundKinds)
        assertEquals("Contact", plan.chipTitle)
        assertEquals("Personal · fills email, phone", plan.chipSubtitle)
    }

    @Test
    fun `ADDRESS class binds street city state postal country company and rejects full plus split mix`() {
        val addr1Id: AutofillId = mockk()
        val cityId: AutofillId = mockk()
        val stateId: AutofillId = mockk()
        val zipId: AutofillId = mockk()
        val countryId: AutofillId = mockk()
        val companyId: AutofillId = mockk()
        val fullAddrId: AutofillId = mockk()
        val phoneId: AutofillId = mockk()

        val focused = node(id = addr1Id, autocomplete = "address-line1").copy(isFocused = true)
        val formNodes = listOf(
            focused,
            node(id = cityId, autocomplete = "address-level2"),
            node(id = stateId, autocomplete = "address-level1"),
            node(id = zipId, autocomplete = "postal-code"),
            node(id = countryId, autocomplete = "country-name"),
            node(id = companyId, autocomplete = "organization"),
            node(id = fullAddrId, autocomplete = "street-address"),
            node(id = phoneId, autocomplete = "tel"),
        )
        val fields = listOf(
            identityField(kind = IdentityFieldKind.ADDRESS_1),
            identityField(kind = IdentityFieldKind.CITY),
            identityField(kind = IdentityFieldKind.STATE),
            identityField(kind = IdentityFieldKind.POSTAL_CODE),
            identityField(kind = IdentityFieldKind.COUNTRY),
            identityField(kind = IdentityFieldKind.COMPANY),
            identityField(kind = IdentityFieldKind.FULL_ADDRESS),
            identityField(kind = IdentityFieldKind.PHONE),
        )

        val plan = planner.plan(offerFor(IdentityFieldKind.ADDRESS_1), focused, formNodes, emptySet(), fields)!!
        assertEquals(IdentityFillClass.ADDRESS, plan.fillClass)
        assertEquals(
            listOf(
                IdentityFieldKind.ADDRESS_1,
                IdentityFieldKind.CITY,
                IdentityFieldKind.STATE,
                IdentityFieldKind.POSTAL_CODE,
                IdentityFieldKind.COUNTRY,
                IdentityFieldKind.COMPANY,
            ),
            plan.boundKinds,
        )
        assertEquals("Address", plan.chipTitle)
        assertTrue(plan.chipSubtitle.startsWith("Personal · fills "))
    }

    @Test
    fun `rejects invisible, tiny, zero-alpha, cross-origin, cross-window, claimed, and duplicate secondary fields`() {
        val emailId: AutofillId = mockk()
        val hiddenPhoneId: AutofillId = mockk()
        val tinyPhoneId: AutofillId = mockk()
        val unknownSizePhoneId: AutofillId = mockk()
        val transparentPhoneId: AutofillId = mockk()
        val crossDomainPhoneId: AutofillId = mockk()
        val crossSchemePhoneId: AutofillId = mockk()
        val crossWindowPhoneId: AutofillId = mockk()
        val claimedPhoneId: AutofillId = mockk()

        val focused = node(id = emailId, autocomplete = "email").copy(isFocused = true)
        val formNodes = listOf(
            focused,
            node(id = hiddenPhoneId, autocomplete = "tel", isVisible = false),
            node(id = tinyPhoneId, autocomplete = "tel", width = 1, height = 1),
            node(id = unknownSizePhoneId, autocomplete = "tel", width = -1, height = -1),
            node(id = transparentPhoneId, autocomplete = "tel", alpha = 0f),
            node(id = crossDomainPhoneId, autocomplete = "tel", domain = "evil.example.com"),
            node(id = crossSchemePhoneId, autocomplete = "tel", scheme = "http"),
            node(id = crossWindowPhoneId, autocomplete = "tel", windowIndex = 1),
            node(id = claimedPhoneId, autocomplete = "tel"),
        )
        val fields = listOf(
            identityField(kind = IdentityFieldKind.EMAIL),
            identityField(kind = IdentityFieldKind.PHONE),
        )

        val plan = planner.plan(
            offer = offerFor(IdentityFieldKind.EMAIL),
            focusedNode = focused,
            formNodes = formNodes,
            claimedAutofillIds = setOf(claimedPhoneId),
            orderedIdentityFields = fields,
        )!!
        assertEquals(listOf(IdentityFieldKind.EMAIL), plan.boundKinds)
        assertEquals("Email", plan.chipTitle)
        assertEquals("Personal", plan.chipSubtitle)
    }

    @Test
    fun `rejects duplicate secondary kind inside same class`() {
        val emailId: AutofillId = mockk()
        val phone1Id: AutofillId = mockk()
        val phone2Id: AutofillId = mockk()

        val focused = node(id = emailId, autocomplete = "email").copy(isFocused = true)
        val formNodes = listOf(
            focused,
            node(id = phone1Id, autocomplete = "tel"),
            node(id = phone2Id, autocomplete = "tel"),
        )
        val fields = listOf(
            identityField(kind = IdentityFieldKind.EMAIL),
            identityField(kind = IdentityFieldKind.PHONE),
        )

        val plan = planner.plan(offerFor(IdentityFieldKind.EMAIL), focused, formNodes, emptySet(), fields)!!
        assertEquals(listOf(IdentityFieldKind.EMAIL), plan.boundKinds)
    }

    @Test
    fun `native app same-origin requires matching appPackage and null webDomain`() {
        val emailId: AutofillId = mockk()
        val sameAppPhoneId: AutofillId = mockk()
        val otherAppPhoneId: AutofillId = mockk()

        val focused = node(id = emailId, autocomplete = "email", domain = null, scheme = null, appPackage = "com.example.app")
            .copy(isFocused = true)
        val formNodes = listOf(
            focused,
            node(id = sameAppPhoneId, autocomplete = "tel", domain = null, scheme = null, appPackage = "com.example.app"),
            node(id = otherAppPhoneId, autocomplete = "tel", domain = null, scheme = null, appPackage = "com.evil.other"),
        )
        val fields = listOf(
            identityField(kind = IdentityFieldKind.EMAIL),
            identityField(kind = IdentityFieldKind.PHONE),
        )

        // Two phone nodes? No, otherApp is filtered out BEFORE duplicate check so only sameApp remains.
        val plan = planner.plan(offerFor(IdentityFieldKind.EMAIL), focused, formNodes, emptySet(), fields)!!
        assertEquals(listOf(emailId, sameAppPhoneId), plan.bindings.map { it.autofillId })
    }

    @Test
    fun `username and card expiry never produce class-scoped plans`() {
        val focused = node(autocomplete = "username").copy(isFocused = true)
        assertNull(
            planner.plan(
                offerFor(IdentityFieldKind.USERNAME),
                focused,
                listOf(focused),
                emptySet(),
                listOf(identityField(kind = IdentityFieldKind.USERNAME)),
            ),
        )
        val cardOffer = AutoOfferFieldDescriptor(
            key = FillFieldKey.CardExpiry("card-1", CardExpiryFormat.COMBINED_MM_YY),
            title = "Card expiry",
            subtitle = "Visa",
            sensitivity = FillFieldSensitivity.PLAIN_TEXT,
            requiresUriMatch = false,
        )
        assertNull(planner.plan(cardOffer, focused, listOf(focused), emptySet(), emptyList()))
    }
}
