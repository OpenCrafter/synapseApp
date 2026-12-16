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

    /** Atomic guard against rapid-tap duplicate reset-link requests (TOCTOU on isLoading). */
    private val isSubmitting = AtomicBoolean(false)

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

         // Atomic guard against rapid-tap duplicate requests: ignore a second submit while a
         // reset-link request is already in flight. compareAndSet closes the TOCTOU window
         // where two rapid taps both observe isLoading == false before either sets the flag.
         if (!isSubmitting.compareAndSet(false, true)) return

         // Mark loading synchronously before launching to prevent a TOCTOU race where two
         // rapid taps both pass the guard before either sets the flag inside the coroutine.
         _uiState.value = state.copy(isLoading = true, generalError = null)

         viewModelScope.launch {
             try {
                 sendPasswordResetUseCase(state.email).fold(
                     onSuccess = {
                         _uiState.value = state.copy(isLoading = false, isEmailSent = true, generalError = null)
                     },
                     onFailure = { error ->
                         _uiState.value = state.copy(
                             isLoading = false,
                             generalError = error.message ?: "Failed to send reset link. Please try again."
                         )
                     }
                 )
             } finally {
                 isSubmitting.set(false)
                 // Always reset isLoading even if the coroutine is cancelled before
                 // onSuccess/onFailure runs, so the submit button is not bricked and the user can retry.
                 val currentState = _uiState.value as? AuthUiState.ForgotPassword
                 if (currentState != null && currentState.isLoading) {
                     _uiState.value = currentState.copy(isLoading = false)
                 }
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
