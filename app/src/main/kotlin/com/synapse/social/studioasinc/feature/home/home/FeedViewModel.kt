package com.synapse.social.studioasinc.feature.home.home

import androidx.annotation.VisibleForTesting
import com.synapse.social.studioasinc.R
import com.synapse.social.studioasinc.feature.shared.viewmodel.BaseViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.map
import com.synapse.social.studioasinc.shared.domain.usecase.auth.GetCurrentUserIdUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.post.IsPostOwnerUseCase
import com.synapse.social.studioasinc.domain.model.Post
import com.synapse.social.studioasinc.domain.model.ReactionType
import com.synapse.social.studioasinc.domain.model.FeedItem
import com.synapse.social.studioasinc.domain.usecase.post.BookmarkPostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.GetFeedPagedUseCase
import com.synapse.social.studioasinc.domain.usecase.post.ReactToPostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.ReactToCommentUseCase
import com.synapse.social.studioasinc.domain.usecase.post.QuotePostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.UnrepostPostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.RepostPostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.ReportPostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.RevokeVoteUseCase
import com.synapse.social.studioasinc.domain.usecase.post.VotePollUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.settings.GetAppearanceSettingsUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.post.DeletePostUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.post.TogglePostCommentsUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.blocking.BlockUserUseCase
import com.synapse.social.studioasinc.feature.shared.components.post.PostCardState
import com.synapse.social.studioasinc.feature.shared.components.post.PostEvent
import com.synapse.social.studioasinc.feature.shared.components.post.PostEventBus
import com.synapse.social.studioasinc.feature.shared.components.post.PostUiMapper
import com.synapse.social.studioasinc.ui.settings.PostViewStyle
import com.synapse.social.studioasinc.core.util.ScrollPositionState
import com.synapse.social.studioasinc.domain.usecase.ai.SummarizePostUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FeedUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val postViewStyle: PostViewStyle = PostViewStyle.SWIPE,
    val blockSuccess: Boolean = false,
    val blockError: String? = null,
    val isSummarizing: Boolean = false,
    val postSummary: String? = null,
    val summaryError: String? = null,
    val reportSubmitted: Boolean = false,
    val bookmarkBusyPostIds: Set<String> = emptySet(),
    // Post IDs with a bookmark toggle currently in flight. Scoped per post so that a rapid tap on
    // one post never blocks bookmark taps on a different post.
    val inFlightBookmarkIds: Set<String> = emptySet(),
    // Post IDs with a reaction (like/oppose) toggle currently in flight. Scoped per post so that a
    // rapid tap on one post never blocks reaction taps on a different post. Observable via UI state
    // so the Like button can be disabled while the toggle is in flight.
    val inFlightReactionIds: Set<String> = emptySet(),
    // Post IDs with a reshare (repost/unrepost) currently in flight. Scoped per post. Observable via
    // UI state so the Repost button can be disabled while the reshare is in flight.
    val inFlightReshareIds: Set<String> = emptySet(),
    // Post IDs with a poll vote currently in flight. Scoped per post so that a rapid tap never
    // fires duplicate vote requests for the same post. Observable via UI state so the poll option
    // can be guarded while the vote is in flight.
    val inFlightVotePollIds: Set<String> = emptySet(),
    // Post IDs with a report submission currently in flight. Scoped per post so that a rapid tap
    // never fires duplicate report requests for the same post. Observable via UI state so the
    // Report button can be disabled while the submission is in flight.
    val inFlightReportIds: Set<String> = emptySet(),
    // Post IDs with a delete submission currently in flight. Scoped per post so that a rapid tap
    // never fires duplicate delete requests for the same post. Observable via UI state so the
    // Delete button can be disabled while the deletion is in flight.
    val inFlightDeleteIds: Set<String> = emptySet(),
    // Post IDs with a quote post operation currently in flight. Scoped per post so that a rapid tap
    // never fires duplicate quote requests for the same post. Observable via UI state so the Quote
    // button can be disabled while the operation is in flight.
    val inFlightQuotePostIds: Set<String> = emptySet(),
    // Post IDs with a comments toggle currently in flight. Scoped per post so that a rapid tap
    // never fires duplicate toggle comments requests for the same post. Observable via UI state so
    // the toggle comments button can be disabled while the operation is in flight.
    val inFlightToggleCommentsIds: Set<String> = emptySet(),
    // User IDs with a block operation currently in flight. Scoped per user so that a rapid tap
    // never fires duplicate block requests for the same user. Other users remain blockable.
    val inFlightBlockUserIds: Set<String> = emptySet(),
    // Post IDs with a vote revocation currently in flight. Scoped per post so that a rapid tap never
    // fires duplicate revoke requests for the same post.
    val inFlightRevokeVoteIds: Set<String> = emptySet(),
    // Comment IDs with a reaction (like/oppose) toggle currently in flight. Scoped per comment so
    // that a rapid tap on one comment never blocks reaction taps on a different comment. Observable
    // via UI state so the comment Like button can be guarded while the toggle is in flight.
    val inFlightCommentReactionIds: Set<String> = emptySet()
)

