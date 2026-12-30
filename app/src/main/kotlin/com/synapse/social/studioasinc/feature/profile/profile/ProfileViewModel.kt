package com.synapse.social.studioasinc.feature.profile.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.data.model.UserProfile
import com.synapse.social.studioasinc.data.repository.toData
import com.synapse.social.studioasinc.domain.model.UserProfile as DomainUserProfile
import com.synapse.social.studioasinc.shared.domain.usecase.auth.GetCurrentUserIdUseCase
import com.synapse.social.studioasinc.domain.model.MediaItem
import com.synapse.social.studioasinc.domain.model.Post
import com.synapse.social.studioasinc.domain.model.ReactionType
import com.synapse.social.studioasinc.domain.usecase.post.BookmarkPostUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.post.DeletePostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.ReactToPostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.ReportPostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.RevokeVoteUseCase
import com.synapse.social.studioasinc.domain.usecase.post.VotePollUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.ArchiveProfileUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.blocking.BlockUserUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.FollowUserUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.GetFollowingUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.GetProfilePostsUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.GetProfilePhotosUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.GetProfileReelsUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.GetProfileRepliesUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.GetProfileUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.user.SearchUsersUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.GetProfileFollowStatusUseCase
import com.synapse.social.studioasinc.domain.model.ProfileFollowStatus
import com.synapse.social.studioasinc.domain.usecase.profile.LockProfileUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.MuteUserUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.RemoveCoverPhotoUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.RemoveProfilePhotoUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.ReportUserUseCase
import com.synapse.social.studioasinc.domain.usecase.profile.UnfollowUserUseCase
import com.synapse.social.studioasinc.domain.usecase.story.HasActiveStoryUseCase
import com.synapse.social.studioasinc.data.repository.PostRepositoryImpl
import com.synapse.social.studioasinc.feature.profile.profile.components.FollowingUser
import com.synapse.social.studioasinc.feature.profile.profile.components.ViewAsMode
import com.synapse.social.studioasinc.feature.shared.components.post.PostCardState
import com.synapse.social.studioasinc.feature.shared.components.post.PostEvent
import com.synapse.social.studioasinc.feature.shared.components.post.PostEventBus
import com.synapse.social.studioasinc.feature.shared.components.post.PostUiMapper
import com.synapse.social.studioasinc.domain.usecase.ai.SummarizePostUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import java.util.concurrent.atomic.AtomicBoolean
import com.synapse.social.studioasinc.core.util.NotificationHelper

