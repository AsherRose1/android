package com.x8bit.bitwarden.data.autofill.customfield

import android.app.Activity
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.view.autofill.AutofillManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.bitwarden.ui.platform.resource.BitwardenString
import com.x8bit.bitwarden.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Non-exported, translucent, `FLAG_SECURE` trampoline + manual picker Activity for Phase 2
 * custom fields (`Text`, `Linked`) and non-sensitive Identity fields.
 *
 * - For auto-offered datasets (`AUTO_MATCHED_FIELD`), runs headlessly and returns
 *   [AutofillManager.EXTRA_AUTHENTICATION_RESULT] without rendering UI.
 * - For manual requests (`MANUAL_PICKER`), renders a compact, keyboard/D-pad-friendly modal sheet
 *   showing ONLY field names and type labels (never raw field values or passwords).
 */
@AndroidEntryPoint
class CustomFieldPickerActivity : ComponentActivity() {

    @Inject
    lateinit var fillHandler: CustomFieldFillHandler

    @Inject
    lateinit var liveStructureUriExtractor: LiveStructureUriExtractor

    private var pendingToken: String? = null
    private var liveUri: String? = null
    private var isBrowserPackageFallback: Boolean = false
    private var awaitingUnlock: Boolean = false
    private var isSubmitting: Boolean = false

    private val unlockLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        awaitingUnlock = false
        if (result.resultCode != Activity.RESULT_OK) {
            finishCanceled()
            return@registerForActivityResult
        }
        resolveAndPresent()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Prevent recents thumbnails, screenshots, and obscured-touch tapjacking.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.decorView.filterTouchesWhenObscured = true
        awaitingUnlock = savedInstanceState?.getBoolean(KEY_AWAITING_UNLOCK, false) ?: false

        pendingToken = intent?.getStringExtra(CustomFieldPendingIntentContract.EXTRA_PENDING_TOKEN)
        val assistStructure = extractAssistStructure(intent)
        liveUri = assistStructure?.let { liveStructureUriExtractor.extractLiveUri(this, it) }
        isBrowserPackageFallback = liveUri?.let(liveStructureUriExtractor::isBrowserPackageFallbackUri) ?: false

