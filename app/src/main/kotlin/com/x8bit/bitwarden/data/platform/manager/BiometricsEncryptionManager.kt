package com.x8bit.bitwarden.data.platform.manager

import javax.crypto.Cipher

/**
 * Responsible for managing Android keystore encryption and decryption.
 */
interface BiometricsEncryptionManager {
    /**
     * Creates a [Cipher] built from a keystore.
     */
    fun createCipherOrNull(
        userId: String,
    ): Cipher?

    /**
     * Clears the data associated with the users biometrics.
     */
    fun clearBiometrics(userId: String)

    /**
     * Gets the [Cipher] built from a keystore, or creates one if it doesn't already exist.
     */
    fun getOrCreateCipher(
        userId: String,
    ): Cipher?

    /**
     * Checks to verify that the biometrics integrity is still valid. This returns `true` if the
     * biometrics data has not changed since the app setup biometrics; `false` will be returned if
     * it has changed.
     */
    fun isBiometricIntegrityValid(
        userId: String,
    ): Boolean

    /**
     * Returns a boolean indicating whether the system reflects biometric availability.
     */
    fun isAccountBiometricIntegrityValid(userId: String): Boolean

    /**
     * Generates a fresh Android Keystore AES key bound to `AUTH_DEVICE_CREDENTIAL` (API 30+,
     * per-use timeout 0) and returns a [Cipher] initialized in [Cipher.ENCRYPT_MODE], or `null`
     * if unsupported or key generation fails. Does not clobber any existing biometric key.
     */
    fun createDeviceCredentialCipherOrNull(
        userId: String,
    ): Cipher?

    /**
     * Retrieves the existing `AUTH_DEVICE_CREDENTIAL`-bound Keystore key and returns a [Cipher]
     * initialized in [Cipher.DECRYPT_MODE] with the stored IV, or `null` (failing closed and
     * clearing invalid unlock state) if the key or IV is missing or invalidated.
     */
    fun getDeviceCredentialCipherOrNull(
        userId: String,
    ): Cipher?

    /**
     * Returns `true` if the given [userId] has system device-credential (PIN/pattern/password)
     * unlock enabled.
     */
    fun isUnlockWithDeviceCredentialEnabled(userId: String): Boolean
}
