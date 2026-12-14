package com.synapse.social.studioasinc.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.domain.repository.DeviceInfoProvider
import com.synapse.social.studioasinc.shared.domain.model.auth.Passkey
import com.synapse.social.studioasinc.shared.domain.usecase.auth.AddPasskeyUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.auth.LoadPasskeysUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.auth.RemovePasskeyUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Immutable UI state of the Passkeys settings screen.
 */
data class PasskeysUiState(
    val passkeys: List<Passkey> = emptyList(),
    val isLoading: Boolean = false,
    val isAdding: Boolean = false,
    val removingIds: Set<String> = emptySet(),
    val error: String? = null
)

@HiltViewModel
class PasskeysViewModel @Inject constructor(
    private val loadPasskeysUseCase: LoadPasskeysUseCase,
    private val addPasskeyUseCase: AddPasskeyUseCase,
    private val removePasskeyUseCase: RemovePasskeyUseCase,
    private val deviceInfoProvider: DeviceInfoProvider
) : ViewModel() {

    private val _uiState = MutableStateFlow(PasskeysUiState())
    val uiState: StateFlow<PasskeysUiState> = _uiState.asStateFlow()

    init {
        loadPasskeys()
    }

    fun loadPasskeys() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            loadPasskeysUseCase()
                .onSuccess { passkeys ->
                    _uiState.update { it.copy(passkeys = passkeys, isLoading = false) }
                }
                .onFailure { error ->
                    Log.e(TAG, "Error loading passkeys", error)
                    _uiState.update { it.copy(isLoading = false, error = error.message) }
                }
        }
    }

    fun addPasskey() {
        // Atomically check-and-set the in-flight flag before launching the coroutine to avoid
        // a TOCTOU race where two rapid taps both pass the check before either sets the flag.
        var alreadyAdding = false
        _uiState.update { state ->
            if (state.isAdding) {
                alreadyAdding = true
                state
            } else {
                alreadyAdding = false
                state.copy(isAdding = true, error = null)
            }
        }
        if (alreadyAdding) return

        val deviceName = deviceInfoProvider.getDeviceModel()
        _uiState.update { it.copy(isAdding = true, error = null) }
        viewModelScope.launch {
            addPasskeyUseCase(deviceName)
                .onSuccess {
                    _uiState.update { it.copy(isAdding = false) }
                    loadPasskeys()
                }
                .onFailure { error ->
                    Log.e(TAG, "Error adding passkey", error)
                    _uiState.update { it.copy(isAdding = false, error = error.message) }
                }
        }
    }

    fun removePasskey(id: String, onResult: (Boolean) -> Unit) {
        if (_uiState.value.removingIds.contains(id)) {
            // Guard against concurrent invocations (e.g. rapid double-tap): multiple in-flight
            // removals would each refresh passkeys and could leave state inconsistent.
            onResult(false)
            return
        }
        var resultDelivered = false
        viewModelScope.launch {
            _uiState.update { it.copy(removingIds = it.removingIds + id, error = null) }
            try {
                removePasskeyUseCase(id)
                    .onSuccess {
                        _uiState.update { it.copy(removingIds = it.removingIds - id) }
                        loadPasskeys()
                        onResult(true)
                        resultDelivered = true
                    }
                    .onFailure { error ->
                        Log.e(TAG, "Error removing passkey", error)
                        _uiState.update {
                            it.copy(removingIds = it.removingIds - id, error = error.message)
                        }
                        onResult(false)
                        resultDelivered = true
                    }
            } finally {
                // Guarantee removingIds is cleared even if viewModelScope is cancelled before
                // onSuccess/onFailure runs, preventing a permanent removal block for this passkey.
                _uiState.update { it.copy(removingIds = it.removingIds - id) }
                if (!resultDelivered) {
                    // Coroutine was cancelled before onSuccess/onFailure ran; notify the caller
                    // so it can dismiss loading states and allow retry.
                    onResult(false)
                }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    private companion object {
        const val TAG = "PasskeysViewModel"
    }
}
