package com.x8bit.bitwarden.data.auth.manager

/**
 * Handles a duress PIN entry by clearing pre-auth traces, locking any other accounts on the
 * device so the user cannot land in an already-unlocked vault, and logging out only the
 * triggering account with a duress reason.
 */
interface DuressWipeManager {
    /**
     * Executes the duress flow for [triggeringUserId].
     */
    fun handleDuress(triggeringUserId: String)
}
