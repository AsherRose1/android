package com.x8bit.bitwarden.ui.platform.feature.settings.about

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitwarden.ui.platform.base.util.EventsEffect
import com.bitwarden.ui.platform.base.util.mirrorIfRtl
import com.bitwarden.ui.platform.base.util.standardHorizontalMargin
import com.bitwarden.ui.platform.components.appbar.BitwardenTopAppBar
import com.bitwarden.ui.platform.components.button.model.BitwardenHelpButtonData
import com.bitwarden.ui.platform.components.model.CardStyle
import com.bitwarden.ui.platform.components.row.BitwardenExternalLinkRow
import com.bitwarden.ui.platform.components.row.BitwardenPushRow
import com.bitwarden.ui.platform.components.row.BitwardenTextRow
import com.bitwarden.ui.platform.components.scaffold.BitwardenScaffold
import com.bitwarden.ui.platform.components.toggle.BitwardenSwitch
import com.bitwarden.ui.platform.components.util.rememberVectorPainter
import com.bitwarden.ui.platform.composition.LocalIntentManager
import com.bitwarden.ui.platform.manager.IntentManager
import com.bitwarden.ui.platform.resource.BitwardenDrawable
import com.bitwarden.ui.platform.resource.BitwardenString
import com.bitwarden.ui.platform.theme.BitwardenTheme
import com.bitwarden.ui.util.Text
import com.bitwarden.ui.util.asText
import com.x8bit.bitwarden.data.autofill.totp.TotpDebugLog

/**
 * Displays the about screen.
 */
