package com.synapse.social.studioasinc.feature.auth.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.feature.auth.ui.models.AuthNavigationEvent
import com.synapse.social.studioasinc.feature.auth.ui.models.AuthUiState
import com.synapse.social.studioasinc.shared.core.util.UiEvent
import com.synapse.social.studioasinc.shared.core.util.UiEventManager
import com.synapse.social.studioasinc.shared.domain.usecase.auth.IsEmailVerifiedUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.auth.RefreshSessionUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.auth.ResendVerificationEmailUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

@HiltViewModel
class EmailVerificationViewModel @Inject constructor(
    private val resendVerificationEmailUseCase: ResendVerificationEmailUseCase,
    private val refreshSessionUseCase: RefreshSessionUseCase,
    private val isEmailVerifiedUseCase: IsEmailVerifiedUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow<AuthUiState>(AuthUiState.EmailVerification(email = ""))
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private val _navigationEvent = MutableSharedFlow<AuthNavigationEvent>()
    val navigationEvent: SharedFlow<AuthNavigationEvent> = _navigationEvent.asSharedFlow()

    private var cooldownJob: Job? = null
    private var verificationPollJob: Job? = null
    /** Guards onResendVerificationEmail() against rapid-tap duplicate requests (TOCTOU on canResend). */
    private val isResending = AtomicBoolean(false)
    private val RESEND_COOLDOWN_SECONDS = 60

    fun initEmail(email: String) {
        if (_uiState.value is AuthUiState.EmailVerification) {
            val currentState = _uiState.value as AuthUiState.EmailVerification
            if (currentState.email != email) {
                _uiState.value = currentState.copy(email = email)
                startResendCooldown()
                checkEmailVerification(email)
            }
        }
    }

    fun onResendVerificationEmail() {
        val state = _uiState.value as? AuthUiState.EmailVerification ?: return
<<<<<<< HEAD
        if (!state.canResend) return
        // Atomic in-flight guard: close the TOCTOU window where two rapid taps both see
        // canResend == true before the cooldown is started, firing duplicate resend requests.
        if (!isResending.compareAndSet(false, true)) return

        viewModelScope.launch {
            _uiState.value = state.copy(isLoading = true)
            try {
                resendVerificationEmailUseCase(state.email).fold(
                    onSuccess = {
                        _uiState.value = state.copy(isLoading = false, isResent = true)
                        startResendCooldown()
                    },
                    onFailure = { error ->
                        _uiState.value = state.copy(isLoading = false)
                        viewModelScope.launch { UiEventManager.emit(UiEvent.Error(error.message ?: "Error")) }
                    }
                )
            } finally {
                isResending.set(false)
            }
=======
        if (!state.canResend || state.isLoading) return

        // Mark in flight synchronously before launching so a near-simultaneous second tap
        // cannot pass the canResend check before the coroutine sets isLoading (TOCTOU).
        _uiState.value = state.copy(isLoading = true)

        viewModelScope.launch {
            resendVerificationEmailUseCase(state.email).fold(
                onSuccess = {
                    // Re-read live state instead of closing over the pre-launch `state` snapshot,
                    // so the committed UI state does not resurrect `canResend = true` ahead of the
                    // cooldown that `startResendCooldown()` is about to start (reopening the TOCTOU race).
                    val current = _uiState.value as? AuthUiState.EmailVerification
                    if (current != null) {
                        _uiState.value = current.copy(isLoading = false, isResent = true, canResend = false)
                        startResendCooldown()
                    }
                },
                onFailure = { error ->
                    // Re-read live state instead of closing over the pre-launch `state` snapshot,
                    // so the committed UI state reflects the current `isLoading`/`canResend` values
                    // and does not resurrect a stale `canResend = true` ahead of the cooldown.
                    val current = _uiState.value as? AuthUiState.EmailVerification
                    if (current != null) {
                        _uiState.value = current.copy(isLoading = false)
                    }
                    viewModelScope.launch { UiEventManager.emit(UiEvent.Error(error.message ?: "Error")) }
                }
            )
>>>>>>> origin/06-12-2026
        }
    }

    fun onBackToSignInClick() {
        viewModelScope.launch { _navigationEvent.emit(AuthNavigationEvent.NavigateToSignIn) }
    }

    private fun startResendCooldown() {
        cooldownJob?.cancel()
        val state = _uiState.value as? AuthUiState.EmailVerification ?: return

        cooldownJob = viewModelScope.launch {
            for (seconds in RESEND_COOLDOWN_SECONDS downTo 1) {
                val current = _uiState.value as? AuthUiState.EmailVerification ?: break
                _uiState.value = current.copy(canResend = false, resendCooldownSeconds = seconds)
                delay(1000)
            }
            val finalState = _uiState.value as? AuthUiState.EmailVerification
            if (finalState != null) {
                _uiState.value = finalState.copy(canResend = true, resendCooldownSeconds = 0, isResent = false)
            }
        }
    }

    private fun checkEmailVerification(email: String) {
        verificationPollJob?.cancel()
        val pollInterval = 3000L
        verificationPollJob = viewModelScope.launch {
            while (_uiState.value is AuthUiState.EmailVerification) {
                delay(pollInterval)
                if (_uiState.value !is AuthUiState.EmailVerification) break

                refreshSessionUseCase().onSuccess {
                    if (isEmailVerifiedUseCase()) {
                        _uiState.value = AuthUiState.Success("Email verified successfully")
                        delay(1000)
                        _navigationEvent.emit(AuthNavigationEvent.NavigateToMain)
                    }
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        cooldownJob?.cancel()
        verificationPollJob?.cancel()
    }
}
