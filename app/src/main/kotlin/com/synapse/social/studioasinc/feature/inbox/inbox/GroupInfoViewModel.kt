package com.synapse.social.studioasinc.feature.inbox.inbox

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.R
import com.synapse.social.studioasinc.shared.domain.model.MediaType
import com.synapse.social.studioasinc.shared.domain.model.User
import com.synapse.social.studioasinc.shared.domain.model.chat.ChatInfo
import com.synapse.social.studioasinc.shared.domain.model.chat.DisappearingMode
import com.synapse.social.studioasinc.shared.domain.model.chat.GroupJoinRequest
import com.synapse.social.studioasinc.shared.domain.repository.ChatRepository
import com.synapse.social.studioasinc.shared.domain.repository.GroupCreationRepository
import com.synapse.social.studioasinc.shared.domain.usecase.UploadMediaUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.follow.GetFollowingUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.user.SearchUsersUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Single source of truth for the group info screen.
 *
 * Errors and success notices are carried as string-resource ids (`errorRes` / `successMessageRes`)
 * so the presentation layer stays free of hardcoded copy.
 */
data class GroupInfoUiState(
    val isLoading: Boolean = true,
    val groupInfo: ChatInfo? = null,
    val members: List<Pair<User, Boolean>> = emptyList(),
    val pendingRequests: List<GroupJoinRequest> = emptyList(),
    val inviteCode: String? = null,
    val isMuted: Boolean = false,
    val isMuteUpdating: Boolean = false,
    val currentUserIsAdmin: Boolean = false,
    val currentUserIsCreator: Boolean = false,
    val currentUserId: String? = null,
    val errorRes: Int? = null,
    val successMessageRes: Int? = null,
    /** True while a group report submission is in flight; used to disable the confirm button. */
    val isReporting: Boolean = false,
    /** True while an invite link rotation is in flight; used to disable the confirm button. */
    val isRevokingInvite: Boolean = false,
    /** True while a join-request approve or decline is in flight; used to disable the confirm buttons. */
    val isProcessingJoinRequest: Boolean = false,
    /** True while a member role change (promote/demote admin) is in flight; used to disable the action buttons. */
    val isProcessingMemberRole: Boolean = false,
    /** True while a member removal is in flight; used to keep the confirmation dialog open until the result is known. */
    val isRemoving: Boolean = false,
    /** True while a leave-group operation is in flight; used to keep the confirmation dialog open until the result is known. */
    val isLeaving: Boolean = false,
    /** True while a group deletion is in flight; used to keep the delete confirmation dialog open until the result is known. */
    val isDeleting: Boolean = false,
    /** True while a group name update is in flight; used to disable the confirm button and prevent double-tap. */
    val isUpdatingName: Boolean = false,
    /** True while a group description update is in flight; used to disable the confirm button and prevent double-tap. */
    val isUpdatingDescription: Boolean = false,
    /** True while a disappearing-mode update is in flight; used to disable the confirm button and prevent double-tap. */
    val isUpdatingDisappearingMode: Boolean = false,
    val memberSearchQuery: String = "",
    val filteredMembers: List<Pair<User, Boolean>> = emptyList(),
    /** True when the current user may edit group info: admins always, members only when the group allows it. */
    val canEditGroupInfo: Boolean = false,
    val isAvatarUploading: Boolean = false,
    /** True while a group avatar update is in flight; used to disable the confirm button and prevent double-tap. */
    val isUpdatingAvatar: Boolean = false,
    val addableUsers: List<User> = emptyList(),
    val selectedUsersToAdd: List<User> = emptyList(),
    val addMemberSearchQuery: String = "",
    val isLoadingContacts: Boolean = false,
    /** True while the add-members request is in flight; used to disable the confirm button and
     *  prevent the sheet from being dismissed before the result is known. */
    val isAddingMembers: Boolean = false,
    /** True while a group settings toggle write (only-admins-can-message, allow-member-invites,
     *  require-join-approval, allow-member-settings-edits) is in flight; used to disable the
     *  toggle and prevent duplicate rapid-tap requests. */
    val isUpdatingSettings: Boolean = false
)