@Suppress("LongMethod")
@Composable
fun AboutScreen(
    onNavigateBack: () -> Unit,
    onNavigateToFlightRecorder: () -> Unit,
    onNavigateToRecordedLogs: () -> Unit,
    viewModel: AboutViewModel = hiltViewModel(),
    intentManager: IntentManager = LocalIntentManager.current,
) {
    val state by viewModel.stateFlow.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var isTotpDebugLoggingEnabled by rememberSaveable {
        mutableStateOf(TotpDebugLog.isEnabled(context))
    }
    var showTotpDebugLog by rememberSaveable { mutableStateOf(false) }
    // B8: use remember (not rememberSaveable) so large logs never crash TransactionTooLargeException.
    var totpDebugLogText by remember { mutableStateOf("") }
    if (showTotpDebugLog) {
        val displayLogText = remember(totpDebugLogText) {
            if (totpDebugLogText.length > 20_000) {
                "…(showing newest 20 KB)\n" + totpDebugLogText.takeLast(20_000)
            } else {
                totpDebugLogText
            }
        }
        AlertDialog(
            onDismissRequest = { showTotpDebugLog = false },
            title = { Text(text = "TOTP debug log") },
            text = {
                Column(
                    modifier = Modifier
                        .height(height = 400.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = displayLogText.ifEmpty {
                            "(empty — turn logging on, focus a code field, reopen)"
                        },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = {
                            val clipboard = context.getSystemService(
                                Context.CLIPBOARD_SERVICE,
                            ) as ClipboardManager
                            val clip = ClipData.newPlainText("TOTP debug log", totpDebugLogText)
                            val sensitiveKey = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                ClipDescription.EXTRA_IS_SENSITIVE
                            } else {
                                "android.content.extra.IS_SENSITIVE"
                            }
                            clip.description.extras = PersistableBundle().apply {
                                putBoolean(sensitiveKey, true)
                            }
                            clipboard.setPrimaryClip(clip)
                        },
                    ) { Text(text = "Copy") }
                    TextButton(
                        onClick = {
                            // Export as a .txt file attachment, not pasted text.
                            val exportFile = TotpDebugLog.exportFile(context)
                            if (exportFile != null) {
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    exportFile,
                                )
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    putExtra(Intent.EXTRA_SUBJECT, exportFile.name)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(
                                    Intent.createChooser(
                                        sendIntent,
                                        "Export debug log file",
                                    ),
                                )
                            }
                        },
                    ) { Text(text = "Export") }
                    TextButton(
                        onClick = {
                            TotpDebugLog.clearLog(context)
                            totpDebugLogText = ""
                        },
                    ) { Text(text = "Clear") }
                    TextButton(onClick = { showTotpDebugLog = false }) {
                        Text(text = "Close")
                    }
                }
            },
        )
    }
    EventsEffect(viewModel = viewModel) { event ->
        when (event) {
            is AboutEvent.NavigateToWebVault -> intentManager.launchUri(event.vaultUrl.toUri())
            AboutEvent.NavigateBack -> onNavigateBack.invoke()
            AboutEvent.NavigateToFlightRecorder -> onNavigateToFlightRecorder()
            AboutEvent.NavigateToRecordedLogs -> onNavigateToRecordedLogs()

            AboutEvent.NavigateToFlightRecorderHelp -> {
                intentManager.launchUri("https://bitwarden.com/help/flight-recorder".toUri())
            }

            AboutEvent.NavigateToHelpCenter -> {
                intentManager.launchUri("https://bitwarden.com/help".toUri())
            }

            AboutEvent.NavigateToPrivacyPolicy -> {
                intentManager.launchUri("https://bitwarden.com/privacy".toUri())
            }

            AboutEvent.NavigateToLearnAboutOrganizations -> {
                intentManager.launchUri("https://bitwarden.com/help/about-organizations".toUri())
            }
        }
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    BitwardenScaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            BitwardenTopAppBar(
                title = stringResource(id = BitwardenString.about),
                scrollBehavior = scrollBehavior,
                navigationIcon = rememberVectorPainter(id = BitwardenDrawable.ic_back),
                navigationIconContentDescription = stringResource(id = BitwardenString.back),
                onNavigationIconClick = { viewModel.trySendAction(AboutAction.BackClick) },
            )
        },
    ) {
        AboutScreenContent(
            state = state,
            modifier = Modifier.fillMaxSize(),
            onHelpCenterClick = { viewModel.trySendAction(AboutAction.HelpCenterClick) },
            onPrivacyPolicyClick = { viewModel.trySendAction(AboutAction.PrivacyPolicyClick) },
            onLearnAboutOrgsClick = {
                viewModel.trySendAction(AboutAction.LearnAboutOrganizationsClick)
            },
            onSubmitCrashLogsCheckedChange = {
                viewModel.trySendAction(AboutAction.SubmitCrashLogsClick(it))
            },
            onFlightRecorderCheckedChange = {
                viewModel.trySendAction(AboutAction.FlightRecorderCheckedChange(it))
            },
            onFlightRecorderTooltipClick = {
                viewModel.trySendAction(AboutAction.FlightRecorderTooltipClick)
            },
            onViewRecordedLogsClick = {
                viewModel.trySendAction(AboutAction.ViewRecordedLogsClick)
            },
            isTotpDebugLoggingEnabled = isTotpDebugLoggingEnabled,
            onTotpDebugLoggingCheckedChange = { enabled ->
                isTotpDebugLoggingEnabled = enabled
                TotpDebugLog.setEnabled(context, enabled)
                if (!enabled) {
                    totpDebugLogText = ""
                }
            },
            onViewTotpDebugLogClick = {
                totpDebugLogText = TotpDebugLog.readLog(context)
                showTotpDebugLog = true
            },
            onVersionClick = { viewModel.trySendAction(AboutAction.VersionClick) },
            onWebVaultClick = { viewModel.trySendAction(AboutAction.WebVaultClick) },
        )
    }
}

