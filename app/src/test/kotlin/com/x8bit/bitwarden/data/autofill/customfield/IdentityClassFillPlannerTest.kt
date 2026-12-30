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

        val plan = planner.plan(offerFor(IdentityFieldKind.FIRST_NAME), focused, formNodes, fields)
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

        val plan = planner.plan(offerFor(IdentityFieldKind.EMAIL), focused, formNodes, fields)!!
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

        val plan = planner.plan(offerFor(IdentityFieldKind.ADDRESS_1), focused, formNodes, fields)!!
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
    fun `rejects invisible, tiny, zero-alpha, cross-origin, and cross-window secondary fields`() {
        val emailId: AutofillId = mockk()
        val hiddenPhoneId: AutofillId = mockk()
        val tinyPhoneId: AutofillId = mockk()
        val unknownSizePhoneId: AutofillId = mockk()
        val transparentPhoneId: AutofillId = mockk()
        val crossDomainPhoneId: AutofillId = mockk()
        val crossSchemePhoneId: AutofillId = mockk()
        val crossWindowPhoneId: AutofillId = mockk()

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
        )
        val fields = listOf(
            identityField(kind = IdentityFieldKind.EMAIL),
            identityField(kind = IdentityFieldKind.PHONE),
        )

        val plan = planner.plan(
            offer = offerFor(IdentityFieldKind.EMAIL),
            focusedNode = focused,
            formNodes = formNodes,
            orderedIdentityFields = fields,
        )!!
        assertEquals(listOf(IdentityFieldKind.EMAIL), plan.boundKinds)
        assertEquals("Email", plan.chipTitle)
        assertEquals("Personal", plan.chipSubtitle)
    }

    @Test
    fun `ADDRESS class binds hard-claimed identity city state postal siblings`() {
        val addr1Id: AutofillId = mockk()
        val cityId: AutofillId = mockk()
        val stateId: AutofillId = mockk()
        val zipId: AutofillId = mockk()
        val hiddenStateId: AutofillId = mockk()

        val focused = node(id = addr1Id, autocomplete = "address-line1").copy(isFocused = true)
        val formNodes = listOf(
            focused,
            node(id = cityId, autocomplete = "address-level2"),
            node(id = stateId, autocomplete = "address-level1"),
            node(id = zipId, autocomplete = "postal-code"),
            node(id = hiddenStateId, autocomplete = "address-level1", isVisible = false),
        )
        val fields = listOf(
            identityField(kind = IdentityFieldKind.ADDRESS_1),
            identityField(kind = IdentityFieldKind.CITY),
            identityField(kind = IdentityFieldKind.STATE),
            identityField(kind = IdentityFieldKind.POSTAL_CODE),
        )

        val plan = planner.plan(
            offer = offerFor(IdentityFieldKind.ADDRESS_1),
            focusedNode = focused,
            formNodes = formNodes,
            orderedIdentityFields = fields,
            blockedSecondaryAutofillIds = emptySet(),
            loginUsernameAutofillIds = emptySet(),
        )!!
        assertEquals(IdentityFillClass.ADDRESS, plan.fillClass)
        assertEquals(
            listOf(
                IdentityFieldKind.ADDRESS_1,
                IdentityFieldKind.CITY,
                IdentityFieldKind.STATE,
                IdentityFieldKind.POSTAL_CODE,
            ),
            plan.boundKinds,
        )
        assertEquals(listOf(addr1Id, cityId, stateId, zipId), plan.bindings.map { it.autofillId })
        assertEquals("Address", plan.chipTitle)
        assertEquals("Personal · fills street, city, state, zip", plan.chipSubtitle)
    }

    @Test
    fun `never binds card password login-email OTP or non-contact login-username secondaries`() {
        val addr1Id: AutofillId = mockk()
        val cityBlockedId: AutofillId = mockk()
        val stateLoginUserId: AutofillId = mockk()
        val zipPasswordAttrId: AutofillId = mockk()
        val countryCardAttrId: AutofillId = mockk()
        val companyOtpAttrId: AutofillId = mockk()
        val addr2SmsOtpAttrId: AutofillId = mockk()
        val validZipId: AutofillId = mockk()

        val focused = node(id = addr1Id, autocomplete = "address-line1").copy(isFocused = true)
        val formNodes = listOf(
            focused,
            node(id = cityBlockedId, autocomplete = "address-level2"),
            node(id = stateLoginUserId, autocomplete = "address-level1"),
            node(id = zipPasswordAttrId, name = "zip", autocomplete = "current-password"),
            node(id = countryCardAttrId, name = "country", autocomplete = "cc-number"),
            node(id = companyOtpAttrId, name = "company", autocomplete = "one-time-code"),
            node(id = addr2SmsOtpAttrId, name = "address2").copy(autofillHints = listOf("smsOTPCode")),
            node(id = validZipId, autocomplete = "postal-code"),
        )
        val fields = listOf(
            identityField(kind = IdentityFieldKind.ADDRESS_1),
            identityField(kind = IdentityFieldKind.CITY),
            identityField(kind = IdentityFieldKind.STATE),
            identityField(kind = IdentityFieldKind.POSTAL_CODE),
            identityField(kind = IdentityFieldKind.COUNTRY),
            identityField(kind = IdentityFieldKind.COMPANY),
            identityField(kind = IdentityFieldKind.ADDRESS_2),
        )

        val plan = planner.plan(
            offer = offerFor(IdentityFieldKind.ADDRESS_1),
            focusedNode = focused,
            formNodes = formNodes,
            orderedIdentityFields = fields,
            blockedSecondaryAutofillIds = setOf(cityBlockedId),
            loginUsernameAutofillIds = setOf(stateLoginUserId),
        )!!
        assertEquals(listOf(IdentityFieldKind.ADDRESS_1, IdentityFieldKind.POSTAL_CODE), plan.boundKinds)
        assertEquals(listOf(addr1Id, validZipId), plan.bindings.map { it.autofillId })
    }

    @Test
    fun `focused empty-value ADDRESS_2 still offers Address class plan with honest label`() {
        val addr1Id: AutofillId = mockk()
        val addr2Id: AutofillId = mockk()
        val cityId: AutofillId = mockk()
        val stateId: AutofillId = mockk()
        val zipId: AutofillId = mockk()

        val focused = node(id = addr2Id, autocomplete = "address-line2").copy(isFocused = true)
        val formNodes = listOf(
            node(id = addr1Id, autocomplete = "address-line1"),
            focused,
            node(id = cityId, autocomplete = "address-level2"),
            node(id = stateId, autocomplete = "address-level1"),
            node(id = zipId, autocomplete = "postal-code"),
        )
        val fields = listOf(
            identityField(kind = IdentityFieldKind.ADDRESS_1),
            identityField(kind = IdentityFieldKind.CITY),
            identityField(kind = IdentityFieldKind.STATE),
            identityField(kind = IdentityFieldKind.POSTAL_CODE),
        )

        val plan = planner.plan(
            offer = offerFor(IdentityFieldKind.ADDRESS_2),
            focusedNode = focused,
            formNodes = formNodes,
            orderedIdentityFields = fields,
        )!!
        assertEquals(false, plan.focusedHasValue)
        assertEquals(
            listOf(
                IdentityFieldKind.ADDRESS_1,
                IdentityFieldKind.CITY,
                IdentityFieldKind.STATE,
                IdentityFieldKind.POSTAL_CODE,
            ),
            plan.boundKinds,
        )
        assertEquals(listOf(addr1Id, cityId, stateId, zipId), plan.bindings.map { it.autofillId })
        assertEquals("Address", plan.chipTitle)
        assertEquals("Personal · fills street, city, state, zip", plan.chipSubtitle)

        // Single populated sibling with empty focused ADDRESS_2 still labels honestly as Address.
        val singleSiblingPlan = planner.plan(
            offer = offerFor(IdentityFieldKind.ADDRESS_2),
            focusedNode = focused,
            formNodes = listOf(focused, node(id = cityId, autocomplete = "address-level2")),
            orderedIdentityFields = listOf(identityField(kind = IdentityFieldKind.CITY)),
        )!!
        assertEquals(false, singleSiblingPlan.focusedHasValue)
        assertEquals(listOf(IdentityFieldKind.CITY), singleSiblingPlan.boundKinds)
        assertEquals("Address", singleSiblingPlan.chipTitle)
        assertEquals("Personal · fills city", singleSiblingPlan.chipSubtitle)

        // Empty focused ADDRESS_2 with zero populated siblings returns null.
        assertNull(
            planner.plan(
                offer = offerFor(IdentityFieldKind.ADDRESS_2),
                focusedNode = focused,
                formNodes = listOf(focused),
                orderedIdentityFields = fields,
            ),
        )
    }

    @Test
    fun `focused empty-value FULL_ADDRESS does not mix split street lines`() {
        val fullAddrId: AutofillId = mockk()
        val addr1Id: AutofillId = mockk()
        val cityId: AutofillId = mockk()
        val focused = node(id = fullAddrId, autocomplete = "street-address").copy(isFocused = true)
        val plan = planner.plan(
            offer = offerFor(IdentityFieldKind.FULL_ADDRESS),
            focusedNode = focused,
            formNodes = listOf(
                focused,
                node(id = addr1Id, autocomplete = "address-line1"),
                node(id = cityId, autocomplete = "address-level2"),
            ),
            orderedIdentityFields = listOf(
                identityField(kind = IdentityFieldKind.ADDRESS_1),
                identityField(kind = IdentityFieldKind.CITY),
            ),
        )!!
        assertEquals(listOf(IdentityFieldKind.CITY), plan.boundKinds)
        assertEquals("Address", plan.chipTitle)
        assertEquals("Personal · fills city", plan.chipSubtitle)
    }

    @Test
    fun `CONTACT class binds claimed email and phone login-username siblings in both directions`() {
        val emailId: AutofillId = mockk()
        val phoneId: AutofillId = mockk()
        val userId: AutofillId = mockk()
        val passwordId: AutofillId = mockk()
        val fields = listOf(
            identityField(kind = IdentityFieldKind.EMAIL),
            identityField(kind = IdentityFieldKind.PHONE),
            identityField(kind = IdentityFieldKind.USERNAME),
        )
        val claimed = setOf(emailId, phoneId, userId, passwordId)
        val loginUsers = setOf(emailId, phoneId, userId)
        val blocked = setOf(passwordId)

        val emailFocused = node(id = emailId, autocomplete = "email").copy(isFocused = true)
        val phoneSibling = node(id = phoneId, autocomplete = "tel")
        val usernameNode = node(id = userId, autocomplete = "username")
        val passwordNode = node(id = passwordId, name = "password")

        val emailPlan = planner.plan(
            offer = offerFor(IdentityFieldKind.EMAIL),
            focusedNode = emailFocused,
            formNodes = listOf(emailFocused, phoneSibling, usernameNode, passwordNode),
            orderedIdentityFields = fields,
            blockedSecondaryAutofillIds = blocked,
            loginUsernameAutofillIds = loginUsers,
        )!!
        assertEquals(IdentityFillClass.CONTACT, emailPlan.fillClass)
        assertEquals(listOf(IdentityFieldKind.EMAIL, IdentityFieldKind.PHONE), emailPlan.boundKinds)
        assertEquals(listOf(emailId, phoneId), emailPlan.bindings.map { it.autofillId })
        assertEquals("Contact", emailPlan.chipTitle)
        assertEquals("Personal · fills email, phone", emailPlan.chipSubtitle)

        val phoneFocused = node(id = phoneId, autocomplete = "tel").copy(isFocused = true)
        val emailSibling = node(id = emailId, autocomplete = "email")
        val phonePlan = planner.plan(
            offer = offerFor(IdentityFieldKind.PHONE),
            focusedNode = phoneFocused,
            formNodes = listOf(emailSibling, phoneFocused, usernameNode, passwordNode),
            orderedIdentityFields = fields,
            blockedSecondaryAutofillIds = blocked,
            loginUsernameAutofillIds = loginUsers,
        )!!
        assertEquals(IdentityFillClass.CONTACT, phonePlan.fillClass)
        assertEquals(listOf(IdentityFieldKind.PHONE, IdentityFieldKind.EMAIL), phonePlan.boundKinds)
        assertEquals(listOf(phoneId, emailId), phonePlan.bindings.map { it.autofillId })
        assertEquals("Contact", phonePlan.chipTitle)
        assertEquals("Personal · fills phone, email", phonePlan.chipSubtitle)

        // Duplicate or cross-origin phone sibling is still rejected on Contact class.
        val dupPhoneId: AutofillId = mockk()
        val dupPlan = planner.plan(
            offer = offerFor(IdentityFieldKind.EMAIL),
            focusedNode = emailFocused,
            formNodes = listOf(emailFocused, phoneSibling, node(id = dupPhoneId, autocomplete = "tel")),
            orderedIdentityFields = fields,
            loginUsernameAutofillIds = setOf(emailId, phoneId, dupPhoneId),
        )!!
        assertEquals(listOf(IdentityFieldKind.EMAIL), dupPlan.boundKinds)

        val crossOriginPlan = planner.plan(
            offer = offerFor(IdentityFieldKind.EMAIL),
            focusedNode = emailFocused,
            formNodes = listOf(emailFocused, phoneSibling.copy(inheritedWebDomain = "other.example.com")),
            orderedIdentityFields = fields,
            loginUsernameAutofillIds = setOf(emailId, phoneId),
        )!!
        assertEquals(listOf(IdentityFieldKind.EMAIL), crossOriginPlan.boundKinds)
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

        val plan = planner.plan(offerFor(IdentityFieldKind.EMAIL), focused, formNodes, fields)!!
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
        val plan = planner.plan(offerFor(IdentityFieldKind.EMAIL), focused, formNodes, fields)!!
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
        assertNull(planner.plan(cardOffer, focused, listOf(focused), emptyList()))
    }

    @Test
    fun `Chrome FormData W3C autofillHints and htmlInfo label bind Address class with opaque names`() {
        val addr1Id: AutofillId = mockk()
        val addr2Id: AutofillId = mockk()
        val cityId: AutofillId = mockk()
        val stateId: AutofillId = mockk()
        val zipId: AutofillId = mockk()

        val addr1 = node(id = addr1Id, name = "f_a1").copy(
            isFocused = true,
            autofillHints = listOf("shipping", "address-line1"),
            htmlAttributes = mapOf("name" to "f_a1", "label" to "Address Line 1"),
        )
        val addr2 = node(id = addr2Id, name = "f_a2").copy(
            autofillHints = listOf("address-line2"),
            htmlAttributes = mapOf("name" to "f_a2", "label" to "Address Line 2"),
        )
        val city = node(id = cityId, name = "f_c").copy(
            autofillHints = listOf("address-level2"),
            htmlAttributes = mapOf("name" to "f_c", "label" to "City"),
        )
        val state = node(id = stateId, name = "f_s").copy(
            autofillHints = listOf("address-level1"),
            htmlAttributes = mapOf("name" to "f_s", "label" to "State"),
        )
        val zip = node(id = zipId, name = "f_z").copy(
            autofillHints = listOf("postal-code"),
            htmlAttributes = mapOf("name" to "f_z", "label" to "Zip Code"),
        )
        val fields = listOf(
            identityField(kind = IdentityFieldKind.ADDRESS_1),
            identityField(kind = IdentityFieldKind.CITY),
            identityField(kind = IdentityFieldKind.STATE),
            identityField(kind = IdentityFieldKind.POSTAL_CODE),
        )

        val plan = planner.plan(
            offer = offerFor(IdentityFieldKind.ADDRESS_1),
            focusedNode = addr1,
            formNodes = listOf(addr1, addr2, city, state, zip),
            orderedIdentityFields = fields,
        )!!
        assertEquals(IdentityFillClass.ADDRESS, plan.fillClass)
        assertEquals(
            listOf(
                IdentityFieldKind.ADDRESS_1,
                IdentityFieldKind.CITY,
                IdentityFieldKind.STATE,
                IdentityFieldKind.POSTAL_CODE,
            ),
            plan.boundKinds,
        )
        assertEquals(listOf(addr1Id, cityId, stateId, zipId), plan.bindings.map { it.autofillId })
    }

    @Test
    fun `Chrome FormData W3C autofillHints bind Contact class email and tel while skipping username and password`() {
        val emailId: AutofillId = mockk()
        val phoneId: AutofillId = mockk()
        val userId: AutofillId = mockk()
        val passId: AutofillId = mockk()

        val email = node(id = emailId, name = "f_e").copy(
            isFocused = true,
            autofillHints = listOf("email"),
            htmlAttributes = mapOf("name" to "f_e", "type" to "email", "label" to "Email"),
        )
        val phone = node(id = phoneId, name = "f_p").copy(
            autofillHints = listOf("tel"),
            htmlAttributes = mapOf("name" to "f_p", "type" to "tel", "label" to "Phone"),
        )
        val username = node(id = userId, name = "f_u").copy(
            autofillHints = listOf("username"),
            htmlAttributes = mapOf("name" to "f_u", "type" to "text", "label" to "Username"),
        )
        val password = node(id = passId, name = "f_pw").copy(
            autofillHints = listOf("current-password"),
            htmlAttributes = mapOf("name" to "f_pw", "type" to "password", "label" to "Password"),
        )
        val fields = listOf(
            identityField(kind = IdentityFieldKind.EMAIL),
            identityField(kind = IdentityFieldKind.PHONE),
            identityField(kind = IdentityFieldKind.USERNAME),
        )

        val plan = planner.plan(
            offer = offerFor(IdentityFieldKind.EMAIL),
            focusedNode = email,
            formNodes = listOf(email, phone, username, password),
            orderedIdentityFields = fields,
            blockedSecondaryAutofillIds = setOf(passId),
            loginUsernameAutofillIds = setOf(emailId, phoneId, userId),
        )!!
        assertEquals(IdentityFillClass.CONTACT, plan.fillClass)
        assertEquals(listOf(IdentityFieldKind.EMAIL, IdentityFieldKind.PHONE), plan.boundKinds)
        assertEquals(listOf(emailId, phoneId), plan.bindings.map { it.autofillId })
    }
}
