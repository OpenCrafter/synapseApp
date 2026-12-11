package com.synapse.social.studioasinc.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.settings.ApiKeySettingsService
import com.synapse.social.studioasinc.settings.ApiKeyInfo
import com.synapse.social.studioasinc.settings.ProviderSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

sealed class AddApiKeyStatus {
    object Idle : AddApiKeyStatus()
    object Adding : AddApiKeyStatus()
    data class Success(val message: String = "API key added") : AddApiKeyStatus()
    data class Failure(val error: String) : AddApiKeyStatus()
}

@HiltViewModel
class ApiKeySettingsViewModel @Inject constructor(
    private val apiKeySettingsService: ApiKeySettingsService
) : ViewModel() {

    private val _apiKeys = MutableStateFlow<List<ApiKeyInfo>>(emptyList())
    val apiKeys: StateFlow<List<ApiKeyInfo>> = _apiKeys.asStateFlow()

    private val _providerSettings = MutableStateFlow(ProviderSettings())
    val providerSettings: StateFlow<ProviderSettings> = _providerSettings.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    // Per-method atomic in-flight guards: independent API-key operations are never blocked by
    // each other, and each guard is released even if viewModelScope is cancelled before the
    // coroutine body runs (which would otherwise leak the guard at true).
    private val addApiKeyGuard = AtomicBoolean(false)
    private val deleteApiKeyGuard = AtomicBoolean(false)
    private val updatePreferredProviderGuard = AtomicBoolean(false)
    private val updateFallbackSettingGuard = AtomicBoolean(false)
    private val updateCustomModelGuard = AtomicBoolean(false)

    // Reference counter tracking how many API-key write operations are in flight. _isLoading
    // reflects whether ANY operation is in flight and is only cleared once the counter reaches
    // zero, so one method's finally cannot prematurely clear the loading state while another
    // operation is still running.
    private val inFlightCount = AtomicInteger(0)

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _addApiKeyStatus = MutableStateFlow<AddApiKeyStatus>(AddApiKeyStatus.Idle)
    val addApiKeyStatus: StateFlow<AddApiKeyStatus> = _addApiKeyStatus.asStateFlow()

    fun loadSettings() {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val apiKeysResult = apiKeySettingsService.loadApiKeys()
                val providerSettingsResult = apiKeySettingsService.loadProviderSettings()
                
                if (apiKeysResult.isSuccess && providerSettingsResult.isSuccess) {
                    _apiKeys.value = apiKeySettingsService.getUserApiKeys()
                    _providerSettings.value = apiKeySettingsService.getProviderSettings()
                } else {
                    _error.value = apiKeysResult.exceptionOrNull()?.message ?: providerSettingsResult.exceptionOrNull()?.message ?: "Failed to load settings"
                }
            } catch (e: Exception) {
                _error.value = "An error occurred while loading settings"
            } finally {
                _isLoading.value = false
            }
        }
    }

    private fun enterWrite(guard: AtomicBoolean): Boolean {
        return guard.compareAndSet(false, true).also { if (it) inFlightCount.incrementAndGet() }
    }

    private fun exitWrite(guard: AtomicBoolean) {
        if (inFlightCount.decrementAndGet() == 0) {
            _isLoading.value = false
        }
        guard.set(false)
    }

    fun addApiKey(provider: String, keyName: String?, apiKey: String, usageLimit: Int?) {
        if (apiKey.isBlank()) {
            _error.value = "API Key cannot be empty"
            _addApiKeyStatus.value = AddApiKeyStatus.Failure("API Key cannot be empty")
            return
        }

        if (usageLimit != null && usageLimit <= 0) {
            _error.value = "Usage limit must be a positive number"
            _addApiKeyStatus.value = AddApiKeyStatus.Failure("Usage limit must be a positive number")
            return
        }

        viewModelScope.launch {
            // Guard against duplicate concurrent add-api-key requests from rapid taps.
            if (!enterWrite(addApiKeyGuard)) return@launch
            try {
                _isLoading.value = true
                _error.value = null
                _addApiKeyStatus.value = AddApiKeyStatus.Adding

                val result = apiKeySettingsService.storeApiKey(provider, apiKey, keyName, usageLimit)
                if (result.isSuccess) {
                    _apiKeys.value = apiKeySettingsService.getUserApiKeys()
                    _addApiKeyStatus.value = AddApiKeyStatus.Success()
                } else {
                    val msg = result.exceptionOrNull()?.message ?: "Failed to add API key"
                    _error.value = msg
                    _addApiKeyStatus.value = AddApiKeyStatus.Failure(msg)
                }
            } catch (e: Exception) {
                val msg = "An error occurred while adding API key"
                _error.value = msg
                _addApiKeyStatus.value = AddApiKeyStatus.Failure(msg)
            } finally {
                exitWrite(addApiKeyGuard)
            }
        }
    }

    fun clearAddApiKeyStatus() {
        _addApiKeyStatus.value = AddApiKeyStatus.Idle
    }

    fun deleteApiKey(keyId: String, onResult: (Boolean) -> Unit) {
        // Guard against concurrent invocations (e.g. rapid double-tap): multiple in-flight
        // deletes would each refresh _apiKeys and could leave it in an inconsistent state.
        viewModelScope.launch {
            if (!enterWrite(deleteApiKeyGuard)) {
                onResult(false)
                return@launch
            }
            try {
                _isLoading.value = true
                _error.value = null

                val result = apiKeySettingsService.deleteApiKey(keyId)
                if (result.isSuccess) {
                    _apiKeys.value = apiKeySettingsService.getUserApiKeys()
                    onResult(true)
                } else {
                    _error.value = result.exceptionOrNull()?.message ?: "Failed to delete API key"
                    onResult(false)
                }
            } catch (e: Exception) {
                _error.value = "An error occurred while deleting API key"
                onResult(false)
            } finally {
                exitWrite(deleteApiKeyGuard)
            }
        }
    }

    fun updatePreferredProvider(provider: String) {
        viewModelScope.launch {
            if (!enterWrite(updatePreferredProviderGuard)) return@launch
            try {
                _isLoading.value = true
                _error.value = null

                apiKeySettingsService.updatePreferredProvider(provider)
                _providerSettings.value = apiKeySettingsService.getProviderSettings()
            } catch (e: Exception) {
                 _error.value = "Failed to update preferred provider"
            } finally {
                exitWrite(updatePreferredProviderGuard)
            }
        }
    }

    fun updateFallbackSetting(fallbackToPlatform: Boolean) {
        viewModelScope.launch {
            if (!enterWrite(updateFallbackSettingGuard)) return@launch
            try {
                _isLoading.value = true
                _error.value = null

                apiKeySettingsService.updateFallbackSetting(fallbackToPlatform)
                _providerSettings.value = apiKeySettingsService.getProviderSettings()
            } catch (e: Exception) {
                 _error.value = "Failed to update fallback setting"
            } finally {
                exitWrite(updateFallbackSettingGuard)
            }
        }
    }

    fun updateCustomModel(model: String?) {
        viewModelScope.launch {
            if (!enterWrite(updateCustomModelGuard)) return@launch
            try {
                _isLoading.value = true
                _error.value = null

                apiKeySettingsService.updateCustomModel(model)
                _providerSettings.value = apiKeySettingsService.getProviderSettings()
            } catch (e: Exception) {
                 _error.value = "Failed to update custom model"
            } finally {
                exitWrite(updateCustomModelGuard)
            }
        }
    }

    fun clearError() {
        _error.value = null
    }

    fun getProviderDisplayName(provider: String): String {
        return apiKeySettingsService.getProviderDisplayName(provider)
    }

    fun getAvailableProviders(): List<String> {

        return apiKeySettingsService.getAvailableProviders().filter { it != "platform" }
    }
}
