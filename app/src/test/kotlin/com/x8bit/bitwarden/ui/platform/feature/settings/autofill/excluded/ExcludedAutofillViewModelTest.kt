package com.x8bit.bitwarden.ui.platform.feature.settings.autofill.excluded

import com.bitwarden.core.data.repository.model.DataState
import com.bitwarden.ui.platform.base.BaseViewModelTest
import com.bitwarden.vault.DecryptCipherListResult
import com.x8bit.bitwarden.data.platform.repository.SettingsRepository
import com.x8bit.bitwarden.data.vault.datasource.sdk.model.createMockCipherListView
import com.x8bit.bitwarden.data.vault.repository.VaultRepository
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant

class ExcludedAutofillViewModelTest : BaseViewModelTest() {

    private val excludedIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val decryptFlow = MutableStateFlow<DataState<DecryptCipherListResult>>(DataState.Loading)

    private val settingsRepository: SettingsRepository = mockk {
        every { excludedAutofillCipherIdsFlow } returns excludedIdsFlow
        every {
            setCipherExcludedFromAutofill(cipherId = any(), excluded = any())
        } just runs
    }
    private val vaultRepository: VaultRepository = mockk {
        every { decryptCipherListResultStateFlow } returns decryptFlow
    }

    @Test
    fun `state should list only excluded items present in the vault`() {
        val activeCipher = createMockCipherListView(number = 1)
        val deletedCipher = createMockCipherListView(number = 2).copy(deletedDate = Instant.EPOCH)
        excludedIdsFlow.value = setOf(
            requireNotNull(activeCipher.id),
            requireNotNull(deletedCipher.id),
            "orphan-id",
        )
        decryptFlow.value = DataState.Loaded(
            DecryptCipherListResult(
                successes = listOf(activeCipher, deletedCipher),
                failures = emptyList(),
            ),
        )

        val viewModel = ExcludedAutofillViewModel(
            settingsRepository = settingsRepository,
            vaultRepository = vaultRepository,
        )

        assertEquals(1, viewModel.stateFlow.value.items.size)
        assertEquals(activeCipher.id, viewModel.stateFlow.value.items.first().cipherId)
    }

    @Test
    fun `allow autofill click should remove the exclusion`() {
        val viewModel = ExcludedAutofillViewModel(
            settingsRepository = settingsRepository,
            vaultRepository = vaultRepository,
        )

        viewModel.trySendAction(ExcludedAutofillAction.AllowAutofillClick(cipherId = "cipher-1"))

        verify(exactly = 1) {
            settingsRepository.setCipherExcludedFromAutofill(
                cipherId = "cipher-1",
                excluded = false,
            )
        }
    }

    @Test
    fun `account switch should replace the list`() {
        val account1Cipher = createMockCipherListView(number = 1)
        val account2Cipher = createMockCipherListView(number = 2)
        excludedIdsFlow.value = setOf(requireNotNull(account1Cipher.id))
        decryptFlow.value = DataState.Loaded(
            DecryptCipherListResult(
                successes = listOf(account1Cipher),
                failures = emptyList(),
            ),
        )

        val viewModel = ExcludedAutofillViewModel(
            settingsRepository = settingsRepository,
            vaultRepository = vaultRepository,
        )
        assertEquals(listOf(account1Cipher.id), viewModel.stateFlow.value.items.map { it.cipherId })

        excludedIdsFlow.value = setOf(requireNotNull(account2Cipher.id))
        decryptFlow.value = DataState.Loaded(
            DecryptCipherListResult(
                successes = listOf(account2Cipher),
                failures = emptyList(),
            ),
        )
        assertEquals(listOf(account2Cipher.id), viewModel.stateFlow.value.items.map { it.cipherId })
    }
}
