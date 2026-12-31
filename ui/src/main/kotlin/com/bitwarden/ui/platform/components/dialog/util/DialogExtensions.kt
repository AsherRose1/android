package com.bitwarden.ui.platform.components.dialog.util

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.bitwarden.ui.platform.theme.BitwardenTheme

/**
 * Adds a 1 dp stroke border around dialog containers when OLED true-black mode is active,
 * keeping pure-black dialogs visually separated from pure-black backgrounds.
 */
@Composable
fun Modifier.oledDialogBorder(): Modifier = if (
    BitwardenTheme.colorScheme.isDarkTheme &&
    BitwardenTheme.colorScheme.background.primary == Color.Black
) {
    this.border(
        width = 1.dp,
        color = BitwardenTheme.colorScheme.stroke.divider,
        shape = BitwardenTheme.shapes.dialog,
    )
} else {
    this
}
