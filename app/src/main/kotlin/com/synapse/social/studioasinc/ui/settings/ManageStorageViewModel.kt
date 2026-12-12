package com.synapse.social.studioasinc.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.data.repository.SettingsRepository
import com.synapse.social.studioasinc.core.util.MediaCache
import dagger.hilt.android.lifecycle.HiltViewModel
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

    // Per-method atomic in-flight guards preventing rapid-tap duplicate storage operations.
    // Each method has its own guard so unrelated operations are not blocked by each other.
    // Guards are checked inside viewModelScope.launch so a cancelled scope never leaks a guard.
    private val clearEntireCacheGuard = AtomicBoolean(false)
    private val deleteLargeFileGuard = AtomicBoolean(false)
    private val setKeepMediaDaysGuard = AtomicBoolean(false)
    private val setMaxCacheSizeGBGuard = AtomicBoolean(false)

    private val _keepMediaDays = MutableStateFlow(7)
    val keepMediaDays: StateFlow<Int> = _keepMediaDays.asStateFlow()
    private val _maxCacheSizeGB = MutableStateFlow(5)
    val maxCacheSizeGB: StateFlow<Int> = _maxCacheSizeGB.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun clearError() {
        _error.value = null
    }

    init {
        loadData()
        settingsRepository.keepMediaDays
            .onEach { _keepMediaDays.value = it }
            .launchIn(viewModelScope)
        settingsRepository.maxCacheSizeGB
            .onEach { _maxCacheSizeGB.value = it }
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
        viewModelScope.launch {
            if (!clearEntireCacheGuard.compareAndSet(false, true)) return@launch
            try {
                _isLoading.value = true
                settingsRepository.clearCache()
                mediaCache.clear()
                refreshStorageData()
            } catch (e: Exception) {
                android.util.Log.e("ManageStorageViewModel", "Error clearing cache", e)
                _error.value = e.message ?: "Failed to clear cache"
            } finally {
                clearEntireCacheGuard.set(false)
                _isLoading.value = false
            }
        }
    }

    fun deleteLargeFile(fileId: String) {
        viewModelScope.launch {
            if (!deleteLargeFileGuard.compareAndSet(false, true)) return@launch
            try {
                _isLoading.value = true
                withContext(Dispatchers.IO) {
                    // Delete using direct File and clear from MediaCache if it matches
                    val file = File(fileId)
                    if (file.exists()) {
                        if (file.delete()) {
                            mediaCache.remove(fileId) // Keep cache in sync
                            withContext(Dispatchers.Main) {
                                refreshStorageData()
                            }
                        }
                    }
                }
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
                if (current == days) {
                    setKeepMediaDaysGuard.set(false)
                    _isLoading.value = false
                    return@launch
                }
                settingsRepository.setKeepMediaDays(days)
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
                if (current == gb) {
                    setMaxCacheSizeGBGuard.set(false)
                    _isLoading.value = false
                    return@launch
                }
                settingsRepository.setMaxCacheSizeGB(gb)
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
