package com.x8bit.bitwarden.data.platform.manager

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import com.bitwarden.annotation.OmitFromCoverage
import com.bitwarden.core.util.isBuildVersionAtLeast
import com.x8bit.bitwarden.BuildConfig
import com.x8bit.bitwarden.data.auth.datasource.disk.AuthDiskSource
import com.x8bit.bitwarden.data.platform.datasource.disk.SettingsDiskSource
import timber.log.Timber
import java.security.InvalidAlgorithmParameterException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.NoSuchAlgorithmException
import java.security.NoSuchProviderException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.NoSuchPaddingException
import javax.crypto.SecretKey
import javax.crypto.spec.IvParameterSpec

/**
 * Default implementation of [BiometricsEncryptionManager] for managing Android keystore encryption
 * and decryption.
 */
@Suppress("TooManyFunctions")
@OmitFromCoverage
class BiometricsEncryptionManagerImpl(
    private val authDiskSource: AuthDiskSource,
    private val settingsDiskSource: SettingsDiskSource,
) : BiometricsEncryptionManager {
    private val keystore = KeyStore
        .getInstance(ENCRYPTION_KEYSTORE_NAME)
        .also { it.load(null) }

    override fun createCipherOrNull(userId: String): Cipher? {
        val secretKey: SecretKey = generateKeyOrNull(userId = userId)
            ?: run {
                // Only clear stored unlock state if device-credential unlock is not active,
                // so a failed biometric migration never wipes working system-PIN unlock.
                if (!isUnlockWithDeviceCredentialEnabled(userId = userId)) {
                    destroyBiometrics(userId = userId)
                }
                return null
            }
        val cipher = try {
            Cipher.getInstance(CIPHER_TRANSFORMATION)
        } catch (nsae: NoSuchAlgorithmException) {
            Timber.w(nsae, "createCipherOrNull failed to get cipher instance")
            return null
        } catch (nspe: NoSuchPaddingException) {
            Timber.w(nspe, "createCipherOrNull failed to get cipher instance")
            return null
        }
        return try {
            // Always initialize in ENCRYPT_MODE during enrollment so any stale IV
            // (for example, from active system-PIN unlock) is ignored.
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            // Instantiate integrity values.
            createIntegrityValues(userId = userId)
            cipher
        } catch (kpie: KeyPermanentlyInvalidatedException) {
            Timber.w(kpie, "createCipherOrNull key invalidated during init")
            null
        } catch (ike: InvalidKeyException) {
            Timber.w(ike, "createCipherOrNull failed to initialize cipher")
            null
        }
    }

    override fun clearBiometrics(userId: String) {
        settingsDiskSource.systemBiometricIntegritySource?.let { systemBioIntegrityState ->
            settingsDiskSource.storeAccountBiometricIntegrityValidity(
                userId = userId,
                systemBioIntegrityState = systemBioIntegrityState,
                value = null,
            )
        }
        settingsDiskSource.storeUnlockWithDeviceCredentialEnabled(
            userId = userId,
            isEnabled = null,
        )
        authDiskSource.storeUserBiometricUnlockKey(userId = userId, biometricsKey = null)
        authDiskSource.storeUserBiometricInitVector(userId = userId, iv = null)
        deleteKeystoreEntryQuietly(alias = encryptionKeyName(userId = userId))
        deleteKeystoreEntryQuietly(alias = deviceCredentialKeyName(userId = userId))
    }

    override fun getOrCreateCipher(userId: String): Cipher? {
        // Keep BIOMETRIC_STRONG-only callers (including Credential Manager) isolated from
        // AUTH_DEVICE_CREDENTIAL keys.
        if (isUnlockWithDeviceCredentialEnabled(userId = userId)) {
            return null
        }
        // Attempt to get the user scoped key. If that fails, we check to see if a legacy key
        // is available. If neither succeeds, then we need to generate a new one.
        val secretKey: SecretKey = getSecretKeyOrNull(userId = userId)
            ?: getSecretKeyOrNull(userId = null)
            ?: generateKeyOrNull(userId = userId)
            ?: run {
                // user removed all biometrics from the device
                destroyBiometrics(userId = userId)
                return null
            }

        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        val isCipherInitialized = cipher.initializeCipher(userId = userId, secretKey = secretKey)
        return cipher?.takeIf { isCipherInitialized }
    }

    override fun isBiometricIntegrityValid(userId: String): Boolean =
        isSystemBiometricIntegrityValid(userId) && isAccountBiometricIntegrityValid(userId)

    override fun isAccountBiometricIntegrityValid(userId: String): Boolean {
        val systemBioIntegrityState = settingsDiskSource
            .systemBiometricIntegritySource
            ?: return false
        return settingsDiskSource
            .getAccountBiometricIntegrityValidity(
                userId = userId,
                systemBioIntegrityState = systemBioIntegrityState,
            )
            ?: false
    }

    override fun createDeviceCredentialCipherOrNull(userId: String): Cipher? {
        if (!isBuildVersionAtLeast(version = Build.VERSION_CODES.R)) {
            return null
        }
        val secretKey: SecretKey = generateDeviceCredentialKeyOrNull(userId = userId)
            ?: return null
        val cipher = try {
            Cipher.getInstance(CIPHER_TRANSFORMATION)
        } catch (nsae: NoSuchAlgorithmException) {
            Timber.w(nsae, "createDeviceCredentialCipherOrNull failed to get cipher instance")
            return null
        } catch (nspe: NoSuchPaddingException) {
            Timber.w(nspe, "createDeviceCredentialCipherOrNull failed to get cipher instance")
            return null
        }
        return try {
            // Always initialize in ENCRYPT_MODE during enrollment so any stale IV is ignored.
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            cipher
        } catch (e: KeyPermanentlyInvalidatedException) {
            Timber.w(e, "createDeviceCredentialCipherOrNull key invalidated during init")
            null
        } catch (e: InvalidKeyException) {
            Timber.w(e, "createDeviceCredentialCipherOrNull failed to initialize cipher")
            null
        }
    }

    override fun getDeviceCredentialCipherOrNull(userId: String): Cipher? {
        if (!isBuildVersionAtLeast(version = Build.VERSION_CODES.R)) {
            return null
        }
        val secretKey: SecretKey = getSecretKeyByAliasOrNull(
            alias = deviceCredentialKeyName(userId = userId),
        ) ?: run {
            destroyBiometrics(userId = userId)
            return null
        }
        val iv = authDiskSource.getUserBiometricInitVector(userId = userId) ?: run {
            destroyBiometrics(userId = userId)
            return null
        }
        val cipher = try {
            Cipher.getInstance(CIPHER_TRANSFORMATION)
        } catch (nsae: NoSuchAlgorithmException) {
            Timber.w(nsae, "getDeviceCredentialCipherOrNull failed to get cipher instance")
            return null
        } catch (nspe: NoSuchPaddingException) {
            Timber.w(nspe, "getDeviceCredentialCipherOrNull failed to get cipher instance")
            return null
        }
        return try {
            cipher.init(Cipher.DECRYPT_MODE, secretKey, IvParameterSpec(iv))
            cipher
        } catch (kpie: KeyPermanentlyInvalidatedException) {
            Timber.w(kpie, "getDeviceCredentialCipherOrNull key permanently invalidated")
            destroyBiometrics(userId = userId)
            null
        } catch (uke: UnrecoverableKeyException) {
            Timber.w(uke, "getDeviceCredentialCipherOrNull key unrecoverable")
            destroyBiometrics(userId = userId)
            null
        } catch (ike: InvalidKeyException) {
            Timber.w(ike, "getDeviceCredentialCipherOrNull invalid key")
            destroyBiometrics(userId = userId)
            null
        } catch (iape: InvalidAlgorithmParameterException) {
            Timber.w(iape, "getDeviceCredentialCipherOrNull invalid IV parameter")
            destroyBiometrics(userId = userId)
            null
        }
    }

    override fun isUnlockWithDeviceCredentialEnabled(userId: String): Boolean =
        settingsDiskSource.getUnlockWithDeviceCredentialEnabled(userId = userId) == true

    private fun getKeyGenParameterSpec(userId: String): KeyGenParameterSpec =
        KeyGenParameterSpec
            .Builder(
                encryptionKeyName(userId = userId),
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
            .setBlockModes(KeyProperties.BLOCK_MODE_CBC)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_PKCS7)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .build()

    @RequiresApi(Build.VERSION_CODES.R)
    private fun getDeviceCredentialKeyGenParameterSpec(userId: String): KeyGenParameterSpec =
        KeyGenParameterSpec
            .Builder(
                deviceCredentialKeyName(userId = userId),
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
            .setBlockModes(KeyProperties.BLOCK_MODE_CBC)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_PKCS7)
            .setUserAuthenticationRequired(true)
            // Timeout 0 requires fresh per-operation device-credential authentication via
            // BiometricPrompt.CryptoObject on every encrypt/decrypt.
            .setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_DEVICE_CREDENTIAL,
            )
            .build()

    private fun encryptionKeyName(userId: String?): String =
        "${BuildConfig.APPLICATION_ID}.biometric_integrity${userId?.let { ".$it" }.orEmpty()}"

    private fun deviceCredentialKeyName(userId: String): String =
        "${BuildConfig.APPLICATION_ID}.device_credential_integrity.$userId"

    @RequiresApi(Build.VERSION_CODES.R)
    private fun generateDeviceCredentialKeyOrNull(userId: String): SecretKey? {
        val keyGen = try {
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ENCRYPTION_KEYSTORE_NAME)
        } catch (nsae: NoSuchAlgorithmException) {
            Timber.w(nsae, "generateDeviceCredentialKeyOrNull failed to get key generator instance")
            return null
        } catch (nspe: NoSuchProviderException) {
            Timber.w(nspe, "generateDeviceCredentialKeyOrNull failed to get key generator instance")
            return null
        } catch (iae: IllegalArgumentException) {
            Timber.w(iae, "generateDeviceCredentialKeyOrNull failed to get key generator instance")
            return null
        }

        return try {
            keyGen.init(getDeviceCredentialKeyGenParameterSpec(userId = userId))
            keyGen.generateKey()
        } catch (iape: InvalidAlgorithmParameterException) {
            Timber.w(iape, "generateDeviceCredentialKeyOrNull failed to initialize and generate key")
            null
        } catch (pe: ProviderException) {
            Timber.w(pe, "generateDeviceCredentialKeyOrNull failed to initialize and generate key")
            null
        }
    }

    /**
     * Generates a [SecretKey] from which the [Cipher] will be generated, or `null` if a key cannot
     * be generated.
     */
    private fun generateKeyOrNull(userId: String): SecretKey? {
        val keyGen = try {
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ENCRYPTION_KEYSTORE_NAME)
        } catch (nsae: NoSuchAlgorithmException) {
            Timber.w(nsae, "generateKeyOrNull failed to get key generator instance")
            return null
        } catch (nspe: NoSuchProviderException) {
            Timber.w(nspe, "generateKeyOrNull failed to get key generator instance")
            return null
        } catch (iae: IllegalArgumentException) {
            Timber.w(iae, "generateKeyOrNull failed to get key generator instance")
            return null
        }

        return try {
            keyGen.init(getKeyGenParameterSpec(userId = userId))
            keyGen.generateKey()
        } catch (iape: InvalidAlgorithmParameterException) {
            Timber.w(iape, "generateKeyOrNull failed to initialize and generate key")
            null
        } catch (pe: ProviderException) {
            Timber.w(pe, "generateKeyOrNull failed to initialize and generate key")
            null
        }
    }

    /**
     * Returns the [SecretKey] stored in the keystore, or null if there isn't one.
     */
    private fun getSecretKeyOrNull(userId: String?): SecretKey? =
        getSecretKeyByAliasOrNull(alias = encryptionKeyName(userId = userId))

    private fun getSecretKeyByAliasOrNull(alias: String): SecretKey? =
        try {
            keystore
                .getKey(alias, null)
                ?.let { it as SecretKey }
        } catch (kse: KeyStoreException) {
            // keystore was not loaded
            Timber.w(kse, "getSecretKeyByAliasOrNull failed to retrieve secret key")
            null
        } catch (nsae: NoSuchAlgorithmException) {
            // keystore algorithm cannot be found
            Timber.w(nsae, "getSecretKeyByAliasOrNull failed to retrieve secret key")
            null
        } catch (uke: UnrecoverableKeyException) {
            // key could not be recovered
            Timber.w(uke, "getSecretKeyByAliasOrNull failed to retrieve secret key")
            null
        }

    private fun deleteKeystoreEntryQuietly(alias: String) {
        try {
            keystore.deleteEntry(alias)
        } catch (kse: KeyStoreException) {
            // The stored key data is already gone, so a leftover keystore entry is harmless. It is
            // replaced the next time a key is generated.
            Timber.w(kse, "clearBiometrics failed to delete the keystore entry")
        }
    }

    /**
     * Initialize a [Cipher] and return a boolean indicating whether it is valid.
     */
    private fun Cipher.initializeCipher(
        userId: String,
        secretKey: SecretKey,
    ): Boolean =
        try {
            authDiskSource
                .getUserBiometricInitVector(userId = userId)
                ?.let { init(Cipher.DECRYPT_MODE, secretKey, IvParameterSpec(it)) }
                ?: init(Cipher.ENCRYPT_MODE, secretKey)
            true
        } catch (kpie: KeyPermanentlyInvalidatedException) {
            // Biometric has changed
            Timber.w(kpie, "initializeCipher failed to initialize cipher")
            destroyBiometrics(userId = userId)
            false
        } catch (uke: UnrecoverableKeyException) {
            // Biometric was disabled and re-enabled
            Timber.w(uke, "initializeCipher failed to initialize cipher")
            destroyBiometrics(userId = userId)
            false
        } catch (ike: InvalidKeyException) {
            // User has no key
            Timber.w(ike, "initializeCipher failed to initialize cipher")
            destroyBiometrics(userId = userId)
            true
        }

    /**
     * Validates the keystore key and decrypts it, if decryption is successful `true` is returned,
     * `false` otherwise.
     */
    private fun isSystemBiometricIntegrityValid(userId: String): Boolean {
        if (isUnlockWithDeviceCredentialEnabled(userId = userId)) {
            return getDeviceCredentialCipherOrNull(userId = userId) != null
        }
        // Attempt to get the user scoped key. If that fails, we check to see if a legacy key
        // is available.
        val cipher = getOrCreateCipher(userId = userId)
        val secretKey = getSecretKeyOrNull(userId = userId) ?: getSecretKeyOrNull(userId = null)
        return if (cipher != null && secretKey != null) {
            cipher.initializeCipher(userId = userId, secretKey = secretKey)
        } else {
            false
        }
    }

    /**
     * Creates the initial values to be used for biometrics, including the key from which the
     * master [Cipher] will be generated.
     */
    private fun createIntegrityValues(userId: String) {
        val systemBiometricIntegritySource = settingsDiskSource
            .systemBiometricIntegritySource
            ?: UUID.randomUUID().toString()
        settingsDiskSource.systemBiometricIntegritySource = systemBiometricIntegritySource
        settingsDiskSource.storeAccountBiometricIntegrityValidity(
            userId = userId,
            systemBioIntegrityState = systemBiometricIntegritySource,
            value = true,
        )
    }

    private fun destroyBiometrics(userId: String) {
        clearBiometrics(userId = userId)
        settingsDiskSource.systemBiometricIntegritySource = null
    }
}

private const val ENCRYPTION_KEYSTORE_NAME: String = "AndroidKeyStore"
private const val CIPHER_TRANSFORMATION =
    KeyProperties.KEY_ALGORITHM_AES + "/" +
        KeyProperties.BLOCK_MODE_CBC + "/" +
        KeyProperties.ENCRYPTION_PADDING_PKCS7
