package com.synapse.social.studioasinc.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.shared.domain.usecase.settings.ObserveAccessibilitySettingsUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.settings.SyncAccessibilitySettingsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AccessibilityViewModel @Inject constructor(
    private val observeAccessibilitySettingsUseCase: ObserveAccessibilitySettingsUseCase,
    private val syncAccessibilitySettingsUseCase: SyncAccessibilitySettingsUseCase
) : ViewModel() {

    val increaseContrastEnabled: StateFlow<Boolean> = observeAccessibilitySettingsUseCase.increaseContrastEnabled
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    val highContrastTextEnabled: StateFlow<Boolean> = observeAccessibilitySettingsUseCase.highContrastTextEnabled
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    val reduceAnimationsEnabled: StateFlow<Boolean> = observeAccessibilitySettingsUseCase.reduceAnimationsEnabled
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    val autoplayAnimationsEnabled: StateFlow<Boolean> = observeAccessibilitySettingsUseCase.autoplayAnimationsEnabled
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true
        )

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _inFlight = MutableStateFlow(emptySet<String>())
    val isLoading: StateFlow<Boolean> = _inFlight
        .map { it.isNotEmpty() }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = false
        )

    fun updateIncreaseContrast(enabled: Boolean) {
        val key = "updateIncreaseContrast"
        if (_inFlight.value.contains(key)) return
        _inFlight.value = _inFlight.value + key
        viewModelScope.launch {
            _error.value = null
            try {
                val result = syncAccessibilitySettingsUseCase.updateIncreaseContrast(enabled)
                result.onFailure { error ->
                    _error.value = "Failed to save increase contrast setting"
                    android.util.Log.e("AccessibilityViewModel", "updateIncreaseContrast failed", error)
                }
            } catch (e: Exception) {
                _error.value = "Failed to save increase contrast setting"
                android.util.Log.e("AccessibilityViewModel", "updateIncreaseContrast failed", e)
            } finally {
                _inFlight.value = _inFlight.value - key
            }
        }
    }

    fun updateHighContrastText(enabled: Boolean) {
        val key = "updateHighContrastText"
        if (_inFlight.value.contains(key)) return
        _inFlight.value = _inFlight.value + key
        viewModelScope.launch {
            _error.value = null
            try {
                val result = syncAccessibilitySettingsUseCase.updateHighContrastText(enabled)
                result.onFailure { error ->
                    _error.value = "Failed to save high contrast text setting"
                    android.util.Log.e("AccessibilityViewModel", "updateHighContrastText failed", error)
                }
            } catch (e: Exception) {
                _error.value = "Failed to save high contrast text setting"
                android.util.Log.e("AccessibilityViewModel", "updateHighContrastText failed", e)
            } finally {
                _inFlight.value = _inFlight.value - key
            }
        }
    }

    fun updateReduceAnimations(enabled: Boolean) {
        val key = "updateReduceAnimations"
        if (_inFlight.value.contains(key)) return
        _inFlight.value = _inFlight.value + key
        viewModelScope.launch {
            _error.value = null
            try {
                val result = syncAccessibilitySettingsUseCase.updateReduceAnimations(enabled)
                result.onFailure { error ->
                    _error.value = "Failed to save reduce animations setting"
                    android.util.Log.e("AccessibilityViewModel", "updateReduceAnimations failed", error)
                }
            } catch (e: Exception) {
                _error.value = "Failed to save reduce animations setting"
                android.util.Log.e("AccessibilityViewModel", "updateReduceAnimations failed", e)
            } finally {
                _inFlight.value = _inFlight.value - key
            }
        }
    }

    fun updateAutoplayAnimations(enabled: Boolean) {
        val key = "updateAutoplayAnimations"
        if (_inFlight.value.contains(key)) return
        _inFlight.value = _inFlight.value + key
        viewModelScope.launch {
            _error.value = null
            try {
                val result = syncAccessibilitySettingsUseCase.updateAutoplayAnimations(enabled)
                result.onFailure { error ->
                    _error.value = "Failed to save autoplay animations setting"
                    android.util.Log.e("AccessibilityViewModel", "updateAutoplayAnimations failed", error)
                }
            } catch (e: Exception) {
                _error.value = "Failed to save autoplay animations setting"
                android.util.Log.e("AccessibilityViewModel", "updateAutoplayAnimations failed", e)
            } finally {
                _inFlight.value = _inFlight.value - key
            }
        }
    }

    fun clearError() {
        _error.value = null
    }
}
