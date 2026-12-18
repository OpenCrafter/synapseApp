package com.synapse.social.studioasinc.feature.hashtag

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.domain.model.Post
import com.synapse.social.studioasinc.domain.model.ReactionType
import com.synapse.social.studioasinc.domain.usecase.post.BookmarkPostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.ReactToPostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.RepostPostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.UnrepostPostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.VotePollUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.post.DeletePostUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.post.TogglePostCommentsUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.search.GetPostsByHashtagUseCase
import com.synapse.social.studioasinc.shared.domain.repository.AuthRepository
import com.synapse.social.studioasinc.domain.usecase.post.PopulatePostPollsUseCase
import com.synapse.social.studioasinc.domain.usecase.reaction.PopulatePostReactionsUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.blocking.BlockUserUseCase
import com.synapse.social.studioasinc.domain.usecase.post.ReportPostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.RevokeVoteUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

data class HashtagFeedUiState(
    val tag: String = "",
    val posts: List<Post> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    // In-flight guards so a rapid re-tap on the same action cannot launch a second concurrent
    // repository call while the first is still in flight. Set before the coroutine launches to
    // avoid a check-then-launch race; cleared on both success and failure so the user can retry.
    // Scoped per post so that a reaction on one post never disables like buttons on other posts.
    val isReactingToPost: Set<String> = emptySet(),
    val isBookmarking: Boolean = false,
    val isVotingPoll: Boolean = false,
    val isResharing: Boolean = false,
    val isTogglingComments: Boolean = false,
    val isBlockingUser: Boolean = false,
    val isReportingPost: Boolean = false,
    val isRevokingVote: Boolean = false,
    val isDeletingPost: Boolean = false
)

