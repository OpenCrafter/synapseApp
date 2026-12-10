package com.synapse.social.studioasinc.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.shared.domain.repository.AuthRepository
import com.synapse.social.studioasinc.shared.domain.model.business.AccountType
import com.synapse.social.studioasinc.shared.domain.model.business.AnalyticsData
import com.synapse.social.studioasinc.shared.domain.model.business.DataPoint
import com.synapse.social.studioasinc.shared.domain.model.business.PostAnalytics
import com.synapse.social.studioasinc.shared.domain.model.business.RevenueData
import com.synapse.social.studioasinc.shared.domain.model.business.VerificationStatus
import com.synapse.social.studioasinc.shared.domain.repository.BusinessRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

@HiltViewModel
class BusinessPlatformViewModel @Inject constructor(
    private val businessRepository: BusinessRepository,
    private val authRepository: AuthRepository
) : ViewModel() {

    private val _state = MutableStateFlow(
        BusinessPlatformState(
            accountType = AccountType.PERSONAL,
            isBusinessAccount = false,
            analytics = null,
            monetizationEnabled = false,
            revenue = null,
            verificationStatus = VerificationStatus.NOT_APPLIED
        )
    )
    val state: StateFlow<BusinessPlatformState> = _state.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    // Atomic in-flight guards for state-changing business operations, preventing rapid-tap
    // duplicate requests. Each operation has its own guard (compareAndSet provides an atomic
    // check-and-set) so two rapid-tap callers cannot both pass and launch duplicate repository
    // coroutines, and one operation's reload via loadBusinessData() cannot desync another
    // operation's guard/_isLoading lifecycle. Reset each with .set(false) in its finally block.
    private val isSwitchingAccountGuard = AtomicBoolean(false)
    private val isTogglingMonetizationGuard = AtomicBoolean(false)
    private val isApplyingVerificationGuard = AtomicBoolean(false)

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        loadBusinessData()
    }

    fun loadBusinessData() {
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null
            try {
                val userId = authRepository.getCurrentUserId()

                if (userId != null) {
                    val businessAccountResult = businessRepository.getBusinessAccount(userId)
                    val businessAccount = businessAccountResult.getOrNull()

                    val accountType = businessAccount?.accountType ?: AccountType.PERSONAL

                    val analyticsResult = businessRepository.getAnalytics(userId)
                    val analytics = analyticsResult.getOrNull()

                    val revenueResult = businessRepository.getRevenue(userId)
                    val revenue = revenueResult.getOrNull()

                    _state.value = _state.value.copy(
                        accountType = accountType,
                        isBusinessAccount = accountType != AccountType.PERSONAL,
                        monetizationEnabled = businessAccount?.monetizationEnabled ?: false,
                        verificationStatus = businessAccount?.verificationStatus ?: VerificationStatus.NOT_APPLIED,
                        analytics = analytics,
                        revenue = revenue
                    )
                }
            } catch (e: Exception) {
                _error.value = "Failed to load business data: ${e.message}"
                e.printStackTrace()
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun switchToBusinessAccount() {
        // Guard against duplicate concurrent account-type switch requests from rapid taps.
        if (!isSwitchingAccountGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        viewModelScope.launch {
            var reloading = false
            try {
                val userId = authRepository.getCurrentUserId() ?: return@launch

                businessRepository.createBusinessAccount(userId)
                    .onSuccess {
                        // loadBusinessData() manages _isLoading itself; suppress the
                        // finally-block reset here so it doesn't race with the child
                        // coroutine's flag set.
                        reloading = true
                        loadBusinessData()
                    }
                    .onFailure { e ->
                        _error.value = "Failed to switch account type: ${e.message}"
                    }
            } catch (e: Exception) {
                _error.value = "Failed to switch account type: ${e.message}"
            } finally {
                if (!reloading) {
                    _isLoading.value = false
                }
                isSwitchingAccountGuard.set(false)
            }
        }
    }

    fun toggleMonetization(enabled: Boolean) {
        // Guard against duplicate concurrent monetization toggle requests from rapid taps.
        if (!isTogglingMonetizationGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        viewModelScope.launch {
            var reloading = false
            try {
                val userId = authRepository.getCurrentUserId() ?: return@launch

                businessRepository.updateMonetization(userId, enabled)
                    .onSuccess {
                        _state.value = _state.value.copy(monetizationEnabled = enabled)
                    }
                    .onFailure { e ->
                        _error.value = "Failed to update monetization settings: ${e.message}"
                        reloading = true
                        loadBusinessData()
                    }
            } catch (e: Exception) {
                _error.value = "Failed to update monetization settings: ${e.message}"
                reloading = true
                loadBusinessData()
            } finally {
                if (!reloading) {
                    _isLoading.value = false
                }
                isTogglingMonetizationGuard.set(false)
            }
        }
    }

    fun applyForVerification() {
        // Guard against duplicate concurrent verification-apply requests from rapid taps.
        if (!isApplyingVerificationGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        viewModelScope.launch {
             try {
                val userId = authRepository.getCurrentUserId() ?: return@launch

                businessRepository.applyForVerification(userId)
                    .onSuccess {
                        _state.value = _state.value.copy(verificationStatus = VerificationStatus.PENDING)
                    }
                    .onFailure { e ->
                        _error.value = "Failed to apply for verification: ${e.message}"
                    }
            } catch (e: Exception) {
                _error.value = "Failed to apply for verification: ${e.message}"
            } finally {
                _isLoading.value = false
                isApplyingVerificationGuard.set(false)
            }
        }
    }

    fun clearError() {
        _error.value = null
    }
}

data class BusinessPlatformState(
    val accountType: AccountType,
    val isBusinessAccount: Boolean,
    val analytics: AnalyticsData?,
    val monetizationEnabled: Boolean,
    val revenue: RevenueData?,
    val verificationStatus: VerificationStatus
)
