package com.synapse.social.studioasinc.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.data.repository.SettingsRepository
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import java.util.concurrent.atomic.AtomicBoolean

sealed class AutoDownloadRuleStatus {
    object Idle : AutoDownloadRuleStatus()
    object Saving : AutoDownloadRuleStatus()
    data class Success(val networkType: String) : AutoDownloadRuleStatus()
    data class Failure(val error: String) : AutoDownloadRuleStatus()
}

class StorageDataViewModel(
    private val settingsRepository: SettingsRepository
) : ViewModel() {
    private val _cacheSize = MutableStateFlow(0L)
    val cacheSize: StateFlow<Long> = _cacheSize.asStateFlow()

    private val _dataSaverEnabled = MutableStateFlow(false)
    val dataSaverEnabled: StateFlow<Boolean> = _dataSaverEnabled.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isSavingAutoDownloadRule = MutableStateFlow(false)
    val isSavingAutoDownloadRule: StateFlow<Boolean> = _isSavingAutoDownloadRule.asStateFlow()

    private val _isClearingCache = MutableStateFlow(false)

    // Per-method atomic in-flight guards to prevent TOCTOU races from rapid taps.
    private val mediaUploadQualityGuard = AtomicBoolean(false)
    private val useLessDataCallsGuard = AtomicBoolean(false)
    private val setAutoDownloadRuleGuard = AtomicBoolean(false)

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _autoDownloadRuleStatus = MutableStateFlow<AutoDownloadRuleStatus>(AutoDownloadRuleStatus.Idle)
    val autoDownloadRuleStatus: StateFlow<AutoDownloadRuleStatus> = _autoDownloadRuleStatus.asStateFlow()

    private val _cacheClearedMessage = MutableStateFlow<String?>(null)

    // Per-method atomic in-flight guards for storage settings writes. compareAndSet provides an
    // atomic check-and-set so two rapid-tap callers cannot both pass the guard and launch duplicate
    // repository coroutines. Reset with .set(false) in finally blocks (sufficient for success,
    // failure, and cancellation paths — no invokeOnCompletion reset needed).
    private val mediaUploadQualityGuard = AtomicBoolean(false)
    private val useLessDataCallsGuard = AtomicBoolean(false)
    private val autoDownloadRuleGuard = AtomicBoolean(false)
    private val clearingCacheGuard = AtomicBoolean(false)

    // Reference-counted loading state shared by setMediaUploadQuality and setUseLessDataCalls,
    // which both write to the same _isLoading flow. The count only reaches zero (and clears
    // _isLoading) when every in-flight operation using it has finished.
    private val loadingRefCount = AtomicInteger(0)

    private fun startLoading() {
        if (loadingRefCount.incrementAndGet() == 1) {
            _isLoading.value = true
        }
    }

    private fun stopLoading() {
        if (loadingRefCount.decrementAndGet() == 0) {
            _isLoading.value = false
        }
    }

    val mediaUploadQuality = settingsRepository.mediaUploadQuality
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MediaUploadQuality.STANDARD)

    val autoDownloadRules = settingsRepository.autoDownloadRules
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AutoDownloadRules())

    val useLessDataCalls = settingsRepository.useLessDataCalls
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _showMediaQualitySheet = MutableStateFlow(false)
    val showMediaQualitySheet: StateFlow<Boolean> = _showMediaQualitySheet.asStateFlow()

    init {
        loadStorageSettings()
        calculateCacheSize()
    }

    // Atomic in-flight guard for media-upload-quality writes, preventing rapid-tap duplicate requests (TOCTOU).
    private val setMediaUploadQualityGuard = AtomicBoolean(false)

    fun setMediaUploadQuality(quality: MediaUploadQuality) {
        // Skip redundant repository write when the media upload quality is already applied
        // and no error is pending (so a failed write can always be retried).
        if (_error.value == null && mediaUploadQuality.value == quality) return
        // Guard against duplicate concurrent media-quality write requests from rapid taps.
        viewModelScope.launch {
            if (!setMediaUploadQualityGuard.compareAndSet(false, true)) return@launch
            try {
                // Skip redundant repository write when the media upload quality is already applied.
                val current = settingsRepository.mediaUploadQuality.first()
                if (current == quality) return@launch
                settingsRepository.setMediaUploadQuality(quality)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to set media upload quality"
            } finally {
                _showMediaQualitySheet.value = false
                _isLoading.value = false
                setMediaUploadQualityGuard.set(false)
            }
        }
        // Ensure the guard is released even if the coroutine is cancelled before its body runs.
        job.invokeOnCompletion { mediaUploadQualityGuard.set(false) }
    }

    fun openMediaQualitySheet() {
        _showMediaQualitySheet.value = true
    }

    fun closeMediaQualitySheet() {
        _showMediaQualitySheet.value = false
    }

    // Atomic in-flight guard for data-saver writes, preventing rapid-tap duplicate requests (TOCTOU).
    private val setUseLessDataCallsGuard = AtomicBoolean(false)

    fun setUseLessDataCalls(enabled: Boolean) {
        // Skip redundant repository write when the data saver setting is already applied
        // and no error is pending (so a failed write can always be retried).
        if (_error.value == null && useLessDataCalls.value == enabled) return
        // Guard against duplicate concurrent data-saver write requests from rapid taps.
        viewModelScope.launch {
            if (!setUseLessDataCallsGuard.compareAndSet(false, true)) return@launch
            clearError()
            try {
                // Skip redundant repository write when the data saver setting is already applied.
                val current = settingsRepository.useLessDataCalls.first()
                if (current == enabled) return@launch
                settingsRepository.setUseLessDataCalls(enabled)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update data saver setting"
            } finally {
                _isLoading.value = false
                setUseLessDataCallsGuard.set(false)
            }
        }
        // Ensure the guard is released even if the coroutine is cancelled before its body runs.
        job.invokeOnCompletion { useLessDataCallsGuard.set(false) }
    }

    // Atomic in-flight guard for auto-download-rule writes, preventing rapid-tap duplicate requests (TOCTOU).
    private val setAutoDownloadRuleGuard = AtomicBoolean(false)

    fun setAutoDownloadRule(networkType: String, mediaTypes: Set<MediaType>) {
        // Guard against duplicate concurrent auto-download rule writes from rapid taps.
        viewModelScope.launch {
            if (!setAutoDownloadRuleGuard.compareAndSet(false, true)) return@launch
            try {
                _autoDownloadRuleStatus.value = AutoDownloadRuleStatus.Saving
                settingsRepository.setAutoDownloadRule(networkType, mediaTypes)
                _autoDownloadRuleStatus.value = AutoDownloadRuleStatus.Success(networkType)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _autoDownloadRuleStatus.value = AutoDownloadRuleStatus.Failure(e.message ?: "Failed to save auto-download rule")
            } finally {
                _isSavingAutoDownloadRule.value = false
                // Defensive: if status is still Saving (e.g. coroutine cancelled before catch ran),
                // reset it to Idle so the UI isn't stuck in a permanent Saving state.
                if (_autoDownloadRuleStatus.value is AutoDownloadRuleStatus.Saving) {
                    _autoDownloadRuleStatus.value = AutoDownloadRuleStatus.Idle
                }
                setAutoDownloadRuleGuard.set(false)
            }
        }
        // Ensure the guard is released even if the coroutine is cancelled before its body runs.
        job.invokeOnCompletion { setAutoDownloadRuleGuard.set(false) }
    }

    fun clearAutoDownloadRuleStatus() {
        _autoDownloadRuleStatus.value = AutoDownloadRuleStatus.Idle
    }

    private fun loadStorageSettings() {
        viewModelScope.launch {
            try {
                settingsRepository.cacheSize.collect { size ->
                    _cacheSize.value = size
                }
            } catch (e: Exception) {
                android.util.Log.e("StorageDataViewModel", "Failed to load cache size", e)
            }
        }

        viewModelScope.launch {
            try {
                settingsRepository.dataSaverEnabled.collect { enabled ->
                    _dataSaverEnabled.value = enabled
                }
            } catch (e: Exception) {
                android.util.Log.e("StorageDataViewModel", "Failed to load data saver setting", e)
                _error.value = "Failed to load data saver setting"
            }
        }
    }

    // Atomic in-flight guard for cache-size calculation, preventing rapid-tap duplicate requests (TOCTOU).
    private val calculateCacheSizeGuard = AtomicBoolean(false)

    fun calculateCacheSize() {
        viewModelScope.launch {
            if (!calculateCacheSizeGuard.compareAndSet(false, true)) return@launch
            _isLoading.value = true
            _error.value = null
            try {
                val size = settingsRepository.calculateCacheSize()
                _cacheSize.value = size
                android.util.Log.d(
                    "StorageDataViewModel",
                    "Cache size calculated: ${formatBytes(size)}"
                )
            } catch (e: Exception) {
                android.util.Log.e("StorageDataViewModel", "Failed to calculate cache size", e)
                _error.value = "Failed to calculate cache size"
            } finally {
                _isLoading.value = false
                calculateCacheSizeGuard.set(false)
            }
        }
    }

    // Atomic in-flight guard for cache-clear operations, preventing rapid-tap duplicate requests (TOCTOU).
    private val clearCacheGuard = AtomicBoolean(false)

    fun clearCache() {
        // Guard against duplicate concurrent cache-clear requests from rapid taps.
        viewModelScope.launch {
            if (!clearCacheGuard.compareAndSet(false, true)) return@launch
            _error.value = null
            _cacheClearedMessage.value = null
            try {
                val freedSpace = settingsRepository.clearCache()
                _cacheSize.value = settingsRepository.calculateCacheSize()

                val message = if (freedSpace > 0) {
                    "Cache cleared: ${formatBytes(freedSpace)} freed"
                } else {
                    "Cache was already empty"
                }

                _cacheClearedMessage.value = message

                android.util.Log.d(
                    "StorageDataViewModel",
                    "Cache cleared successfully: ${formatBytes(freedSpace)} freed"
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("StorageDataViewModel", "Failed to clear cache", e)
                _error.value = "Failed to clear cache"
            } finally {
                _isClearingCache.value = false
                clearCacheGuard.set(false)
            }
        }
    }

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format("%.2f KB", bytes / 1024.0)
            bytes < 1024 * 1024 * 1024 -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
            else -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }

    fun clearError() {
        _error.value = null
    }
}