@HiltViewModel
class HashtagFeedViewModel @Inject constructor(
    private val getPostsByHashtagUseCase: GetPostsByHashtagUseCase,
    private val reactToPostUseCase: ReactToPostUseCase,
    private val bookmarkPostUseCase: BookmarkPostUseCase,
    private val votePollUseCase: VotePollUseCase,
    private val deletePostUseCase: DeletePostUseCase,
    private val repostPostUseCase: RepostPostUseCase,
    private val unrepostPostUseCase: UnrepostPostUseCase,
    private val populatePostPollsUseCase: PopulatePostPollsUseCase,
    private val populatePostReactionsUseCase: PopulatePostReactionsUseCase,
    private val authRepository: AuthRepository,
    private val togglePostCommentsUseCase: TogglePostCommentsUseCase,
    private val blockUserUseCase: BlockUserUseCase,
    private val reportPostUseCase: ReportPostUseCase,
    private val revokeVoteUseCase: RevokeVoteUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow(HashtagFeedUiState())
    val uiState: StateFlow<HashtagFeedUiState> = _uiState.asStateFlow()

    // Atomic in-flight guard for delete post requests, preventing rapid-tap duplicate
    // deletions. compareAndSet closes the TOCTOU window where two rapid taps both
    // observe isDeletingPost == false before either sets the flag.
    private val isDeletingPostGuard = AtomicBoolean(false)

    /** Default reason used when reporting a post from the hashtag feed (no reason picker is shown there). */
    private val defaultReportReason = "Reported from hashtag feed"

    fun init(tag: String) {
        if (_uiState.value.tag == tag) return
        _uiState.update { it.copy(tag = tag) }
        loadPosts(tag)
    }

    private fun loadPosts(tag: String) {
        if (tag.isBlank()) {
            _uiState.update { it.copy(posts = emptyList(), isLoading = false) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                getPostsByHashtagUseCase(tag).onSuccess { searchPosts ->
                    val posts = searchPosts.map { searchPost ->
                        Post(
                            id = searchPost.id,
                            authorUid = searchPost.authorId,
                            postText = searchPost.content,
                            publishDate = searchPost.createdAt,
                            likesCount = searchPost.likesCount,
                            replyCount = searchPost.commentsCount,
                            resharesCount = searchPost.boostCount,
                            username = searchPost.authorHandle,
                            avatarUrl = searchPost.authorAvatar,
                            mediaItems = searchPost.mediaUrls?.map { url ->
                                com.synapse.social.studioasinc.domain.model.MediaItem(id = url, url = url, type = com.synapse.social.studioasinc.domain.model.MediaType.IMAGE)
                            }?.toMutableList() ?: mutableListOf()
                        )
                    }
                    val enrichedPosts = populatePostReactionsUseCase(posts)
                    val fullyEnrichedPosts = populatePostPollsUseCase(enrichedPosts)
                    _uiState.update { it.copy(posts = fullyEnrichedPosts, isLoading = false) }
                }.onFailure { e ->
                    _uiState.update { it.copy(isLoading = false, error = e.message) }
                }
            } finally {
                // Guarantee isLoading is reset even if the coroutine is cancelled before
                // onSuccess/onFailure runs, preventing a stuck loading indicator.
                if (_uiState.value.isLoading) {
                    _uiState.update { it.copy(isLoading = false) }
                }
            }
        }
    }

    fun reactToPost(post: Post, reactionType: ReactionType) {
        // Guard against rapid-tap duplicate reactions: ignore a second tap while the first is in flight.
        if (_uiState.value.isReactingToPost.contains(post.id)) return

        // Mark reacting synchronously before launching to prevent TOCTOU race: a rapid
        // second tap could otherwise pass the guard before the flag is raised.
        _uiState.update { it.copy(isReactingToPost = it.isReactingToPost + post.id) }

        viewModelScope.launch {
            try {
                reactToPostUseCase(post, reactionType).collect { result ->
                    result.onSuccess { updatedPost ->
                        _uiState.update { state ->
                            state.copy(posts = state.posts.map { if (it.id == updatedPost.id) updatedPost else it })
                        }
                    }.onFailure { e ->
                        _uiState.update { it.copy(error = e.message) }
                    }
                }
            } finally {
                _uiState.update { it.copy(isReactingToPost = it.isReactingToPost - post.id) }
            }
        }
    }

    fun bookmarkPost(post: Post) {
        // Guard against rapid-tap duplicate bookmarks: ignore a second tap while the first is in flight.
        if (_uiState.value.isBookmarking) return

        // Mark bookmarking synchronously before launching to prevent TOCTOU race: a rapid
        // second tap could otherwise pass the guard before the flag is raised.
        _uiState.update { it.copy(isBookmarking = true) }

        viewModelScope.launch {
            try {
                val userId = authRepository.getCurrentUserId() ?: return@launch
                val isBookmarked = post.isBookmarked == true
                bookmarkPostUseCase(post.id, userId, isBookmarked).collect { result ->
                    result.onSuccess {
                        _uiState.update { state ->
                            state.copy(posts = state.posts.map {
                                if (it.id == post.id) it.copy(isBookmarked = !isBookmarked) else it
                            })
                        }
                    }.onFailure { e ->
                        _uiState.update { it.copy(error = e.message) }
                    }
                }
            } finally {
                _uiState.update { it.copy(isBookmarking = false) }
            }
        }
    }

    fun votePoll(post: Post, optionIndex: Int) {
        // Guard against rapid-tap duplicate poll votes: ignore a second tap while the first is in flight.
        if (_uiState.value.isVotingPoll) return

        // Mark voting synchronously before launching to prevent TOCTOU race: a rapid
        // second tap could otherwise pass the guard before the flag is raised.
        _uiState.update { it.copy(isVotingPoll = true) }

        viewModelScope.launch {
            try {
                votePollUseCase(post, optionIndex).collect { result ->
                    result.onSuccess { updatedPost ->
                        _uiState.update { state ->
                            state.copy(posts = state.posts.map { if (it.id == updatedPost.id) updatedPost else it })
                        }
                    }.onFailure { e ->
                        _uiState.update { it.copy(error = e.message) }
                    }
                }
            } finally {
                _uiState.update { it.copy(isVotingPoll = false) }
            }
        }
    }

    suspend fun deletePost(post: Post): Result<Unit> {
        // Guard against rapid-tap duplicate delete requests: ignore a second call while the first
        // deletion is in flight. This ViewModel-level guard serializes all delete requests.
        if (!isDeletingPostGuard.compareAndSet(false, true)) return Result.success(Unit)
        _uiState.update { it.copy(isDeletingPost = true) }
        return try {
            deletePostUseCase(post.id).first().also { result ->
                result.onSuccess {
                    _uiState.update { state -> state.copy(posts = state.posts.filter { it.id != post.id }) }
                }.onFailure { e ->
                    _uiState.update { it.copy(error = e.message) }
                }
            }
        } finally {
            _uiState.update { it.copy(isDeletingPost = false) }
            isDeletingPostGuard.set(false)
        }
    }

    fun resharePost(post: Post) {
        // Guard against rapid-tap duplicate reposts: ignore a second tap while the first is in flight.
        if (_uiState.value.isResharing) return

        // Mark resharing synchronously before launching AND before the optimistic update to prevent
        // a TOCTOU race where a rapid second tap passes the guard before the flag is raised.
        _uiState.update { it.copy(isResharing = true) }

        val isCurrentlyReshared = post.isReshared
        val optimisticPost = post.copy(
            isReshared = !isCurrentlyReshared,
            resharesCount = if (isCurrentlyReshared) maxOf(0, post.resharesCount - 1) else post.resharesCount + 1
        )
        _uiState.update { state ->
            state.copy(posts = state.posts.map { if (it.id == post.id) optimisticPost else it })
        }

        viewModelScope.launch {
            try {
                val result = if (isCurrentlyReshared) {
                    unrepostPostUseCase(post.id)
                } else {
                    repostPostUseCase(post.id)
                }

                result.onSuccess {
                    val currentTag = _uiState.value.tag
                    if (currentTag.isNotBlank()) {
                        loadPosts(currentTag)
                    }
                }.onFailure {
                    _uiState.update { state ->
                        state.copy(posts = state.posts.map { if (it.id == post.id) post else it })
                    }
                }
            } finally {
                _uiState.update { it.copy(isResharing = false) }
            }
        }
    }

    fun isPostOwner(post: Post): Boolean {
        return authRepository.getCurrentUserId() == post.authorUid
    }

    suspend fun toggleComments(post: Post): Result<Unit> {
        // Guard against rapid-tap duplicate comment toggles: ignore a second tap while the first is in flight.
        if (_uiState.value.isTogglingComments) return Result.success(Unit)
        _uiState.update { it.copy(isTogglingComments = true) }
        return try {
            val result = togglePostCommentsUseCase(post.id).single()
            result.onSuccess {
                val toggled = if (post.postDisableReplies == "true") "false" else "true"
                _uiState.update { state ->
                    state.copy(posts = state.posts.map {
                        if (it.id == post.id) it.copy(postDisableReplies = toggled) else it
                    })
                }
            }.onFailure { e ->
                _uiState.update { it.copy(error = e.message ?: "Failed to toggle comments") }
            }
            result
        } finally {
            _uiState.update { it.copy(isTogglingComments = false) }
        }
    }

    suspend fun blockUser(userId: String): Result<Unit> {
        // Guard against rapid-tap duplicate blocks: ignore a second call while the first is in flight.
        if (_uiState.value.isBlockingUser) return Result.success(Unit)
        _uiState.update { it.copy(isBlockingUser = true) }
        return try {
            val result = blockUserUseCase(userId)
            result.onSuccess {
                _uiState.update { it.copy(error = null) }
                loadPosts(_uiState.value.tag)
            }.onFailure { error ->
                _uiState.update { it.copy(error = error.message ?: "Failed to block user") }
            }
            result
        } finally {
            _uiState.update { it.copy(isBlockingUser = false) }
        }
    }

    suspend fun reportPost(postId: String): Result<Unit> {
        // Guard against rapid-tap duplicate reports: ignore a second call while the first is in flight.
        if (_uiState.value.isReportingPost) return Result.success(Unit)
        _uiState.update { it.copy(isReportingPost = true) }
        return try {
            reportPostUseCase(postId, defaultReportReason, null).first().also { result ->
                result.onFailure { e ->
                    _uiState.update { it.copy(error = e.message ?: "Failed to report post") }
                }
            }
        } finally {
            _uiState.update { it.copy(isReportingPost = false) }
        }
    }

    fun revokeVote(post: Post) {
        // Guard against rapid-tap duplicate vote revocations: ignore a second tap while the first is in flight.
        if (_uiState.value.isRevokingVote) return

        // Mark revoking synchronously before launching to prevent TOCTOU race: a rapid
        // second tap could otherwise pass the guard before the flag is raised.
        _uiState.update { it.copy(isRevokingVote = true) }

        viewModelScope.launch {
            try {
                revokeVoteUseCase(post).collect { result ->
                    result.onSuccess { updatedPost ->
                        _uiState.update { state ->
                            state.copy(posts = state.posts.map {
                                if (it.id == post.id) updatedPost else it
                            })
                        }
                    }.onFailure { e ->
                        _uiState.update { it.copy(error = e.message ?: "Failed to revoke vote") }
                    }
                }
            } finally {
                _uiState.update { it.copy(isRevokingVote = false) }
            }
        }
    }
}