@Suppress("LongMethod")
@Composable
private fun AboutScreenContent(
    state: AboutState,
    onHelpCenterClick: () -> Unit,
    onPrivacyPolicyClick: () -> Unit,
    onLearnAboutOrgsClick: () -> Unit,
    onSubmitCrashLogsCheckedChange: (Boolean) -> Unit,
    onFlightRecorderCheckedChange: (Boolean) -> Unit,
    onFlightRecorderTooltipClick: () -> Unit,
    onViewRecordedLogsClick: () -> Unit,
    onVersionClick: () -> Unit,
    isTotpDebugLoggingEnabled: Boolean = false,
    onTotpDebugLoggingCheckedChange: (Boolean) -> Unit = {},
    onViewTotpDebugLogClick: () -> Unit = {},
    onWebVaultClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(modifier = Modifier.height(height = 12.dp))
        CrashLogsCard(
            isVisible = state.shouldShowCrashLogsButton,
            isEnabled = state.isSubmitCrashLogsEnabled,
            onSubmitCrashLogsCheckedChange = onSubmitCrashLogsCheckedChange,
        )
        FlightRecorderCard(
            isFlightRecorderEnabled = state.isFlightRecorderEnabled,
            logExpiration = state.flightRecorderSubtext,
            onFlightRecorderCheckedChange = onFlightRecorderCheckedChange,
            onFlightRecorderTooltipClick = onFlightRecorderTooltipClick,
            onViewRecordedLogsClick = onViewRecordedLogsClick,
            isTotpDebugLoggingEnabled = isTotpDebugLoggingEnabled,
            onTotpDebugLoggingCheckedChange = onTotpDebugLoggingCheckedChange,
            onViewTotpDebugLogClick = onViewTotpDebugLogClick,
        )
        BitwardenExternalLinkRow(
            text = stringResource(id = BitwardenString.bitwarden_help_center),
            onConfirmClick = onHelpCenterClick,
            dialogTitle = stringResource(id = BitwardenString.continue_to_help_center),
            dialogMessage = stringResource(
                id = BitwardenString.learn_more_about_how_to_use_bitwarden_on_the_help_center,
            ),
            withDivider = false,
            cardStyle = CardStyle.Top(),
            modifier = Modifier
                .standardHorizontalMargin()
                .fillMaxWidth()
                .testTag(tag = "BitwardenHelpCenterRow"),
        )
        BitwardenExternalLinkRow(
            text = stringResource(id = BitwardenString.privacy_policy),
            onConfirmClick = onPrivacyPolicyClick,
            dialogTitle = stringResource(id = BitwardenString.continue_to_privacy_policy),
            dialogMessage = stringResource(
                id = BitwardenString.privacy_policy_description_long,
            ),
            withDivider = false,
            cardStyle = CardStyle.Middle(),
            modifier = Modifier
                .standardHorizontalMargin()
                .fillMaxWidth()
                .testTag(tag = "PrivacyPolicyRow"),
        )
        BitwardenExternalLinkRow(
            text = stringResource(id = BitwardenString.web_vault),
            onConfirmClick = onWebVaultClick,
            dialogTitle = stringResource(id = BitwardenString.continue_to_web_app),
            dialogMessage = stringResource(
                id = BitwardenString.explore_more_features_of_your_bitwarden_account_on_the_web_app,
            ),
            withDivider = false,
            cardStyle = CardStyle.Middle(),
            modifier = Modifier
                .standardHorizontalMargin()
                .fillMaxWidth()
                .testTag(tag = "BitwardenWebVaultRow"),
        )
        BitwardenExternalLinkRow(
            text = stringResource(id = BitwardenString.learn_org),
            onConfirmClick = onLearnAboutOrgsClick,
            dialogTitle = stringResource(id = BitwardenString.continue_to_x, "bitwarden.com"),
            dialogMessage = stringResource(
                id = BitwardenString.learn_about_organizations_description_long,
            ),
            withDivider = false,
            cardStyle = CardStyle.Middle(),
            modifier = Modifier
                .standardHorizontalMargin()
                .fillMaxWidth()
                .testTag(tag = "LearnAboutOrganizationsRow"),
        )
        CopyRow(
            text = state.version,
            onClick = onVersionClick,
            modifier = Modifier
                .standardHorizontalMargin()
                .fillMaxWidth()
                .testTag("CopyAboutInfoRow"),
        )
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = 60.dp)
                .standardHorizontalMargin()
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                modifier = Modifier.padding(end = 16.dp),
                text = state.copyrightInfo.invoke(),
                style = BitwardenTheme.typography.bodySmall,
                color = BitwardenTheme.colorScheme.text.primary,
            )
        }
        Spacer(modifier = Modifier.height(height = 16.dp))
        Spacer(modifier = Modifier.navigationBarsPadding())
    }
}

@Composable
private fun ColumnScope.CrashLogsCard(
    isVisible: Boolean,
    isEnabled: Boolean,
    onSubmitCrashLogsCheckedChange: (Boolean) -> Unit,
) {
    if (!isVisible) return
    BitwardenSwitch(
        label = stringResource(id = BitwardenString.submit_crash_logs),
        contentDescription = stringResource(id = BitwardenString.submit_crash_logs),
        isChecked = isEnabled,
        onCheckedChange = onSubmitCrashLogsCheckedChange,
        cardStyle = CardStyle.Full,
        modifier = Modifier
            .testTag(tag = "SubmitCrashLogsSwitch")
            .fillMaxWidth()
            .standardHorizontalMargin(),
    )
    Spacer(modifier = Modifier.height(height = 8.dp))
}

