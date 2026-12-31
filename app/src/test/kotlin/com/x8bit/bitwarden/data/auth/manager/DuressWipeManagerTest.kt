package com.x8bit.bitwarden.data.auth.manager

import com.x8bit.bitwarden.data.platform.repository.EnvironmentRepository
import com.bitwarden.data.repository.model.Environment
import com.x8bit.bitwarden.data.auth.datasource.disk.AuthDiskSource
import com.x8bit.bitwarden.data.auth.datasource.disk.model.AccountJson
import com.x8bit.bitwarden.data.auth.datasource.disk.model.UserStateJson
import com.x8bit.bitwarden.data.auth.repository.model.LogoutReason
import com.x8bit.bitwarden.data.vault.manager.VaultLockManager
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.jupiter.api.Test

class DuressWipeManagerTest {

    private val authDiskSource: AuthDiskSource = mockk {
        every { rememberedEmailAddress = any() } just runs
    }
    private val userLogoutManager: UserLogoutManager = mockk {
        every { logout(userId = any(), reason = any()) } just runs
    }
    private val vaultLockManager: VaultLockManager = mockk {
        every { lockVault(userId = any(), isUserInitiated = any()) } just runs
    }
    private val environmentRepository: EnvironmentRepository = mockk {
        every { environment = any() } just runs
    }

    private val manager = DuressWipeManagerImpl(
        authDiskSource = authDiskSource,
        userLogoutManager = userLogoutManager,
        vaultLockManager = vaultLockManager,
        environmentRepository = environmentRepository,
    )

    @Test
    fun `handleDuress with a single account should clear traces and log out with Duress reason`() {
        every { authDiskSource.userState } returns UserStateJson(
            activeUserId = "user-1",
            accounts = mapOf("user-1" to mockk<AccountJson>()),
        )

        manager.handleDuress(triggeringUserId = "user-1")

        verifyOrder {
            authDiskSource.rememberedEmailAddress = null
            environmentRepository.environment = Environment.Prod.Us
            userLogoutManager.logout(userId = "user-1", reason = LogoutReason.Duress)
        }
        verify(exactly = 0) {
            vaultLockManager.lockVault(userId = any(), isUserInitiated = any())
        }
    }

    @Test
    fun `handleDuress with multiple accounts should lock remaining accounts and wipe only the triggering account`() {
        every { authDiskSource.userState } returns UserStateJson(
            activeUserId = "user-1",
            accounts = mapOf(
                "user-1" to mockk<AccountJson>(),
                "user-2" to mockk<AccountJson>(),
            ),
        )

        manager.handleDuress(triggeringUserId = "user-1")

        verifyOrder {
            authDiskSource.rememberedEmailAddress = null
            environmentRepository.environment = Environment.Prod.Us
            vaultLockManager.lockVault(userId = "user-2", isUserInitiated = true)
            userLogoutManager.logout(userId = "user-1", reason = LogoutReason.Duress)
        }
        verify(exactly = 0) {
            userLogoutManager.logout(userId = "user-2", reason = any())
        }
    }

    @Test
    fun `handleDuress with no user state should do nothing`() {
        every { authDiskSource.userState } returns null

        manager.handleDuress(triggeringUserId = "user-1")

        verify(exactly = 0) {
            authDiskSource.rememberedEmailAddress = any()
            environmentRepository.environment = any()
            vaultLockManager.lockVault(userId = any(), isUserInitiated = any())
            userLogoutManager.logout(userId = any(), reason = any())
        }
    }
}
