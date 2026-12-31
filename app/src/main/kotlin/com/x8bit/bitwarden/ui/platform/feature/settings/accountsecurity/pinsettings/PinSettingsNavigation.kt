package com.x8bit.bitwarden.ui.platform.feature.settings.accountsecurity.pinsettings

import androidx.navigation3.runtime.EntryProviderScope
import com.bitwarden.ui.platform.navigation.NavigationController
import com.bitwarden.ui.platform.navigation.util.pushEntry
import com.x8bit.bitwarden.ui.platform.feature.settings.SettingsGraph

/**
 * Add the Secure PIN settings screen to the navigation entries.
 */
fun EntryProviderScope<SettingsGraph>.pinSettingsDestination(
    onNavigateBack: () -> Unit,
) {
    pushEntry<SettingsGraph.PinSettingsRoute> {
        PinSettingsScreen(
            onNavigateBack = onNavigateBack,
        )
    }
}

/**
 * Navigate to the Secure PIN settings screen.
 */
fun NavigationController<SettingsGraph>.navigateToPinSettings() {
    this.navigate(route = SettingsGraph.PinSettingsRoute)
}
