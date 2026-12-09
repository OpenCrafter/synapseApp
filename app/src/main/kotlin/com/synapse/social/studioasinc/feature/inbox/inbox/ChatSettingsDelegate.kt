package com.synapse.social.studioasinc.feature.inbox.inbox

import com.synapse.social.studioasinc.core.util.ChatLockManager
import com.synapse.social.studioasinc.shared.domain.model.chat.DisappearingMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

import com.synapse.social.studioasinc.shared.domain.usecase.chat.SetDisappearingModeUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class ChatSettingsDelegate(
    private val chatLockManager: ChatLockManager,
    private val setDisappearingModeUseCase: SetDisappearingModeUseCase,
    private val viewModelScope: CoroutineScope,
    private val _disappearingMode: MutableStateFlow<DisappearingMode>,
    private val currentChatIdProvider: () -> String?
) {

    // ===== Disappearing mode save status =====
    // Tracks the async save result so the UI can keep the confirmation dialog
    // open until the result is known.
    sealed class DisappearingModeSaveStatus {
        object Idle : DisappearingModeSaveStatus()
        object Saving : DisappearingModeSaveStatus()
        object Success : DisappearingModeSaveStatus()
        data class Failure(val message: String) : DisappearingModeSaveStatus()
    }

    private val _disappearingModeSaveStatus = MutableStateFlow<DisappearingModeSaveStatus>(DisappearingModeSaveStatus.Idle)
    val disappearingModeSaveStatus: StateFlow<DisappearingModeSaveStatus> = _disappearingModeSaveStatus.asStateFlow()

    // Guard against rapid-tap duplicate disappearing-mode change requests. Set synchronously before
    // launching so a near-simultaneous second tap cannot pass the check-then-launch window; cleared
    // in a finally block so the user can retry after success or failure.
    private val _isUpdatingDisappearingMode = MutableStateFlow(false)
    val isUpdatingDisappearingMode: StateFlow<Boolean> = _isUpdatingDisappearingMode.asStateFlow()

    fun resetDisappearingModeSaveStatus() {
        _disappearingModeSaveStatus.value = DisappearingModeSaveStatus.Idle
    }

    fun isChatLocked(): Boolean {
        return currentChatIdProvider()?.let { chatLockManager.isChatLocked(it) } ?: false
    }

    fun lockCurrentChat() {
        currentChatIdProvider()?.let { chatLockManager.lockChat(it) }
    }

    fun unlockCurrentChat() {
        currentChatIdProvider()?.let { chatLockManager.unlockChat(it) }
    }

    fun setDisappearingMode(mode: DisappearingMode) {
<<<<<<< HEAD
        // Guard against rapid-tap duplicate requests: ignore a second tap while the first is in flight.
        if (_isUpdatingDisappearingMode.value) return
=======
        // Guard against rapid-tap duplicate requests: ignore a second call while a save is in flight.
        if (_disappearingModeSaveStatus.value == DisappearingModeSaveStatus.Saving) return
>>>>>>> origin/06-12-2026
        val chatId = currentChatIdProvider() ?: return
        // Mark updating synchronously before launching to prevent a TOCTOU race: a rapid second tap
        // could otherwise pass the guard before the flag is raised. The null-check above ensures we
        // only raise the flag when committed to launching the coroutine, so the finally block always
        // runs to clear it.
        _isUpdatingDisappearingMode.value = true
        val previousMode = _disappearingMode.value
        _disappearingMode.value = mode
        _disappearingModeSaveStatus.value = DisappearingModeSaveStatus.Saving
        viewModelScope.launch {
            try {
                val result = setDisappearingModeUseCase(chatId, mode)
                if (result.isSuccess) {
                    _disappearingModeSaveStatus.value = DisappearingModeSaveStatus.Success
                } else {
                    // Roll back the optimistic mode update so the dialog does not
                    // show the failed selection as the active mode.
                    _disappearingMode.value = previousMode
                    _disappearingModeSaveStatus.value = DisappearingModeSaveStatus.Failure(result.exceptionOrNull()?.message ?: "Failed to save disappearing mode")
                }
            } finally {
                _isUpdatingDisappearingMode.value = false
            }
        }
    }
}
