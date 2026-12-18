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

    /** Atomic in-flight guard for E2EE reset, preventing rapid-tap duplicate reset requests (TOCTOU). */
    private val isResettingE2EGuard = AtomicBoolean(false)

    /** Atomic in-flight guard for photo storage-provider updates, preventing rapid-tap duplicate requests (TOCTOU). */
    private val updatePhotoProviderGuard = AtomicBoolean(false)

    /** Atomic in-flight guard for video storage-provider updates, preventing rapid-tap duplicate requests (TOCTOU). */
    private val updateVideoProviderGuard = AtomicBoolean(false)

    /** Atomic in-flight guard for other storage-provider updates, preventing rapid-tap duplicate requests (TOCTOU). */
    private val updateOtherProviderGuard = AtomicBoolean(false)

    /** Atomic in-flight guard for storage-config save operations, preventing rapid-tap duplicate requests (TOCTOU). */
    private val saveConfigGuard = AtomicBoolean(false)

    /** Atomic in-flight guard for storage-provider clear operations, preventing rapid-tap duplicate requests (TOCTOU). */
    private val clearProviderConfigGuard = AtomicBoolean(false)

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _isSavingConfig = MutableStateFlow(false)
    val isSavingConfig: StateFlow<Boolean> = _isSavingConfig.asStateFlow()

    // Separate atomic in-flight guards per independent config save operation,
    // so saving one config type does not block unrelated config saves.
    private val _isUpdatingImgBBConfigGuard = AtomicBoolean(false)
    private val _isUpdatingCloudinaryConfigGuard = AtomicBoolean(false)
    private val _isUpdatingR2ConfigGuard = AtomicBoolean(false)
    private val _isUpdatingPrimaryConfigGuard = AtomicBoolean(false)
    private val _isUpdatingCompressionGuard = AtomicBoolean(false)

    private val _isUpdatingPhotoProvider = MutableStateFlow(false)
    val isUpdatingPhotoProvider: StateFlow<Boolean> = _isUpdatingPhotoProvider.asStateFlow()
    private val _isUpdatingPhotoProviderGuard = AtomicBoolean(false)
    private val _isUpdatingVideoProvider = MutableStateFlow(false)
    val isUpdatingVideoProvider: StateFlow<Boolean> = _isUpdatingVideoProvider.asStateFlow()
    private val _isUpdatingVideoProviderGuard = AtomicBoolean(false)
    private val _isUpdatingOtherProvider = MutableStateFlow(false)
    val isUpdatingOtherProvider: StateFlow<Boolean> = _isUpdatingOtherProvider.asStateFlow()
    private val _isUpdatingOtherProviderGuard = AtomicBoolean(false)

    private val _isResettingE2EEGuard = AtomicBoolean(false)

    private val _clearingProviders = MutableStateFlow(emptySet<StorageProvider>())
    val clearingProviders: StateFlow<Set<StorageProvider>> = _clearingProviders.asStateFlow()

    fun resetE2EE() {
        // Atomic guard against duplicate concurrent reset requests from rapid taps.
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
        // Guard against duplicate concurrent photo-provider write requests from rapid taps (TOCTOU).
        viewModelScope.launch {
            if (!updatePhotoProviderGuard.compareAndSet(false, true)) return@launch
            try {
                _isUpdatingPhotoProvider.value = true
                updateStorageProviderUseCase(MediaType.PHOTO, provider)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update photo storage provider"
            } finally {
                _isUpdatingPhotoProviderGuard.set(false)
                _isUpdatingPhotoProvider.value = false
                updatePhotoProviderGuard.set(false)
            }
        }
    }

    fun updateVideoProvider(provider: StorageProvider) {
        // Guard against duplicate concurrent video-provider write requests from rapid taps (TOCTOU).
        viewModelScope.launch {
            if (!updateVideoProviderGuard.compareAndSet(false, true)) return@launch
            try {
                _isUpdatingVideoProvider.value = true
                updateStorageProviderUseCase(MediaType.VIDEO, provider)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update video storage provider"
            } finally {
                _isUpdatingVideoProviderGuard.set(false)
                _isUpdatingVideoProvider.value = false
                updateVideoProviderGuard.set(false)
            }
        }
    }

    fun updateOtherProvider(provider: StorageProvider) {
        // Guard against duplicate concurrent other-provider write requests from rapid taps (TOCTOU).
        viewModelScope.launch {
            if (!updateOtherProviderGuard.compareAndSet(false, true)) return@launch
            try {
                _isUpdatingOtherProvider.value = true
                updateStorageProviderUseCase(MediaType.OTHER, provider)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update file storage provider"
            } finally {
                _isUpdatingOtherProviderGuard.set(false)
                _isUpdatingOtherProvider.value = false
                updateOtherProviderGuard.set(false)
            }
        }
    }

    fun updateImgBBConfig(apiKey: String) {
        // Guard against duplicate concurrent save requests from rapid taps (TOCTOU).
        viewModelScope.launch {
            if (!saveConfigGuard.compareAndSet(false, true)) return@launch
            clearError()
            try {
                _isSavingConfig.value = true
                storageRepository.updateImgBBConfig(apiKey)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update ImgBB configuration"
            } finally {
                _isUpdatingImgBBConfigGuard.set(false)
                _isSavingConfig.value = false
                saveConfigGuard.set(false)
            }
        }
    }

    fun updateCloudinaryConfig(cloudName: String, apiKey: String, apiSecret: String, uploadPreset: String = "") {
        // Guard against duplicate concurrent save requests from rapid taps (TOCTOU).
        viewModelScope.launch {
            if (!saveConfigGuard.compareAndSet(false, true)) return@launch
            clearError()
            try {
                _isSavingConfig.value = true
                storageRepository.updateCloudinaryConfig(cloudName, apiKey, apiSecret, uploadPreset)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update Cloudinary configuration"
            } finally {
                _isUpdatingCloudinaryConfigGuard.set(false)
                _isSavingConfig.value = false
                saveConfigGuard.set(false)
            }
        }
    }

    fun updateR2Config(accountId: String, accessKeyId: String, secretAccessKey: String, bucketName: String) {
        // Guard against duplicate concurrent save requests from rapid taps (TOCTOU).
        viewModelScope.launch {
            if (!saveConfigGuard.compareAndSet(false, true)) return@launch
            clearError()
            try {
                _isSavingConfig.value = true
                storageRepository.updateR2Config(accountId, accessKeyId, secretAccessKey, bucketName)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update Cloudflare R2 configuration"
            } finally {
                _isUpdatingR2ConfigGuard.set(false)
                _isSavingConfig.value = false
                saveConfigGuard.set(false)
            }
        }
    }

    fun updatePrimaryConfig(url: String, apiKey: String, bucketName: String) {
        // Guard against duplicate concurrent save requests from rapid taps (TOCTOU).
        viewModelScope.launch {
            if (!saveConfigGuard.compareAndSet(false, true)) return@launch
            clearError()
            try {
                _isSavingConfig.value = true
                storageRepository.updatePrimaryConfig(url, apiKey, bucketName)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update Supabase configuration"
            } finally {
                _isUpdatingPrimaryConfigGuard.set(false)
                _isSavingConfig.value = false
                saveConfigGuard.set(false)
            }
        }
    }

    fun updateCompression(enabled: Boolean) {
        // Guard against duplicate concurrent save requests from rapid taps (TOCTOU).
        viewModelScope.launch {
            if (!saveConfigGuard.compareAndSet(false, true)) return@launch
            clearError()
            try {
                _isSavingConfig.value = true
                storageRepository.updateCompression(enabled)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update compression setting"
            } finally {
                _isUpdatingCompressionGuard.set(false)
                _isSavingConfig.value = false
                saveConfigGuard.set(false)
            }
        }
    }

    fun clearProviderConfig(provider: StorageProvider) {
        // Guard against duplicate concurrent storage-provider clear requests from rapid taps (TOCTOU).
        // Per-provider guard: different StorageProvider values are independent operations,
        // so clearing provider A must not block clearing provider B.
        viewModelScope.launch {
            if (!clearProviderConfigGuard.compareAndSet(false, true)) return@launch
            if (_clearingProviders.value.contains(provider)) return@launch
            _clearingProviders.value = _clearingProviders.value + provider
            try {
                storageRepository.clearProviderConfig(provider)
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to clear provider config"
            } finally {
                _clearingProviders.value = _clearingProviders.value - provider
                clearProviderConfigGuard.set(false)
            }
        }
    }

    private fun String?.toStorageProvider(): StorageProvider {
        return when (this) {
            "ImgBB" -> StorageProvider.IMGBB
            "Cloudinary" -> StorageProvider.CLOUDINARY
            "Supabase" -> StorageProvider.PRIMARY
            "Cloudflare R2" -> StorageProvider.CLOUDFLARE_R2
            else -> StorageProvider.DEFAULT
        }
    }
}
