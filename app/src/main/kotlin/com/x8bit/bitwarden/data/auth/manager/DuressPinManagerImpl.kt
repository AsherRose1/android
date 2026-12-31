package com.x8bit.bitwarden.data.auth.manager

import com.bitwarden.core.data.manager.dispatcher.DispatcherManager
import com.x8bit.bitwarden.data.auth.datasource.disk.AuthDiskSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

private const val FORMAT_VERSION = "v1"
private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
private const val DEFAULT_ITERATIONS = 120_000
private const val MIN_ITERATIONS = 100_000
private const val MAX_ITERATIONS = 1_000_000
private const val SALT_BYTES = 16
private const val KEY_BYTES = 32
private const val KEY_BITS = KEY_BYTES * 8
private const val ENCODED_PARTS_COUNT = 4

/**
 * Default implementation of [DuressPinManager] using PBKDF2-HMAC-SHA256 inside Keystore-backed
 * encrypted preferences, with constant-time verifier comparison via [MessageDigest.isEqual].
 */
internal class DuressPinManagerImpl(
    private val authDiskSource: AuthDiskSource,
    private val dispatcherManager: DispatcherManager,
    private val secureRandom: SecureRandom = SecureRandom(),
    private val iterations: Int = DEFAULT_ITERATIONS,
) : DuressPinManager {

    override fun isDuressPinEnabled(userId: String): Boolean =
        authDiskSource.getDuressPinHash(userId = userId) != null

    override fun isDuressPinEnabledFlow(userId: String): Flow<Boolean> =
        authDiskSource
            .getDuressPinHashFlow(userId = userId)
            .map { it != null }

    override suspend fun storeDuressPin(userId: String, pin: String) {
        require(pin.isNotEmpty()) { "Duress PIN must not be empty." }
        val encoded = withContext(dispatcherManager.default) {
            val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
            val derived = deriveKey(pin = pin, salt = salt, iterations = iterations)
            try {
                val encoder = Base64.getEncoder()
                "$FORMAT_VERSION\$$iterations\$${encoder.encodeToString(salt)}\$" +
                    encoder.encodeToString(derived)
            } finally {
                derived.fill(0)
            }
        }
        authDiskSource.storeDuressPinHash(
            userId = userId,
            duressPinHash = encoded,
        )
    }

    override suspend fun verifyDuressPin(userId: String, pin: String): Boolean {
        if (pin.isEmpty()) return false
        val stored = authDiskSource.getDuressPinHash(userId = userId) ?: return false
        val parsed = parseVerifier(stored) ?: return false
        return withContext(dispatcherManager.default) {
            val candidate = deriveKey(
                pin = pin,
                salt = parsed.salt,
                iterations = parsed.iterations,
            )
            try {
                MessageDigest.isEqual(candidate, parsed.expectedHash)
            } finally {
                candidate.fill(0)
                parsed.expectedHash.fill(0)
            }
        }
    }

    override fun clearDuressPin(userId: String) {
        authDiskSource.storeDuressPinHash(
            userId = userId,
            duressPinHash = null,
        )
    }

    private fun deriveKey(
        pin: String,
        salt: ByteArray,
        iterations: Int,
    ): ByteArray {
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            chars.fill('\u0000')
            spec.clearPassword()
        }
    }

    private fun parseVerifier(encoded: String): ParsedVerifier? {
        val parts = encoded.split('$')
        if (parts.size != ENCODED_PARTS_COUNT) return null
        if (parts[0] != FORMAT_VERSION) return null
        val parsedIterations = parts[1].toIntOrNull() ?: return null
        if (parsedIterations !in MIN_ITERATIONS..MAX_ITERATIONS) return null
        return try {
            val decoder = Base64.getDecoder()
            val salt = decoder.decode(parts[2])
            val expectedHash = decoder.decode(parts[3])
            if (salt.size != SALT_BYTES || expectedHash.size != KEY_BYTES) {
                null
            } else {
                ParsedVerifier(
                    iterations = parsedIterations,
                    salt = salt,
                    expectedHash = expectedHash,
                )
            }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private class ParsedVerifier(
        val iterations: Int,
        val salt: ByteArray,
        val expectedHash: ByteArray,
    )
}
