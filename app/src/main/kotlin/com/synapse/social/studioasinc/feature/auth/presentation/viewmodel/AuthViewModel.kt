package com.synapse.social.studioasinc.feature.auth.presentation.viewmodel

import com.synapse.social.studioasinc.shared.core.util.UiEvent
import com.synapse.social.studioasinc.shared.core.util.UiEventManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.feature.auth.ui.models.AuthNavigationEvent
import com.synapse.social.studioasinc.feature.auth.ui.models.AuthUiState
import com.synapse.social.studioasinc.feature.auth.ui.models.AuthField
import com.synapse.social.studioasinc.shared.domain.model.OAuthDeepLink
import com.synapse.social.studioasinc.shared.domain.model.PasswordStrength
import com.synapse.social.studioasinc.shared.domain.model.ValidationResult
import com.synapse.social.studioasinc.core.config.Constants
import com.synapse.social.studioasinc.shared.domain.usecase.auth.*
import com.synapse.social.studioasinc.shared.domain.model.auth.AuthSessionStatus
import dagger.hilt.android.lifecycle.HiltViewModel

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
import android.net.Uri
import io.github.aakira.napier.Napier

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val validateSignInCredentialsUseCase: ValidateSignInCredentialsUseCase,
    private val validateSignUpCredentialsUseCase: ValidateSignUpCredentialsUseCase,
    private val validateResetPasswordEmailUseCase: ValidateResetPasswordEmailUseCase,
    private val validateNewPasswordUseCase: ValidateNewPasswordUseCase,
    private val validateEmailUseCase: ValidateEmailUseCase,
    private val validateUsernameUseCase: ValidateUsernameUseCase,
    private val calculatePasswordStrengthUseCase: CalculatePasswordStrengthUseCase,
    private val checkUsernameAvailabilityUseCase: CheckUsernameAvailabilityUseCase,
    private val signInUseCase: SignInUseCase,
    private val chatRepository: com.synapse.social.studioasinc.shared.domain.repository.ChatRepository,
    private val authRepository: com.synapse.social.studioasinc.shared.domain.repository.AuthRepository,
    private val signUpUseCase: SignUpUseCase,
    private val sendPasswordResetUseCase: SendPasswordResetUseCase,
    private val resetPasswordUseCase: ResetPasswordUseCase,
    private val resendVerificationEmailUseCase: ResendVerificationEmailUseCase,
    private val handleOAuthCallbackUseCase: HandleOAuthCallbackUseCase,
    private val getOAuthUrlUseCase: GetOAuthUrlUseCase,
    private val signInWithOAuthUseCase: SignInWithOAuthUseCase,
    private val signInWithGoogleIdTokenUseCase: SignInWithGoogleIdTokenUseCase,
    private val signInWithPasskeyUseCase: SignInWithPasskeyUseCase,
    private val refreshSessionUseCase: RefreshSessionUseCase,
    private val isEmailVerifiedUseCase: IsEmailVerifiedUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow<AuthUiState>(AuthUiState.SignIn())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private val _navigationEvent = MutableSharedFlow<AuthNavigationEvent>()
    val navigationEvent: SharedFlow<AuthNavigationEvent> = _navigationEvent.asSharedFlow()

    private var cooldownJob: Job? = null
    private val RESEND_COOLDOWN_SECONDS = 60
    private var usernameCheckJob: Job? = null
    private var resetToken: String = ""
    /** Guards onResetPasswordClick() against rapid-tap duplicate requests (TOCTOU on isLoading). */
    private val isResettingPassword = AtomicBoolean(false)

    // Atomic in-flight guard for sign-up requests, preventing rapid-tap duplicate
    // sign-up requests. compareAndSet provides an atomic check-and-set so
    // two rapid-tap callers cannot both pass the guard and launch duplicate
    // signUpUseCase coroutines. Reset with .set(false) in both success and
    // failure paths.
    private val isSigningUp = AtomicBoolean(false)

    // Atomic in-flight guard for password sign-in requests, preventing rapid-tap duplicate
    // sign-in requests. Independent of passkey sign-in guard so the two flows are not
    // mutually blocked. Reset with .set(false) in both success and failure paths.
    private val isSigningIn = AtomicBoolean(false)

    // Atomic in-flight guard for passkey sign-in requests, preventing rapid-tap duplicate
    // passkey sign-in requests. Independent of password sign-in guard so the two flows
    // are not mutually blocked. Reset with .set(false) in both success and failure paths.
    private val isSigningInWithPasskey = AtomicBoolean(false)

    /** Guards onResendVerificationEmail() against rapid-tap duplicate requests (TOCTOU on canResend). */
    private val isResending = AtomicBoolean(false)