@HiltViewModel
class FeedViewModel @Inject constructor(
    private val application: android.app.Application,
    private val getFeedPagedUseCase: GetFeedPagedUseCase,
    private val getCurrentUserIdUseCase: GetCurrentUserIdUseCase,
    private val isPostOwnerUseCase: IsPostOwnerUseCase,
    private val getAppearanceSettingsUseCase: GetAppearanceSettingsUseCase,
    private val reactToPostUseCase: ReactToPostUseCase,
    private val reactToCommentUseCase: ReactToCommentUseCase,
    private val quotePostUseCase: QuotePostUseCase,
    private val votePollUseCase: VotePollUseCase,
    private val revokeVoteUseCase: RevokeVoteUseCase,
    private val bookmarkPostUseCase: BookmarkPostUseCase,
    private val deletePostUseCase: DeletePostUseCase,
    private val togglePostCommentsUseCase: TogglePostCommentsUseCase,
    private val blockUserUseCase: BlockUserUseCase,
    private val repostPostUseCase: RepostPostUseCase,
    private val unrepostPostUseCase: UnrepostPostUseCase,
    private val summarizePostUseCase: SummarizePostUseCase,
    private val reportPostUseCase: ReportPostUseCase
) : BaseViewModel<FeedUiState>(FeedUiState()) {
    private val _modifiedPosts = MutableStateFlow<Map<String, Post>>(emptyMap())
    private val MAX_MODIFIED_POSTS = 100

    private val refreshTrigger = MutableStateFlow(0)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val posts: Flow<PagingData<FeedItem>> = refreshTrigger.flatMapLatest {
        getFeedPagedUseCase()
    }
    .cachedIn(viewModelScope)
    .combine(_modifiedPosts) { pagingData, modifications ->
        pagingData.map { feedItem ->
            val modifiedPost = modifications[feedItem.id]
            if (modifiedPost != null) {
                when (feedItem) {
                    is FeedItem.PostItem -> feedItem.copy(post = modifiedPost)
                    is FeedItem.CommentItem -> feedItem.copy(
                        likeCount = modifiedPost.likesCount,
                        isLiked = modifiedPost.userReaction == ReactionType.LIKE || modifiedPost.hasUserReacted()
                    )
                }
            } else {
                feedItem
            }
        }
    }
    .cachedIn(viewModelScope)

    init {
        viewModelScope.launch {
            getAppearanceSettingsUseCase().collect { settings ->
                val uiStyle = PostViewStyle.entries.firstOrNull { it.name == settings.postViewStyle.name } ?: PostViewStyle.SWIPE
                updateState { it.copy(postViewStyle = uiStyle) }
            }
        }

        viewModelScope.launch {
            PostEventBus.events.collect { event ->
                when (event) {
                    is PostEvent.Liked -> {
                        // handled by updated
                    }
                    is PostEvent.Updated -> {
                        cacheModifiedPost(event.post)
                    }
                    is PostEvent.Deleted -> {
                        refresh()
                    }
                    is PostEvent.Created -> {
                        refresh()
                    }
                    else -> {}
                }
            }
        }
    }

    private fun cacheModifiedPost(post: Post) {
        _modifiedPosts.update { currentMap ->
            val newMap = currentMap.toMutableMap()
            newMap.remove(post.id)
            newMap[post.id] = post

            while (newMap.size > MAX_MODIFIED_POSTS) {
                val iterator = newMap.iterator()
                if (iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                }
            }
            newMap
        }
    }

    fun likePost(post: Post) {
        performReaction(post, ReactionType.LIKE)
    }

    fun reactToPost(post: Post, reactionType: ReactionType) {
        performReaction(post, reactionType)
    }

    private fun performReaction(post: Post, reactionType: ReactionType) {
        // Guard against rapid-tap duplicate requests: ignore a second tap on the same post while its
        // reaction toggle is in flight. Other posts remain tappable.
        if (currentState.inFlightReactionIds.contains(post.id)) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot pass
        // the guard before the coroutine sets the marker (TOCTOU). Mirrors reactToComment()/votePoll().
        updateState { it.copy(inFlightReactionIds = it.inFlightReactionIds + post.id) }
        viewModelScope.launch {
            try {
                reactToPostUseCase(post, reactionType).collect { result ->
                    result.onSuccess { updatedPost ->
                        cacheModifiedPost(updatedPost)
                        PostEventBus.emit(PostEvent.Updated(updatedPost))
                    }.onFailure { e ->
                        updateState { it.copy(error = e.message ?: "Failed to perform reaction") }
                    }
                }
            } finally {
                // Always clear the in-flight marker so the user can retry after success or failure.
                updateState { it.copy(inFlightReactionIds = it.inFlightReactionIds - post.id) }
            }
        }
    }

    fun reactToComment(commentId: String, reactionType: ReactionType) {
        // Guard against rapid-tap duplicate requests: ignore a second tap on the same comment while its
        // reaction toggle is in flight. Other comments remain tappable.
        if (currentState.inFlightCommentReactionIds.contains(commentId)) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot pass
        // the guard before the coroutine sets the marker (TOCTOU). Mirrors bookmarkPost.
        updateState { it.copy(inFlightCommentReactionIds = it.inFlightCommentReactionIds + commentId) }
        viewModelScope.launch {
            try {
                reactToCommentUseCase(commentId, reactionType).onSuccess { updatedCommentPost ->
                    cacheModifiedPost(updatedCommentPost)
                }.onFailure { e ->
                    updateState { it.copy(error = e.message ?: "Failed to react to comment") }
                }
            } finally {
                // Always clear the in-flight marker so the user can retry after success or failure.
                updateState { it.copy(inFlightCommentReactionIds = it.inFlightCommentReactionIds - commentId) }
            }
        }
    }

    fun votePoll(post: Post, optionIndex: Int) {
        // Guard against rapid-tap duplicate requests: ignore a second tap on the same post while its
        // vote is in flight. Other posts remain tappable.
        if (currentState.inFlightVotePollIds.contains(post.id)) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot pass
        // the guard before the coroutine sets the marker (TOCTOU).
        updateState { it.copy(inFlightVotePollIds = it.inFlightVotePollIds + post.id) }
        viewModelScope.launch {
            try {
                votePollUseCase(post, optionIndex).collect { result ->
                    result.onSuccess { updatedPost ->
                        cacheModifiedPost(updatedPost)
                        PostEventBus.emit(PostEvent.Updated(updatedPost))
                    }.onFailure {
                        _modifiedPosts.update { it - post.id }
                    }
                }
            } finally {
                // Always clear the in-flight marker so the user can retry after success or failure.
                updateState { it.copy(inFlightVotePollIds = it.inFlightVotePollIds - post.id) }
            }
        }
    }

    fun revokeVote(post: Post) {
        // Guard against rapid-tap duplicate requests: ignore a second tap on the same post while its
        // vote revocation is in flight. Other posts remain tappable.
        if (currentState.inFlightRevokeVoteIds.contains(post.id)) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot pass
        // the guard before the coroutine sets the marker (TOCTOU). Mirrors bookmarkPost.
        updateState { it.copy(inFlightRevokeVoteIds = it.inFlightRevokeVoteIds + post.id) }
        viewModelScope.launch {
            try {
                revokeVoteUseCase(post).collect { result ->
                    result.onSuccess { updatedPost ->
                        cacheModifiedPost(updatedPost)
                        PostEventBus.emit(PostEvent.Updated(updatedPost))
                    }.onFailure { e ->
                        updateState { it.copy(error = e.message ?: "Failed to revoke vote") }
                    }
                }
            } finally {
                // Always clear the in-flight marker so the user can retry after success or failure.
                updateState { it.copy(inFlightRevokeVoteIds = it.inFlightRevokeVoteIds - post.id) }
            }
        }
    }

    fun bookmarkPost(post: Post) {
        if (currentState.bookmarkBusyPostIds.contains(post.id)) return
        // Mark busy synchronously before launching so a rapid second tap on the same post
        // sees bookmarkBusyPostIds containing post.id and no duplicate concurrent call slips through.
        updateState { it.copy(bookmarkBusyPostIds = it.bookmarkBusyPostIds + post.id) }
        viewModelScope.launch {
            try {
                // Resolve the user before any optimistic UI write so a missing user never leaves
                // the feed in an out-of-synced state.
                val currentUserId = getCurrentUserIdUseCase() ?: return@launch
                val optimisticPost = post.copy(isBookmarked = !post.isBookmarked)
                cacheModifiedPost(optimisticPost)
                PostEventBus.emit(PostEvent.Updated(optimisticPost))
                bookmarkPostUseCase(post.id, currentUserId, post.isBookmarked).collect { result ->
                    result.onFailure {
                        cacheModifiedPost(post)
                        PostEventBus.emit(PostEvent.Updated(post))
                        updateState {
                            it.copy(error = it.error ?: application.getString(R.string.error_bookmark_failed))
                        }
                    }
                }
            } finally {
                updateState { it.copy(bookmarkBusyPostIds = it.bookmarkBusyPostIds - post.id) }
            }
        }
    }

    fun resharePost(post: Post) {
        // Guard against rapid-tap duplicate requests: ignore a second tap on the same post while its
        // reshare is in flight. Other posts remain tappable.
        if (currentState.inFlightReshareIds.contains(post.id)) return
        // Mark in flight synchronously before launching so a rapid second tap cannot pass the guard
        // before the coroutine sets the marker (TOCTOU). Mirrors quotePost.
        updateState { it.copy(inFlightReshareIds = it.inFlightReshareIds + post.id) }
        viewModelScope.launch {
            try {
                val isCurrentlyReshared = post.isReshared
                val optimisticPost = post.copy(
                    isReshared = !isCurrentlyReshared,
                    resharesCount = if (isCurrentlyReshared) maxOf(0, post.resharesCount - 1) else post.resharesCount + 1
                )
                cacheModifiedPost(optimisticPost)
                PostEventBus.emit(PostEvent.Updated(optimisticPost))

                val result = if (isCurrentlyReshared) {
                    unrepostPostUseCase(post.id)
                } else {
                    repostPostUseCase(post.id)
                }

                result.onSuccess {
                    // The own-repost row is a new feed item; pull a fresh page to surface it.
                    refresh()
                }.onFailure {
                    // Revert on failure and tell the user — a silent revert looks like a no-op.
                    cacheModifiedPost(post)
                    PostEventBus.emit(PostEvent.Updated(post))
                    updateState {
                        it.copy(error = it.error ?: application.getString(R.string.error_reshare_failed))
                    }
                }
            } finally {
                // Always clear the in-flight marker so the user can retry after success or failure.
                updateState { it.copy(inFlightReshareIds = it.inFlightReshareIds - post.id) }
            }
        }
    }

    fun quotePost(post: Post, text: String) {
        // Guard against rapid-tap duplicate quote requests: ignore a second tap on the same post
        // while its quote operation is in flight. Other posts remain quotable.
        if (currentState.inFlightQuotePostIds.contains(post.id)) return
        // Mark in flight synchronously before launching so a rapid second tap cannot pass the guard
        // before the coroutine sets the marker (TOCTOU).
        updateState { it.copy(inFlightQuotePostIds = it.inFlightQuotePostIds + post.id) }
        viewModelScope.launch {
            try {
                quotePostUseCase(post.id, text).onSuccess {
                    refresh()
                }.onFailure { e ->
                    updateState { it.copy(error = e.message ?: "Failed to quote post") }
                }
            } finally {
                updateState { it.copy(inFlightQuotePostIds = it.inFlightQuotePostIds - post.id) }
            }
        }
    }

    fun refresh() {
        refreshTrigger.value += 1
    }

    fun isPostOwner(post: Post): Boolean {
        return isPostOwnerUseCase(post.authorUid)
    }

    fun areCommentsDisabled(post: Post): Boolean {
        return post.postDisableReplies?.toBoolean() ?: false
    }

    suspend fun deletePost(post: Post): Result<Unit> {
        // Guard against rapid-tap duplicate delete requests: ignore a second tap on the same post
        // while its deletion is in flight. Other posts remain deletable.
        if (currentState.inFlightDeleteIds.contains(post.id)) return Result.success(Unit)
        // Mark in flight before any suspension point so a concurrent call sees the marker.
        updateState { it.copy(inFlightDeleteIds = it.inFlightDeleteIds + post.id) }
        return try {
            deletePostUseCase(post.id).first().onFailure { e ->
                e.printStackTrace()
                updateState { it.copy(error = e.message ?: "Failed to delete post") }
            }
        } finally {
            // Always clear the in-flight marker so the user can retry after success or failure,
            // even when the coroutine is cancelled.
            updateState { it.copy(inFlightDeleteIds = it.inFlightDeleteIds - post.id) }
        }
    }

    suspend fun toggleComments(post: Post): Result<Unit> {
        // Guard against rapid-tap duplicate toggle comments requests: ignore a call on the same
        // post while its toggle operation is in flight. Other posts remain toggleable.
        if (currentState.inFlightToggleCommentsIds.contains(post.id)) {
            return Result.failure(Exception("Toggle comments already in flight for post ${post.id}"))
        }
        updateState { it.copy(inFlightToggleCommentsIds = it.inFlightToggleCommentsIds + post.id) }
        try {
            return togglePostCommentsUseCase(post.id)
                .first()
                .onFailure { e ->
                    e.printStackTrace()
                    updateState { it.copy(error = e.message ?: "Failed to toggle comments") }
                }
        } finally {
            updateState { it.copy(inFlightToggleCommentsIds = it.inFlightToggleCommentsIds - post.id) }
        }
    }

    fun reportPost(postId: String, reason: String) {
        // Guard against rapid-tap duplicate report submissions: ignore a second tap on the same post
        // while its report is in flight. Other posts remain reportable.
        if (currentState.inFlightReportIds.contains(postId)) return
        // Mark in flight synchronously before launching so a rapid second tap cannot pass the guard
        // before the coroutine sets the marker (TOCTOU).
        updateState { it.copy(inFlightReportIds = it.inFlightReportIds + postId) }
        viewModelScope.launch {
            try {
                reportPostUseCase(postId, reason, null).collect { result ->
                    result.onSuccess {
                        updateState { it.copy(error = null, reportSubmitted = true) }
                    }
                    result.onFailure { e ->
                        updateState { it.copy(error = e.message ?: "Failed to report post") }
                    }
                }
            } finally {
                // Always clear the in-flight marker so the user can retry after success or failure.
                updateState { it.copy(inFlightReportIds = it.inFlightReportIds - postId) }
            }
        }
    }

    fun clearReportSubmitted() {
        updateState { it.copy(reportSubmitted = false) }
    }

    suspend fun blockUser(userId: String): Result<Unit> {
        // Guard against rapid-tap duplicate block requests: ignore a second call for the same user
        // while a block is in flight. Other users remain blockable.
        // Atomically check-and-set the in-flight marker to avoid a TOCTOU race between two
        // concurrent taps both passing the guard before either marks the user in flight.
        var alreadyInFlight = false
        updateState { state ->
            if (state.inFlightBlockUserIds.contains(userId)) {
                alreadyInFlight = true
                state
            } else {
                alreadyInFlight = false
                state.copy(
                    inFlightBlockUserIds = state.inFlightBlockUserIds + userId,
                    blockSuccess = false,
                    blockError = null
                )
            }
        }
        if (alreadyInFlight) return Result.success(Unit)

        return try {
            blockUserUseCase(userId).also { result ->
                result.onSuccess {
                    updateState { it.copy(blockSuccess = true) }
                    // Refresh feed to remove blocked user's posts
                    refresh()
                }
                .onFailure { error ->
                    updateState {
                        it.copy(blockError = error.message ?: "Failed to block user")
                    }
                }
            }
        } finally {
            // Always clear the in-flight marker so the user can retry after success or failure.
            updateState { it.copy(inFlightBlockUserIds = it.inFlightBlockUserIds - userId) }
        }
    }
    fun clearBlockStatus() {
        updateState { it.copy(blockSuccess = false, blockError = null) }
    }

    fun clearError() {
        updateState { it.copy(error = null) }
    }

    fun summarizePost(post: Post) {
        // Guard against duplicate concurrent summarize requests from rapid taps.
        if (currentState.isSummarizing) return
        val content = post.postText.orEmpty().trim()
        if (content.isBlank()) {
            updateState { it.copy(summaryError = "No text content to summarize.") }
            return
        }
        // Mark summarizing synchronously before launching to close the TOCTOU window
        // where two rapid taps both pass the guard before either coroutine sets the flag.
        updateState { it.copy(isSummarizing = true, postSummary = null, summaryError = null) }
        viewModelScope.launch {
            try {
                summarizePostUseCase(content, emptyList())
                    .onSuccess { summary -> updateState { it.copy(postSummary = summary) } }
                    .onFailure { e -> updateState { it.copy(summaryError = e.message ?: "Failed to summarize post.") } }
            } finally {
                // Always clear the summarizing flag so the user can retry after success,
                // failure, or coroutine cancellation (e.g. ViewModel cleared mid-request).
                updateState { it.copy(isSummarizing = false) }
            }
        }
    }

    fun clearPostSummary() {
        updateState { it.copy(postSummary = null, summaryError = null) }
    }
}
