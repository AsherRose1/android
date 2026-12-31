package com.x8bit.bitwarden.data.auth.manager

import app.cash.turbine.test
import com.bitwarden.core.data.manager.dispatcher.FakeDispatcherManager
import com.x8bit.bitwarden.data.auth.datasource.disk.util.FakeAuthDiskSource
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DuressPinManagerTest {

    private val fakeAuthDiskSource = FakeAuthDiskSource()
    private val dispatcherManager = FakeDispatcherManager()
    private val duressPinManager = DuressPinManagerImpl(
        authDiskSource = fakeAuthDiskSource,
        dispatcherManager = dispatcherManager,
    )

    @Test
    fun `storeDuressPin hashes with PBKDF2-SHA256 random salt and verifies matching PIN`() =
        runTest {
            assertFalse(duressPinManager.isDuressPinEnabled(USER_ID))

            duressPinManager.storeDuressPin(userId = USER_ID, pin = "9876")

            assertTrue(duressPinManager.isDuressPinEnabled(USER_ID))
            val stored = fakeAuthDiskSource.getDuressPinHash(USER_ID)
            assertNotNull(stored)
            assertTrue(stored!!.startsWith("v1\$120000\$"))
            assertFalse(stored.contains("9876"))

            assertTrue(duressPinManager.verifyDuressPin(userId = USER_ID, pin = "9876"))
            assertFalse(duressPinManager.verifyDuressPin(userId = USER_ID, pin = "1234"))
            assertFalse(duressPinManager.verifyDuressPin(userId = USER_ID, pin = "98760"))
            assertFalse(duressPinManager.verifyDuressPin(userId = USER_ID, pin = ""))
        }

    @Test
    fun `storing the same duress PIN twice produces distinct salted verifiers`() = runTest {
        duressPinManager.storeDuressPin(userId = USER_ID, pin = "5555")
        val first = fakeAuthDiskSource.getDuressPinHash(USER_ID)

        duressPinManager.storeDuressPin(userId = USER_ID, pin = "5555")
        val second = fakeAuthDiskSource.getDuressPinHash(USER_ID)

        assertNotNull(first)
        assertNotNull(second)
        assertNotEquals(first, second)
        assertTrue(duressPinManager.verifyDuressPin(userId = USER_ID, pin = "5555"))
    }

    @Test
    fun `clearDuressPin removes stored verifier and updates flow`() = runTest {
        duressPinManager.isDuressPinEnabledFlow(USER_ID).test {
            assertFalse(awaitItem())

            duressPinManager.storeDuressPin(userId = USER_ID, pin = "4321")
            assertTrue(awaitItem())

            duressPinManager.clearDuressPin(USER_ID)
            assertFalse(awaitItem())
            assertNull(fakeAuthDiskSource.getDuressPinHash(USER_ID))
            assertFalse(duressPinManager.verifyDuressPin(userId = USER_ID, pin = "4321"))
        }
    }

    @Test
    fun `verifyDuressPin fails closed for malformed or tampered stored verifiers`() = runTest {
        val malformedVerifiers = listOf(
            "",
            "9876",
            "v2\$120000\$AAAAAAAAAAAAAAAAAAAAAA==\$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "v1\$1000\$AAAAAAAAAAAAAAAAAAAAAA==\$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "v1\$notanint\$AAAAAAAAAAAAAAAAAAAAAA==\$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "v1\$120000\$not-valid-base64!!!\$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "v1\$120000\$AAAA\$AAAA",
        )
        malformedVerifiers.forEach { bad ->
            fakeAuthDiskSource.storeDuressPinHash(userId = USER_ID, duressPinHash = bad)
            assertFalse(
                duressPinManager.verifyDuressPin(userId = USER_ID, pin = "9876"),
                "Expected malformed verifier to fail closed: $bad",
            )
        }
    }

    @Test
    fun `duress PIN verifiers are isolated per userId`() = runTest {
        duressPinManager.storeDuressPin(userId = USER_ID, pin = "2468")

        assertTrue(duressPinManager.verifyDuressPin(userId = USER_ID, pin = "2468"))
        assertFalse(duressPinManager.verifyDuressPin(userId = OTHER_USER_ID, pin = "2468"))
        assertEquals(false, duressPinManager.isDuressPinEnabled(OTHER_USER_ID))
    }
}

private const val USER_ID = "user-1"
private const val OTHER_USER_ID = "user-2"
