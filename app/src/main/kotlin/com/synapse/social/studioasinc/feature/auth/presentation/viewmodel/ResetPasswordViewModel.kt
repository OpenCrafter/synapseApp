package com.synapse.social.studioasinc.feature.auth.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.feature.auth.ui.models.AuthNavigationEvent
import com.synapse.social.studioasinc.feature.auth.ui.models.AuthUiState
import com.synapse.social.studioasinc.feature.auth.ui.models.AuthField
import com.synapse.social.studioasinc.shared.domain.model.PasswordStrength
import com.synapse.social.studioasinc.shared.domain.usecase.auth.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

@HiltViewModel
class ResetPasswordViewModel @Inject constructor(
    private val validateNewPasswordUseCase: ValidateNewPasswordUseCase,
    private val calculatePasswordStrengthUseCase: CalculatePasswordStrengthUseCase,
    private val resetPasswordUseCase: ResetPasswordUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow<AuthUiState>(AuthUiState.ResetPassword())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private var resetToken: String = ""
    /** Guards onSubmitNewPassword() against rapid-tap duplicate password-reset requests (TOCTOU). */
    private val isResettingPassword = AtomicBoolean(false)

    fun setResetToken(token: String) {
        resetToken = token
    }

    private val _navigationEvent = MutableSharedFlow<AuthNavigationEvent>()
    val navigationEvent: SharedFlow<AuthNavigationEvent> = _navigationEvent.asSharedFlow()

    fun onPasswordChanged(password: String) {
        val strength = calculatePasswordStrengthUseCase(password)
        _uiState.value = AuthInputHelper.handlePasswordChanged(_uiState.value, password, strength)
    }

    fun onConfirmPasswordChanged(confirmPassword: String) {
         val state = _uiState.value as? AuthUiState.ResetPassword ?: return
         _uiState.value = state.copy(
             confirmPassword = confirmPassword,
             validationErrors = state.validationErrors - AuthField.CONFIRM_PASSWORD
         )
    }

    fun initToken(token: String) {
        val state = _uiState.value as? AuthUiState.ResetPassword ?: return
        _uiState.value = state.copy(token = token)
    }

    fun onSubmitNewPassword() {
        val state = _uiState.value as? AuthUiState.ResetPassword ?: return

        val validation = validateNewPasswordUseCase(state.password, state.confirmPassword)

        if (!validation.isValid) {
            val errors = mutableMapOf<AuthField, String?>()
            validation.passwordError?.let { errors[AuthField.PASSWORD] = it }
            validation.confirmPasswordError?.let { errors[AuthField.CONFIRM_PASSWORD] = it }
            _uiState.value = state.copy(validationErrors = errors)
            return
        }
        if (!isResettingPassword.compareAndSet(false, true)) return

        // Mark loading synchronously before launching to prevent a TOCTOU race where two
        // rapid taps both pass the guard before either sets the flag inside the coroutine.
        _uiState.value = state.copy(isLoading = true, generalError = null)

        viewModelScope.launch {
            try {
                resetPasswordUseCase(state.password, resetToken).fold(
                onSuccess = {
                    _uiState.value = state.copy(isLoading = false)
                    resetToken = ""
                    _navigationEvent.emit(AuthNavigationEvent.NavigateToSignIn)
                },
                    onFailure = { error ->
                        _uiState.value = state.copy(
                            isLoading = false,
                            generalError = error.message ?: "Failed to reset password. Please try again."
                        )
                    }
                )
            } finally {
                // Always release the loading flag so the user can retry after success,
                // failure, or coroutine cancellation. Matches the established convention
                // used by WorkEducationViewModel, InterestsSkillsViewModel, etc.
                _uiState.update { current: AuthUiState ->
                    when (current) {
                        is AuthUiState.ResetPassword -> current.copy(isLoading = false)
                        else -> current
                    }
                }
                // Always reset the rapid-tap guard so the user can retry after success or failure.
                // Without this, a failed (or successful) reset leaves isResettingPassword == true
                // forever, permanently blocking any subsequent password-reset attempt.
                isResettingPassword.set(false)
            }
        }
    }

    fun onDismissError() {
        val state = _uiState.value as? AuthUiState.ResetPassword ?: return
        _uiState.value = state.copy(generalError = null)
    }
}
