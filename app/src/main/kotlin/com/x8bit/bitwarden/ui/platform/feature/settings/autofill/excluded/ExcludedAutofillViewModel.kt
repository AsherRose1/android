package com.x8bit.bitwarden.ui.platform.feature.settings.autofill.excluded

import android.os.Parcelable
import androidx.lifecycle.viewModelScope
import com.bitwarden.ui.platform.base.BaseViewModel
import com.x8bit.bitwarden.data.platform.repository.SettingsRepository
import com.x8bit.bitwarden.data.vault.repository.VaultRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.parcelize.Parcelize
import javax.inject.Inject

/**
 * ViewModel listing items locally excluded from autofill for the active account (U2).
 */
@HiltViewModel
class ExcludedAutofillViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    vaultRepository: VaultRepository,
) : BaseViewModel<ExcludedAutofillState, ExcludedAutofillEvent, ExcludedAutofillAction>(
    initialState = ExcludedAutofillState(),
) {

    init {
        combine(
            settingsRepository.excludedAutofillCipherIdsFlow,
            vaultRepository.decryptCipherListResultStateFlow,
        ) { excludedIds, decryptState ->
            val successes = decryptState.data?.successes.orEmpty()
            successes
                .filter { cipher ->
                    cipher.deletedDate == null &&
                        cipher.id != null &&
                        cipher.id in excludedIds
                }
                .sortedBy { it.name.lowercase() }
                .map { cipher ->
                    ExcludedAutofillState.ExcludedItem(
                        cipherId = requireNotNull(cipher.id),
                        name = cipher.name,
                        subtitle = cipher.subtitle,
                    )
                }
                .toImmutableList()
        }
            .onEach { items ->
                sendAction(ExcludedAutofillAction.Internal.ItemsUpdateReceive(items = items))
            }
            .launchIn(viewModelScope)
    }

    override fun handleAction(action: ExcludedAutofillAction) {
        when (action) {
            ExcludedAutofillAction.BackClick -> sendEvent(ExcludedAutofillEvent.NavigateBack)
            is ExcludedAutofillAction.AllowAutofillClick -> {
                settingsRepository.setCipherExcludedFromAutofill(
                    cipherId = action.cipherId,
                    excluded = false,
                )
            }

            is ExcludedAutofillAction.Internal.ItemsUpdateReceive -> {
                mutableStateFlow.update { it.copy(items = action.items) }
            }
        }
    }
}

@Parcelize
data class ExcludedAutofillState(
    val items: ImmutableList<ExcludedItem> = persistentListOf(),
) : Parcelable {
    @Parcelize
    data class ExcludedItem(
        val cipherId: String,
        val name: String,
        val subtitle: String,
    ) : Parcelable
}

sealed class ExcludedAutofillEvent {
    data object NavigateBack : ExcludedAutofillEvent()
}

sealed class ExcludedAutofillAction {
    data object BackClick : ExcludedAutofillAction()
    data class AllowAutofillClick(val cipherId: String) : ExcludedAutofillAction()

    sealed class Internal : ExcludedAutofillAction() {
        data class ItemsUpdateReceive(
            val items: ImmutableList<ExcludedAutofillState.ExcludedItem>,
        ) : Internal()
    }
}
