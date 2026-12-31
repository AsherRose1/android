package com.x8bit.bitwarden.data.auth.manager

import kotlinx.coroutines.flow.Flow

/**
 * Manages the optional per-user Duress PIN verifier for the Steward Secure PIN unlock pad.
 *
 * The duress PIN is never stored in plaintext. It is salted and stretched with PBKDF2-HMAC-SHA256
 * and persisted inside encrypted storage, then verified using constant-time comparison.
 */
interface DuressPinManager {

    /**
     * Returns `true` if a duress PIN verifier is currently configured for [userId].
     */
    fun isDuressPinEnabled(userId: String): Boolean

    /**
     * Emits whether a duress PIN verifier is currently configured for [userId].
     */
    fun isDuressPinEnabledFlow(userId: String): Flow<Boolean>

    /**
     * Hashes [pin] with a fresh random salt and persists the verifier for [userId].
     */
    suspend fun storeDuressPin(userId: String, pin: String)

    /**
     * Verifies [pin] against the stored duress PIN verifier for [userId] using constant-time
     * comparison. Returns `false` if no duress PIN is configured, the stored verifier is
     * malformed, or [pin] does not match.
     */
    suspend fun verifyDuressPin(userId: String, pin: String): Boolean

    /**
     * Removes any stored duress PIN verifier for [userId].
     */
    fun clearDuressPin(userId: String)
}