data class ProfileScreenState(
    val profileState: ProfileUiState = ProfileUiState.Loading,
    val contentFilter: ProfileContentFilter = ProfileContentFilter.POSTS,
    val posts: List<Any> = emptyList(),
    val photos: List<Any> = emptyList(),
    val reels: List<Any> = emptyList(),
    val followingList: List<FollowingUser> = emptyList(),
    val isFollowing: Boolean = false,
    val isFollowRequested: Boolean = false,
    val followStatusError: String? = null,
    val isLoadingMore: Boolean = false,
    val postsOffset: Int = 0,
    val photosOffset: Int = 0,
    val reelsOffset: Int = 0,
    val repliesOffset: Int = 0,
    val replies: List<Any> = emptyList(),
    val currentUserId: String = "",
    val isOwnProfile: Boolean = false,
    val showMoreMenu: Boolean = false,
    val likedPostIds: Set<String> = emptySet(),
    val savedPostIds: Set<String> = emptySet(),
    // Post IDs with a reaction (like/oppose) toggle currently in flight. Scoped per post so that a
    // rapid tap on one post never blocks reaction taps on a different post.
    val inFlightReactionIds: Set<String> = emptySet(),
    // Post IDs with a bookmark (save) toggle currently in flight. Scoped per post so that a rapid
    // tap on one post never blocks bookmark taps on a different post.
    val inFlightBookmarkIds: Set<String> = emptySet(),
    // Post IDs with a repost (reshare) toggle currently in flight. Scoped per post so that a rapid
    // tap on one post never blocks repost taps on a different post.
    val inFlightReshareIds: Set<String> = emptySet(),
    val showViewAsSheet: Boolean = false,
    val showReportDialog: Boolean = false,
    val reportUserLoading: Boolean = false,
    val reportUserSuccess: Boolean = false,
    val reportUserError: String? = null,
    val viewAsMode: ViewAsMode? = null,
    val viewAsUserName: String? = null,
    val hasStory: Boolean = false,
    val isFollowLoading: Boolean = false,
    val searchResults: List<com.synapse.social.studioasinc.shared.domain.model.User> = emptyList(),
    val isSearching: Boolean = false,
    val isRefreshing: Boolean = false,
    val blockSuccess: Boolean = false,
    val blockError: String? = null,
    val isBlocking: Boolean = false,
    val isMuting: Boolean = false,
    val isRevokingVote: Boolean = false,
    val isVotePollInFlight: Boolean = false,
    // True while a toggle-comments action on a profile post is in flight; used to disable the
    // action button and prevent duplicate requests on rapid tap.
    val isTogglingComments: Boolean = false,
    // True while a delete-post action on a profile post is in flight; used to disable the
    // action button and prevent duplicate requests on rapid tap.
    val isDeletingPost: Boolean = false,
    // True while a report-post action on a profile post is in flight; used to disable the
    // action button and prevent duplicate requests on rapid tap.
    val isReportingPost: Boolean = false,
    val reportPostSuccess: Boolean = false,
    val reportPostError: String? = null,
    val deletePostError: String? = null,
    // True while a quote-post action on a profile post is in flight; used to disable the
    // action button and prevent duplicate requests on rapid tap.
    val isQuotingPost: Boolean = false,
    val quotePostError: String? = null,
    val isSummarizing: Boolean = false,
    val postSummary: String? = null,
    val summaryError: String? = null,
    val navigateToLockProfile: Boolean = false,
    // True while a lock/unlock profile action is in flight; used to disable the action button and
    // prevent duplicate requests on rapid tap.
    val isLockingProfile: Boolean = false,
    // True while an archive/restore profile action is in flight; used to disable the action button and
    // prevent duplicate requests on rapid tap.
    val isArchivingProfile: Boolean = false,
    val isRemovingPhoto: Boolean = false,
    val profilePhotoRemoved: Boolean = false,
    val coverPhotoRemoved: Boolean = false,
    val photoRemovalError: String? = null
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val getCurrentUserIdUseCase: GetCurrentUserIdUseCase,
    private val searchUsersUseCase: SearchUsersUseCase,
    private val getProfileUseCase: GetProfileUseCase,
    private val getProfilePostsUseCase: GetProfilePostsUseCase,
    private val getProfilePhotosUseCase: GetProfilePhotosUseCase,
    private val getProfileReelsUseCase: GetProfileReelsUseCase,
    private val getProfileRepliesUseCase: GetProfileRepliesUseCase,
    private val getFollowingUseCase: GetFollowingUseCase,
    private val followUserUseCase: FollowUserUseCase,
    private val unfollowUserUseCase: UnfollowUserUseCase,
    private val reactToPostUseCase: ReactToPostUseCase,
    private val votePollUseCase: VotePollUseCase,
    private val revokeVoteUseCase: RevokeVoteUseCase,
    private val bookmarkPostUseCase: BookmarkPostUseCase,
    private val deletePostUseCase: DeletePostUseCase,
    private val reportPostUseCase: ReportPostUseCase,
    private val lockProfileUseCase: LockProfileUseCase,
    private val archiveProfileUseCase: ArchiveProfileUseCase,
    private val blockUserUseCase: BlockUserUseCase,
    private val reportUserUseCase: ReportUserUseCase,
    private val muteUserUseCase: MuteUserUseCase,
    private val removeProfilePhotoUseCase: RemoveProfilePhotoUseCase,
    private val removeCoverPhotoUseCase: RemoveCoverPhotoUseCase,
    private val getProfileFollowStatusUseCase: GetProfileFollowStatusUseCase,
    private val hasActiveStoryUseCase: HasActiveStoryUseCase,
    private val postRepository: PostRepositoryImpl,
    private val summarizePostUseCase: SummarizePostUseCase
) : ViewModel() {
    private val _state = MutableStateFlow(ProfileScreenState())
    val state: StateFlow<ProfileScreenState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var contentJob: Job? = null
    private var storyJob: Job? = null
    private val isFollowOperationInProgress = AtomicBoolean(false)
    // Atomic in-flight guard for reportUser(): closes the TOCTOU window where two rapid taps both
    // observe reportUserLoading == false before the coroutine sets it, firing duplicate report requests.
    private val reportUserGuard = AtomicBoolean(false)

    init {
        viewModelScope.launch {
            PostEventBus.events.collect { event ->
                when (event) {
                    is PostEvent.Updated -> {
                        _state.update { currentState ->
                            val updatedPosts = currentState.posts.map { item ->
                                if (item is Post && item.id == event.post.id) event.post else item
                            }
                            val updatedReplies = currentState.replies.map { item ->
                                if (item is com.synapse.social.studioasinc.domain.model.CommentWithUser && item.id == event.post.id) {
                                    item.copy(
                                        likesCount = event.post.likesCount,
                                        userReaction = event.post.userReaction
                                    )
                                } else item
                            }
                            currentState.copy(posts = updatedPosts, replies = updatedReplies)
                        }
                    }
                    is PostEvent.Deleted -> {
                         _state.update { currentState ->
                            val updatedPosts = currentState.posts.filterNot { item ->
                                item is Post && item.id == event.postId
                            }
                            currentState.copy(posts = updatedPosts)
                        }
                    }
                    else -> {}
                }
            }
        }
    }

    fun loadProfile(userId: String, refresh: Boolean = false) {
        contentJob?.cancel()
        storyJob?.cancel()
        viewModelScope.launch {
            try {
                val currentUserUid = getCurrentUserIdUseCase().orEmpty()
            val isOwnProfile = currentUserUid == userId
            val followOpInProgress = isFollowOperationInProgress.get()
            _state.update {
                it.copy(
                    profileState = ProfileUiState.Loading,
                    currentUserId = currentUserUid,
                    isOwnProfile = isOwnProfile,
                    isFollowing = if (followOpInProgress) it.isFollowing else false,
                    isFollowRequested = if (followOpInProgress) it.isFollowRequested else false,
                    followStatusError = null,
                    hasStory = false,
                    posts = emptyList(),
                    photos = emptyList(),
                    reels = emptyList(),
                    replies = emptyList(),
                    followingList = emptyList(),
                    postsOffset = 0,
                    photosOffset = 0,
                    reelsOffset = 0,
                    repliesOffset = 0
                )
            }

            try {
                getProfileUseCase(userId, refresh).collect { result ->
                    result.onSuccess { profile ->
                        val profileUid = profile.uid
                        val followStatusResult: Result<ProfileFollowStatus> = if (isOwnProfile) {
                            Result.success(ProfileFollowStatus.NONE)
                        } else {
                            getProfileFollowStatusUseCase(profileUid)
                        }
                        val followStatus = followStatusResult.getOrElse { ProfileFollowStatus.NONE }
                        val canViewProtectedContent = canViewProfileContent(
                            isPrivate = profile.isPrivate,
                            isOwnProfile = isOwnProfile,
                            isFollowing = followStatus == ProfileFollowStatus.FOLLOWING
                        )
                        _state.update {
                            it.copy(
                                profileState = ProfileUiState.Success(profile.toData()),
                                isFollowing = followStatus == ProfileFollowStatus.FOLLOWING,
                                isFollowRequested = followStatus == ProfileFollowStatus.REQUESTED,
                                followStatusError = followStatusResult.exceptionOrNull()?.message
                            )
                        }
                        if (canViewProtectedContent) {
                            checkStory(profileUid)
                            loadContent(profileUid, _state.value.contentFilter)
                        }
                    }.onFailure { error ->
                        _state.update { it.copy(profileState = ProfileUiState.Error(error.message ?: "Unknown error")) }
                    }
                    _state.update { it.copy(isRefreshing = false) }
                }
            } finally {
                _state.update { it.copy(isRefreshing = false) }
                if (_state.value.profileState is ProfileUiState.Loading) {
                    _state.update { it.copy(profileState = ProfileUiState.Error("Profile load was cancelled")) }
                }
            }
            } finally {
                // Guarantee isRefreshing is reset even if the coroutine is cancelled before
                // onSuccess/onFailure runs, preventing a stuck refresh spinner.
                _state.update { it.copy(isRefreshing = false) }
            }
        }
    }

    fun refreshProfile(userId: String) {
        _state.update { it.copy(isRefreshing = true) }
        loadProfile(userId, refresh = true)
    }

    fun followUser(userId: String) {
        val currentUserId = _state.value.currentUserId
        if (currentUserId.isBlank() || currentUserId == userId) return
        if (!isFollowOperationInProgress.compareAndSet(false, true)) return

        val previousState = _state.value
        android.util.Log.d("ProfileViewModel", "followUser: userId=$userId currentUserId=$currentUserId previousIsFollowing=${previousState.isFollowing}")
        val isPrivate = (previousState.profileState as? ProfileUiState.Success)?.profile?.isPrivate == true
        val targetFollowing = !isPrivate
        val targetRequested = isPrivate
        val delta = if (targetFollowing && !previousState.isFollowing) 1 else 0

        // Optimistic update: immediately update following state and follower count
        _state.update { state ->
            state.copy(
                isFollowing = targetFollowing,
                isFollowRequested = targetRequested,
                isFollowLoading = true,
                followStatusError = null,
                profileState = (state.profileState as? ProfileUiState.Success)?.let { success ->
                    success.copy(profile = success.profile.copy(followerCount = maxOf(0, success.profile.followerCount + delta)))
                } ?: state.profileState
            )
        }

        viewModelScope.launch {
            try {
                followUserUseCase(currentUserId, userId).fold(
                    onSuccess = {
                        android.util.Log.d("ProfileViewModel", "followUser: success userId=$userId")
                        // Verify follow status with server to ensure UI reflects actual backend state
                        getProfileFollowStatusUseCase(userId).fold(
                            onSuccess = { followStatus ->
                                _state.update { state ->
                                    val ps = state.profileState
                                    state.copy(
                                        isFollowing = followStatus == ProfileFollowStatus.FOLLOWING,
                                        isFollowRequested = followStatus == ProfileFollowStatus.REQUESTED,
                                        isFollowLoading = false,
                                        followStatusError = null,
                                        // If content became accessible (public profile followed), load it
                                        profileState = if (followStatus == ProfileFollowStatus.FOLLOWING && ps is ProfileUiState.Success) {
                                            val currentProfile = ps.profile
                                            val canView = canViewProfileContent(
                                                isPrivate = currentProfile.isPrivate,
                                                isOwnProfile = state.isOwnProfile,
                                                isFollowing = true
                                            )
                                            if (canView) {
                                                // Trigger content load via update - contentJob will be handled by observer
                                                ps
                                            } else {
                                                ps
                                            }
                                        } else ps
                                    )
                                }
                                // For public profiles that are now following, load content
                                if (followStatus == ProfileFollowStatus.FOLLOWING) {
                                    checkStory(userId)
                                    loadContent(userId, _state.value.contentFilter)
                                }
                            },
                            onFailure = { error ->
                                android.util.Log.w("ProfileViewModel", "Failed to verify follow status: ${error.message}")
                                // Keep optimistic state but clear loading
                                _state.update { it.copy(isFollowLoading = false) }
                            }
                        )
                    },
                    onFailure = { error ->
                        android.util.Log.e("ProfileViewModel", "followUser: failure userId=$userId error=${error.message}", error)
                        // Revert optimistic update on failure
                        _state.value = previousState.copy(
                            isFollowLoading = false,
                            followStatusError = error.message
                        )
                    }
                )
            } finally {
                isFollowOperationInProgress.set(false)
            }
        }
    }

    fun unfollowUser(userId: String) {
        val currentUserId = _state.value.currentUserId
        if (currentUserId.isBlank() || currentUserId == userId) return
        if (!isFollowOperationInProgress.compareAndSet(false, true)) return

        val previousState = _state.value
        val wasFollowing = previousState.isFollowing

        // Optimistic update: immediately clear following/requested and decrement count
        _state.update { state ->
            state.copy(
                isFollowing = false,
                isFollowRequested = false,
                isFollowLoading = true,
                followStatusError = null,
                profileState = (state.profileState as? ProfileUiState.Success)?.let { success ->
                    success.copy(profile = success.profile.copy(followerCount = if (wasFollowing) maxOf(0, success.profile.followerCount - 1) else success.profile.followerCount))
                } ?: state.profileState
            )
        }

        viewModelScope.launch {
            try {
                unfollowUserUseCase(currentUserId, userId).fold(
                    onSuccess = {
                        // Verify follow status with server to ensure UI reflects actual backend state
                        getProfileFollowStatusUseCase(userId).fold(
                            onSuccess = { followStatus ->
                                _state.update { state ->
                                    state.copy(
                                        isFollowing = followStatus == ProfileFollowStatus.FOLLOWING,
                                        isFollowRequested = followStatus == ProfileFollowStatus.REQUESTED,
                                        isFollowLoading = false,
                                        followStatusError = null,
                                        profileState = (state.profileState as? ProfileUiState.Success)?.let { success ->
                                            success.copy(profile = success.profile.copy(followerCount = maxOf(0, success.profile.followerCount - if (wasFollowing) 1 else 0)))
                                        } ?: state.profileState
                                    )
                                }
                            },
                            onFailure = { error ->
                                android.util.Log.w("ProfileViewModel", "Failed to verify unfollow status: ${error.message}")
                                // Keep optimistic state but clear loading
                                _state.update { it.copy(isFollowLoading = false) }
                            }
                        )
                        // Clear content if profile was private and we unfollowed
                        val isPrivate = (previousState.profileState as? ProfileUiState.Success)?.profile?.isPrivate == true
                        if (isPrivate) {
                            _state.update { state ->
                                state.copy(
                                    hasStory = false,
                                    posts = emptyList(), photos = emptyList(), reels = emptyList(), replies = emptyList(),
                                    followingList = emptyList()
                                )
                            }
                        }
                    },
                    onFailure = { error ->
                        // Revert optimistic update on failure
                        _state.value = previousState.copy(
                            isFollowLoading = false,
                            followStatusError = error.message
                        )
                    }
                )
            } finally {
                isFollowOperationInProgress.set(false)
            }
        }
    }

    fun reactToPost(post: Post, reactionType: ReactionType) {
        // Guard against rapid-tap duplicate requests: ignore a second tap on the same post while its
        // reaction toggle is in flight. Other posts remain tappable.
        if (_state.value.inFlightReactionIds.contains(post.id)) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot pass
        // the guard before the coroutine sets the marker (TOCTOU). Mirrors FeedViewModel.inFlightReactionIds.
        _state.update { it.copy(inFlightReactionIds = it.inFlightReactionIds + post.id) }
        viewModelScope.launch {
            try {
                reactToPostUseCase(post, reactionType).collect { result ->
                    result.onSuccess { updatedPost ->
                         PostEventBus.emit(PostEvent.Updated(updatedPost))
                    }
                }
            } finally {
                // Always clear the in-flight marker so the user can retry after success or failure.
                _state.update { it.copy(inFlightReactionIds = it.inFlightReactionIds - post.id) }
            }
        }
    }

    fun resharePost(post: Post) {
        // Guard against rapid-tap duplicate requests: ignore a second tap on the same post while its
        // reshare is in flight. Other posts remain tappable.
        if (_state.value.inFlightReshareIds.contains(post.id)) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot pass
        // the guard before the coroutine sets the marker (TOCTOU). Mirrors reactToPost/toggleSave.
        _state.update { it.copy(inFlightReshareIds = it.inFlightReshareIds + post.id) }

        viewModelScope.launch {
            try {
                val isCurrentlyReshared = post.isReshared
                val newResharesCount = if (isCurrentlyReshared) maxOf(0, post.resharesCount - 1) else post.resharesCount + 1
                val optimisticPost = post.copy(
                    isReshared = !isCurrentlyReshared,
                    resharesCount = newResharesCount
                )

                // Optimistic update
                _state.update { state ->
                    state.copy(
                        posts = state.posts.map {
                            if (it is com.synapse.social.studioasinc.domain.model.Post && it.id == post.id) optimisticPost
                            else if (it is com.synapse.social.studioasinc.domain.model.FeedItem.PostItem && it.id == post.id) it.copy(post = optimisticPost)
                            else it
                        }
                    )
                }
                com.synapse.social.studioasinc.feature.shared.components.post.PostEventBus.emit(com.synapse.social.studioasinc.feature.shared.components.post.PostEvent.Updated(optimisticPost))

                val result = if (isCurrentlyReshared) {
                    postRepository.unresharePost(post.id)
                } else {
                    postRepository.resharePost(post.id)
                }

                result.onFailure {
                    // Revert on failure
                    _state.update { state ->
                        state.copy(
                            posts = state.posts.map {
                                if (it is com.synapse.social.studioasinc.domain.model.Post && it.id == post.id) post
                                else if (it is com.synapse.social.studioasinc.domain.model.FeedItem.PostItem && it.id == post.id) it.copy(post = post)
                                else it
                            }
                        )
                    }
                    com.synapse.social.studioasinc.feature.shared.components.post.PostEventBus.emit(com.synapse.social.studioasinc.feature.shared.components.post.PostEvent.Updated(post))
                }
            } finally {
                // Always clear the in-flight marker so the user can retry after success or failure.
                _state.update { it.copy(inFlightReshareIds = it.inFlightReshareIds - post.id) }
            }
        }
    }

    fun quotePost(post: Post, text: String) {
        // Guard against rapid-tap duplicate requests: ignore a second tap while a quote request is in flight.
        if (_state.value.isQuotingPost) return
        _state.update { it.copy(isQuotingPost = true, quotePostError = null) }

        viewModelScope.launch {
            try {
                postRepository.quotePost(post.id, text).onSuccess {
                    // Refresh or update state if needed
                }.onFailure { e ->
                    _state.update { it.copy(quotePostError = e.message ?: "Failed to quote post") }
                }
            } finally {
                _state.update { it.copy(isQuotingPost = false) }
            }
        }
    }

    /**
     * Saves or unsaves [post] from wherever the profile shows it (post row or options sheet).
     *
     * The bookmark lives on the post, because that is what the profile renders: the row is built
     * from `state.posts`, and `savedPostIds` is not a source any of these composables read. The
     * current state is therefore taken from `post.isBookmarked` and not from `savedPostIds`,
     * which starts empty and would turn the first tap on an already-saved post into another save.
     *
     * The feed's own bookmark action works because it flips the post and announces it on
     * [PostEventBus]; this does the same flip, in state and on the bus, so the row recomposes
     * immediately and the change survives navigating away and back. A failure puts the original
     * post back rather than leaving the UI lying about what the backend holds.
     */
    fun toggleSave(post: Post) {
        // Guard against rapid-tap duplicate requests: ignore a second tap on the same post while its
        // bookmark toggle is in flight. Other posts remain tappable.
        if (_state.value.inFlightBookmarkIds.contains(post.id)) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot pass
        // the guard before the coroutine sets the marker (TOCTOU). Mirrors SearchViewModel.bookmarkBusyPostIds.
        _state.update { it.copy(inFlightBookmarkIds = it.inFlightBookmarkIds + post.id) }

        val isSaved = post.isBookmarked
        val currentUserId = _state.value.currentUserId.ifBlank { getCurrentUserIdUseCase().orEmpty() }
        if (currentUserId.isBlank()) {
            _state.update { it.copy(inFlightBookmarkIds = it.inFlightBookmarkIds - post.id) }
            return
        }

        val optimisticPost = post.copy(isBookmarked = !isSaved)
        viewModelScope.launch {
            try {
                _state.update { state ->
                    state.copy(
                        posts = state.posts.map { item ->
                            if (item is Post && item.id == post.id) optimisticPost else item
                        },
                        savedPostIds = state.savedPostIds.withBookmark(post.id, saved = !isSaved)
                    )
                }
                PostEventBus.emit(PostEvent.Updated(optimisticPost))

                bookmarkPostUseCase(post.id, currentUserId, isSaved).collect { result ->
                    result.onFailure {
                        _state.update { state ->
                            state.copy(
                                posts = state.posts.map { item ->
                                    if (item is Post && item.id == post.id) post else item
                                },
                                savedPostIds = state.savedPostIds.withBookmark(post.id, saved = isSaved)
                            )
                        }
                        // Put the original back for everyone else already showing this post too.
                        PostEventBus.emit(PostEvent.Updated(post))
                    }
                }
            } finally {
                // Always clear the in-flight marker so the user can retry after success or failure.
                _state.update { it.copy(inFlightBookmarkIds = it.inFlightBookmarkIds - post.id) }
            }
        }
    }

    private fun Set<String>.withBookmark(postId: String, saved: Boolean): Set<String> {
        val ids = toMutableSet()
        if (saved) ids.add(postId) else ids.remove(postId)
        return ids
    }

    fun votePoll(post: Post, optionIndex: Int) {
        // Guard against rapid-tap duplicate requests: ignore a second tap while a vote is in flight.
        if (_state.value.isVotePollInFlight) return
        _state.update { it.copy(isVotePollInFlight = true) }
        viewModelScope.launch {
            try {
                votePollUseCase(post, optionIndex).collect { result ->
                    result.onSuccess { updatedPost ->
                        PostEventBus.emit(PostEvent.Updated(updatedPost))
                    }
                }
            } finally {
                _state.update { it.copy(isVotePollInFlight = false) }
            }
        }
    }

    fun revokeVote(post: Post) {
        // Guard against duplicate concurrent revoke-vote requests from rapid taps.
        if (_state.value.isRevokingVote) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot pass
        // the guard before the coroutine sets the marker (TOCTOU). Mirrors votePoll()/toggleSave() convention.
        _state.update { it.copy(isRevokingVote = true) }
        viewModelScope.launch {
            try {
                revokeVoteUseCase(post).collect { result ->
                    result.onSuccess { updatedPost ->
                        PostEventBus.emit(PostEvent.Updated(updatedPost))
                    }
                }
            } finally {
                _state.update { it.copy(isRevokingVote = false) }
            }
        }
    }

    suspend fun toggleComments(post: Post): Result<Unit> {
        // Guard against rapid-tap duplicate toggle-comments requests.
        if (_state.value.isTogglingComments) return Result.failure(IllegalStateException("Toggle comments already in progress"))
        _state.update { it.copy(isTogglingComments = true) }
        return postRepository.toggleComments(post.id).also { result ->
            _state.update { it.copy(isTogglingComments = false) }
            if (result.isSuccess) {
                val toggled = post.copy(
                    postDisableReplies = if (post.postDisableReplies == "true") "false" else "true"
                )
                PostEventBus.emit(PostEvent.Updated(toggled))
            }
        }
    }

    suspend fun deletePost(postId: String): Result<Unit> {
        // Guard against rapid-tap duplicate delete requests.
        if (_state.value.isDeletingPost) return Result.failure(IllegalStateException("Delete already in progress"))
        _state.update { it.copy(isDeletingPost = true) }
        return try {
            deletePostUseCase(postId).first().onSuccess {
                PostEventBus.emit(PostEvent.Deleted(postId))
            }.onFailure { error ->
                _state.update { it.copy(deletePostError = error.message ?: "Failed to delete post") }
            }
        } finally {
            // Always reset isDeletingPost so a cancelled coroutine cannot leave
            // future delete operations permanently blocked.
            _state.update { it.copy(isDeletingPost = false) }
        }
    }

    suspend fun reportPost(postId: String, reason: String): Result<Unit> {
        // Guard against rapid-tap duplicate report requests.
        if (_state.value.isReportingPost) return Result.failure(IllegalStateException("Report already in progress"))
        _state.update { it.copy(isReportingPost = true) }
        return try {
            reportPostUseCase(postId, reason, null).first()
        } finally {
            // Always reset isReportingPost so a cancelled coroutine cannot leave
            // future report operations permanently blocked.
            _state.update { it.copy(isReportingPost = false) }
        }
    }

    fun clearReportPostStatus() {
        _state.update { it.copy(reportPostSuccess = false, reportPostError = null) }
    }

    fun showViewAsSheet() { _state.update { it.copy(showViewAsSheet = true) } }
    fun hideViewAsSheet() { _state.update { it.copy(showViewAsSheet = false) } }
    fun showReportDialog() { _state.update { it.copy(showReportDialog = true) } }
    fun hideReportDialog() { _state.update { it.copy(showReportDialog = false) } }

    fun setViewAsMode(mode: ViewAsMode, userName: String? = null) {
        _state.update { it.copy(viewAsMode = mode, viewAsUserName = userName) }
    }

    fun exitViewAs() {
        _state.update { it.copy(viewAsMode = null, viewAsUserName = null) }
    }

    fun toggleMoreMenu() {
        _state.update { it.copy(showMoreMenu = !it.showMoreMenu) }
    }

    fun hideMoreMenu() {
        _state.update { it.copy(showMoreMenu = false) }
    }

    fun showLockProfileScreen() {
        _state.update { it.copy(navigateToLockProfile = true, showMoreMenu = false) }
    }

    fun hideLockProfileScreen() {
        _state.update { it.copy(navigateToLockProfile = false) }
    }

    fun switchContentFilter(filter: ProfileContentFilter) {
        if (_state.value.contentFilter == filter) return
        _state.update { it.copy(contentFilter = filter) }
        val profile = (_state.value.profileState as? ProfileUiState.Success)?.profile
        if (profile != null) {
             loadContent(profile.id, filter)
        }
    }

    fun searchUsers(query: String) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(300)
            if (query.isBlank()) {
                _state.update { it.copy(searchResults = emptyList(), isSearching = false) }
                return@launch
            }

            _state.update { it.copy(isSearching = true) }

            try {
                searchUsersUseCase(query).onSuccess { results ->
                    _state.update { it.copy(searchResults = results, isSearching = false) }
                }.onFailure {
                    _state.update { it.copy(isSearching = false) }
                }
            } finally {
                // Guarantee isSearching is reset even if the coroutine is cancelled before
                // onSuccess/onFailure runs, preventing a stuck search spinner on the profile screen.
                if (_state.value.isSearching) {
                    _state.update { it.copy(isSearching = false) }
                }
            }
        }
    }

    fun clearSearchResults() {
        _state.update { it.copy(searchResults = emptyList()) }
    }

    fun lockProfile(isLocked: Boolean) {
        // Guard against duplicate concurrent lock/unlock requests from rapid taps.
        if (_state.value.isLockingProfile) return
        val currentUserId = _state.value.currentUserId
        if (currentUserId.isBlank()) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot pass
        // the guard before the coroutine sets the marker (TOCTOU).
        _state.update { it.copy(isLockingProfile = true) }
        viewModelScope.launch {
            try {
                lockProfileUseCase(currentUserId, isLocked).collect {}
            } finally {
                _state.update { it.copy(isLockingProfile = false) }
            }
        }
    }

    fun archiveProfile(isArchived: Boolean) {
        // Guard against duplicate concurrent archive/restore requests from rapid taps.
        if (_state.value.isArchivingProfile) return
        val currentUserId = _state.value.currentUserId
        if (currentUserId.isBlank()) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot pass
        // the guard before the coroutine sets the marker (TOCTOU).
        _state.update { it.copy(isArchivingProfile = true) }
        viewModelScope.launch {
            try {
                archiveProfileUseCase(currentUserId, isArchived).collect {}
            } finally {
                _state.update { it.copy(isArchivingProfile = false) }
            }
        }
    }

    suspend fun blockUser(blockedUserId: String): Result<Unit> {
        // Guard against duplicate concurrent block requests from rapid taps.
        if (_state.value.isBlocking) return Result.failure(IllegalStateException("Block already in progress"))
        return viewModelScope.async {
            _state.update { it.copy(isBlocking = true, blockSuccess = false, blockError = null) }
            try {
                blockUserUseCase(blockedUserId).also { result ->
                    result.onSuccess {
                        _state.update { it.copy(blockSuccess = true) }
                    }
                    .onFailure { error ->
                        _state.update { 
                            it.copy(blockError = error.message ?: "Failed to block user")
                        }
                    }
                }
            } finally {
                _state.update { it.copy(isBlocking = false) }
            }
        }.await()
    }
    
    fun clearBlockStatus() {
        _state.update { it.copy(blockSuccess = false, blockError = null) }
    }

    fun reportUser(reportedUserId: String, reason: String) {
        // Guard against duplicate concurrent report requests from rapid taps.
        if (_state.value.reportUserLoading) return
        if (!reportUserGuard.compareAndSet(false, true)) return
        viewModelScope.launch {
            _state.update { it.copy(reportUserLoading = true, reportUserSuccess = false, reportUserError = null) }
            try {
                reportUserUseCase(_state.value.currentUserId, reportedUserId, reason).collect { result ->
                    if (result.isSuccess) {
                        _state.update { it.copy(reportUserLoading = false, reportUserSuccess = true) }
                    } else {
                        _state.update {
                            it.copy(reportUserLoading = false, reportUserError = result.exceptionOrNull()?.message ?: "Failed to report user")
                        }
                    }
                }
            } finally {
                reportUserGuard.set(false)
                // Always reset reportUserLoading so a cancelled coroutine (navigation away,
                // configuration change, ViewModel cleared) cannot leave the report feature
                // permanently blocked by the early-return guard at the top of this method.
                if (_state.value.reportUserLoading) {
                    _state.update { it.copy(reportUserLoading = false) }
                }
            }
        }
    }

    fun clearReportStatus() {
        _state.update { it.copy(reportUserSuccess = false, reportUserError = null) }
    }

    fun muteUser(mutedUserId: String) {
        // Guard against duplicate concurrent mute requests from rapid taps.
        if (_state.value.isMuting) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot pass
        // the guard before the coroutine sets the marker (TOCTOU). Mirrors votePoll()/toggleSave()/reportUser() convention.
        _state.update { it.copy(isMuting = true) }
        viewModelScope.launch {
            try {
                muteUserUseCase(_state.value.currentUserId, mutedUserId).collect {}
            } finally {
                _state.update { it.copy(isMuting = false) }
            }
        }
    }

    private fun checkStory(userId: String) {
        storyJob?.cancel()
        storyJob = viewModelScope.launch {
            hasActiveStoryUseCase(userId).onSuccess { hasStory ->
                val current = _state.value
                val profile = (current.profileState as? ProfileUiState.Success)?.profile
                if (profile?.id != userId) return@onSuccess
                val authorized = profile?.let { canViewProfileContent(it.isPrivate, current.isOwnProfile, current.isFollowing) } == true
                _state.update { it.copy(hasStory = authorized && hasStory) }
            }
        }
    }

    private fun loadContent(userId: String, filter: ProfileContentFilter) {
        contentJob?.cancel()
        contentJob = viewModelScope.launch {
            val currentState = _state.value
            val loadedProfile = (currentState.profileState as? ProfileUiState.Success)?.profile
            if (loadedProfile != null && !canViewProfileContent(loadedProfile.isPrivate, currentState.isOwnProfile, currentState.isFollowing)) {
                _state.update { it.copy(posts = emptyList(), photos = emptyList(), reels = emptyList(), replies = emptyList(), followingList = emptyList(), hasStory = false) }
                return@launch
            }
            if (filter == ProfileContentFilter.POSTS) {
                getFollowingUseCase(userId).onSuccess { users ->
                    val followingUsers = users.map { user ->
                        FollowingUser(
                            id = user.uid,
                            username = user.username,
                            name = user.displayName ?: user.username,
                            avatarUrl = user.avatar,
                            isMutual = false,
                            badgeType = user.badgeType
                        )
                    }
                    _state.update { it.copy(followingList = followingUsers) }
                }
            }

            when (filter) {
                ProfileContentFilter.POSTS -> {
                    getProfilePostsUseCase(userId).onSuccess { posts ->
                        _state.update { it.copy(posts = posts, postsOffset = posts.size) }
                    }
                }
                ProfileContentFilter.PHOTOS -> {
                    getProfilePhotosUseCase(userId).onSuccess { photos ->
                        _state.update { it.copy(photos = photos, photosOffset = photos.size) }
                    }
                }
                ProfileContentFilter.REELS -> {
                    getProfileReelsUseCase(userId).onSuccess { reels ->
                        _state.update { it.copy(reels = reels, reelsOffset = reels.size) }
                    }
                }
                ProfileContentFilter.REPLIES -> {
                    getProfileRepliesUseCase(userId).onSuccess { replies ->
                        _state.update { it.copy(replies = replies, repliesOffset = replies.size) }
                    }
                }
            }
        }
    }

    fun summarizePost(post: Post) {
        // Guard against duplicate concurrent summarize requests from rapid taps.
        if (_state.value.isSummarizing) return
        val content = post.postText.orEmpty().trim()
        if (content.isBlank()) {
            _state.update { it.copy(summaryError = "No text content to summarize.") }
            return
        }
        _state.update { it.copy(isSummarizing = true, postSummary = null, summaryError = null) }
        viewModelScope.launch {
            try {
                summarizePostUseCase(content, emptyList())
                    .onSuccess { summary -> _state.update { it.copy(postSummary = summary) } }
                    .onFailure { e -> _state.update { it.copy(summaryError = e.message ?: "Failed to summarize post.") } }
            } finally {
                // Always clear the summarizing flag so the user can retry after success, failure,
                // or coroutine cancellation (e.g. ViewModel cleared mid-request).
                _state.update { it.copy(isSummarizing = false) }
            }
        }
    }

    fun clearPostSummary() {
        _state.update { it.copy(postSummary = null, summaryError = null) }
    }

    /**
     * Removes the signed-in user's profile picture and reloads the profile so the default
     * avatar replaces it everywhere on the screen.
     */
    fun removeProfilePhoto() {
        removePhoto(ProfilePhotoKind.PROFILE_PHOTO)
    }

    /** Removes the signed-in user's cover photo and reloads the profile. */
    fun removeCoverPhoto() {
        removePhoto(ProfilePhotoKind.COVER_PHOTO)
    }

    fun clearPhotoRemovalStatus() {
        _state.update {
            it.copy(
                profilePhotoRemoved = false,
                coverPhotoRemoved = false,
                photoRemovalError = null
            )
        }
    }

    private fun removePhoto(kind: ProfilePhotoKind) {
        val userId = _state.value.currentUserId
        if (userId.isBlank()) return
        // Guard against duplicate concurrent photo-removal requests from rapid taps.
        if (_state.value.isRemovingPhoto) return
        // Mark busy synchronously before launching to prevent TOCTOU race: a rapid second
        // tap could otherwise pass the guard before the flag is raised.
        _state.update { it.copy(isRemovingPhoto = true, profilePhotoRemoved = false, coverPhotoRemoved = false, photoRemovalError = null) }
        viewModelScope.launch {
            try {
                val result = when (kind) {
                    ProfilePhotoKind.PROFILE_PHOTO -> removeProfilePhotoUseCase(userId)
                    ProfilePhotoKind.COVER_PHOTO -> removeCoverPhotoUseCase(userId)
                }

                result
                    .onSuccess {
                        _state.update {
                            it.copy(
                                profilePhotoRemoved = kind == ProfilePhotoKind.PROFILE_PHOTO,
                                coverPhotoRemoved = kind == ProfilePhotoKind.COVER_PHOTO
                            )
                        }
                        refreshProfile(userId)
                    }
                    .onFailure { error ->
                        _state.update {
                            it.copy(
                                photoRemovalError = error.message ?: when (kind) {
                                    ProfilePhotoKind.PROFILE_PHOTO -> "Failed to remove profile photo"
                                    ProfilePhotoKind.COVER_PHOTO -> "Failed to remove cover photo"
                                }
                            )
                        }
                    }
            } finally {
                _state.update { it.copy(isRemovingPhoto = false) }
            }
        }
    }

    private enum class ProfilePhotoKind { PROFILE_PHOTO, COVER_PHOTO }
}