/** Guards onOAuthClick() against rapid-tap duplicate OAuth sign-in requests (TOCTOU on isLoading). */
    private val isOAuthInFlight = AtomicBoolean(false)

    /** Guards handleGoogleIdToken() against rapid-tap duplicate Google ID token sign-in requests (TOCTOU on isLoading). */
    private val isGoogleSignInInFlight = AtomicBoolean(false)

    fun onEmailChanged(email: String) {
        val isValid = validateEmailUseCase(email) is ValidationResult.Valid
        _uiState.value = AuthInputHelper.handleEmailChanged(_uiState.value, email, isValid)
    }

    fun onPasswordChanged(password: String) {
        val strength = calculatePasswordStrengthUseCase(password)
        _uiState.value = AuthInputHelper.handlePasswordChanged(_uiState.value, password, strength)
    }

    fun onUsernameChanged(username: String) {
        when (val state = _uiState.value) {
            is AuthUiState.SignUp -> {
                _uiState.value = state.copy(
                    username = username,
                    validationErrors = state.validationErrors - AuthField.USERNAME,
                    isCheckingUsername = true
                )
                checkUsernameAvailability(username)
            }
            else -> {}
        }
    }

    private fun checkUsernameAvailability(username: String) {
        usernameCheckJob?.cancel()
        usernameCheckJob = viewModelScope.launch {
            delay(500) // Debounce
            val validation = validateUsernameUseCase(username)
            if (validation is ValidationResult.Invalid) {
                updateSignUpValidationErrors(AuthField.USERNAME, validation.errorMessage)
                updateSignUpState { copy(isCheckingUsername = false) }
                return@launch
            }

            checkUsernameAvailabilityUseCase(username).fold(
                onSuccess = { isAvailable ->
                    updateSignUpValidationErrors(
                        AuthField.USERNAME,
                        if (isAvailable) null else "Username is already taken"
                    )
                    updateSignUpState { copy(isCheckingUsername = false) }
                },
                onFailure = {
                    updateSignUpState { copy(isCheckingUsername = false) }
                }
            )
        }
    }

    fun onConfirmPasswordChanged(confirmPassword: String) {
         when (val state = _uiState.value) {
            is AuthUiState.ResetPassword -> {
                _uiState.value = state.copy(
                    confirmPassword = confirmPassword,
                    validationErrors = state.validationErrors - AuthField.CONFIRM_PASSWORD
                )
            }
            else -> {}
        }
    }

    fun onSignInClick() {
        val state = _uiState.value as? AuthUiState.SignIn ?: return

        val validation = validateSignInCredentialsUseCase(state.email, state.password)

        if (!validation.isValid) {
            val errors = mutableMapOf<AuthField, String?>()
            validation.emailError?.let { errors[AuthField.EMAIL] = it }
            validation.passwordError?.let { errors[AuthField.PASSWORD] = it }

            _uiState.value = state.copy(validationErrors = errors)
            viewModelScope.launch { UiEventManager.emit(UiEvent.Error("Validation failed")) }
            return
        }

        // Guard against duplicate concurrent sign-in requests from rapid taps.
        if (!isSigningIn.compareAndSet(false, true)) return
        _uiState.value = state.copy(isLoading = true, generalError = null, isErrorDismissed = false)

        viewModelScope.launch {
            try {
                signInUseCase(state.email, state.password).fold(
                    onSuccess = {
                        _uiState.value = state.copy(isLoading = false)
                        _navigationEvent.emit(AuthNavigationEvent.NavigateToMain)
                    },
                    onFailure = { error ->
                        _uiState.value = state.copy(
                            isLoading = false,
                            generalError = error.message ?: "Login failed",
                            isErrorDismissed = false
                        )
                    }
                )
            } finally {
                isSigningIn.set(false)
            }
        }
    }

    fun signInWithPasskey() {
        val state = _uiState.value as? AuthUiState.SignIn ?: return

        // Guard against duplicate concurrent passkey sign-in requests from rapid taps.
        if (!isSigningInWithPasskey.compareAndSet(false, true)) return
        _uiState.value = state.copy(isLoading = true, generalError = null, isErrorDismissed = false)

        viewModelScope.launch {
            try {
                signInWithPasskeyUseCase().fold(
                    onSuccess = {
                        _uiState.value = state.copy(isLoading = false)
                        _navigationEvent.emit(AuthNavigationEvent.NavigateToMain)
                    },
                    onFailure = { error ->
                        _uiState.value = state.copy(
                            isLoading = false,
                            generalError = error.message ?: "Passkey sign-in failed",
                            isErrorDismissed = false
                        )
                    }
                )
            } finally {
                isSigningInWithPasskey.set(false)
            }
        }
    }

    fun onSignUpClick() {
        val state = _uiState.value as? AuthUiState.SignUp ?: return

        val validation = validateSignUpCredentialsUseCase(state.email, state.password, state.username)

        if (!validation.isValid) {
            val errors = mutableMapOf<AuthField, String?>()
            validation.emailError?.let { errors[AuthField.EMAIL] = it }
            validation.passwordError?.let { errors[AuthField.PASSWORD] = it }
            validation.usernameError?.let { errors[AuthField.USERNAME] = it }

            _uiState.value = state.copy(validationErrors = errors)
            viewModelScope.launch { UiEventManager.emit(UiEvent.Error("Validation failed")) }
            return
        }

        if (state.validationErrors[AuthField.USERNAME] != null) return

        if (!isSigningUp.compareAndSet(false, true)) return

        viewModelScope.launch {
            _uiState.value = state.copy(isLoading = true, generalError = null, isErrorDismissed = false)
            try {
                signUpUseCase(state.email, state.password, state.username).fold(
                    onSuccess = {
                        // Apply to current state (not the stale `state` snapshot captured above)
                        // so concurrent username-check results are not silently overwritten.
                        updateSignUpState { copy(isLoading = false, showSuccessDialog = true) }
                    },
                    onFailure = { error ->
                        updateSignUpState { copy(
                            isLoading = false,
                            generalError = error.message ?: "Registration failed",
                            isErrorDismissed = false
                        ) }
                    }
                )
            } finally {
                isSigningUp.set(false)
            }
        }
    }

    fun onDismissGeneralError() {
        when (val state = _uiState.value) {
            is AuthUiState.SignIn -> _uiState.value = state.copy(isErrorDismissed = true)
            is AuthUiState.SignUp -> _uiState.value = state.copy(isErrorDismissed = true)
            else -> {}
        }
    }

    fun onForgotPasswordClick() {
        _uiState.value = AuthUiState.ForgotPassword()
        viewModelScope.launch { _navigationEvent.emit(AuthNavigationEvent.NavigateToForgotPassword) }
    }

    fun onResetPasswordClick() {
         val state = _uiState.value as? AuthUiState.ForgotPassword ?: return
         val validation = validateResetPasswordEmailUseCase(state.email)

         if (!validation.isValid) {
             _uiState.value = state.copy(validationErrors = mapOf(AuthField.EMAIL to validation.emailError))
             return
         }

         if (!isResettingPassword.compareAndSet(false, true)) return
         _uiState.value = state.copy(isLoading = true, generalError = null, isErrorDismissed = false)

         viewModelScope.launch {
             try {
                 sendPasswordResetUseCase(state.email).fold(
                     onSuccess = {
                         _uiState.value = state.copy(isEmailSent = true)
                     },
                  onFailure = { error ->
                    _uiState.value = state.copy(
                        generalError = error.message ?: "Failed to send reset email"
                    )
                  }
                )
             } finally {
                 val current = _uiState.value
                 if (current is AuthUiState.ForgotPassword) {
                     _uiState.value = current.copy(isLoading = false)
                 }
                 isResettingPassword.set(false)
             }
         }
    }

    fun onResendVerificationEmail() {
        val state = _uiState.value as? AuthUiState.EmailVerification ?: return
        if (!state.canResend) return
        // Atomic in-flight guard: close the TOCTOU window where two rapid taps both see
        // canResend == true before either sets the flag, firing duplicate resend requests.
        if (!isResending.compareAndSet(false, true)) return

        // Mark loading synchronously before launching so the UI reflects the in-flight state
        // immediately and a second tap cannot slip through before the flag is raised.
        _uiState.value = state.copy(isLoading = true)

        viewModelScope.launch {
            try {
                resendVerificationEmailUseCase(state.email).fold(
                    onSuccess = {
                        // Read live state inside the coroutine to avoid silently regressing
                        // concurrent UI changes made between guard and launch (TOCTOU).
                        _uiState.update { current ->
                            if (current is AuthUiState.EmailVerification) {
                                current.copy(isLoading = false, isResent = true)
                            } else current
                        }
                        startResendCooldown()
                    },
                    onFailure = { error ->
                        _uiState.update { current ->
                            if (current is AuthUiState.EmailVerification) {
                                current.copy(isLoading = false)
                            } else current
                        }
                        viewModelScope.launch { UiEventManager.emit(UiEvent.Error(error.message ?: "Error")) }
                    }
                )
            } finally {
                isResending.set(false)
            }
        }
    }

    /**
     * Opens an external URL through [AuthNavigationEvent.OpenUrl], so screens in the auth flow do
     * not build their own intents and every URL is opened the same way.
     */
    fun openUrl(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch { _navigationEvent.emit(AuthNavigationEvent.OpenUrl(url)) }
    }

    fun onOAuthClick(provider: String) {
        // Guard against duplicate concurrent OAuth sign-in requests from rapid taps.
        if (!isOAuthInFlight.compareAndSet(false, true)) return

        val state = _uiState.value
        when (state) {
            is AuthUiState.SignIn -> _uiState.value = state.copy(isLoading = true, generalError = null)
            is AuthUiState.SignUp -> _uiState.value = state.copy(isLoading = true, generalError = null)
            else -> {}
        }

        viewModelScope.launch {
            try {
                if (provider.equals("Google", ignoreCase = true)) {
                    _navigationEvent.emit(AuthNavigationEvent.InitiateGoogleSignIn)
                    // isOAuthInFlight stays true until handleGoogleIdToken() resolves the sign-in.
                } else {
                    getOAuthUrlUseCase(provider, Constants.AUTH_REDIRECT_URL).fold(
                        onSuccess = { url ->
                            _navigationEvent.emit(AuthNavigationEvent.OpenUrl(url))
                        },
                        onFailure = { e ->
                            val currentState = _uiState.value
                            when (currentState) {
                                is AuthUiState.SignIn -> _uiState.value = currentState.copy(
                                    isLoading = false,
                                    generalError = "OAuth sign-in failed: ${e.message ?: "unknown error"}"
                                )
                                is AuthUiState.SignUp -> _uiState.value = currentState.copy(
                                    isLoading = false,
                                    generalError = "OAuth sign-in failed: ${e.message ?: "unknown error"}"
                                )
                                else -> {}
                            }
                        }
                    )
                }
            } finally {
                if (!provider.equals("Google", ignoreCase = true)) {
                    isOAuthInFlight.set(false)
                    val currentState = _uiState.value
                    when (currentState) {
                        is AuthUiState.SignIn -> _uiState.value = currentState.copy(isLoading = false)
                        is AuthUiState.SignUp -> _uiState.value = currentState.copy(isLoading = false)
                        else -> {}
                    }
                }
            }
        }
    }

    fun handleGoogleIdToken(idToken: String) {
        // Guard against duplicate concurrent Google ID token sign-in requests from rapid
        // callback invocations (TOCTOU on isLoading).
        if (!isGoogleSignInInFlight.compareAndSet(false, true)) return

        viewModelScope.launch {
            try {
                val state = _uiState.value
                _uiState.value = AuthInputHelper.handleGoogleIdTokenLoading(state)

                signInWithGoogleIdTokenUseCase(idToken).fold(
                    onSuccess = {
                        isOAuthInFlight.set(false)
                        val currentState = _uiState.value
                        when (currentState) {
                            is AuthUiState.SignIn -> _uiState.value = currentState.copy(isLoading = false)
                            is AuthUiState.SignUp -> _uiState.value = currentState.copy(isLoading = false)
                            else -> {}
                        }
                        _navigationEvent.emit(AuthNavigationEvent.NavigateToMain)
                    },
                    onFailure = { error ->
                        isOAuthInFlight.set(false)
                        _uiState.value = AuthInputHelper.handleGoogleIdTokenFailure(
                            _uiState.value,
                            error.message ?: "Google Sign-In failed"
                        )
                    }
                )
            } finally {
                isGoogleSignInInFlight.set(false)
            }
        }
    }
    
    fun handleGoogleSignInError(errorMessage: String) {
        isOAuthInFlight.set(false)
        _uiState.value = AuthInputHelper.handleGoogleSignInError(_uiState.value, errorMessage)
    }

    fun showSignUpScreen() {
        val current = _uiState.value
        if (current !is AuthUiState.SignUp) {
            _uiState.value = AuthUiState.SignUp(
                email = (current as? AuthUiState.SignIn)?.email ?: "",
                password = (current as? AuthUiState.SignIn)?.password ?: "",
                isEmailValid = (current as? AuthUiState.SignIn)?.isEmailValid ?: false
            )
        }
    }

    fun showSignInScreen() {
        val current = _uiState.value
        if (current !is AuthUiState.SignIn) {
            _uiState.value = AuthUiState.SignIn(
                email = (current as? AuthUiState.SignUp)?.email ?: "",
                password = (current as? AuthUiState.SignUp)?.password ?: "",
                isEmailValid = (current as? AuthUiState.SignUp)?.isEmailValid ?: false
            )
        }
    }

    fun handleDeepLink(uri: Uri?) {
        val deepLink = AuthOAuthHelper.parseDeepLink(uri) ?: return
        
        Napier.d("Processing OAuth callback with type: ${deepLink.type}", tag = "AuthViewModel")

        viewModelScope.launch {
            handleOAuthCallbackUseCase(deepLink).fold(
                onSuccess = {
                    if (deepLink.type == "recovery") {
                        resetToken = deepLink.accessToken ?: deepLink.code ?: ""
                        _uiState.value = AuthUiState.ResetPassword()
                        _navigationEvent.emit(AuthNavigationEvent.NavigateToResetPassword(resetToken))
                    } else {
                        _navigationEvent.emit(AuthNavigationEvent.NavigateToMain)
                    }
                },
                onFailure = { e ->
                     _uiState.value = AuthUiState.SignIn()
                     viewModelScope.launch { UiEventManager.emit(UiEvent.Error(e.message ?: "Error")) }
                }
            )
        }
    }

    init {
        observeAuthStatus()
    }

    private fun observeAuthStatus() {
        viewModelScope.launch {
            authRepository.sessionStatus.collect { status ->
                if (status == AuthSessionStatus.NOT_AUTHENTICATED) {
                    chatRepository.clearLocalCache()
                }
            }
        }
    }


    fun onBackToSignInClick() {
        _uiState.value = AuthUiState.SignIn()
        viewModelScope.launch { _navigationEvent.emit(AuthNavigationEvent.NavigateToSignIn) }
    }

    fun onToggleModeClick() {
        when (val current = _uiState.value) {
            is AuthUiState.SignIn -> {
                _uiState.value = AuthUiState.SignUp(
                    email = current.email,
                    password = current.password,
                    isEmailValid = current.isEmailValid
                )
            }
            is AuthUiState.SignUp -> {
                _uiState.value = AuthUiState.SignIn(
                    email = current.email,
                    password = current.password,
                    isEmailValid = current.isEmailValid
                )
            }
            else -> {
                _uiState.value = AuthUiState.SignIn()
            }
        }
    }

    private fun startResendCooldown() {
        viewModelScope.startResendCooldownExt(
            _uiState,
            RESEND_COOLDOWN_SECONDS,
            cooldownJob
        ) { job ->
            cooldownJob = job
        }
    }

    private suspend fun checkEmailVerification(email: String) {
        viewModelScope.checkEmailVerificationExt(
            _uiState,
            refreshSessionUseCase,
            isEmailVerifiedUseCase,
            _navigationEvent
        )
    }

    private inline fun updateSignUpState(block: AuthUiState.SignUp.() -> AuthUiState.SignUp) {
        val state = _uiState.value as? AuthUiState.SignUp ?: return
        _uiState.value = state.block()
    }

    private fun updateSignUpValidationErrors(field: AuthField, error: String?) {
        val state = _uiState.value as? AuthUiState.SignUp ?: return
        val newErrors = if (error == null) state.validationErrors - field else state.validationErrors + (field to error)
        _uiState.value = state.copy(validationErrors = newErrors)
    }

    fun onDismissSuccessDialog() {
        val state = _uiState.value as? AuthUiState.SignUp ?: return
        viewModelScope.launch {
            _uiState.value = AuthUiState.EmailVerification(email = state.email)
            _navigationEvent.emit(AuthNavigationEvent.NavigateToEmailVerification(state.email))
            startResendCooldown()
            checkEmailVerification(state.email)
        }
    }

    override fun onCleared() {
        super.onCleared()
        cooldownJob?.cancel()
        usernameCheckJob?.cancel()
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

        viewModelScope.launch {
            _uiState.value = state.copy(isLoading = true)
            resetPasswordUseCase(state.password, resetToken).fold(
                onSuccess = {
                    _uiState.value = state.copy(isLoading = false)
                    resetToken = ""
                    _navigationEvent.emit(AuthNavigationEvent.NavigateToSignIn)
                },
                onFailure = { error ->
                    _uiState.value = state.copy(
                        isLoading = false,
                        validationErrors = mapOf(AuthField.PASSWORD to error.message)
                    )
                }
            )
        }
    }
}
