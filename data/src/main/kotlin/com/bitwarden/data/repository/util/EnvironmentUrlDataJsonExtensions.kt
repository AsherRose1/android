package com.bitwarden.data.repository.util

import com.bitwarden.data.datasource.disk.model.EnvironmentUrlDataJson
import com.bitwarden.data.repository.model.Environment

/**
 * Converts a raw [EnvironmentUrlDataJson] to an externally-consumable [Environment].
 */
fun EnvironmentUrlDataJson.toEnvironmentUrls(): Environment =
    when {
        this == EnvironmentUrlDataJson.DEFAULT_US ||
            this == EnvironmentUrlDataJson.DEFAULT_LEGACY_US -> Environment.Prod.Us

        this == EnvironmentUrlDataJson.DEFAULT_EU ||
            this == EnvironmentUrlDataJson.DEFAULT_LEGACY_EU -> Environment.Prod.Eu

        this == EnvironmentUrlDataJson.DEFAULT_FED_RAMP -> Environment.Prod.FedRamp
        this.isDefaultVaultwarden() -> Environment.Prod.Vaultwarden
        else -> Environment.SelfHosted(environmentUrlData = this)
    }

private fun EnvironmentUrlDataJson.isDefaultVaultwarden(): Boolean {
    val normalizedBase = base.trim().trimEnd('/')
    val isKnownHost = normalizedBase.equals(
        other = EnvironmentUrlDataJson.DEFAULT_VAULTWARDEN.base,
        ignoreCase = true,
    ) || normalizedBase.equals(
        other = LEGACY_VAULTWARDEN_BASE_URL,
        ignoreCase = true,
    )
    return isKnownHost &&
        keyUri.isNullOrBlank() &&
        api.isNullOrBlank() &&
        identity.isNullOrBlank() &&
        icon.isNullOrBlank() &&
        notifications.isNullOrBlank() &&
        webVault.isNullOrBlank() &&
        events.isNullOrBlank()
}

private const val LEGACY_VAULTWARDEN_BASE_URL = "https://vaultwarden.com"

/**
 * Converts a nullable [EnvironmentUrlDataJson] to an [Environment], where `null` values default to
 * the US environment.
 */
fun EnvironmentUrlDataJson?.toEnvironmentUrlsOrDefault(): Environment =
    this?.toEnvironmentUrls() ?: Environment.Prod.Us
