package com.synapse.social.studioasinc.feature.stories.tray

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.data.repository.StoryRepository
import com.synapse.social.studioasinc.data.repository.UserRepositoryImpl
import com.synapse.social.studioasinc.shared.domain.repository.AuthRepository
import com.synapse.social.studioasinc.domain.model.StoryTrayState
import com.synapse.social.studioasinc.domain.model.StoryWithUser
import com.synapse.social.studioasinc.domain.model.User
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class StoryTrayViewModel @Inject constructor(
    private val storyRepository: StoryRepository,
    private val userRepository: UserRepositoryImpl,
    private val authRepository: AuthRepository
) : ViewModel() {
    private val _storyTrayState = MutableStateFlow(StoryTrayState())
    val storyTrayState: StateFlow<StoryTrayState> = _storyTrayState.asStateFlow()

    private val _currentUser = MutableStateFlow<User?>(null)
    val currentUser: StateFlow<User?> = _currentUser.asStateFlow()

    private val currentUserId: String?
        get() = authRepository.getCurrentUserId()

    init {
        loadCurrentUser()
        loadStories()
    }

    private var loadStoriesJob: kotlinx.coroutines.Job? = null
    // Tracks story IDs with a markStoryAsSeen request in flight, scoped per story so that a rapid
    // tap on one story never blocks marking another story as seen. Set before the coroutine
    // launches to avoid a TOCTOU race; cleared on both success and failure.
    private val inFlightMarkAsSeenIds = MutableStateFlow<Set<String>>(emptySet())

    private fun loadCurrentUser() {
        viewModelScope.launch {
            val userId = currentUserId ?: return@launch
            try {
                val result = withContext(Dispatchers.IO) {
                    userRepository.getUserById(userId)
                }
                if (result.isSuccess) {
                    _currentUser.value = result.getOrNull()
                } else {
                    result.exceptionOrNull()?.printStackTrace()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun loadStories() {
        val userId = currentUserId ?: run {
            _storyTrayState.update { it.copy(isLoading = false) }
            return
        }

        loadStoriesJob?.cancel()
        loadStoriesJob = viewModelScope.launch {
            _storyTrayState.update { it.copy(isLoading = true, error = null) }
            try {
                storyRepository.getActiveStories(userId)
                    .flowOn(kotlinx.coroutines.Dispatchers.IO)
                    .catch { e ->
                        _storyTrayState.update {
                            it.copy(isLoading = false, error = e.message)
                        }
                    }
                    .collect { stories ->
                        val myStory = stories.find { it.user.uid == userId }
                        val friendStories = stories.filter { it.user.uid != userId }

                        _storyTrayState.update {
                            StoryTrayState(
                                myStory = myStory,
                                friendStories = friendStories,
                                isLoading = false,
                                error = null
                            )
                        }
                    }
            } finally {
                // Always reset the loading flag so a cancelled coroutine cannot leave the stories
                // tray stuck in a loading state. Matches the established try-finally guard pattern.
                _storyTrayState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun refresh() {
        loadStories()
    }

    fun markStoryAsSeen(storyId: String) {
        val viewerId = currentUserId ?: return
        // Guard against duplicate concurrent markStoryAsSeen requests from rapid taps on the same story.
        if (inFlightMarkAsSeenIds.value.contains(storyId)) return
        // Mark in flight synchronously before launching to prevent a TOCTOU race where two
        // rapid taps both pass the guard before either records the ID.
        inFlightMarkAsSeenIds.value = inFlightMarkAsSeenIds.value + storyId
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    storyRepository.markAsSeen(storyId, viewerId)
                }
            } finally {
                inFlightMarkAsSeenIds.value = inFlightMarkAsSeenIds.value - storyId
            }
        }
    }
}
