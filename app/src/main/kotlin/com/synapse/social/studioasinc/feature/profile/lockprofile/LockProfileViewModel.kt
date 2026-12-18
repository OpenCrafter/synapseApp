package com.synapse.social.studioasinc.feature.profile.lockprofile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.domain.usecase.profile.GetProfileUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.GetPendingFollowRequestsUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.RespondToFollowRequestUseCase
import com.synapse.social.studioasinc.domain.model.ProfileFollowRequest
import com.synapse.social.studioasinc.domain.usecase.profile.LockProfileUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.auth.GetCurrentUserIdUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

data class LockProfileUiState(
    val isPrivate: Boolean = false,
    val isLoading: Boolean = false,
    val isProfileLoaded: Boolean = false,
    val isSaved: Boolean = false,
    val error: String? = null,
    val followRequests: List<ProfileFollowRequest> = emptyList(),
    val isLoadingRequests: Boolean = false,
    val requestsError: String? = null,
    val respondingToRequestId: String? = null
)

@HiltViewModel
class LockProfileViewModel @Inject constructor(
    private val lockProfileUseCase: LockProfileUseCase,
    private val getCurrentUserIdUseCase: GetCurrentUserIdUseCase,
    private val getProfileUseCase: GetProfileUseCase,
    private val getPendingFollowRequestsUseCase: GetPendingFollowRequestsUseCase,
    private val respondToFollowRequestUseCase: RespondToFollowRequestUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow(LockProfileUiState())
    val uiState: StateFlow<LockProfileUiState> = _uiState.asStateFlow()

    private var currentUserId: String? = null
    private var persistedIsPrivate: Boolean = false
    private val respondToRequestGuard = AtomicBoolean(false)
    private val saveGuard = AtomicBoolean(false)

    init {
        loadCurrentProfile()
    }

    private fun loadCurrentProfile() {
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isLoading = true) }
                val userId = getCurrentUserIdUseCase()
                currentUserId = userId

                if (userId != null) {
                    getProfileUseCase(userId).take(1).collect { result ->
                        result.onSuccess { profile ->
                            persistedIsPrivate = profile.isPrivate
                            _uiState.update { it.copy(isPrivate = profile.isPrivate, isLoading = false, isProfileLoaded = true, error = null) }
                            if (profile.isPrivate) loadPendingRequests()
                        }.onFailure { error ->
                            _uiState.update { it.copy(error = error.message, isLoading = false) }
                        }
                    }
                } else {
                    _uiState.update { it.copy(error = "User not logged in", isLoading = false) }
                }
            } finally {
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun loadPendingRequests() {
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isLoadingRequests = true, requestsError = null) }
                getPendingFollowRequestsUseCase().onSuccess { requests ->
                    _uiState.update { it.copy(followRequests = requests, isLoadingRequests = false) }
                }.onFailure { error ->
                    _uiState.update { it.copy(isLoadingRequests = false, requestsError = error.message) }
                }
            } finally {
                // Always reset isLoadingRequests, even if the coroutine is cancelled before the
                // callbacks run, so the follow-requests section can be reloaded.
                if (_uiState.value.isLoadingRequests) {
                    _uiState.update { it.copy(isLoadingRequests = false) }
                }
            }
        }
    }

    fun respondToRequest(requesterUid: String, accept: Boolean) {
        // Guard against duplicate concurrent respond-to-request calls from rapid taps.
        // Atomically check-and-set the in-flight flag to prevent a TOCTOU race where two
        // rapid taps both pass a separate check before either sets the flag.
        if (!respondToRequestGuard.compareAndSet(false, true)) return
        _uiState.value = _uiState.value.copy(respondingToRequestId = requesterUid, requestsError = null)

        viewModelScope.launch {
            try {
                respondToFollowRequestUseCase(requesterUid, accept).onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            followRequests = state.followRequests.filterNot { it.requesterId == requesterUid },
                            respondingToRequestId = null
                        )
                    }
                }.onFailure { error ->
                    _uiState.update { it.copy(respondingToRequestId = null, requestsError = error.message) }
                }
            } finally {
                respondToRequestGuard.set(false)
            }
        }
    }

    fun toggleLock(isLocked: Boolean) {
        if (!_uiState.value.isProfileLoaded || _uiState.value.isLoading) return
        _uiState.update { it.copy(isPrivate = isLocked, error = null) }
    }

    fun save() {
        val userId = currentUserId
        if (userId == null) {
            _uiState.update { it.copy(error = "User not logged in") }
            return
        }
        // Guard against duplicate concurrent save calls from rapid taps.
        // Atomically check-and-set the in-flight flag to prevent a TOCTOU race where two
        // rapid taps both pass a separate check before either sets the flag.
        if (!saveGuard.compareAndSet(false, true)) return
        val isLocked = _uiState.value.isPrivate
        _uiState.value = _uiState.value.copy(isLoading = true)

        viewModelScope.launch {
            try {
                lockProfileUseCase(userId, isLocked).collect { result ->
                    result.onSuccess {
                        persistedIsPrivate = isLocked
                        _uiState.update { it.copy(isLoading = false, isSaved = true) }
                    }.onFailure { error ->
                        _uiState.update { it.copy(isPrivate = persistedIsPrivate, isLoading = false, error = error.message) }
                    }
                }
            } finally {
                // Always release the loading flag so the user can retry after success,
                // failure, or coroutine cancellation. Matches the established convention
                // used by WorkEducationViewModel, InterestsSkillsViewModel, etc.
                _uiState.update { if (it.isLoading) it.copy(isLoading = false) else it }
                saveGuard.set(false)
            }
        }
    }
}