@HiltViewModel
class GroupInfoViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val chatRepository: ChatRepository,
    private val groupCreationRepository: GroupCreationRepository,
    private val searchUsersUseCase: SearchUsersUseCase,
    private val getFollowingUseCase: GetFollowingUseCase,
    private val uploadMediaUseCase: UploadMediaUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow(GroupInfoUiState())
    val uiState: StateFlow<GroupInfoUiState> = _uiState.asStateFlow()

    private var currentChatId: String? = null
    private var addMemberSearchJob: Job? = null
    private var addableContactsCache = emptyList<User>()

    /** Atomic in-flight guards for destructive group operations, preventing rapid-tap duplicates. */
    private val isLeavingGuard = AtomicBoolean(false)
    private val isDeletingGuard = AtomicBoolean(false)
    private val isReportingGuard = AtomicBoolean(false)
    private val isAvatarUploadingGuard = AtomicBoolean(false)

    // region Loading

    /** Loads group info, members, invite code, mute status and pending join requests in parallel. */
    fun loadGroupInfo(chatId: String) {
        currentChatId = chatId
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorRes = null)
            try {
                val userId = chatRepository.getCurrentUserId()

                val infoDeferred = async { chatRepository.getChatInfo(chatId) }
                val membersDeferred = async { chatRepository.getGroupMembers(chatId) }
                val inviteDeferred = async { groupCreationRepository.getGroupInviteCode(chatId) }
                val muteDeferred = async { chatRepository.getConversationMuteStatus(chatId) }
                val requestsDeferred = async { groupCreationRepository.getPendingGroupJoinRequests(chatId) }

                val info = infoDeferred.await().getOrNull()
                val members = membersDeferred.await().getOrNull()?.distinctBy { it.first.uid } ?: emptyList()
                val inviteCode = inviteDeferred.await().getOrNull()
                val isMuted = muteDeferred.await().getOrNull() ?: false
                val requests = requestsDeferred.await().getOrNull() ?: emptyList()

                val createdBy = info?.createdBy
                val isCreator = createdBy != null && createdBy == userId
                val isAdmin = members.find { it.first.uid == userId }?.second == true || isCreator

                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isUpdatingSettings = false,
                    groupInfo = info,
                    members = members,
                    filteredMembers = members,
                    pendingRequests = requests,
                    inviteCode = inviteCode,
                    isMuted = isMuted,
                    currentUserIsAdmin = isAdmin,
                    currentUserIsCreator = isCreator,
                    currentUserId = userId,
                    canEditGroupInfo = isAdmin || info?.allowMemberSettingsEdits == true
                )
            } finally {
                // Guarantee isLoading is reset even if the coroutine is cancelled before
                // the result is applied, preventing a stuck loading spinner on the group info screen.
                if (_uiState.value.isLoading) {
                    _uiState.value = _uiState.value.copy(isLoading = false)
                }
            }
        }
    }

    /**
     * Loads only what the participants screen renders — group info (for the creator id) and the roster —
     * so opening that screen doesn't pay for the invite code, mute status or request queue.
     */
    fun loadParticipants(chatId: String) {
        currentChatId = chatId
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorRes = null)
            try {
                val userId = chatRepository.getCurrentUserId()
                val info = chatRepository.getChatInfo(chatId).getOrNull()
                val members = chatRepository.getGroupMembers(chatId).getOrNull()?.distinctBy { it.first.uid } ?: emptyList()
                val isCreator = info?.createdBy != null && info.createdBy == userId
                val isAdmin = members.find { it.first.uid == userId }?.second == true || isCreator

                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isUpdatingSettings = false,
                    groupInfo = info,
                    members = members,
                    filteredMembers = members,
                    currentUserIsAdmin = isAdmin,
                    currentUserIsCreator = isCreator,
                    currentUserId = userId,
                    canEditGroupInfo = isAdmin || info?.allowMemberSettingsEdits == true
                )
            } finally {
                // Guarantee isLoading is reset even if the coroutine is cancelled before
                // the result is applied, preventing a stuck loading spinner on the group info screen.
                if (_uiState.value.isLoading) {
                    _uiState.value = _uiState.value.copy(isLoading = false)
                }
            }
        }
    }

    /** Re-reads the member roster and re-applies the active search filter. */
    private suspend fun reloadMembers(chatId: String) {
        chatRepository.getGroupMembers(chatId).onSuccess { loaded ->
            val distinct = loaded.distinctBy { it.first.uid }
            val state = _uiState.value
            val nowAdmin = distinct.find { it.first.uid == state.currentUserId }?.second == true ||
                state.currentUserIsCreator
            _uiState.value = state.copy(
                members = distinct,
                currentUserIsAdmin = nowAdmin,
                canEditGroupInfo = nowAdmin || state.groupInfo?.allowMemberSettingsEdits == true
            )
            filterMembers()
        }
    }

    /** Re-reads the pending join request queue. */
    private suspend fun reloadPendingRequests(chatId: String) {
        groupCreationRepository.getPendingGroupJoinRequests(chatId)
            .onSuccess { requests ->
                _uiState.value = _uiState.value.copy(pendingRequests = requests)
            }
            .onFailure {
                _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_requests)
            }
    }

    // endregion

    // region Group profile edits

    fun updateGroupName(name: String, onResult: () -> Unit) {
        val chatId = currentChatId ?: return
        // Guard against duplicate concurrent group-name update requests from rapid taps.
        if (_uiState.value.isUpdatingName) return
        _uiState.value = _uiState.value.copy(isUpdatingName = true)
        viewModelScope.launch {
            try {
                chatRepository.updateGroupInfo(chatId, name = name)
                    .onSuccess { updated ->
                        _uiState.value = _uiState.value.copy(groupInfo = updated, errorRes = null, isUpdatingName = false)
                        onResult()
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_create, isUpdatingName = false)
                    }
            } finally {
                // Always reset isUpdatingName, even if the repository call throws instead of
                // returning Result.failure, so the name-update button is not bricked.
                if (_uiState.value.isUpdatingName) {
                    _uiState.value = _uiState.value.copy(isUpdatingName = false)
                }
            }
        }
    }

    fun updateGroupDescription(description: String, onResult: () -> Unit) {
        val chatId = currentChatId ?: return
        // Guard against duplicate concurrent description-update requests from rapid taps.
        if (_uiState.value.isUpdatingDescription) return
        _uiState.value = _uiState.value.copy(isUpdatingDescription = true)
        viewModelScope.launch {
            try {
                chatRepository.updateGroupInfo(chatId, description = description)
                    .onSuccess { updated ->
                        _uiState.value = _uiState.value.copy(groupInfo = updated, errorRes = null, isUpdatingDescription = false)
                        onResult()
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_create, isUpdatingDescription = false)
                    }
            } finally {
                // Always reset isUpdatingDescription, even if the repository call throws instead of
                // returning Result.failure, so the save button is not bricked.
                if (_uiState.value.isUpdatingDescription) {
                    _uiState.value = _uiState.value.copy(isUpdatingDescription = false)
                }
            }
        }
    }

    fun updateGroupAvatar(avatarUrl: String) {
        val chatId = currentChatId ?: return
        // Guard against duplicate concurrent avatar-update requests from rapid taps.
        if (_uiState.value.isUpdatingAvatar) return
        _uiState.value = _uiState.value.copy(isUpdatingAvatar = true)
        viewModelScope.launch {
            try {
                chatRepository.updateGroupInfo(chatId, avatarUrl = avatarUrl)
                    .onSuccess { updated ->
                        _uiState.value = _uiState.value.copy(groupInfo = updated, errorRes = null, isUpdatingAvatar = false)
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_create, isUpdatingAvatar = false)
                    }
            } finally {
                if (_uiState.value.isUpdatingAvatar) {
                    _uiState.value = _uiState.value.copy(isUpdatingAvatar = false)
                }
            }
        }
    }

    /**
     * Copies the picked image [uri] into the cache, uploads it to the `group-avatars` bucket and,
     * on success, persists the resulting URL as the group avatar (encrypted fan-out in the repository).
     */
    fun onGroupAvatarPicked(uri: Uri) {
        val chatId = currentChatId ?: return
        // Atomic in-flight guard: close the TOCTOU window where two rapid taps both pass the
        // isAvatarUploading check before either one sets the flag inside the coroutine launch.
        if (!isAvatarUploadingGuard.compareAndSet(false, true)) return

        _uiState.value = _uiState.value.copy(isAvatarUploading = true, errorRes = null)
        viewModelScope.launch {
            try {
                val file = copyUriToCache(uri)
                if (file == null) {
                    _uiState.value = _uiState.value.copy(isAvatarUploading = false, errorRes = R.string.group_avatar_upload_failed)
                    return@launch
                }
                uploadMediaUseCase(
                    filePath = file.absolutePath,
                    mediaType = MediaType.IMAGE,
                    bucketName = GROUP_AVATAR_BUCKET,
                    requirePrivateStorage = true,
                    onProgress = { }
                ).onSuccess { result ->
                    _uiState.value = _uiState.value.copy(isAvatarUploading = false)
                    chatRepository.updateGroupInfo(chatId, avatarUrl = result.url)
                        .onSuccess { updated -> _uiState.value = _uiState.value.copy(groupInfo = updated, errorRes = null) }
                        .onFailure { _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_create) }
                }.onFailure {
                    _uiState.value = _uiState.value.copy(isAvatarUploading = false, errorRes = R.string.group_avatar_upload_failed)
                }
            } finally {
                // Always release the in-flight guard and reset the uploading flag so a cancelled
                // coroutine cannot leave `isAvatarUploading` stuck at `true`.
                isAvatarUploadingGuard.set(false)
                _uiState.value = _uiState.value.copy(isAvatarUploading = false)
            }
        }
    }

    private fun copyUriToCache(uri: Uri): File? = try {
        val dest = File(context.cacheDir, "group_avatar_${System.currentTimeMillis()}.jpg")
        val input = context.contentResolver.openInputStream(uri) ?: return null
        input.use { stream -> dest.outputStream().use { output -> stream.copyTo(output) } }
        dest
    } catch (e: Exception) {
        null
    }

    // endregion

    // region Group settings toggles

    fun toggleOnlyAdminsCanMessage(enabled: Boolean) {
        val chatId = currentChatId ?: return
        // Guard against duplicate concurrent settings-write requests from rapid taps.
        if (_uiState.value.isUpdatingSettings) return
        _uiState.value = _uiState.value.copy(isUpdatingSettings = true)
        viewModelScope.launch {
            try {
                chatRepository.toggleOnlyAdminsCanMessage(chatId, enabled)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(
                            groupInfo = _uiState.value.groupInfo?.copy(onlyAdminsCanMessage = enabled),
                            errorRes = null,
                            isUpdatingSettings = false
                        )
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_create, isUpdatingSettings = false)
                    }
            } finally {
                // Always reset isUpdatingSettings, even if the repository call throws instead of
                // returning Result.failure, so the toggles are not bricked.
                if (_uiState.value.isUpdatingSettings) {
                    _uiState.value = _uiState.value.copy(isUpdatingSettings = false)
                }
            }
        }
    }

    fun toggleAllowMemberInvites(enabled: Boolean) {
        val chatId = currentChatId ?: return
        // Guard against duplicate concurrent settings-write requests from rapid taps.
        if (_uiState.value.isUpdatingSettings) return
        _uiState.value = _uiState.value.copy(isUpdatingSettings = true)
        viewModelScope.launch {
            try {
                chatRepository.updateGroupPrivacy(chatId, allowMemberInvites = enabled)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(
                            groupInfo = _uiState.value.groupInfo?.copy(allowMemberInvites = enabled),
                            errorRes = null,
                            isUpdatingSettings = false
                        )
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_create, isUpdatingSettings = false)
                    }
            } finally {
                if (_uiState.value.isUpdatingSettings) {
                    _uiState.value = _uiState.value.copy(isUpdatingSettings = false)
                }
            }
        }
    }

    fun toggleRequireJoinApproval(enabled: Boolean) {
        val chatId = currentChatId ?: return
        // Guard against duplicate concurrent settings-write requests from rapid taps.
        if (_uiState.value.isUpdatingSettings) return
        _uiState.value = _uiState.value.copy(isUpdatingSettings = true)
        viewModelScope.launch {
            try {
                chatRepository.updateGroupPrivacy(chatId, requireJoinApproval = enabled)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(
                            groupInfo = _uiState.value.groupInfo?.copy(requireJoinApproval = enabled),
                            errorRes = null,
                            isUpdatingSettings = false
                        )
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_create, isUpdatingSettings = false)
                    }
            } finally {
                if (_uiState.value.isUpdatingSettings) {
                    _uiState.value = _uiState.value.copy(isUpdatingSettings = false)
                }
            }
        }
    }

    fun toggleAllowMemberSettingsEdits(enabled: Boolean) {
        val chatId = currentChatId ?: return
        // Guard against duplicate concurrent settings-write requests from rapid taps.
        if (_uiState.value.isUpdatingSettings) return
        _uiState.value = _uiState.value.copy(isUpdatingSettings = true)
        viewModelScope.launch {
            try {
                chatRepository.updateGroupPrivacy(chatId, allowMemberSettingsEdits = enabled)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(
                            groupInfo = _uiState.value.groupInfo?.copy(allowMemberSettingsEdits = enabled),
                            errorRes = null,
                            isUpdatingSettings = false
                        )
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_create, isUpdatingSettings = false)
                    }
            } finally {
                if (_uiState.value.isUpdatingSettings) {
                    _uiState.value = _uiState.value.copy(isUpdatingSettings = false)
                }
            }
        }
    }

    fun setDisappearingMode(mode: DisappearingMode, onResult: (Boolean) -> Unit) {
        val chatId = currentChatId ?: return
        // Guard against duplicate concurrent disappearing-mode change requests from rapid taps.
        if (_uiState.value.isUpdatingDisappearingMode) return
        _uiState.value = _uiState.value.copy(isUpdatingDisappearingMode = true)
        viewModelScope.launch {
            try {
                chatRepository.setDisappearingMode(chatId, mode)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(
                            groupInfo = _uiState.value.groupInfo?.copy(disappearingMode = mode),
                            errorRes = null,
                            isUpdatingDisappearingMode = false
                        )
                        onResult(true)
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(
                            errorRes = R.string.chat_info_error_update_disappearing_mode,
                            isUpdatingDisappearingMode = false
                        )
                        onResult(false)
                    }
            } finally {
                // Always reset the guard, even if the repository call throws instead of
                // returning Result.failure, so the disappearing-mode toggle is not bricked.
                if (_uiState.value.isUpdatingDisappearingMode) {
                    _uiState.value = _uiState.value.copy(isUpdatingDisappearingMode = false)
                }
            }
        }
    }

    fun toggleMute() {
        val chatId = currentChatId ?: return
        // Guard against duplicate concurrent mute-toggle requests from rapid taps.
        if (_uiState.value.isMuteUpdating) return
        val newMuted = !_uiState.value.isMuted
        _uiState.value = _uiState.value.copy(isMuteUpdating = true)
        viewModelScope.launch {
            try {
                chatRepository.setConversationMuteStatus(chatId, newMuted)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(isMuted = newMuted, errorRes = null)
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_create)
                    }
            } finally {
                _uiState.value = _uiState.value.copy(isMuteUpdating = false)
            }
        }
    }

    // endregion

    // region Invite link

    fun rotateInviteCode(onResult: (Boolean) -> Unit = {}) {
        val chatId = currentChatId ?: return
        // Guard against duplicate concurrent invite-rotation requests from rapid taps.
        if (_uiState.value.isRevokingInvite) return
        _uiState.value = _uiState.value.copy(isRevokingInvite = true)
        viewModelScope.launch {
            try {
                groupCreationRepository.rotateGroupInviteCode(chatId)
                    .onSuccess { code ->
                        _uiState.value = _uiState.value.copy(inviteCode = code, errorRes = null, isRevokingInvite = false)
                        onResult(true)
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_invite, isRevokingInvite = false)
                        onResult(false)
                    }
            } finally {
                // Always reset isRevokingInvite, even if the coroutine is cancelled before onSuccess/onFailure
                // runs, so the rotate-invite button is not bricked and the user can retry.
                if (_uiState.value.isRevokingInvite) {
                    _uiState.value = _uiState.value.copy(isRevokingInvite = false)
                }
            }
        }
    }

    // endregion

    // region Members

    fun addMember(userId: String) {
        val chatId = currentChatId ?: return
        // Guard against duplicate concurrent add-member requests from rapid taps.
        if (_uiState.value.isAddingMembers) return
        _uiState.value = _uiState.value.copy(isAddingMembers = true)
        viewModelScope.launch {
            try {
                chatRepository.addGroupMembers(chatId, listOf(userId))
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(errorRes = null, isAddingMembers = false)
                        reloadMembers(chatId)
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_member_update, isAddingMembers = false)
                    }
            } finally {
                // Always reset isAddingMembers, even if addGroupMembers throws instead of
                // returning Result.failure, so the add-member button is not bricked.
                if (_uiState.value.isAddingMembers) {
                    _uiState.value = _uiState.value.copy(isAddingMembers = false)
                }
            }
        }
    }

    /** Loads the following list, minus current members and self, as the add-member picker source. */
    fun loadAddableContacts() {
        viewModelScope.launch {
            try {
                _uiState.value = _uiState.value.copy(isLoadingContacts = true)
                val userId = chatRepository.getCurrentUserId()
                if (userId == null) {
                    _uiState.value = _uiState.value.copy(isLoadingContacts = false)
                    return@launch
                }
                getFollowingUseCase(userId).onSuccess { result ->
                    val memberIds = _uiState.value.members.map { it.first.uid }.toSet()
                    addableContactsCache = result.distinctBy { it.uid }
                        .filterNot { it.uid == userId || memberIds.contains(it.uid) }
                    _uiState.value = _uiState.value.copy(
                        isLoadingContacts = false,
                        addableUsers = addableContactsCache,
                        addMemberSearchQuery = "",
                        selectedUsersToAdd = emptyList()
                    )
                }.onFailure {
                    _uiState.value = _uiState.value.copy(isLoadingContacts = false, errorRes = R.string.group_error_member_update)
                }
            } finally {
                // Always reset isLoadingContacts, even if the coroutine is cancelled before
                // onSuccess/onFailure runs, so the contacts list is not stuck loading.
                if (_uiState.value.isLoadingContacts) {
                    _uiState.value = _uiState.value.copy(isLoadingContacts = false)
                }
            }
        }
    }

    /** Debounced user search for the add-member picker; blank query restores the following list. */
    fun onAddMemberSearch(query: String) {
        _uiState.value = _uiState.value.copy(addMemberSearchQuery = query)
        addMemberSearchJob?.cancel()
        if (query.isBlank()) {
            _uiState.value = _uiState.value.copy(addableUsers = addableContactsCache, isLoadingContacts = false)
            return
        }
        addMemberSearchJob = viewModelScope.launch {
            try {
                delay(300)
                _uiState.value = _uiState.value.copy(isLoadingContacts = true)
                searchUsersUseCase(query.trim()).onSuccess { result ->
                    val userId = chatRepository.getCurrentUserId()
                    val memberIds = _uiState.value.members.map { it.first.uid }.toSet()
                    _uiState.value = _uiState.value.copy(
                        isLoadingContacts = false,
                        addableUsers = result.distinctBy { it.uid }
                            .filterNot { it.uid == userId || memberIds.contains(it.uid) }
                    )
                }.onFailure {
                    _uiState.value = _uiState.value.copy(isLoadingContacts = false)
                }
            } finally {
                // Always reset isLoadingContacts, even if the coroutine is cancelled before
                // onSuccess/onFailure runs, so the add-member picker is not stuck loading.
                if (_uiState.value.isLoadingContacts) {
                    _uiState.value = _uiState.value.copy(isLoadingContacts = false)
                }
            }
        }
    }

    fun toggleAddMemberSelection(user: User) {
        val current = _uiState.value.selectedUsersToAdd
        _uiState.value = _uiState.value.copy(
            selectedUsersToAdd = if (current.any { it.uid == user.uid }) {
                current.filterNot { it.uid == user.uid }
            } else {
                (current + user).distinctBy { it.uid }
            }
        )
    }

    fun removeAddMemberSelection(user: User) {
        _uiState.value = _uiState.value.copy(
            selectedUsersToAdd = _uiState.value.selectedUsersToAdd.filterNot { it.uid == user.uid }
        )
    }

    fun clearAddMemberSelection() {
        _uiState.value = _uiState.value.copy(selectedUsersToAdd = emptyList())
    }

    /** Adds every selected user, then reloads the roster. [onDone] runs on success to dismiss the sheet. */
    fun confirmAddMembers(onDone: () -> Unit = {}) {
        val chatId = currentChatId ?: return
        val ids = _uiState.value.selectedUsersToAdd.map { it.uid }.distinct()
        if (ids.isEmpty()) { onDone(); return }
        if (_uiState.value.isAddingMembers) return
        _uiState.value = _uiState.value.copy(isAddingMembers = true, errorRes = null)
        viewModelScope.launch {
            try {
                chatRepository.addGroupMembers(chatId, ids)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(selectedUsersToAdd = emptyList(), errorRes = null, isAddingMembers = false)
                        reloadMembers(chatId)
                        onDone()
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_member_update, isAddingMembers = false)
                    }
            } finally {
                // Always reset isAddingMembers, even if the coroutine is cancelled before
                // onSuccess/onFailure runs, so the confirm button is not bricked.
                if (_uiState.value.isAddingMembers) {
                    _uiState.value = _uiState.value.copy(isAddingMembers = false)
                }
            }
        }
    }

    fun removeMember(userId: String, onResult: (Boolean) -> Unit = {}) {
        val chatId = currentChatId ?: return
        // Guard against duplicate concurrent remove requests from rapid taps.
        if (_uiState.value.isRemoving) return
        _uiState.value = _uiState.value.copy(isRemoving = true)
        viewModelScope.launch {
            try {
                chatRepository.removeGroupMember(chatId, userId)
                    .onSuccess {
                        val remaining = _uiState.value.members.filterNot { it.first.uid == userId }
                        _uiState.value = _uiState.value.copy(
                            members = remaining,
                            filteredMembers = _uiState.value.filteredMembers.filterNot { it.first.uid == userId },
                            errorRes = null,
                            isRemoving = false
                        )
                        onResult(true)
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_member_update, isRemoving = false)
                        onResult(false)
                    }
            } finally {
                // Always reset isRemoving, even if removeGroupMember throws instead of
                // returning Result.failure, so the Remove button and dialog are not bricked.
                if (_uiState.value.isRemoving) {
                    _uiState.value = _uiState.value.copy(isRemoving = false)
                }
            }
        }
    }

    fun promoteToAdmin(userId: String) {
        val chatId = currentChatId ?: return
        if (_uiState.value.isProcessingMemberRole) return
        _uiState.value = _uiState.value.copy(isProcessingMemberRole = true)
        viewModelScope.launch {
            try {
                chatRepository.promoteToAdmin(chatId, userId)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(errorRes = null, isProcessingMemberRole = false)
                        reloadMembers(chatId)
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_member_update, isProcessingMemberRole = false)
                    }
            } finally {
                // Always reset isProcessingMemberRole, even if promoteToAdmin throws instead of
                // returning Result.failure, so the promote button is not bricked.
                if (_uiState.value.isProcessingMemberRole) {
                    _uiState.value = _uiState.value.copy(isProcessingMemberRole = false)
                }
            }
        }
    }

    fun demoteAdmin(userId: String) {
        val chatId = currentChatId ?: return

        // Client-side guard: a group must always keep at least one admin.
        val admins = _uiState.value.members.filter { it.second }
        if (admins.size <= 1 && admins.any { it.first.uid == userId }) {
            _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_member_update)
            return
        }

        if (_uiState.value.isProcessingMemberRole) return
        _uiState.value = _uiState.value.copy(isProcessingMemberRole = true)

        viewModelScope.launch {
            try {
                chatRepository.demoteAdmin(chatId, userId)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(errorRes = null, isProcessingMemberRole = false)
                        reloadMembers(chatId)
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_member_update, isProcessingMemberRole = false)
                    }
            } finally {
                // Always reset isProcessingMemberRole, even if demoteAdmin throws instead of
                // returning Result.failure, so the demote button is not bricked.
                if (_uiState.value.isProcessingMemberRole) {
                    _uiState.value = _uiState.value.copy(isProcessingMemberRole = false)
                }
            }
        }
    }

    // endregion

    // region Join requests

    fun approveRequest(requestId: String) {
        val chatId = currentChatId ?: return
        // Guard against duplicate concurrent join-approval requests from rapid taps.
        if (_uiState.value.isProcessingJoinRequest) return
        _uiState.value = _uiState.value.copy(isProcessingJoinRequest = true)
        viewModelScope.launch {
            try {
                groupCreationRepository.approveGroupJoinRequest(requestId)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(errorRes = null, isProcessingJoinRequest = false)
                        reloadMembers(chatId)
                        reloadPendingRequests(chatId)
                        // Re-fan-out encrypted metadata so the newly approved member can decrypt it.
                        chatRepository.resyncGroupMetadata(chatId)
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_requests, isProcessingJoinRequest = false)
                    }
            } finally {
                // Always reset isProcessingJoinRequest, even if the coroutine is cancelled before
                // onSuccess/onFailure runs, so the approve button is not bricked and the user can retry.
                if (_uiState.value.isProcessingJoinRequest) {
                    _uiState.value = _uiState.value.copy(isProcessingJoinRequest = false)
                }
            }
        }
    }

    fun declineRequest(requestId: String) {
        // declineGroupJoinRequest keys off the request id only; guard against acting before load.
        if (currentChatId == null) return
        // Guard against duplicate concurrent decline requests from rapid taps.
        if (_uiState.value.isProcessingJoinRequest) return
        _uiState.value = _uiState.value.copy(isProcessingJoinRequest = true)
        viewModelScope.launch {
            try {
                groupCreationRepository.declineGroupJoinRequest(requestId)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(
                            pendingRequests = _uiState.value.pendingRequests.filterNot { it.id == requestId },
                            errorRes = null,
                            isProcessingJoinRequest = false
                        )
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_requests, isProcessingJoinRequest = false)
                    }
            } finally {
                // Always reset isProcessingJoinRequest, even if the repository call throws instead of
                // returning Result.failure, so the Decline button is not bricked.
                if (_uiState.value.isProcessingJoinRequest) {
                    _uiState.value = _uiState.value.copy(isProcessingJoinRequest = false)
                }
            }
        }
    }

    // endregion

    // region Destructive actions

    fun leaveGroup(onLeft: () -> Unit) {
        val chatId = currentChatId ?: return
        // Atomic guard against duplicate concurrent leave requests from rapid taps.
        if (!isLeavingGuard.compareAndSet(false, true)) return
        _uiState.value = _uiState.value.copy(isLeaving = true)
        viewModelScope.launch {
            try {
                chatRepository.leaveGroup(chatId)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(isLeaving = false)
                        onLeft()
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(errorRes = R.string.group_error_create, isLeaving = false)
                    }
            } finally {
                _uiState.value = _uiState.value.copy(isLeaving = false)
                isLeavingGuard.set(false)
            }
        }
    }

    fun deleteGroup(onDeleted: () -> Unit) {
        val chatId = currentChatId ?: return
        // Atomic guard against duplicate concurrent delete requests from rapid taps.
        if (!isDeletingGuard.compareAndSet(false, true)) return
        _uiState.value = _uiState.value.copy(isDeleting = true)
        viewModelScope.launch {
            try {
                chatRepository.deleteGroup(chatId)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(
                            isDeleting = false,
                            errorRes = null
                        )
                        onDeleted()
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(
                            errorRes = R.string.group_error_create,
                            isDeleting = false
                        )
                    }
            } finally {
                _uiState.value = _uiState.value.copy(isDeleting = false)
                isDeletingGuard.set(false)
            }
        }
    }

    fun reportGroup(reason: String, onResult: (Boolean) -> Unit = {}) {
        val chatId = currentChatId ?: return
        // Atomic guard against duplicate concurrent report requests from rapid taps.
        if (!isReportingGuard.compareAndSet(false, true)) return
        _uiState.value = _uiState.value.copy(isReporting = true)
        viewModelScope.launch {
            try {
                chatRepository.reportChat(chatId, reason)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(
                            successMessageRes = R.string.group_report_success,
                            errorRes = null,
                            isReporting = false
                        )
                        onResult(true)
                    }
                    .onFailure {
                        _uiState.value = _uiState.value.copy(
                            errorRes = R.string.group_error_report,
                            isReporting = false
                        )
                        onResult(false)
                    }
            } finally {
                _uiState.value = _uiState.value.copy(isReporting = false)
                isReportingGuard.set(false)
            }
        }
    }

    // endregion

    // region Member search

    fun onMemberSearchQueryChange(query: String) {
        _uiState.value = _uiState.value.copy(memberSearchQuery = query)
        filterMembers()
    }

    private fun filterMembers() {
        val query = _uiState.value.memberSearchQuery.lowercase().trim()
        val filtered = if (query.isBlank()) {
            _uiState.value.members
        } else {
            _uiState.value.members.filter { (user, _) ->
                user.displayName?.lowercase()?.contains(query) == true ||
                    user.username?.lowercase()?.contains(query) == true
            }
        }
        _uiState.value = _uiState.value.copy(filteredMembers = filtered)
    }

    // endregion

    // region One-shot message consumption

    fun clearError() {
        _uiState.value = _uiState.value.copy(errorRes = null)
    }

    fun clearSuccess() {
        _uiState.value = _uiState.value.copy(successMessageRes = null)
    }

    // endregion

    private companion object {
        const val GROUP_AVATAR_BUCKET = "group-avatars"
    }
}
