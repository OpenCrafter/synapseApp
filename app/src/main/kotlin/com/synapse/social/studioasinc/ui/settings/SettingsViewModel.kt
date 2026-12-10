package com.synapse.social.studioasinc.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.data.local.database.StorageMigration
import com.synapse.social.studioasinc.shared.domain.repository.AuthRepository
import com.synapse.social.studioasinc.domain.usecase.user.GetUserByIdUseCase
import com.synapse.social.studioasinc.domain.model.User
import com.synapse.social.studioasinc.shared.domain.model.MediaType
import com.synapse.social.studioasinc.shared.domain.model.StorageConfig
import com.synapse.social.studioasinc.shared.domain.model.StorageProvider
import com.synapse.social.studioasinc.shared.domain.repository.StorageRepository
import com.synapse.social.studioasinc.shared.domain.usecase.GetStorageConfigUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.UpdateStorageProviderUseCase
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
class SettingsViewModel @Inject constructor(
    private val getStorageConfigUseCase: GetStorageConfigUseCase,
    private val updateStorageProviderUseCase: UpdateStorageProviderUseCase,
    private val storageRepository: StorageRepository,
    private val storageMigration: StorageMigration,
    private val authRepository: AuthRepository,
    private val getUserByIdUseCase: GetUserByIdUseCase,
    private val resetE2EUseCase: com.synapse.social.studioasinc.shared.domain.usecase.chat.ResetE2EUseCase
) : ViewModel() {

    private val _isResettingE2EE = MutableStateFlow(false)
    val isResettingE2EE: StateFlow<Boolean> = _isResettingE2EE.asStateFlow()

    // Atomic in-flight guard for resetE2EE, preventing rapid-tap duplicate requests.
    private val _isResettingE2EEGuard = AtomicBoolean(false)

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _isSavingConfig = MutableStateFlow(false)
    val isSavingConfig: StateFlow<Boolean> = _isSavingConfig.asStateFlow()

    // Atomic in-flight guard for isSavingConfig, preventing rapid-tap duplicate save requests.
    private val _isSavingConfigGuard = AtomicBoolean(false)

    private val _isUpdatingPhotoProvider = MutableStateFlow(false)
    val isUpdatingPhotoProvider: StateFlow<Boolean> = _isUpdatingPhotoProvider.asStateFlow()
    private val _isUpdatingPhotoProviderGuard = AtomicBoolean(false)
    private val _isUpdatingVideoProvider = MutableStateFlow(false)
    val isUpdatingVideoProvider: StateFlow<Boolean> = _isUpdatingVideoProvider.asStateFlow()
    private val _isUpdatingVideoProviderGuard = AtomicBoolean(false)
    private val _isUpdatingOtherProvider = MutableStateFlow(false)
    val isUpdatingOtherProvider: StateFlow<Boolean> = _isUpdatingOtherProvider.asStateFlow()
    private val _isUpdatingOtherProviderGuard = AtomicBoolean(false)

    private val _clearingProviders = MutableStateFlow(emptySet<StorageProvider>())
    val clearingProviders: StateFlow<Set<StorageProvider>> = _clearingProviders.asStateFlow()

    // Atomic in-flight guard for clearProviderConfig, preventing rapid-tap duplicate clear requests.
    private val _clearingProvidersGuard = AtomicBoolean(false)

    fun resetE2EE() {
        // Guard against duplicate concurrent reset requests from rapid taps.
        if (!_isResettingE2EEGuard.compareAndSet(false, true)) return
        _isResettingE2EE.value = true
        viewModelScope.launch {
            try {
                val result = resetE2EUseCase()
                if (result.isSuccess) {
                    // Success: do not populate error state. Success is surfaced through the
                    // operation result observed by the caller/UI.
                } else {
                    _error.value = result.exceptionOrNull()?.message ?: "Failed to reset encryption keys"
                }
            } finally {
                _isResettingE2EEGuard.set(false)
                _isResettingE2EE.value = false
            }
        }
    }

    fun clearError() {
        _error.value = null
    }

    val storageConfig: StateFlow<StorageConfig> = getStorageConfigUseCase()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = StorageConfig()
        )

    private val _currentUser = MutableStateFlow<User?>(null)
    val currentUser: StateFlow<User?> = _currentUser.asStateFlow()

    init {
        fetchCurrentUser()
        viewModelScope.launch {
            storageMigration.migrateIfNeeded()
        }
    }

    private fun fetchCurrentUser() {
        viewModelScope.launch {
            val userId = authRepository.getCurrentUserId()
            if (userId != null) {
                getUserByIdUseCase(userId)
                    .onSuccess { user ->
                        _currentUser.value = user
                    }
                    .onFailure { e ->
                        android.util.Log.e("SettingsViewModel", "Failed to fetch user", e)
                    }
            }
        }
    }

    fun updatePhotoProvider(provider: StorageProvider) {
        if (!_isUpdatingPhotoProviderGuard.compareAndSet(false, true)) return
        _isUpdatingPhotoProvider.value = true
        viewModelScope.launch {
            try {
                updateStorageProviderUseCase(MediaType.PHOTO, provider)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update photo storage provider"
            } finally {
                _isUpdatingPhotoProviderGuard.set(false)
                _isUpdatingPhotoProvider.value = false
            }
        }
    }

    fun updateVideoProvider(provider: StorageProvider) {
        if (!_isUpdatingVideoProviderGuard.compareAndSet(false, true)) return
        _isUpdatingVideoProvider.value = true
        viewModelScope.launch {
            try {
                updateStorageProviderUseCase(MediaType.VIDEO, provider)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update video storage provider"
            } finally {
                _isUpdatingVideoProviderGuard.set(false)
                _isUpdatingVideoProvider.value = false
            }
        }
    }

    fun updateOtherProvider(provider: StorageProvider) {
        if (!_isUpdatingOtherProviderGuard.compareAndSet(false, true)) return
        _isUpdatingOtherProvider.value = true
        viewModelScope.launch {
            try {
                updateStorageProviderUseCase(MediaType.OTHER, provider)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update file storage provider"
            } finally {
                _isUpdatingOtherProviderGuard.set(false)
                _isUpdatingOtherProvider.value = false
            }
        }
    }

    fun updateImgBBConfig(apiKey: String) {
        // Guard against duplicate concurrent save requests from rapid taps.
        if (!_isSavingConfigGuard.compareAndSet(false, true)) return
        // Mark saving synchronously before launching so a near-simultaneous second tap cannot
        // pass the guard before the flag is raised (TOCTOU). Matches updatePhotoProvider/updateVideoProvider/updateOtherProvider.
        _isSavingConfig.value = true
        viewModelScope.launch {
            clearError()
            try {
                storageRepository.updateImgBBConfig(apiKey)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update ImgBB configuration"
            } finally {
                _isSavingConfigGuard.set(false)
                _isSavingConfig.value = false
            }
        }
    }

    fun updateCloudinaryConfig(cloudName: String, apiKey: String, apiSecret: String, uploadPreset: String = "") {
        // Guard against duplicate concurrent save requests from rapid taps.
        if (!_isSavingConfigGuard.compareAndSet(false, true)) return
        // Mark saving synchronously before launching so a near-simultaneous second tap cannot
        // pass the guard before the flag is raised (TOCTOU). Matches updatePhotoProvider/updateVideoProvider/updateOtherProvider.
        _isSavingConfig.value = true
        viewModelScope.launch {
            clearError()
            try {
                storageRepository.updateCloudinaryConfig(cloudName, apiKey, apiSecret, uploadPreset)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update Cloudinary configuration"
            } finally {
                _isSavingConfigGuard.set(false)
                _isSavingConfig.value = false
            }
        }
    }

    fun updateR2Config(accountId: String, accessKeyId: String, secretAccessKey: String, bucketName: String) {
        // Guard against duplicate concurrent save requests from rapid taps.
        if (!_isSavingConfigGuard.compareAndSet(false, true)) return
        // Mark saving synchronously before launching so a near-simultaneous second tap cannot
        // pass the guard before the flag is raised (TOCTOU). Matches updatePhotoProvider/updateVideoProvider/updateOtherProvider.
        _isSavingConfig.value = true
        viewModelScope.launch {
            clearError()
            try {
                storageRepository.updateR2Config(accountId, accessKeyId, secretAccessKey, bucketName)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update Cloudflare R2 configuration"
            } finally {
                _isSavingConfigGuard.set(false)
                _isSavingConfig.value = false
            }
        }
    }

    fun updatePrimaryConfig(url: String, apiKey: String, bucketName: String) {
        // Guard against duplicate concurrent save requests from rapid taps.
        if (!_isSavingConfigGuard.compareAndSet(false, true)) return
        // Mark saving synchronously before launching so a near-simultaneous second tap cannot
        // pass the guard before the flag is raised (TOCTOU). Matches updatePhotoProvider/updateVideoProvider/updateOtherProvider.
        _isSavingConfig.value = true
        viewModelScope.launch {
            clearError()
            try {
                storageRepository.updatePrimaryConfig(url, apiKey, bucketName)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update Supabase configuration"
            } finally {
                _isSavingConfigGuard.set(false)
                _isSavingConfig.value = false
            }
        }
    }


    fun updateCompression(enabled: Boolean) {
        // Guard against duplicate concurrent save requests from rapid taps.
        if (!_isSavingConfigGuard.compareAndSet(false, true)) return
        // Mark saving synchronously before launching so a near-simultaneous second tap cannot
        // pass the guard before the flag is raised (TOCTOU). Matches updatePhotoProvider/updateVideoProvider/updateOtherProvider.
        _isSavingConfig.value = true
        viewModelScope.launch {
            clearError()
            try {
                storageRepository.updateCompression(enabled)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update compression setting"
            } finally {
                _isSavingConfigGuard.set(false)
                _isSavingConfig.value = false
            }
        }
    }

    fun clearProviderConfig(provider: StorageProvider) {
        // Guard against duplicate concurrent storage-provider clear requests from rapid taps.
        // Per-provider guard: different StorageProvider values are independent operations,
        // so clearing provider A must not block clearing provider B.
        if (_clearingProviders.value.contains(provider)) return
        if (!_clearingProvidersGuard.compareAndSet(false, true)) return
        _clearingProviders.value = _clearingProviders.value + provider
        viewModelScope.launch {
            try {
                storageRepository.clearProviderConfig(provider)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to clear provider config"
            } finally {
                _clearingProvidersGuard.set(false)
                _clearingProviders.value = _clearingProviders.value - provider
            }
        }
    }
}
