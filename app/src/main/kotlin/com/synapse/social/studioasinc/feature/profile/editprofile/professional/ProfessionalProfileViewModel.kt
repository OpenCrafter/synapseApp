package com.synapse.social.studioasinc.feature.profile.editprofile.professional

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.data.repository.EditProfileRepositoryImpl
import com.synapse.social.studioasinc.shared.domain.repository.BusinessRepository
import com.synapse.social.studioasinc.shared.domain.model.business.AccountType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ProfessionalProfileViewModel @Inject constructor(
    private val businessRepository: BusinessRepository,
    private val editProfileRepository: EditProfileRepositoryImpl
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProfessionalProfileUiState())
    val uiState: StateFlow<ProfessionalProfileUiState> = _uiState.asStateFlow()

    // Atomic in-flight guard for switch-to-business requests, preventing rapid-tap duplicate
    // createBusinessAccount() calls. compareAndSet closes the TOCTOU window where two rapid taps
    // both observe isLoading == false before either sets the flag.
    private val isSwitchingToBusiness = AtomicBoolean(false)

    init {
        loadData()
    }

    private fun loadData() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null, switchAccountError = null) }
            val userId = editProfileRepository.getCurrentUserId()
            if (userId == null) {
                _uiState.update { it.copy(isLoading = false, error = "User not logged in") }
                return@launch
            }
            try {
                val businessAccountResult = businessRepository.getBusinessAccount(userId)
                val businessAccount = businessAccountResult.getOrNull()
                val accountType = businessAccount?.accountType ?: AccountType.PERSONAL

                val profileResult = runCatching {
                    editProfileRepository.getUserProfile(userId).first()
                }

                profileResult.fold(
                    onSuccess = { result ->
                        result.fold(
                            onSuccess = { profile ->
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        accountType = accountType,
                                        isBusinessAccount = accountType != AccountType.PERSONAL,
                                        occupation = profile.occupation ?: "",
                                        workplace = profile.workplace ?: ""
                                    )
                                }
                            },
                            onFailure = { error ->
                                _uiState.update { it.copy(isLoading = false, error = error.message) }
                            }
                        )
                    },
                    onFailure = { error ->
                        _uiState.update { it.copy(isLoading = false, error = error.message) }
                    }
                )
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, error = e.message) }
            } finally {
                _uiState.update { if (it.isLoading) it.copy(isLoading = false) else it }
            }
        }
    }

    fun onOccupationChange(occupation: String) {
        _uiState.update { it.copy(occupation = occupation, hasChanges = true) }
    }

    fun onWorkplaceChange(workplace: String) {
        _uiState.update { it.copy(workplace = workplace, hasChanges = true) }
    }

    fun switchToBusinessAccount() {
        // Guard against duplicate concurrent switch-to-business requests from rapid taps.
        // Atomically check-and-set the in-flight flag before launching to avoid a TOCTOU race
        // where two rapid taps both pass the check before either sets the flag.
        var alreadyLoading = false
        _uiState.update { state ->
            if (state.isLoading) {
                alreadyLoading = true
                state
            } else {
                alreadyLoading = false
                state.copy(isLoading = true, switchAccountError = null)
            }
        }
        if (alreadyLoading) return

        viewModelScope.launch {
            try {
                val userId = editProfileRepository.getCurrentUserId() ?: run {
                    _uiState.update { it.copy(isLoading = false, switchAccountError = "User not logged in") }
                    return@launch
                }

                businessRepository.createBusinessAccount(userId)
                    .onSuccess {
                        loadData()
                    }
                    .onFailure { e ->
                        _uiState.update { it.copy(isLoading = false, switchAccountError = e.message) }
                    }
            } finally {
                isSwitchingToBusiness.set(false)
            }
        }
    }

    fun save() {
        var alreadySaving = false
        _uiState.update { state ->
            if (state.isSaving) {
                alreadySaving = true
                state
            } else {
                alreadySaving = false
                state.copy(isSaving = true, error = null)
            }
        }
        if (alreadySaving) return
        val state = _uiState.value
        viewModelScope.launch {
            val userId = editProfileRepository.getCurrentUserId() ?: run {
                _uiState.update { it.copy(isSaving = false) }
                return@launch
            }

            try {
                val updateData = mapOf(
                    "occupation" to state.occupation.ifBlank { null },
                    "workplace" to state.workplace.ifBlank { null }
                )

                val result = editProfileRepository.updateProfile(userId, updateData)
                result.fold(
                    onSuccess = {
                        _uiState.update { it.copy(isSaving = false, hasChanges = false) }
                    },
                    onFailure = { error ->
                        _uiState.update { it.copy(isSaving = false, error = "Failed to save: ${error.message}") }
                    }
                )
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false, error = "Unexpected error: ${e.message}") }
            } finally {
                _uiState.update { if (it.isSaving) it.copy(isSaving = false) else it }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null, switchAccountError = null) }
    }
}
