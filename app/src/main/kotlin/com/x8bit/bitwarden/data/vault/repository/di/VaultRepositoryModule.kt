package com.x8bit.bitwarden.data.vault.repository.di

import com.bitwarden.core.data.manager.dispatcher.DispatcherManager
import com.x8bit.bitwarden.data.platform.repository.EnvironmentRepository
import com.x8bit.bitwarden.data.auth.datasource.disk.AuthDiskSource
import com.x8bit.bitwarden.data.auth.manager.DuressPinManager
import com.x8bit.bitwarden.data.auth.manager.DuressWipeManager
import com.x8bit.bitwarden.data.auth.manager.DuressWipeManagerImpl
import com.x8bit.bitwarden.data.auth.manager.UserLogoutManager
import com.x8bit.bitwarden.data.platform.manager.FeatureFlagManager
import com.x8bit.bitwarden.data.platform.manager.keyrotation.KeyRotationManager
import com.x8bit.bitwarden.data.vault.datasource.disk.VaultDiskSource
import com.x8bit.bitwarden.data.vault.datasource.sdk.VaultSdkSource
import com.x8bit.bitwarden.data.vault.manager.CipherManager
import com.x8bit.bitwarden.data.vault.manager.CredentialExchangeImportManager
import com.x8bit.bitwarden.data.vault.manager.FolderManager
import com.x8bit.bitwarden.data.vault.manager.PinProtectedUserKeyManager
import com.x8bit.bitwarden.data.vault.manager.SendManager
import com.x8bit.bitwarden.data.vault.manager.TotpCodeManager
import com.x8bit.bitwarden.data.vault.manager.VaultLockManager
import com.x8bit.bitwarden.data.vault.manager.VaultSyncManager
import com.x8bit.bitwarden.data.vault.repository.VaultRepository
import com.x8bit.bitwarden.data.vault.repository.VaultRepositoryImpl
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Provides repositories in the vault package.
 */
@Module
@InstallIn(SingletonComponent::class)
object VaultRepositoryModule {

    @Provides
    @Singleton
    fun provideDuressWipeManager(
        authDiskSource: AuthDiskSource,
        userLogoutManager: UserLogoutManager,
        vaultLockManager: VaultLockManager,
        environmentRepository: EnvironmentRepository,
    ): DuressWipeManager = DuressWipeManagerImpl(
        authDiskSource = authDiskSource,
        userLogoutManager = userLogoutManager,
        vaultLockManager = vaultLockManager,
        environmentRepository = environmentRepository,
    )

    @Provides
    @Singleton
    fun providesVaultRepository(
        vaultDiskSource: VaultDiskSource,
        vaultSdkSource: VaultSdkSource,
        authDiskSource: AuthDiskSource,
        duressPinManager: DuressPinManager,
        duressWipeManager: DuressWipeManager,
        cipherManager: CipherManager,
        folderManager: FolderManager,
        sendManager: SendManager,
        vaultLockManager: VaultLockManager,
        dispatcherManager: DispatcherManager,
        totpCodeManager: TotpCodeManager,
        vaultSyncManager: VaultSyncManager,
        credentialExchangeImportManager: CredentialExchangeImportManager,
        pinProtectedUserKeyManager: PinProtectedUserKeyManager,
        keyRotationManager: KeyRotationManager,
        featureFlagManager: FeatureFlagManager,
    ): VaultRepository = VaultRepositoryImpl(
        vaultDiskSource = vaultDiskSource,
        vaultSdkSource = vaultSdkSource,
        authDiskSource = authDiskSource,
        duressPinManager = duressPinManager,
        duressWipeManager = duressWipeManager,
        cipherManager = cipherManager,
        folderManager = folderManager,
        sendManager = sendManager,
        vaultLockManager = vaultLockManager,
        dispatcherManager = dispatcherManager,
        totpCodeManager = totpCodeManager,
        vaultSyncManager = vaultSyncManager,
        credentialExchangeImportManager = credentialExchangeImportManager,
        pinProtectedUserKeyManager = pinProtectedUserKeyManager,
        keyRotationManager = keyRotationManager,
        featureFlagManager = featureFlagManager,
    )
}
