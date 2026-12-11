package com.synapse.social.studioasinc.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.data.repository.SettingsRepository
import com.synapse.social.studioasinc.shared.domain.model.settings.ChatFolder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

sealed class FolderSaveStatus {
    object Idle : FolderSaveStatus()
    object Saving : FolderSaveStatus()
    data class Success(val message: String = "Folder saved") : FolderSaveStatus()
    data class Failure(val error: String) : FolderSaveStatus()
}

@HiltViewModel
class ChatFoldersViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _chatFolders = MutableStateFlow<List<ChatFolder>>(emptyList())
    val chatFolders: StateFlow<List<ChatFolder>> = _chatFolders.asStateFlow()

    private val _saveStatus = MutableStateFlow<FolderSaveStatus>(FolderSaveStatus.Idle)
    val saveStatus: StateFlow<FolderSaveStatus> = _saveStatus.asStateFlow()
    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    // Per-method atomic in-flight guards: independent folder operations are never blocked by
    // each other, and each guard is released even if viewModelScope is cancelled before the
    // coroutine body runs (which would otherwise leak the guard at true).
    private val addFolderGuard = AtomicBoolean(false)
    private val renameFolderGuard = AtomicBoolean(false)
    private val reorderFoldersGuard = AtomicBoolean(false)
    private val removeFolderGuard = AtomicBoolean(false)

    init {
        loadFolders()
    }

    private fun loadFolders() {
        viewModelScope.launch {
            val json = settingsRepository.chatFoldersJson.firstOrNull()
            if (!json.isNullOrBlank()) {
                try {
                    val parsedFolders = Json.decodeFromString<List<ChatFolder>>(json)
                    _chatFolders.value = parsedFolders
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    fun addFolder(name: String) {
        viewModelScope.launch {
            // Guard against duplicate concurrent add-folder requests from rapid taps.
            if (!addFolderGuard.compareAndSet(false, true)) return@launch
            val newFolder = ChatFolder(
                id = UUID.randomUUID().toString(),
                name = name
            )
            try {
                _isSaving.value = true
                _saveStatus.value = FolderSaveStatus.Saving
                val updatedList = _chatFolders.value + newFolder
                _chatFolders.value = updatedList
                saveFolders(updatedList)
                _saveStatus.value = FolderSaveStatus.Success()
            } catch (e: Exception) {
                // Revert the optimistic update so the UI reflects persisted state
                _chatFolders.value = _chatFolders.value.filter { it.id != newFolder.id }
                _saveStatus.value = FolderSaveStatus.Failure(e.message ?: "Failed to save folder")
            } finally {
                _isSaving.value = false
                addFolderGuard.set(false)
            }
        }
    }

    fun renameFolder(folderId: String, newName: String) {
        viewModelScope.launch {
            if (!renameFolderGuard.compareAndSet(false, true)) return@launch
            val originalFolder = _chatFolders.value.firstOrNull { it.id == folderId } ?: return@launch
            val originalName = originalFolder.name
            try {
                _isSaving.value = true
                _saveStatus.value = FolderSaveStatus.Saving
                val updatedList = _chatFolders.value.map { if (it.id == folderId) it.copy(name = newName) else it }
                _chatFolders.value = updatedList
                saveFolders(updatedList)
                _saveStatus.value = FolderSaveStatus.Success()
            } catch (e: Exception) {
                // Revert the optimistic update on failure
                _chatFolders.value = _chatFolders.value.map { if (it.id == folderId) it.copy(name = originalName) else it }
                _saveStatus.value = FolderSaveStatus.Failure(e.message ?: "Failed to rename folder")
            } finally {
                _isSaving.value = false
                renameFolderGuard.set(false)
            }
        }
    }

    fun reorderFolders(from: Int, to: Int) {
        viewModelScope.launch {
            if (!reorderFoldersGuard.compareAndSet(false, true)) return@launch
            val originalList = _chatFolders.value.toMutableList()
            try {
                _isSaving.value = true
                _saveStatus.value = FolderSaveStatus.Saving
                val list = originalList.toMutableList()
                list.add(to, list.removeAt(from))
                _chatFolders.value = list
                saveFolders(list)
                _saveStatus.value = FolderSaveStatus.Success()
            } catch (e: Exception) {
                _chatFolders.value = originalList
                _saveStatus.value = FolderSaveStatus.Failure(e.message ?: "Failed to save folder order")
            } finally {
                _isSaving.value = false
                reorderFoldersGuard.set(false)
            }
        }
    }

    fun removeFolder(folderId: String) {
        viewModelScope.launch {
            if (!removeFolderGuard.compareAndSet(false, true)) return@launch
            val originalList = _chatFolders.value.toMutableList()
            try {
                _isSaving.value = true
                _saveStatus.value = FolderSaveStatus.Saving
                val updatedList = originalList.filter { it.id != folderId }
                _chatFolders.value = updatedList
                saveFolders(updatedList)
                _saveStatus.value = FolderSaveStatus.Success()
            } catch (e: Exception) {
                _chatFolders.value = originalList
                _saveStatus.value = FolderSaveStatus.Failure(e.message ?: "Failed to remove folder")
            } finally {
                _isSaving.value = false
                removeFolderGuard.set(false)
            }
        }
    }

    fun clearSaveStatus() {
        _saveStatus.value = FolderSaveStatus.Idle
    }

    private suspend fun saveFolders(folders: List<ChatFolder>) {
        val json = Json.encodeToString(folders)
        settingsRepository.setChatFoldersJson(json)
    }
}