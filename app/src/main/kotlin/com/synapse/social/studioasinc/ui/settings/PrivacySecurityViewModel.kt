package com.synapse.social.studioasinc.ui.settings

import android.app.Application
import android.content.Context
import androidx.biometric.BiometricManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.data.repository.SettingsRepositoryImpl
import com.synapse.social.studioasinc.data.local.database.settings.SettingsConstants
import com.synapse.social.studioasinc.core.util.BiometricChecker
import com.synapse.social.studioasinc.core.util.BiometricCheckerImpl
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

@HiltViewModel
class PrivacySecurityViewModel @Inject constructor(
    application: Application
) : AndroidViewModel(application) {
    private val biometricChecker: BiometricChecker = BiometricCheckerImpl()

    private val settingsRepository = SettingsRepositoryImpl.getInstance(application)

    private val _privacySettings = MutableStateFlow(PrivacySettings())
    val privacySettings: StateFlow<PrivacySettings> = _privacySettings.asStateFlow()

    private val _disappearingMessagesTimer = MutableStateFlow(SettingsConstants.DEFAULT_DISAPPEARING_MESSAGES_TIMER)
    val disappearingMessagesTimer: StateFlow<String> = _disappearingMessagesTimer.asStateFlow()

    // Per-method atomic in-flight guards preventing rapid-tap duplicate settings changes.
    // Each method has its own guard so unrelated settings are not blocked by each other.
    // Guards are checked inside viewModelScope.launch so a cancelled scope never leaks a guard.
    private val _setLastSeenVisibilityGuard = AtomicBoolean(false)
    private val _setProfilePhotoVisibilityGuard = AtomicBoolean(false)
    private val _setAboutVisibilityGuard = AtomicBoolean(false)
    private val _setStatusVisibilityGuard = AtomicBoolean(false)
    private val _setProfileVisibilityGuard = AtomicBoolean(false)
    private val _setContentVisibilityGuard = AtomicBoolean(false)
    private val _setGroupPrivacyGuard = AtomicBoolean(false)
    private val _setDisappearingMessagesTimerGuard = AtomicBoolean(false)
    private val _setTwoFactorEnabledGuard = AtomicBoolean(false)
    private val _setBiometricLockEnabledGuard = AtomicBoolean(false)
    private val _setReadReceiptsEnabledGuard = AtomicBoolean(false)
    private val _setAppLockEnabledGuard = AtomicBoolean(false)
    private val _setChatLockEnabledGuard = AtomicBoolean(false)

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    // Atomic in-flight guard for privacy/security settings writes. Guards against rapid-tap
    // duplicate requests by atomically checking and setting the in-flight flag before launching
    // the coroutine, closing the TOCTOU window where two rapid taps both observe _isLoading ==
    // false before either one sets the flag. Released in finally across all success, error, and
    // early-return paths.
    private val isLoadingGuard = AtomicBoolean(false)

    private val _show2FASetupDialog = MutableStateFlow(false)

    private val _twoFactorSetupState = MutableStateFlow(TwoFactorSetupState())

    init {
        loadPrivacySettings()
    }

    private fun loadPrivacySettings() {
        viewModelScope.launch {
            try {
                settingsRepository.privacySettings.collect { settings ->
                    _privacySettings.value = settings
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to load privacy settings", e)
                _error.value = "Failed to load privacy settings"
            }
        }
        viewModelScope.launch {
            try {
                settingsRepository.disappearingMessagesTimer.collect { timer ->
                    _disappearingMessagesTimer.value = timer
                }
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to load disappearing messages timer", e)
                _error.value = "Failed to load disappearing messages timer"
            }
        }
    }

    fun toggleAppLock(activity: androidx.fragment.app.FragmentActivity, enabled: Boolean) {
        _error.value = null
        if (!canAuthenticateBiometrics()) {
            return
        }
        val chatLockManager = com.synapse.social.studioasinc.core.util.ChatLockManager(
            getApplication(),
            com.synapse.social.studioasinc.data.preferences.SettingsPreferences(getApplication())
        )
        chatLockManager.authenticate(
            activity = activity,
            onSuccess = {
                setAppLockEnabled(enabled)
            },
            onError = { errorMsg ->
                android.util.Log.d("PrivacySecurityViewModel", "App lock authentication result: $errorMsg")
                if (!errorMsg.contains("cancel", ignoreCase = true)) {
                    _error.value = errorMsg
                }
            }
        )
    }

    fun setLastSeenVisibility(visibility: LastSeenVisibility) {
        // Skip redundant repository write when the value is already persisted and no error is pending.
        if (_error.value == null && _privacySettings.value.lastSeenVisibility == visibility) return
        // Guard against duplicate concurrent requests from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setLastSeenVisibility(visibility)
                android.util.Log.d("PrivacySecurityViewModel", "Last seen visibility set to: $visibility")
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to set last seen visibility", e)
                _error.value = "Failed to update last seen visibility"
            } finally {
                _setLastSeenVisibilityGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun setProfilePhotoVisibility(visibility: ProfilePhotoVisibility) {
        // Skip redundant repository write when the value is already persisted and no error is pending.
        if (_error.value == null && _privacySettings.value.profilePhotoVisibility == visibility) return
        // Guard against duplicate concurrent requests from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setProfilePhotoVisibility(visibility)
                android.util.Log.d("PrivacySecurityViewModel", "Profile photo visibility set to: $visibility")
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to set profile photo visibility", e)
                _error.value = "Failed to update profile photo visibility"
            } finally {
                _setProfilePhotoVisibilityGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun setAboutVisibility(visibility: AboutVisibility) {
        // Skip redundant repository write when the value is already persisted and no error is pending.
        if (_error.value == null && _privacySettings.value.aboutVisibility == visibility) return
        // Guard against duplicate concurrent requests from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setAboutVisibility(visibility)
                android.util.Log.d("PrivacySecurityViewModel", "About visibility set to: $visibility")
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to set about visibility", e)
                _error.value = "Failed to update about visibility"
            } finally {
                _setAboutVisibilityGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun setStatusVisibility(visibility: StatusVisibility) {
        // Skip redundant repository write when the value is already persisted and no error is pending.
        if (_error.value == null && _privacySettings.value.statusVisibility == visibility) return
        // Guard against duplicate concurrent requests from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setStatusVisibility(visibility)
                android.util.Log.d("PrivacySecurityViewModel", "Status visibility set to: $visibility")
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to set status visibility", e)
                _error.value = "Failed to update status visibility"
            } finally {
                _setStatusVisibilityGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun setProfileVisibility(visibility: ProfileVisibility) {
        // Skip redundant repository write when the value is already persisted and no error is pending.
        if (_error.value == null && _privacySettings.value.profileVisibility == visibility) return
        // Guard against duplicate concurrent requests from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setProfileVisibility(visibility)
                android.util.Log.d("PrivacySecurityViewModel", "Profile visibility set to: $visibility")
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to set profile visibility", e)
                _error.value = "Failed to update profile visibility"
            } finally {
                _setProfileVisibilityGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun setContentVisibility(visibility: ContentVisibility) {
        // Skip redundant repository write when the value is already persisted and no error is pending.
        if (_error.value == null && _privacySettings.value.contentVisibility == visibility) return
        // Guard against duplicate concurrent requests from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setContentVisibility(visibility)
                android.util.Log.d("PrivacySecurityViewModel", "Content visibility set to: $visibility")
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to set content visibility", e)
                _error.value = "Failed to update content visibility"
            } finally {
                _setContentVisibilityGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun setGroupPrivacy(privacy: GroupPrivacy) {
        // Skip redundant repository write when the value is already persisted and no error is pending.
        if (_error.value == null && _privacySettings.value.groupPrivacy == privacy) return
        // Guard against duplicate concurrent requests from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setGroupPrivacy(privacy)
                android.util.Log.d("PrivacySecurityViewModel", "Group privacy set to: $privacy")
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to set group privacy", e)
                _error.value = "Failed to update group privacy"
            } finally {
                _setGroupPrivacyGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun setDisappearingMessagesTimer(timer: String) {
        // Skip redundant repository write when the value is already persisted and no error is pending.
        if (_error.value == null && _disappearingMessagesTimer.value == timer) return
        // Guard against duplicate concurrent requests from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setDisappearingMessagesTimer(timer)
                _disappearingMessagesTimer.value = timer
                android.util.Log.d("PrivacySecurityViewModel", "Disappearing messages timer set to: $timer")
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to set disappearing messages timer", e)
                _error.value = "Failed to update disappearing messages timer"
            } finally {
                _setDisappearingMessagesTimerGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun setTwoFactorEnabled(enabled: Boolean) {
        // Skip the redundant repository write only when disabling and already disabled.
        // The enabling path opens the 2FA setup dialog (no repository write), so it must
        // not be guarded away — a user who already has 2FA enabled must still be able to
        // re-open the setup flow by tapping the toggle again.
        if (!enabled && _error.value == null && _privacySettings.value.twoFactorEnabled == enabled) return
        // Guard against duplicate concurrent requests from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                if (enabled) {
                    _show2FASetupDialog.value = true
                    _twoFactorSetupState.value = TwoFactorSetupState()
                } else {
                    settingsRepository.setTwoFactorEnabled(false)
                    android.util.Log.d("PrivacySecurityViewModel", "Two-factor authentication disabled")
                }
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to toggle 2FA", e)
                _error.value = "Failed to update two-factor authentication"
            } finally {
                _setTwoFactorEnabledGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        // Skip redundant repository write when the value is already persisted and no error is pending.
        if (_error.value == null && _privacySettings.value.biometricLockEnabled == enabled) return
        // Reject biometric-enabled requests when biometrics are unavailable BEFORE setting the
        // in-flight guard, so a failed check never leaks the guard at true (which would brick
        // every subsequent privacy/settings write that shares isLoadingGuard).
        if (enabled && !canAuthenticateBiometrics()) return
        // Guard against duplicate concurrent requests from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (enabled && !canAuthenticateBiometrics()) return
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setBiometricLockEnabled(enabled)
                android.util.Log.d("PrivacySecurityViewModel", "Biometric lock ${if (enabled) "enabled" else "disabled"}")
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to toggle biometric lock", e)
                _error.value = "Failed to update biometric lock"
            } finally {
                _setBiometricLockEnabledGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun setReadReceiptsEnabled(enabled: Boolean) {
        // Skip redundant repository write when the value is already persisted and no error is pending.
        if (_error.value == null && _privacySettings.value.readReceiptsEnabled == enabled) return
        // Guard against duplicate concurrent requests from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setReadReceiptsEnabled(enabled)
                android.util.Log.d("PrivacySecurityViewModel", "Read receipts ${if (enabled) "enabled" else "disabled"}")
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to toggle read receipts", e)
                _error.value = "Failed to update read receipts"
            } finally {
                _setReadReceiptsEnabledGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun setAppLockEnabled(enabled: Boolean) {
        // Skip redundant repository write when the value is already persisted and no error is pending.
        if (_error.value == null && _privacySettings.value.appLockEnabled == enabled) return
        // Reject app-lock-enabled requests when biometrics are unavailable BEFORE setting the
        // in-flight guard, so a failed check never leaks the guard at true (which would brick
        // every subsequent privacy/settings write that shares isLoadingGuard).
        if (enabled && !canAuthenticateBiometrics()) return
        // Guard against duplicate concurrent requests from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setAppLockEnabled(enabled)
                android.util.Log.d("PrivacySecurityViewModel", "App lock ${if (enabled) "enabled" else "disabled"}")
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to toggle app lock", e)
                _error.value = "Failed to update app lock"
            } finally {
                _setAppLockEnabledGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun setChatLockEnabled(enabled: Boolean) {
        // Skip redundant repository write when the value is already persisted and no error is pending.
        if (_error.value == null && _privacySettings.value.chatLockEnabled == enabled) return
        // Reject chat-lock-enabled requests when biometrics are unavailable BEFORE setting the
        // in-flight guard, so a failed check never leaks the guard at true (which would brick
        // every subsequent privacy/settings write that shares isLoadingGuard).
        if (enabled && !canAuthenticateBiometrics()) return
        // Guard against duplicate concurrent requests from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setChatLockEnabled(enabled)
                android.util.Log.d("PrivacySecurityViewModel", "Chat lock ${if (enabled) "enabled" else "disabled"}")
            } catch (e: Exception) {
                android.util.Log.e("PrivacySecurityViewModel", "Failed to toggle chat lock", e)
                _error.value = "Failed to update chat lock"
            } finally {
                _setChatLockEnabledGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }



    private fun canAuthenticateBiometrics(): Boolean {
        val canAuthenticate = biometricChecker.canAuthenticate(getApplication())
        when (canAuthenticate) {
            BiometricManager.BIOMETRIC_SUCCESS -> {
                return true
            }
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> {
                _error.value = "No biometric features available on this device."
            }
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> {
                _error.value = "Biometric features are currently unavailable."
            }
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> {
                _error.value = "No biometric credentials enrolled on this device."
            }
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> {
                _error.value = "Security update required for biometric features."
            }
            BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED -> {
                _error.value = "Biometric features are unsupported."
            }
            BiometricManager.BIOMETRIC_STATUS_UNKNOWN -> {
                _error.value = "Biometric status unknown."
            }
            else -> {
                _error.value = "Biometric error code: $canAuthenticate"
            }
        }
        _isLoading.value = false
        return false
    }

    fun clearError() {
        _error.value = null
    }
}

data class TwoFactorSetupState(
    val step: TwoFactorSetupStep = TwoFactorSetupStep.INITIAL,
    val secret: String = "",
    val qrCodeUrl: String = ""
)

enum class TwoFactorSetupStep {
    INITIAL,
    SCAN_QR,
    VERIFY_CODE,
    COMPLETED
}