        if (pendingToken.isNullOrBlank() || liveUri.isNullOrBlank()) {
            finishRejected()
            return
        }
        // B9: avoid relaunching MainActivity unlock flow on flip/rotate while waiting for result.
        if (!awaitingUnlock) {
            resolveAndPresent()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_AWAITING_UNLOCK, awaitingUnlock)
    }

    override fun onStop() {
        super.onStop()
        // S9: tear down visible item names if the user backgrounds/locks the device.
        if (!awaitingUnlock && !isChangingConfigurations && !isFinishing) {
            finishCanceled()
        }
    }

    private fun resolveAndPresent() {
        lifecycleScope.launch {
            when (
                val outcome = fillHandler.resolveInitial(
                    token = pendingToken,
                    liveUri = liveUri,
                    isBrowserPackageFallback = isBrowserPackageFallback,
                )
            ) {
                is CustomFieldFillOutcome.FillReady -> finishWithDataset(outcome)
                is CustomFieldFillOutcome.NeedsUnlock -> {
                    awaitingUnlock = true
                    val unlockIntent = Intent(
                        this@CustomFieldPickerActivity,
                        MainActivity::class.java,
                    ).apply {
                        putExtra(EXTRA_CUSTOM_FIELD_UNLOCK_RETURN, true)
                    }
                    unlockLauncher.launch(unlockIntent)
                }

                is CustomFieldFillOutcome.ShowPicker -> {
                    val hostLabel = liveUri?.let(liveStructureUriExtractor::formatHostLabel).orEmpty()
                    renderPickerSheet(
                        hostLabel = hostLabel,
                        isBrowserFallback = isBrowserPackageFallback,
                        loginGroups = outcome.loginGroups,
                        identityGroups = outcome.identityGroups,
                    )
                }

                CustomFieldFillOutcome.Rejected -> finishRejected()
            }
        }
    }

    private fun onFieldSelected(key: FillFieldKey) {
        if (isSubmitting) return
        isSubmitting = true
        lifecycleScope.launch {
            when (
                val outcome = fillHandler.resolveManualSelection(
                    token = pendingToken,
                    liveUri = liveUri,
                    selectedKey = key,
                    isBrowserPackageFallback = isBrowserPackageFallback,
                )
            ) {
                is CustomFieldFillOutcome.FillReady -> finishWithDataset(outcome)
                else -> finishRejected()
            }
        }
    }

    private fun renderPickerSheet(
        hostLabel: String,
        isBrowserFallback: Boolean,
        loginGroups: List<VaultFillItemGroup>,
        identityGroups: List<VaultFillItemGroup>,
    ) {
        // S9: strip plaintext field values before handing data to Compose state.
        val uiLoginGroups = loginGroups.map { it.toPickerGroup() }
        val uiIdentityGroups = identityGroups.map { it.toPickerGroup() }
        setContent {
            val colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colorScheme) {
                CustomFieldPickerSheet(
                    hostLabel = hostLabel,
                    isBrowserFallback = isBrowserFallback,
                    loginGroups = uiLoginGroups,
                    identityGroups = uiIdentityGroups,
                    onSelectField = ::onFieldSelected,
                    onDismiss = ::finishCanceled,
                )
            }
        }
    }

    private fun finishWithDataset(outcome: CustomFieldFillOutcome.FillReady) {
        val dataset = fillHandler.buildResultDataset(outcome)
        setResult(
            Activity.RESULT_OK,
            Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset),
        )
        finish()
    }

    private fun finishRejected() {
        Toast.makeText(
            applicationContext,
            getString(BitwardenString.fork_autofill_request_rejected),
            Toast.LENGTH_SHORT,
        ).show()
        finishCanceled()
    }

    private fun finishCanceled() {
        if (!awaitingUnlock) {
            fillHandler.cancel(pendingToken)
        }
        setResult(Activity.RESULT_CANCELED)
        finish()
    }

    @Suppress("DEPRECATION")
    private fun extractAssistStructure(intent: Intent?): AssistStructure? {
        intent ?: return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(
                AutofillManager.EXTRA_ASSIST_STRUCTURE,
                AssistStructure::class.java,
            )
        } else {
            intent.getParcelableExtra(AutofillManager.EXTRA_ASSIST_STRUCTURE)
        }
    }

    companion object {
        const val EXTRA_CUSTOM_FIELD_UNLOCK_RETURN =
            "com.x8bit.bitwarden.autofill.customfield.EXTRA_CUSTOM_FIELD_UNLOCK_RETURN"
        private const val KEY_AWAITING_UNLOCK = "awaiting_unlock"
    }
}

/**
 * Presentation-only picker models carrying NO plaintext field values into Compose state (S9).
 */
private data class PickerFieldItem(
    val key: FillFieldKey,
    val label: String,
    val typeLabel: String,
    val sensitivity: FillFieldSensitivity,
)

private data class PickerItemGroup(
    val cipherId: String,
    val itemName: String,
    val itemSubtitle: String,
    val fields: List<PickerFieldItem>,
)

private fun VaultFillItemGroup.toPickerGroup(): PickerItemGroup = PickerItemGroup(
    cipherId = cipherId,
    itemName = itemName,
    itemSubtitle = itemSubtitle,
    fields = fields.map { field ->
        PickerFieldItem(
            key = field.key,
            label = field.label,
            typeLabel = field.typeLabel,
            sensitivity = field.sensitivity,
        )
    },
)

