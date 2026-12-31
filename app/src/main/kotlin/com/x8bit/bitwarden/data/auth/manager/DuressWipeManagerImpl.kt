package com.x8bit.bitwarden.data.auth.manager

import com.x8bit.bitwarden.data.platform.repository.EnvironmentRepository
import com.bitwarden.data.repository.model.Environment
import com.x8bit.bitwarden.data.auth.datasource.disk.AuthDiskSource
import com.x8bit.bitwarden.data.auth.repository.model.LogoutReason
import com.x8bit.bitwarden.data.vault.manager.VaultLockManager

/**
 * Default implementation of [DuressWipeManager].
 *
 * Wipes ONLY [triggeringUserId] (never other accounts on the device), while locking all remaining
 * accounts beforehand so switching away from the wiped account never exposes an unlocked vault.
 * Pre-auth traces (remembered email and active login environment) are cleared before logout so the
 * landing screen does not reveal account or server details.
 */
internal class DuressWipeManagerImpl(
    private val authDiskSource: AuthDiskSource,
    private val userLogoutManager: UserLogoutManager,
    private val vaultLockManager: VaultLockManager,
    private val environmentRepository: EnvironmentRepository,
) : DuressWipeManager {

    override fun handleDuress(triggeringUserId: String) {
        val accountIds = authDiskSource.userState?.accounts?.keys?.toList().orEmpty()
        if (triggeringUserId !in accountIds) return

        // Clear pre-auth traces before any logout so LandingScreen sees clean defaults.
        authDiskSource.rememberedEmailAddress = null
        environmentRepository.environment = Environment.Prod.Us

        // Lock every other account before logging out the triggering account so switching never
        // lands on an already-unlocked vault.
        accountIds
            .filter { it != triggeringUserId }
            .forEach { otherUserId ->
                vaultLockManager.lockVault(userId = otherUserId, isUserInitiated = true)
            }

        // Wipe only the account being unlocked.
        userLogoutManager.logout(
            userId = triggeringUserId,
            reason = LogoutReason.Duress,
        )
    }
}
