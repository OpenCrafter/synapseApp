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

    // Atomic in-flight guard preventing rapid-tap duplicate password reset requests.
    // compareAndSet closes the TOCTOU window where two rapid taps both observe
    // isLoading == false before either one sets the flag.
    private val isResetting = AtomicBoolean(false)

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
        // Atomic in-flight guard: prevent rapid-tap duplicate password reset requests.
        // compareAndSet closes the TOCTOU window where two rapid taps both see
        // isLoading == false before either one sets the flag.
        if (!isResetting.compareAndSet(false, true)) return

        // Set loading state synchronously before launching so the UI reflects the
        // in-flight state immediately and no second tap can slip through the guard.
        _uiState.value = state.copy(isLoading = true, generalError = null)

        viewModelScope.launch {
            try {
                resetPasswordUseCase(state.password, resetToken).fold(
                onSuccess = {
                    // Read current UI state at completion to avoid overwriting
                    // intermediate mutations (e.g., user typing while request is in flight).
                    val current = _uiState.value as? AuthUiState.ResetPassword ?: return@fold
                    _uiState.value = current.copy(isLoading = false)
                    resetToken = ""
                    _navigationEvent.emit(AuthNavigationEvent.NavigateToSignIn)
                },
                    onFailure = { error ->
                        val current = _uiState.value as? AuthUiState.ResetPassword ?: return@fold
                        _uiState.value = current.copy(
                            isLoading = false,
                            generalError = error.message ?: "Failed to reset password. Please try again."
                        )
                    }
                )
            } finally {
                isResetting.set(false)
            }
        }
    }

    fun onDismissError() {
        val state = _uiState.value as? AuthUiState.ResetPassword ?: return
        _uiState.value = state.copy(generalError = null)
    }
}
