package com.synapse.social.studioasinc.presentation.editprofile.photohistory

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import com.synapse.social.studioasinc.data.repository.EditProfileRepositoryImpl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PhotoHistoryUiState(
    val isLoading: Boolean = true,
    val items: List<HistoryItem> = emptyList(),
    val error: String? = null,
    val currentPhotoUrl: String? = null,
    val photoType: PhotoType = PhotoType.PROFILE,
    /** True while a history item delete operation is in flight. */
    val isDeleting: Boolean = false,
    /** Error from the most recent delete attempt, shown in the confirmation dialog. */
    val deleteError: String? = null,
    /** True while a "set as current" profile update is in flight; guards against rapid-tap duplicate requests. */
    val isSettingCurrent: Boolean = false
)

sealed class PhotoHistoryEvent {
    data class LoadHistory(val type: PhotoType) : PhotoHistoryEvent()
    data class SetAsCurrent(val item: HistoryItem) : PhotoHistoryEvent()
    data class DeleteItem(val item: HistoryItem) : PhotoHistoryEvent()
}

@HiltViewModel
class PhotoHistoryViewModel @Inject constructor(
    application: Application,
    private val repository: EditProfileRepositoryImpl
) : AndroidViewModel(application) {


    private val _uiState = MutableStateFlow(PhotoHistoryUiState())
    val uiState: StateFlow<PhotoHistoryUiState> = _uiState.asStateFlow()

    fun onEvent(event: PhotoHistoryEvent) {
        when (event) {
            is PhotoHistoryEvent.LoadHistory -> loadHistory(event.type)
            is PhotoHistoryEvent.SetAsCurrent -> setAsCurrent(event.item)
            is PhotoHistoryEvent.DeleteItem -> deleteItem(event.item)
        }
    }

    private fun loadHistory(type: PhotoType, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null, photoType = type) }
            try {
                val userId = repository.getCurrentUserId()
                if (userId == null) {
                     _uiState.update { it.copy(isLoading = false, error = "User not logged in") }
                     onComplete()
                     return@launch
                }


                val historyFlow = when (type) {
                    PhotoType.PROFILE -> repository.getProfileHistory(userId)
                    PhotoType.COVER -> repository.getCoverHistory(userId)
                }

                historyFlow.collect { result ->
                    result.fold(
                        onSuccess = { items ->
                            _uiState.update { it.copy(items = items) }
                            fetchCurrentProfile(userId, type)
                        },
                        onFailure = { error ->
                            _uiState.update {
                                it.copy(isLoading = false, error = error.message ?: "Failed to load photo history")
                            }
                        }
                    )
                    onComplete()
                }
            } finally {
                // Always reset isLoading so the UI can recover after cancellation or unexpected failure.
                if (_uiState.value.isLoading) {
                    _uiState.update { it.copy(isLoading = false) }
                }
            }
        }
    }

    private suspend fun fetchCurrentProfile(userId: String, type: PhotoType) {
         repository.getUserProfile(userId).collect { result ->
             result.fold(
                 onSuccess = { profile ->
                     val currentUrl = when (type) {
                         PhotoType.PROFILE -> profile.avatar
                         PhotoType.COVER -> profile.profileCoverImage
                     }
                     _uiState.update { it.copy(isLoading = false, currentPhotoUrl = currentUrl) }
                 },
                 onFailure = {
                     _uiState.update { it.copy(isLoading = false) }
                 }
             )
         }
    }

    private fun setAsCurrent(item: HistoryItem) {
        // Guard against rapid-tap duplicate requests: ignore a second "set as current" tap while a
        // previous profile update is in flight. Mark the flag synchronously before launching so a
        // near-simultaneous second tap cannot pass the guard before the coroutine raises it (TOCTOU).
        if (_uiState.value.isSettingCurrent) return
        _uiState.update { it.copy(isSettingCurrent = true, error = null) }

        viewModelScope.launch {
            try {
                val userId = repository.getCurrentUserId() ?: return@launch
                val type = _uiState.value.photoType

                val isCurrent = storageObjectKey(item.imageUrl) == storageObjectKey(_uiState.value.currentPhotoUrl)
                val newUrl = if (isCurrent) null else item.imageUrl

                val updateData = mutableMapOf<String, Any?>()
                when (type) {
                    PhotoType.PROFILE -> updateData["avatar"] = newUrl
                    PhotoType.COVER -> updateData["profile_cover_image"] = newUrl
                }

                val result = repository.updateProfile(userId, updateData)

                result.fold(
                    onSuccess = {
                         _uiState.update { it.copy(currentPhotoUrl = newUrl) }
                    },
                    onFailure = { error ->
                        _uiState.update { it.copy(error = "Failed to update profile: ${error.message}") }
                    }
                )
            } finally {
                // Always clear the in-flight marker so the user can retry after success or failure.
                _uiState.update { it.copy(isSettingCurrent = false) }
            }
        }
    }

    private fun deleteItem(item: HistoryItem) {
        // Guard against duplicate concurrent delete requests from rapid taps.
        if (_uiState.value.isDeleting) return
        // Mark deleting synchronously before launching so a near-simultaneous second tap cannot
        // pass the guard before the flag is raised (TOCTOU).
        _uiState.update { it.copy(isDeleting = true, deleteError = null) }
        viewModelScope.launch {
            try {
                val type = _uiState.value.photoType
                val userId = repository.getCurrentUserId()
                if (userId == null) {
                     _uiState.update { it.copy(isDeleting = false, deleteError = "User not logged in") }
                     return@launch
                }

                if (storageObjectKey(item.imageUrl) == storageObjectKey(_uiState.value.currentPhotoUrl)) {
                     val updateData = mutableMapOf<String, Any?>()
                     when (type) {
                        PhotoType.PROFILE -> updateData["avatar"] = null
                        PhotoType.COVER -> updateData["profile_cover_image"] = null
                     }
                     val updateResult = repository.updateProfile(userId, updateData)
                     if (updateResult.isFailure) {
                         _uiState.update { it.copy(
                             isDeleting = false,
                             deleteError = "Failed to update profile: ${updateResult.exceptionOrNull()?.message ?: "unknown error"}"
                         )}
                         return@launch
                     }
                     _uiState.update { it.copy(currentPhotoUrl = null) }
                }

                val result = when (type) {
                    PhotoType.PROFILE -> repository.deleteProfileHistoryItem(item.id)
                    PhotoType.COVER -> repository.deleteCoverHistoryItem(item.id)
                }

                result.fold(
                    onSuccess = {
                        // Keep isDeleting true until the refreshed history arrives so the delete
                        // button stays disabled and the dialog cannot re-open a duplicate request.
                        loadHistory(type) {
                            _uiState.update { it.copy(isDeleting = false, deleteError = null) }
                        }
                    },
                    onFailure = { error ->
                        _uiState.update { it.copy(isDeleting = false, deleteError = "Failed to delete item: ${error.message}") }
                    }
                )
            } finally {
                _uiState.update { it.copy(isDeleting = false) }
            }
        }
    }
}