@Composable
private fun CustomFieldPickerSheet(
    hostLabel: String,
    isBrowserFallback: Boolean,
    loginGroups: List<PickerItemGroup>,
    identityGroups: List<PickerItemGroup>,
    onSelectField: (FillFieldKey) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val normalizedQuery = query.trim().lowercase()

    val filteredLogins = remember(loginGroups, normalizedQuery) {
        filterGroups(loginGroups, normalizedQuery)
    }
    val filteredIdentities = remember(identityGroups, normalizedQuery) {
        filterGroups(identityGroups, normalizedQuery)
    }

    val totalLoginFields = remember(loginGroups) { loginGroups.sumOf { it.fields.size } }
    val expandedState = remember(loginGroups, identityGroups) {
        mutableStateMapOf<String, Boolean>().apply {
            loginGroups.forEach { group ->
                put("L:${group.cipherId}", loginGroups.size == 1 || totalLoginFields <= 8)
            }
            identityGroups.forEachIndexed { idx, group ->
                val autoExpandIdentity = loginGroups.isEmpty() && idx == 0
                put("I:${group.cipherId}", autoExpandIdentity)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val sheetInteractionSource = remember { MutableInteractionSource() }
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .heightIn(max = 420.dp)
                .clickable(
                    interactionSource = sheetInteractionSource,
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(BitwardenString.fork_custom_field_picker_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (hostLabel.isNotBlank()) {
                            Text(
                                text = if (isBrowserFallback) {
                                    stringResource(BitwardenString.fork_custom_field_picker_no_site)
                                } else {
                                    hostLabel
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text(text = stringResource(BitwardenString.fork_custom_field_picker_cancel))
                    }
                }

                val hasAnyGroups = loginGroups.isNotEmpty() || identityGroups.isNotEmpty()
                if (hasAnyGroups) {
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                text = stringResource(BitwardenString.fork_custom_field_picker_search_hint),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (filteredLogins.isEmpty() && filteredIdentities.isEmpty()) {
                    Text(
                        text = stringResource(BitwardenString.fork_custom_field_picker_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        if (filteredLogins.isNotEmpty()) {
                            item(key = "header_logins") {
                                SectionHeader(
                                    text = stringResource(BitwardenString.fork_custom_field_section_logins),
                                )
                            }
                            filteredLogins.forEach { group ->
                                val expandKey = "L:${group.cipherId}"
                                val isExpanded = normalizedQuery.isNotEmpty() ||
                                    (expandedState[expandKey] == true)
                                item(key = "group_$expandKey") {
                                    ItemGroupHeader(
                                        group = group,
                                        expanded = isExpanded,
                                        onToggle = { expandedState[expandKey] = !isExpanded },
                                    )
                                }
                                if (isExpanded) {
                                    items(
                                        items = group.fields,
                                        key = { field -> "field_${expandKey}_${field.key}" },
                                    ) { field ->
                                        FieldEntryRow(
                                            field = field,
                                            onClick = { onSelectField(field.key) },
                                        )
                                    }
                                }
                            }
                        }

                        if (filteredIdentities.isNotEmpty()) {
                            item(key = "header_identities") {
                                SectionHeader(
                                    text = stringResource(BitwardenString.fork_custom_field_section_identities),
                                )
                            }
                            filteredIdentities.forEach { group ->
                                val expandKey = "I:${group.cipherId}"
                                val isExpanded = normalizedQuery.isNotEmpty() ||
                                    (expandedState[expandKey] == true)
                                item(key = "group_$expandKey") {
                                    ItemGroupHeader(
                                        group = group,
                                        expanded = isExpanded,
                                        onToggle = { expandedState[expandKey] = !isExpanded },
                                    )
                                }
                                if (isExpanded) {
                                    items(
                                        items = group.fields,
                                        key = { field -> "field_${expandKey}_${field.key}" },
                                    ) { field ->
                                        FieldEntryRow(
                                            field = field,
                                            onClick = { onSelectField(field.key) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
    )
}

@Composable
private fun ItemGroupHeader(
    group: PickerItemGroup,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = group.itemName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (group.itemSubtitle.isNotBlank()) {
                Text(
                    text = group.itemSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = if (expanded) "▾" else "▸",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
    HorizontalDivider()
}

@Composable
private fun FieldEntryRow(
    field: PickerFieldItem,
    onClick: () -> Unit,
) {
    // Names-only presentation invariant: NEVER display field.value in UI rows.
    val subtitle = when (field.sensitivity) {
        FillFieldSensitivity.LINKED_PASSWORD -> "${field.typeLabel} (••••••••)"
        FillFieldSensitivity.PLAIN_TEXT -> field.typeLabel
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Text(
            text = field.label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}

private fun filterGroups(
    groups: List<PickerItemGroup>,
    normalizedQuery: String,
): List<PickerItemGroup> {
    if (normalizedQuery.isEmpty()) return groups
    return groups.mapNotNull { group ->
        val itemMatches = group.itemName.lowercase().contains(normalizedQuery)
        if (itemMatches) {
            group
        } else {
            val matchingFields = group.fields.filter { field ->
                field.label.lowercase().contains(normalizedQuery) ||
                    field.typeLabel.lowercase().contains(normalizedQuery)
            }
            if (matchingFields.isEmpty()) null else group.copy(fields = matchingFields)
        }
    }
}
