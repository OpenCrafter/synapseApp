package com.synapse.social.studioasinc.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.data.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ViewModel for the Privacy Checkup category screen.
 *
 * Wires the "Silence unknown callers" toggle to the persisted [SettingsRepository] so the
 * preference survives navigation and process death instead of being reset to its initial value
 * on every composition.
 *
 * The [SettingsRepository] is injected via Hilt (consistent with the other ViewModels in the
 * codebase) rather than obtained through the concrete repository singleton.
 */
@HiltViewModel
class PrivacyCheckupCategoryViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository
) : ViewModel() {
    val silenceUnknownCallers: StateFlow<Boolean> = settingsRepository.silenceUnknownCallers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    // Atomic in-flight guard for silence-unknown-callers write requests, preventing rapid-tap
    // duplicate settings writes. compareAndSet closes the TOCTOU window where two rapid taps both
    // observe _isSaving.value == false before either one sets the flag.
    private val setSilenceUnknownCallersGuard = AtomicBoolean(false)

    fun setSilenceUnknownCallers(enabled: Boolean) {
        // Atomic check-and-set: only one tap may pass while a write is in flight, closing the
        // TOCTOU window where two rapid taps both observe _isSaving.value == false before either
        // sets the flag.
        if (!setSilenceUnknownCallersGuard.compareAndSet(false, true)) return

        viewModelScope.launch {
            try {
                _isSaving.value = true
                settingsRepository.setSilenceUnknownCallers(enabled)
            } finally {
                _isSaving.value = false
                setSilenceUnknownCallersGuard.set(false)
            }
        }
    }
}
