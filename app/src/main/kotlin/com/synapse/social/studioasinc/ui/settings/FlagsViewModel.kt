package com.synapse.social.studioasinc.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.data.local.database.settings.SettingsConstants
import com.synapse.social.studioasinc.data.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject

@HiltViewModel
class FlagsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    val navigationPlacement: StateFlow<NavigationPlacement> = settingsRepository.navigationPlacement
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = SettingsConstants.DEFAULT_NAVIGATION_PLACEMENT
        )

    val messageSuggestionEnabled: StateFlow<Boolean> = settingsRepository.messageSuggestionEnabled
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    val chatAvatarDisabled: StateFlow<Boolean> = settingsRepository.chatAvatarDisabled
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    val chatMessagePaginationLimit: StateFlow<Int> = settingsRepository.chatMessagePaginationLimit
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = SettingsConstants.DEFAULT_CHAT_MESSAGE_PAGINATION_LIMIT
        )

    private val _inFlightCount = AtomicInteger(0)
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _navigationPlacementError = MutableStateFlow<String?>(null)
    private val _messageSuggestionError = MutableStateFlow<String?>(null)
    private val _chatAvatarDisabledError = MutableStateFlow<String?>(null)
    private val _chatMessagePaginationLimitError = MutableStateFlow<String?>(null)

    // Combined error exposed to the UI for snackbar display. Set by any failing setter;
    // cleared only by clearError() so one setter's failure is not erased by another's start.
    private val _combinedError = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _combinedError.asStateFlow()

    private val _pendingNavigationPlacement = AtomicReference<NavigationPlacement?>(null)
    private val _pendingMessageSuggestion = AtomicReference<Boolean?>(null)
    private val _pendingChatAvatarDisabled = AtomicReference<Boolean?>(null)
    private val _pendingChatMessagePaginationLimit = AtomicReference<Int?>(null)

    private val navigationPlacementGuard = AtomicBoolean(false)
    private val messageSuggestionGuard = AtomicBoolean(false)
    private val chatAvatarDisabledGuard = AtomicBoolean(false)
    private val chatMessagePaginationLimitGuard = AtomicBoolean(false)

    fun setNavigationPlacement(placement: NavigationPlacement) {
        if (_isLoading.value) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                // Skip redundant repository write when the value is already current.
                val current = settingsRepository.navigationPlacement.first()
                if (current == placement) return@launch
                settingsRepository.setNavigationPlacement(placement)
            } catch (e: Exception) {
                Log.e("FlagsViewModel", "Failed to update navigation placement", e)
                _error.value = "Failed to update navigation placement"
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun setMessageSuggestionEnabled(enabled: Boolean) {
        if (_isLoading.value) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                // Skip redundant repository write when the value is already current.
                val current = settingsRepository.messageSuggestionEnabled.first()
                if (current == enabled) return@launch
                settingsRepository.setMessageSuggestionEnabled(enabled)
            } catch (e: Exception) {
                Log.e("FlagsViewModel", "Failed to update message suggestions", e)
                _error.value = "Failed to update message suggestions"
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun setChatAvatarDisabled(disabled: Boolean) {
        if (_isLoading.value) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                // Skip redundant repository write when the value is already current.
                val current = settingsRepository.chatAvatarDisabled.first()
                if (current == disabled) return@launch
                settingsRepository.setChatAvatarDisabled(disabled)
            } catch (e: Exception) {
                Log.e("FlagsViewModel", "Failed to update chat avatar setting", e)
                _error.value = "Failed to update chat avatar setting"
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun setChatMessagePaginationLimit(limit: Int) {
        if (_chatMessagePaginationLimitError.value == null && chatMessagePaginationLimit.value == limit) return
        _pendingChatMessagePaginationLimit.set(limit)
        runGuarded(
            guard = chatMessagePaginationLimitGuard,
            pending = _pendingChatMessagePaginationLimit,
            retry = ::setChatMessagePaginationLimit,
            error = _chatMessagePaginationLimitError,
            tag = "FlagsViewModel",
            errorMsg = "Failed to update message pagination limit"
        ) {
            settingsRepository.setChatMessagePaginationLimit(limit)
        }
    }

    private fun <T> runGuarded(
        guard: AtomicBoolean,
        pending: AtomicReference<T?>,
        retry: (T) -> Unit,
        error: MutableStateFlow<String?>,
        tag: String,
        errorMsg: String,
        action: suspend () -> Unit
    ) {
        viewModelScope.launch {
            val acquired = guard.compareAndSet(false, true)
            if (!acquired) {
                pending.getAndSet(null)?.let { retry(it) }
                return@launch
            }
            try {
                // Skip redundant repository write when the value is already current.
                val current = settingsRepository.chatMessagePaginationLimit.first()
                if (current == limit) return@launch
                settingsRepository.setChatMessagePaginationLimit(limit)
            } catch (e: Exception) {
                Log.e(tag, errorMsg, e)
                error.value = errorMsg
                _combinedError.value = errorMsg
            } finally {
                guard.set(false)
                if (_inFlightCount.decrementAndGet() == 0) {
                    _isLoading.value = false
                }
            }
        }
    }

    fun clearError() {
        _navigationPlacementError.value = null
        _messageSuggestionError.value = null
        _chatAvatarDisabledError.value = null
        _chatMessagePaginationLimitError.value = null
        _combinedError.value = null
    }
}
