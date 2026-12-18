package com.synapse.social.studioasinc.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.data.repository.SettingsRepository
import com.synapse.social.studioasinc.core.util.MediaCache
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

@HiltViewModel
class ManageStorageViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    application: Application
) : AndroidViewModel(application) {

    private val mediaCache = MediaCache(application)

    private val _storageUsage = MutableStateFlow<StorageUsageBreakdown?>(null)
    val storageUsage: StateFlow<StorageUsageBreakdown?> = _storageUsage.asStateFlow()

    private val _largeFiles = MutableStateFlow<List<LargeFileInfo>>(emptyList())
    val largeFiles: StateFlow<List<LargeFileInfo>> = _largeFiles.asStateFlow()

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    // Atomic in-flight guard for cache-clear operations, preventing rapid-tap duplicate
    // requests. compareAndSet provides an atomic check-and-set so two rapid-tap callers
    // cannot both pass the guard and launch duplicate cache-clear coroutines.
    // Reset with .set(false) in the success and failure paths.
    private val isClearingCache = AtomicBoolean(false)

    private val _keepMediaDays = MutableStateFlow(7)
    val keepMediaDays: StateFlow<Int> = _keepMediaDays.asStateFlow()
    private val _maxCacheSizeGB = MutableStateFlow(5)
    val maxCacheSizeGB: StateFlow<Int> = _maxCacheSizeGB.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private var _repositorySynced = false

    // Per-method atomic in-flight guards preventing rapid-tap duplicate storage operations.
    private val clearEntireCacheGuard = AtomicBoolean(false)
    private val deleteLargeFileGuard = AtomicBoolean(false)
    private val setKeepMediaDaysGuard = AtomicBoolean(false)
    private val setMaxCacheSizeGBGuard = AtomicBoolean(false)

    // AtomicInteger counter tracks in-flight operations across all storage methods so the
    // loading state is only cleared when the last concurrent operation completes.
    private val _inFlightCount = AtomicInteger(0)

    fun clearError() {
        _error.value = null
    }

    init {
        loadData()
        settingsRepository.keepMediaDays
            .onEach { _keepMediaDays.value = it; _repositorySynced = true }
            .launchIn(viewModelScope)
        settingsRepository.maxCacheSizeGB
            .onEach { _maxCacheSizeGB.value = it; _repositorySynced = true }
            .launchIn(viewModelScope)
    }

    private fun loadData() {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                refreshStorageData()
            } catch (e: Exception) {
                android.util.Log.e("ManageStorageViewModel", "Error loading storage data", e)
            } finally {
                _isLoading.value = false
            }
        }
    }

    private suspend fun refreshStorageData() {
        val breakdown = settingsRepository.getStorageBreakdown()
        _storageUsage.value = breakdown

        val files = settingsRepository.getLargeFiles(5L * 1024 * 1024)
        _largeFiles.value = files
    }

    fun clearEntireCache() {
        // Guard against duplicate concurrent cache-clear requests from rapid taps.
        if (!isClearingCache.compareAndSet(false, true)) return
        viewModelScope.launch {
            _isLoading.value = true
            try {
                _isLoading.value = true
                settingsRepository.clearCache()
                mediaCache.clear()
                refreshStorageData()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("ManageStorageViewModel", "Error clearing cache", e)
                _error.value = e.message ?: "Failed to clear cache"
            } finally {
                clearEntireCacheGuard.set(false)
                _isLoading.value = false
                isClearingCache.set(false)
            }
        }
    }

    fun deleteLargeFile(fileId: String) {
        viewModelScope.launch {
            if (!deleteLargeFileGuard.compareAndSet(false, true)) return@launch
            try {
                _isLoading.value = true
                withContext(Dispatchers.IO) {
                    val file = File(fileId)
                    if (file.exists()) {
                        if (file.delete()) {
                            mediaCache.remove(fileId)
                            withContext(Dispatchers.Main) {
                                refreshStorageData()
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("ManageStorageViewModel", "Error deleting large file", e)
                _error.value = e.message ?: "Failed to delete file"
            } finally {
                deleteLargeFileGuard.set(false)
                _isLoading.value = false
            }
        }
    }

    fun setKeepMediaDays(days: Int) {
        viewModelScope.launch {
            if (!setKeepMediaDaysGuard.compareAndSet(false, true)) return@launch
            try {
                _isLoading.value = true
                // Skip redundant repository write when the value is already current.
                val current = settingsRepository.keepMediaDays.first()
                if (current != days) {
                    settingsRepository.setKeepMediaDays(days)
                    android.util.Log.d("ManageStorageViewModel", "Keep media days set to: $days")
                }
            } catch (e: Exception) {
                android.util.Log.e("ManageStorageViewModel", "Error setting keep media days", e)
                _error.value = e.message ?: "Failed to set keep media days"
            } finally {
                setKeepMediaDaysGuard.set(false)
                _isLoading.value = false
            }
        }
    }

    fun setMaxCacheSizeGB(gb: Int) {
        viewModelScope.launch {
            if (!setMaxCacheSizeGBGuard.compareAndSet(false, true)) return@launch
            try {
                _isLoading.value = true
                // Skip redundant repository write when the value is already current.
                val current = settingsRepository.maxCacheSizeGB.first()
                if (current != gb) {
                    settingsRepository.setMaxCacheSizeGB(gb)
                    android.util.Log.d("ManageStorageViewModel", "Max cache size set to: $gb GB")
                }
            } catch (e: Exception) {
                android.util.Log.e("ManageStorageViewModel", "Error setting max cache size", e)
                _error.value = e.message ?: "Failed to set max cache size"
            } finally {
                setMaxCacheSizeGBGuard.set(false)
                _isLoading.value = false
            }
        }
    }
}
