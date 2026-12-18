package com.synapse.social.studioasinc.feature.auth.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.feature.auth.ui.models.AuthNavigationEvent
import com.synapse.social.studioasinc.feature.auth.ui.models.AuthUiState
import com.synapse.social.studioasinc.feature.auth.ui.models.AuthField
import com.synapse.social.studioasinc.shared.domain.model.ValidationResult
import com.synapse.social.studioasinc.shared.domain.usecase.auth.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import java.util.concurrent.atomic.AtomicBoolean

@HiltViewModel
class ForgotPasswordViewModel @Inject constructor(
    private val validateEmailUseCase: ValidateEmailUseCase,
    private val validateResetPasswordEmailUseCase: ValidateResetPasswordEmailUseCase,
    private val sendPasswordResetUseCase: SendPasswordResetUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow<AuthUiState>(AuthUiState.ForgotPassword())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private val _navigationEvent = MutableSharedFlow<AuthNavigationEvent>()
    val navigationEvent: SharedFlow<AuthNavigationEvent> = _navigationEvent.asSharedFlow()

    // Atomic in-flight guard for reset-link requests, preventing rapid-tap duplicate
    // sendPasswordResetUseCase calls. compareAndSet provides an atomic check-and-set so
    // two rapid-tap callers cannot both pass the guard and launch duplicate use-case
    // coroutines. Reset with .set(false) in both success and failure paths.
    private val isSendingReset = AtomicBoolean(false)

    fun onEmailChanged(email: String) {
        val isValid = validateEmailUseCase(email) is ValidationResult.Valid
        _uiState.value = AuthInputHelper.handleEmailChanged(_uiState.value, email, isValid)
    }

    fun onSubmitNewPassword() {
        val state = _uiState.value as? AuthUiState.ForgotPassword ?: return
        val validation = validateResetPasswordEmailUseCase(state.email)

        if (!validation.isValid) {
            _uiState.value = state.copy(validationErrors = mapOf(AuthField.EMAIL to validation.emailError))
            return
        }

        // Atomic guard against duplicate concurrent reset-link requests from rapid taps.
        // compareAndSet is performed synchronously before launching to close the TOCTOU window
        // where two rapid taps could both pass an isLoading check before either sets the flag.
        if (!isSubmitting.compareAndSet(false, true)) return

        viewModelScope.launch {
            try {
                // Read current state inside the coroutine to avoid a stale snapshot overwriting
                // concurrent changes (e.g. from onEmailChanged) made between the guard and launch.
                val currentState = _uiState.value as? AuthUiState.ForgotPassword ?: return@launch
                _uiState.value = currentState.copy(isLoading = true, generalError = null)
                sendPasswordResetUseCase(currentState.email).fold(
                    onSuccess = {
                        val s = _uiState.value as? AuthUiState.ForgotPassword ?: return@fold
                        _uiState.value = s.copy(isLoading = false, isEmailSent = true, generalError = null)
                    },
                    onFailure = { error ->
                        val s = _uiState.value as? AuthUiState.ForgotPassword ?: return@fold
                        _uiState.value = s.copy(
                            isLoading = false,
                            generalError = error.message ?: "Failed to send reset link. Please try again."
                        )
                    }
                )
            } catch (e: Exception) {
                val s = _uiState.value as? AuthUiState.ForgotPassword
                if (s != null) {
                    _uiState.value = s.copy(
                        isLoading = false,
                        generalError = e.message ?: "Failed to send reset link. Please try again."
                    )
                }
            } finally {
                isSubmitting.set(false)
            }
        }
    }

    fun onDismissError() {
        val state = _uiState.value as? AuthUiState.ForgotPassword ?: return
        _uiState.value = state.copy(generalError = null)
    }

    fun onBackToSignInClick() {
        viewModelScope.launch { _navigationEvent.emit(AuthNavigationEvent.NavigateBack) }
    }
}
