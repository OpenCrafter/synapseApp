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
            try {
                loadPasskeysUseCase()
                    .onSuccess { passkeys ->
                        _uiState.update { it.copy(passkeys = passkeys, isLoading = false) }
                    }
                    .onFailure { error ->
                        Log.e(TAG, "Error loading passkeys", error)
                        _uiState.update { it.copy(isLoading = false, error = error.message) }
                    }
            } finally {
                // Always reset isLoading so a cancelled or failed load never leaves the
                // loading spinner stuck indefinitely. Matches the try-finally convention
                // used across the codebase (e.g. addPasskey, NetworkUsageViewModel).
                _uiState.update { it.copy(isLoading = false) }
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
        viewModelScope.launch {
            try {
                addPasskeyUseCase(deviceName)
                    .onSuccess {
                        _uiState.update { it.copy(isAdding = false) }
                        loadPasskeys()
                    }
                    .onFailure { error ->
                        Log.e(TAG, "Error adding passkey", error)
                        _uiState.update { it.copy(isAdding = false, error = error.message) }
                    }
            } finally {
                // Guarantee isAdding is reset even if the coroutine is cancelled before
                // onSuccess/onFailure runs, preventing a permanent UI lockout.
                _uiState.update { it.copy(isAdding = false) }
            }
        }
    }

    fun removePasskey(id: String, onResult: (Boolean) -> Unit) {
        // Atomically claim the id before launching so two rapid taps cannot both pass the guard
        // and launch duplicate removals for the same passkey (TOCTOU). Mirrors addPasskey()'s
        // check-and-set convention.
        var alreadyRemoving = false
        _uiState.update { state ->
            if (state.removingIds.contains(id)) {
                alreadyRemoving = true
                state
            } else {
                alreadyRemoving = false
                state.copy(removingIds = state.removingIds + id, error = null)
            }
        }
        if (alreadyRemoving) {
            onResult(false)
            return
        }

        viewModelScope.launch {
            try {
                removePasskeyUseCase(id)
                    .onSuccess {
                        // finally is the sole owner of clearing removingIds; do not clear here.
                        loadPasskeys()
                        onResult(true)
                    }
                    .onFailure { error ->
                        Log.e(TAG, "Error removing passkey", error)
                        _uiState.update { it.copy(error = error.message) }
                        onResult(false)
                    }
            } finally {
                // Always clear the in-flight passkey id, even if the coroutine is cancelled
                // before onSuccess/onFailure runs, so the remove button for that passkey is
                // not bricked and the user can retry removal.
                _uiState.update { it.copy(removingIds = it.removingIds - id) }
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
