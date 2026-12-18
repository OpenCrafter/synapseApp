package com.synapse.social.studioasinc.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.shared.data.repository.AccountRepository
import com.synapse.social.studioasinc.shared.domain.repository.AuthRepository
import com.synapse.social.studioasinc.shared.domain.model.auth.SocialProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

@HiltViewModel
class AccountSettingsViewModel @Inject constructor(
    private val accountRepository: AccountRepository,
    private val authRepository: AuthRepository
) : ViewModel() {

    private val _linkedAccounts = MutableStateFlow(LinkedAccountsState())
    val linkedAccounts: StateFlow<LinkedAccountsState> = _linkedAccounts.asStateFlow()

    private val _securityNotificationsEnabled = MutableStateFlow(true)
    val securityNotificationsEnabled: StateFlow<Boolean> = _securityNotificationsEnabled.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    // Per-method atomic in-flight guards: independent account operations are never blocked by
    // each other, and each guard is released even if viewModelScope is cancelled before the
    // coroutine body runs (which would otherwise leak the guard at true).
    private val toggleSecurityNotificationsGuard = AtomicBoolean(false)
    private val connectSocialAccountGuard = AtomicBoolean(false)
    private val disconnectSocialAccountGuard = AtomicBoolean(false)
    private val changeEmailGuard = AtomicBoolean(false)
    private val changePasswordGuard = AtomicBoolean(false)
    private val deleteAccountGuard = AtomicBoolean(false)

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _showChangeEmailDialog = MutableStateFlow(false)
    val showChangeEmailDialog: StateFlow<Boolean> = _showChangeEmailDialog.asStateFlow()

    private val _showChangePasswordDialog = MutableStateFlow(false)
    val showChangePasswordDialog: StateFlow<Boolean> = _showChangePasswordDialog.asStateFlow()

    private val _showDeleteAccountDialog = MutableStateFlow(false)
    val showDeleteAccountDialog: StateFlow<Boolean> = _showDeleteAccountDialog.asStateFlow()

    init {
        loadLinkedAccounts()
        loadSecurityNotificationsSettings()
    }

    private fun loadSecurityNotificationsSettings() {
        viewModelScope.launch {
            accountRepository.getSecurityNotificationsEnabled()
                .onSuccess { enabled ->
                    _securityNotificationsEnabled.value = enabled
                }
                .onFailure { e ->
                    android.util.Log.e("AccountSettingsViewModel", "Failed to load security notifications settings", e)
                }
        }
    }

    fun toggleSecurityNotifications(enabled: Boolean) {
        if (_isLoading.value) return
        _isLoading.update { true }
        viewModelScope.launch {
            if (!toggleSecurityNotificationsGuard.compareAndSet(false, true)) return@launch
            try {
                _isLoading.value = true
                // Optimistic update
                _securityNotificationsEnabled.value = enabled

                val result = accountRepository.setSecurityNotificationsEnabled(enabled)
                result.onFailure { e ->
                    // Revert on failure
                    _securityNotificationsEnabled.value = !enabled
                    android.util.Log.e("AccountSettingsViewModel", "Failed to update security notifications", e)
                    _error.value = "Failed to update security notifications"
                }
            } finally {
                _isLoading.value = false
                toggleSecurityNotificationsGuard.set(false)
            }
        }
    }

    private fun loadLinkedAccounts() {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                accountRepository.getLinkedIdentities()
                    .onSuccess { providers ->
                        _linkedAccounts.value = LinkedAccountsState(
                            googleLinked = providers.contains("google"),
                            facebookLinked = providers.contains("facebook"),
                            appleLinked = providers.contains("apple")
                        )
                        android.util.Log.d("AccountSettingsViewModel", "Loaded ${providers.size} linked accounts")
                        _isLoading.value = false
                    }
                    .onFailure { e ->
                        android.util.Log.e("AccountSettingsViewModel", "Failed to load linked accounts", e)
                        _error.value = "Failed to load linked accounts: ${e.message}"
                        _isLoading.value = false
                    }
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun connectSocialAccount(provider: SocialProvider) {
        if (_isLoading.value) return
        _isLoading.update { true }
        viewModelScope.launch {
            if (!connectSocialAccountGuard.compareAndSet(false, true)) return@launch
            try {
                _isLoading.value = true
                _error.value = null

                accountRepository.linkIdentity(provider)
                    .onSuccess {
                        loadLinkedAccounts()
                    }
                    .onFailure { e ->
                        android.util.Log.e("AccountSettingsViewModel", "Failed to connect $provider", e)
                        _error.value = "Failed to connect ${provider.displayName}: ${e.message}"
                    }
            } finally {
                _isLoading.value = false
                connectSocialAccountGuard.set(false)
            }
        }
    }

    fun disconnectSocialAccount(provider: SocialProvider) {
        if (_isLoading.value) return
        _isLoading.update { true }
        viewModelScope.launch {
            if (!disconnectSocialAccountGuard.compareAndSet(false, true)) return@launch
            try {
                _isLoading.value = true
                _error.value = null

                accountRepository.unlinkIdentity(provider)
                    .onSuccess {
                        loadLinkedAccounts()
                    }
                    .onFailure { e ->
                        android.util.Log.e("AccountSettingsViewModel", "Failed to disconnect $provider", e)
                        _error.value = "Failed to disconnect ${provider.displayName}: ${e.message}"
                    }
            } finally {
                _isLoading.value = false
                disconnectSocialAccountGuard.set(false)
            }
        }
    }

    fun showChangeEmailDialog() {
        _showChangeEmailDialog.value = true
    }

    fun dismissChangeEmailDialog() {
        _showChangeEmailDialog.value = false
        _error.value = null
    }

    fun changeEmail(newEmail: String, password: String) {
        if (_isLoading.value) return
        _isLoading.update { true }
        viewModelScope.launch {
            if (!changeEmailGuard.compareAndSet(false, true)) return@launch
            try {
                _isLoading.value = true
                _error.value = null

                if (!isValidEmail(newEmail)) {
                    _error.value = "Invalid email format"
                    return@launch
                }

                if (password.isBlank()) {
                    _error.value = "Password is required"
                    return@launch
                }

                val currentEmail = authRepository.getCurrentUserEmail()
                if (currentEmail == null) {
                    _error.value = "User email not found. Please sign in again."
                    return@launch
                }

                // Verify password by re-authenticating
                authRepository.signIn(currentEmail, password)
                    .onSuccess {
                        android.util.Log.d("AccountSettingsViewModel", "Password verified, initiating email change")
                        accountRepository.changeEmail(newEmail)
                            .onSuccess {
                                _showChangeEmailDialog.value = false
                            }
                            .onFailure { e ->
                                android.util.Log.e("AccountSettingsViewModel", "Failed to change email", e)
                                _error.value = "Failed to change email: ${e.message}"
                            }
                    }
                    .onFailure { e ->
                        android.util.Log.e("AccountSettingsViewModel", "Failed to verify password", e)
                        if (e?.message?.contains("invalid", ignoreCase = true) == true ||
                            e?.message?.contains("credential", ignoreCase = true) == true) {
                            _error.value = "Incorrect password"
                        } else {
                            _error.value = "Failed to verify password: ${e?.message}"
                        }
                    }
            } finally {
                _isLoading.value = false
                changeEmailGuard.set(false)
            }
        }
    }

    fun showChangePasswordDialog() {
        _showChangePasswordDialog.value = true
    }

    fun dismissChangePasswordDialog() {
        _showChangePasswordDialog.value = false
        _error.value = null
    }

    fun changePassword(currentPassword: String, newPassword: String, confirmPassword: String) {
        if (_isLoading.value) return
        _isLoading.update { true }
        viewModelScope.launch {
            if (!changePasswordGuard.compareAndSet(false, true)) return@launch
            try {
                _isLoading.value = true
                _error.value = null

                if (currentPassword.isBlank()) {
                    _error.value = "Current password is required"
                    return@launch
                }

                if (newPassword.length < 8) {
                    _error.value = "New password must be at least 8 characters"
                    return@launch
                }

                if (newPassword != confirmPassword) {
                    _error.value = "Passwords do not match"
                    return@launch
                }

                val email = authRepository.getCurrentUserEmail()
                if (email == null) {
                    _error.value = "User email not found. Please sign in again."
                    return@launch
                }

                // Verify current password
                authRepository.signIn(email, currentPassword)
                    .onSuccess {
                        authRepository.updatePassword(newPassword, currentPassword)
                            .onSuccess {
                                android.util.Log.d("AccountSettingsViewModel", "Password changed successfully")
                                _showChangePasswordDialog.value = false
                            }
                            .onFailure { e ->
                                android.util.Log.e("AccountSettingsViewModel", "Failed to change password", e)
                                _error.value = "Failed to change password: ${e.message}"
                            }
                    }
                    .onFailure { e ->
                        android.util.Log.e("AccountSettingsViewModel", "Failed to verify password", e)
                        if (e.message?.contains("invalid", ignoreCase = true) == true ||
                            e.message?.contains("credential", ignoreCase = true) == true) {
                            _error.value = "Incorrect current password"
                        } else {
                            _error.value = "Failed to verify password: ${e?.message}"
                        }
                    }
            } finally {
                _isLoading.value = false
                changePasswordGuard.set(false)
            }
        }
    }

    fun calculatePasswordStrength(password: String): Int {
        var strength = 0
        if (password.length >= 8) strength++
        if (password.length >= 12) strength++
        if (password.any { it.isUpperCase() } && password.any { it.isLowerCase() }) strength++
        if (password.any { it.isDigit() }) strength++
        if (password.any { !it.isLetterOrDigit() }) strength++
        return strength.coerceIn(0, 4)
    }

    fun showDeleteAccountDialog() {
        _showDeleteAccountDialog.value = true
    }

    fun dismissDeleteAccountDialog() {
        _showDeleteAccountDialog.value = false
        _error.value = null
    }

    fun deleteAccount(confirmationText: String) {
        if (_isLoading.value) return
        _isLoading.update { true }
        viewModelScope.launch {
            if (!deleteAccountGuard.compareAndSet(false, true)) return@launch
            try {
                _isLoading.value = true
                _error.value = null

                if (confirmationText != DELETE_ACCOUNT_CONFIRMATION) {
                    _error.value = "Please type the exact confirmation phrase"
                    return@launch
                }

                android.util.Log.d("AccountSettingsViewModel", "Deleting account")

                accountRepository.deleteAccount()
                    .onSuccess {
                        _showDeleteAccountDialog.value = false
                    }
                    .onFailure { e ->
                        android.util.Log.e("AccountSettingsViewModel", "Failed to delete account", e)
                        _error.value = "Failed to delete account: ${e.message}"
                    }
            } finally {
                _isLoading.value = false
                deleteAccountGuard.set(false)
            }
        }
    }

    private fun isValidEmail(email: String): Boolean {
        // Simple regex for email validation
        val emailRegex = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+$")
        return emailRegex.matches(email)
    }

    fun clearError() {
        _error.value = null
    }

    companion object {
        const val DELETE_ACCOUNT_CONFIRMATION = "DELETE MY ACCOUNT"
    }
}

data class LinkedAccountsState(
    val googleLinked: Boolean = false,
    val facebookLinked: Boolean = false,
    val appleLinked: Boolean = false
)