@Composable
private fun ColumnScope.FlightRecorderCard(
    isFlightRecorderEnabled: Boolean,
    logExpiration: Text?,
    onFlightRecorderCheckedChange: (Boolean) -> Unit,
    onFlightRecorderTooltipClick: () -> Unit,
    onViewRecordedLogsClick: () -> Unit,
    isTotpDebugLoggingEnabled: Boolean = false,
    onTotpDebugLoggingCheckedChange: (Boolean) -> Unit = {},
    onViewTotpDebugLogClick: () -> Unit = {},
) {
    BitwardenSwitch(
        label = stringResource(id = BitwardenString.flight_recorder),
        isChecked = isFlightRecorderEnabled,
        onCheckedChange = onFlightRecorderCheckedChange,
        helpData = BitwardenHelpButtonData(
            contentDescription = stringResource(id = BitwardenString.flight_recorder_help),
            onClick = onFlightRecorderTooltipClick,
            isExternalLink = true,
        ),
        subtext = logExpiration?.invoke(),
        cardStyle = CardStyle.Top(),
        modifier = Modifier
            .testTag(tag = "FlightRecorderSwitch")
            .fillMaxWidth()
            .standardHorizontalMargin(),
    )
    BitwardenPushRow(
        text = stringResource(id = BitwardenString.view_recorded_logs),
        onClick = onViewRecordedLogsClick,
        cardStyle = CardStyle.Middle(),
        modifier = Modifier
            .testTag(tag = "ViewRecordedLogs")
            .fillMaxWidth()
            .standardHorizontalMargin(),
    )
    BitwardenSwitch(
        label = "TOTP autofill debug logging",
        contentDescription = "TOTP autofill debug logging",
        subtext = "Fork debug: minimal flags/verdicts only (no URLs or values); clears on disable/logout",
        isChecked = isTotpDebugLoggingEnabled,
        onCheckedChange = onTotpDebugLoggingCheckedChange,
        cardStyle = CardStyle.Middle(),
        modifier = Modifier
            .testTag(tag = "TotpDebugLoggingSwitch")
            .fillMaxWidth()
            .standardHorizontalMargin(),
    )
    BitwardenPushRow(
        text = "View TOTP debug log",
        onClick = onViewTotpDebugLogClick,
        cardStyle = CardStyle.Bottom,
        modifier = Modifier
            .testTag(tag = "ViewTotpDebugLog")
            .fillMaxWidth()
            .standardHorizontalMargin(),
    )
    Spacer(modifier = Modifier.height(height = 8.dp))
}

@Composable
private fun CopyRow(
    text: Text,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BitwardenTextRow(
        text = text(),
        onClick = onClick,
        withDivider = false,
        cardStyle = CardStyle.Bottom,
        modifier = modifier,
    ) {
        Icon(
            painter = rememberVectorPainter(id = BitwardenDrawable.ic_copy),
            contentDescription = stringResource(id = BitwardenString.copy),
            tint = BitwardenTheme.colorScheme.icon.primary,
            modifier = Modifier.mirrorIfRtl(),
        )
    }
}

@Preview
@Composable
private fun AboutScreenContent_preview() {
    BitwardenTheme {
        AboutScreenContent(
            state = AboutState(
                version = "Version: 1.0.0 (1)".asText(),
                sdkVersion = "\uD83E\uDD80 SDK: 1.0.0-20250708.105256-238".asText(),
                serverData = "\uD83C\uDF29 Server: 2025.7.1 @ US".asText(),
                deviceData = "device_data".asText(),
                ciData = "ci_data".asText(),
                isSubmitCrashLogsEnabled = false,
                copyrightInfo = "".asText(),
                shouldShowCrashLogsButton = true,
                isFlightRecorderEnabled = true,
                flightRecorderSubtext = "Expires 3/21/25 at 3:20 PM".asText(),
            ),
            onHelpCenterClick = {},
            onPrivacyPolicyClick = {},
            onLearnAboutOrgsClick = {},
            onSubmitCrashLogsCheckedChange = { },
            onFlightRecorderCheckedChange = { },
            onFlightRecorderTooltipClick = {},
            onViewRecordedLogsClick = {},
            onVersionClick = {},
            onWebVaultClick = {},
        )
    }
}
