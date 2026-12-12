package com.synapse.social.studioasinc.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.data.local.database.settings.SettingsConstants
import com.synapse.social.studioasinc.data.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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

    // AtomicInteger counter tracks in-flight operations across all setters so the
    // loading state is only cleared when the last concurrent operation completes,
    // avoiding the shared-boolean race where one setter resets loading mid-operation.
    private val _inFlightCount = AtomicInteger(0)
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    // Per-method atomic in-flight guards preventing rapid-tap duplicate settings writes.
    // Each guard is checked inside viewModelScope.launch so a cancelled scope never leaks a guard.
    private val navigationPlacementGuard = AtomicBoolean(false)
    private val messageSuggestionGuard = AtomicBoolean(false)
    private val chatAvatarDisabledGuard = AtomicBoolean(false)
    private val chatMessagePaginationLimitGuard = AtomicBoolean(false)

    fun setNavigationPlacement(placement: NavigationPlacement) {
        // Skip redundant repository write when the placement is already applied
        // and no error is pending (so a failed write can always be retried).
        if (_error.value == null && navigationPlacement.value == placement) return
        viewModelScope.launch {
            try {
                if (!navigationPlacementGuard.compareAndSet(false, true)) return@launch
                _inFlightCount.incrementAndGet()
                _isLoading.value = true
                _error.value = null
                settingsRepository.setNavigationPlacement(placement)
            } catch (e: Exception) {
                Log.e("FlagsViewModel", "Failed to update navigation placement", e)
                _error.value = "Failed to update navigation placement"
            } finally {
                navigationPlacementGuard.set(false)
                if (_inFlightCount.decrementAndGet() == 0) {
                    _isLoading.value = false
                }
            }
        }
    }

    fun setMessageSuggestionEnabled(enabled: Boolean) {
        // Skip redundant repository write when the suggestion setting is already applied
        // and no error is pending (so a failed write can always be retried).
        if (_error.value == null && messageSuggestionEnabled.value == enabled) return
        viewModelScope.launch {
            try {
                if (!messageSuggestionGuard.compareAndSet(false, true)) return@launch
                _inFlightCount.incrementAndGet()
                _isLoading.value = true
                _error.value = null
                settingsRepository.setMessageSuggestionEnabled(enabled)
            } catch (e: Exception) {
                Log.e("FlagsViewModel", "Failed to update message suggestions", e)
                _error.value = "Failed to update message suggestions"
            } finally {
                messageSuggestionGuard.set(false)
                if (_inFlightCount.decrementAndGet() == 0) {
                    _isLoading.value = false
                }
            }
        }
    }

    fun setChatAvatarDisabled(disabled: Boolean) {
        // Skip redundant repository write when the avatar setting is already applied
        // and no error is pending (so a failed write can always be retried).
        if (_error.value == null && chatAvatarDisabled.value == disabled) return
        viewModelScope.launch {
            try {
                if (!chatAvatarDisabledGuard.compareAndSet(false, true)) return@launch
                _inFlightCount.incrementAndGet()
                _isLoading.value = true
                _error.value = null
                settingsRepository.setChatAvatarDisabled(disabled)
            } catch (e: Exception) {
                Log.e("FlagsViewModel", "Failed to update chat avatar setting", e)
                _error.value = "Failed to update chat avatar setting"
            } finally {
                chatAvatarDisabledGuard.set(false)
                if (_inFlightCount.decrementAndGet() == 0) {
                    _isLoading.value = false
                }
            }
        }
    }

    fun setChatMessagePaginationLimit(limit: Int) {
        // Skip redundant repository write when the pagination limit is already applied
        // and no error is pending (so a failed write can always be retried).
        if (_error.value == null && chatMessagePaginationLimit.value == limit) return
        viewModelScope.launch {
            try {
                if (!chatMessagePaginationLimitGuard.compareAndSet(false, true)) return@launch
                _inFlightCount.incrementAndGet()
                _isLoading.value = true
                _error.value = null
                settingsRepository.setChatMessagePaginationLimit(limit)
            } catch (e: Exception) {
                Log.e("FlagsViewModel", "Failed to update message pagination limit", e)
                _error.value = "Failed to update message pagination limit"
            } finally {
                chatMessagePaginationLimitGuard.set(false)
                if (_inFlightCount.decrementAndGet() == 0) {
                    _isLoading.value = false
                }
            }
        }
    }

    fun clearError() {
        _error.value = null
    }
}
