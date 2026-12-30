package com.x8bit.bitwarden.data.autofill.totp

import android.app.Activity
import android.app.AlertDialog
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Window
import android.view.WindowManager
import android.view.autofill.AutofillManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.bitwarden.ui.platform.resource.BitwardenString
import com.x8bit.bitwarden.MainActivity
import com.x8bit.bitwarden.data.autofill.model.AutofillAppInfo
import com.x8bit.bitwarden.data.autofill.model.AutofillRequest
import com.x8bit.bitwarden.data.autofill.parser.AutofillParser
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Non-exported, translucent trampoline Activity (mirrors `CredentialProviderActivity` manifest
 * attributes without `noHistory="true"` so `ActivityResult` from `MainActivity` is delivered).
 *
 * Re-parses the `EXTRA_ASSIST_STRUCTURE` snapshot supplied by Android (from the original
 * `onFillRequest()`, NOT a freshly captured post-tap structure — S5) via upstream's
 * [AutofillParser] (preserving `URL_BARS` browser fallback and `BLOCK_LISTED_URIS`), generates
 * the live TOTP at tap/choice time, returns the [Dataset] via
 * [AutofillManager.EXTRA_AUTHENTICATION_RESULT], and finishes.
 */
@AndroidEntryPoint
class TotpAutofillTrampolineActivity : ComponentActivity() {

    @Inject
    lateinit var totpAutofillHandler: TotpAutofillHandler

    @Inject
    lateinit var autofillParser: AutofillParser

    private var pendingToken: String? = null
    private var liveUri: String? = null
    private var awaitingUnlock: Boolean = false
    private var activeDialog: AlertDialog? = null

    private val unlockLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        awaitingUnlock = false
        if (result.resultCode != Activity.RESULT_OK) {
            finishCanceled()
            return@registerForActivityResult
        }
        resolveAndFinish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // S9: protect activity and chooser dialog item names from screenshots/recents and tapjacking.
        applyWindowSecurity(window)
        awaitingUnlock = savedInstanceState?.getBoolean(KEY_AWAITING_UNLOCK, false) ?: false

        pendingToken = intent?.getStringExtra(TotpPendingFillIntentContract.EXTRA_PENDING_TOKEN)
        val assistStructure = extractAssistStructure(intent)
        liveUri = assistStructure?.let(::extractLiveUriViaParser)

        if (pendingToken.isNullOrBlank() || liveUri.isNullOrBlank()) {
            finishRejected()
            return
        }
        // B9: avoid relaunching MainActivity unlock flow on flip/rotate while waiting for result.
        if (!awaitingUnlock) {
            resolveAndFinish()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_AWAITING_UNLOCK, awaitingUnlock)
    }

    override fun onStop() {
        super.onStop()
        activeDialog?.dismiss()
        activeDialog = null
        // S9: dismiss chooser if backgrounded/locked.
        if (!awaitingUnlock && !isChangingConfigurations && !isFinishing) {
            finishCanceled()
        }
    }

    override fun onDestroy() {
        activeDialog?.dismiss()
        activeDialog = null
        super.onDestroy()
    }

    private fun resolveAndFinish(explicitCipherId: String? = null) {
        lifecycleScope.launch {
            when (
                val outcome = totpAutofillHandler.resolveAtFillTime(
                    token = pendingToken,
                    liveUri = liveUri,
                    explicitCipherId = explicitCipherId,
                )
            ) {
                is TotpFillOutcome.FillReady -> {
                    val dataset = totpAutofillHandler.buildResultDataset(outcome)
                    setResult(
                        Activity.RESULT_OK,
                        Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset),
                    )
                    finish()
                }

                is TotpFillOutcome.NeedsUnlock -> {
                    awaitingUnlock = true
                    val unlockIntent = Intent(
                        this@TotpAutofillTrampolineActivity,
                        MainActivity::class.java,
                    ).apply {
                        putExtra(EXTRA_TOTP_UNLOCK_RETURN, true)
                    }
                    unlockLauncher.launch(unlockIntent)
                }

                is TotpFillOutcome.NeedsCipherSelection -> {
                    showCipherChoiceDialog(outcome.choices)
                }

                TotpFillOutcome.Rejected -> finishRejected()
            }
        }
    }

    private fun showCipherChoiceDialog(choices: List<TotpCipherChoice>) {
        val labels = choices.map { choice ->
            if (choice.subtitle.isBlank()) choice.name else "${choice.name}\n${choice.subtitle}"
        }.toTypedArray()

        val dialog = AlertDialog.Builder(this)
            .setTitle(BitwardenString.fork_totp_picker_title)
            .setItems(labels) { _, which ->
                // Generate TOTP at the exact moment the user taps their choice.
                resolveAndFinish(explicitCipherId = choices[which].cipherId)
            }
            .setOnCancelListener { finishCanceled() }
            .create()
        // S9: AlertDialog uses its own Window separate from the Activity window.
        applyWindowSecurity(dialog.window)
        dialog.setOnShowListener { applyWindowSecurity(dialog.window) }
        activeDialog = dialog
        dialog.show()
    }

    private fun applyWindowSecurity(targetWindow: Window?) {
        targetWindow ?: return
        targetWindow.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        targetWindow.decorView.filterTouchesWhenObscured = true
    }

    private fun extractLiveUriViaParser(structure: AssistStructure): String? {
        val appInfo = AutofillAppInfo(
            context = applicationContext,
            packageName = packageName,
            sdkInt = Build.VERSION.SDK_INT,
        )
        return when (val parsed = autofillParser.parse(appInfo, structure)) {
            is AutofillRequest.Fillable -> parsed.uri
            AutofillRequest.Unfillable -> null
        }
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

    private fun finishRejected() {
        Toast.makeText(
            applicationContext,
            getString(BitwardenString.fork_autofill_request_rejected),
            Toast.LENGTH_SHORT,
        ).show()
        finishCanceled()
    }

    private fun finishCanceled() {
        setResult(Activity.RESULT_CANCELED)
        finish()
    }

    companion object {
        const val EXTRA_TOTP_UNLOCK_RETURN =
            "com.x8bit.bitwarden.autofill.totp.EXTRA_TOTP_UNLOCK_RETURN"
        private const val KEY_AWAITING_UNLOCK = "awaiting_unlock"
    }
}
