package com.x8bit.bitwarden.ui.platform.feature.settings.autofill.excluded

import androidx.navigation3.runtime.EntryProviderScope
import com.bitwarden.ui.platform.navigation.NavigationController
import com.bitwarden.ui.platform.navigation.util.pushEntry
import com.x8bit.bitwarden.ui.platform.feature.settings.SettingsGraph

/**
 * Add the excluded autofill items screen to the navigation entries.
 */
fun EntryProviderScope<SettingsGraph>.excludedAutofillDestination(
    onNavigateBack: () -> Unit,
) {
    pushEntry<SettingsGraph.ExcludedAutofillRoute> {
        ExcludedAutofillScreen(
            onNavigateBack = onNavigateBack,
        )
    }
}

/**
 * Navigate to the excluded autofill items screen.
 */
fun NavigationController<SettingsGraph>.navigateToExcludedAutofill() {
    this.navigate(route = SettingsGraph.ExcludedAutofillRoute)
}
