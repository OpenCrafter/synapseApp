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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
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

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    // Per-method atomic in-flight guards preventing rapid-tap duplicate settings writes.
    // Each method has its own guard so unrelated operations are not blocked by each other.
    // Guards are checked inside viewModelScope.launch so a cancelled scope never leaks a guard.
    private val updateIncreaseContrastGuard = AtomicBoolean(false)
    private val updateHighContrastTextGuard = AtomicBoolean(false)
    private val updateReduceAnimationsGuard = AtomicBoolean(false)
    private val updateAutoplayAnimationsGuard = AtomicBoolean(false)

    fun updateIncreaseContrast(enabled: Boolean) {
        viewModelScope.launch {
            if (!updateIncreaseContrastGuard.compareAndSet(false, true)) return@launch
            _isLoading.value = true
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
                _isLoading.value = false
                updateIncreaseContrastGuard.set(false)
            }
        }
    }

    fun updateHighContrastText(enabled: Boolean) {
        viewModelScope.launch {
            if (!updateHighContrastTextGuard.compareAndSet(false, true)) return@launch
            _isLoading.value = true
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
                _isLoading.value = false
                updateHighContrastTextGuard.set(false)
            }
        }
    }

    fun updateReduceAnimations(enabled: Boolean) {
        viewModelScope.launch {
            if (!updateReduceAnimationsGuard.compareAndSet(false, true)) return@launch
            _isLoading.value = true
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
                _isLoading.value = false
                updateReduceAnimationsGuard.set(false)
            }
        }
    }

    fun updateAutoplayAnimations(enabled: Boolean) {
        viewModelScope.launch {
            if (!updateAutoplayAnimationsGuard.compareAndSet(false, true)) return@launch
            _isLoading.value = true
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
                _isLoading.value = false
                updateAutoplayAnimationsGuard.set(false)
            }
        }
    }

    fun clearError() {
        _error.value = null
    }
}
