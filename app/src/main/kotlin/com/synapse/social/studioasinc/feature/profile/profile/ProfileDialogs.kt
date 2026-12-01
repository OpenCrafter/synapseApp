package com.synapse.social.studioasinc.feature.profile.profile

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import com.synapse.social.studioasinc.BuildConfig
import com.synapse.social.studioasinc.R
import com.synapse.social.studioasinc.domain.model.Post
import com.synapse.social.studioasinc.feature.profile.profile.components.*
import com.synapse.social.studioasinc.feature.shared.components.MediaViewer
import com.synapse.social.studioasinc.feature.shared.utils.PostShareUtils
import com.synapse.social.studioasinc.feature.shared.components.post.PostOptionsBottomSheet

@Composable
internal fun ProfileMoreMenuSection(
    state: ProfileScreenState,
    viewModel: ProfileViewModel,
    effectiveIsOwnProfile: Boolean,
    profile: com.synapse.social.studioasinc.data.model.UserProfile?,
    context: Context,
    onNavigateToSettings: () -> Unit
) {
    val scope = rememberCoroutineScope()
    if (state.showMoreMenu) {
        ProfileMoreMenuBottomSheet(
            isOwnProfile = effectiveIsOwnProfile,
            onDismiss = { viewModel.hideMoreMenu() },
            onShareProfile = { shareProfile(context, profile?.username) },
            onViewAs = { viewModel.showViewAsSheet() },
            onLockProfile = {
                viewModel.showLockProfileScreen()
            },
            onSettings = onNavigateToSettings,
            onBlockUser = {
                // Do not fire another block request while one is already in flight.
                if (!state.isBlocking) {
                    val target = profile
                    scope.launch {
                        target?.let { viewModel.blockUser(it.id) }
                        Unit
                    }
                }
                Unit
            },
            onReportUser = { viewModel.showReportDialog() },
            onMuteUser = {
                // Do not fire another mute request while one is already in flight.
                if (!state.isMuting) {
                    profile?.let { viewModel.muteUser(it.id) }
                }
            },
        )
    }
}

private const val PROFILE_LINK_FALLBACK_DOMAIN = "https://socialsynapse.vercel.app"

private fun shareProfile(context: Context, username: String?) {
    if (username.isNullOrBlank()) {
        Toast.makeText(context, R.string.profile_menu_share_unavailable, Toast.LENGTH_SHORT).show()
        return
    }
    val domain = BuildConfig.APP_DOMAIN.ifBlank { PROFILE_LINK_FALLBACK_DOMAIN }.trimEnd('/')
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, context.getString(R.string.share_profile_text, "$domain/u/$username"))
    }
    try {
        context.startActivity(Intent.createChooser(intent, context.getString(R.string.title_share_profile)))
    } catch (e: android.content.ActivityNotFoundException) {
        Toast.makeText(context, R.string.profile_menu_share_unavailable, Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun ProfilePhotoActionsSection(
    target: ProfilePhotoType?,
    hasImage: Boolean,
    onDismiss: () -> Unit,
    onChangePhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    onViewFullScreen: () -> Unit
) {
    if (target != null) {
        ProfilePhotoActionsBottomSheet(
            target = target,
            hasImage = hasImage,
            onDismiss = onDismiss,
            onChangePhoto = onChangePhoto,
            onRemovePhoto = onRemovePhoto,
            onViewFullScreen = onViewFullScreen
        )
    }
}

@Composable
internal fun RemoveProfilePhotoConfirmationSection(
    target: ProfilePhotoType?,
    isRemoving: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    if (target == null) return

    val isAvatar = target == ProfilePhotoType.AVATAR

    AlertDialog(
        onDismissRequest = { if (!isRemoving) onDismiss() },
        title = {
            Text(
                text = stringResource(
                    if (isAvatar) R.string.remove_profile_photo_title else R.string.remove_cover_photo_title
                )
            )
        },
        text = {
            Text(
                text = stringResource(
                    if (isAvatar) R.string.remove_profile_photo_body else R.string.remove_cover_photo_body
                )
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !isRemoving) {
                Text(text = stringResource(R.string.remove))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isRemoving) {
                Text(text = stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
internal fun ViewAsSection(
    state: ProfileScreenState,
    viewModel: ProfileViewModel,
    showUserSearchDialog: Boolean,
    onShowUserSearchDialog: (Boolean) -> Unit
) {
    if (state.showViewAsSheet) {
        ViewAsBottomSheet(
            onDismiss = { viewModel.hideViewAsSheet() },
            onViewAsPublic = {
                viewModel.setViewAsMode(ViewAsMode.PUBLIC)
                viewModel.hideViewAsSheet()
            },
            onViewAsFriends = {
                viewModel.setViewAsMode(ViewAsMode.FRIENDS)
                viewModel.hideViewAsSheet()
            },
            onViewAsSpecificUser = {
                onShowUserSearchDialog(true)
                viewModel.hideViewAsSheet()
            }
        )
    }
}

@Composable
internal fun UserSearchSection(
    showUserSearchDialog: Boolean,
    viewModel: ProfileViewModel,
    state: ProfileScreenState,
    onDismiss: () -> Unit
) {
    if (showUserSearchDialog) {
        val context = androidx.compose.ui.platform.LocalContext.current
        UserSearchDialog(
            onDismiss = {
                onDismiss()
                viewModel.clearSearchResults()
            },
            onUserSelected = { user ->
                onDismiss()
                viewModel.clearSearchResults()
                viewModel.setViewAsMode(ViewAsMode.SPECIFIC_USER, user.username ?: context.getString(R.string.default_user_name))
            },
            onSearch = { query ->
                viewModel.searchUsers(query)
            },
            searchResults = state.searchResults,
            isSearching = state.isSearching
        )
    }
}

@Composable
internal fun ReportSection(
    state: ProfileScreenState,
    viewModel: ProfileViewModel
) {
    // Dismiss the report dialog only when reportUserSuccess is observed, mirroring
    // the block-success dismissal convention. On failure reportUserError is set but
    // reportUserSuccess stays false, so the dialog remains open for retry.
    LaunchedEffect(state.reportUserSuccess) {
        if (state.reportUserSuccess) {
            viewModel.hideReportDialog()
            viewModel.clearReportStatus()
        }
    }

    if (state.showReportDialog) {
        val profile = (state.profileState as? ProfileUiState.Success)?.profile
        profile?.let {
            ReportUserDialog(
                username = it.username,
                onDismiss = { viewModel.hideReportDialog() },
                onReport = { reason -> viewModel.reportUser(it.id, reason) },
                isLoading = state.reportUserLoading
            )
        }
    }
}

@Composable
internal fun MediaViewerSection(
    showMediaViewer: Boolean,
    selectedMediaUrls: List<String>,
    initialMediaPage: Int,
    onDismiss: () -> Unit
) {
    if (showMediaViewer && selectedMediaUrls.isNotEmpty()) {
        MediaViewer(
            mediaUrls = selectedMediaUrls,
            initialPage = initialMediaPage,
            onDismiss = onDismiss
        )
    }
}

@Composable
internal fun PostOptionsSection(
    showPostOptions: Boolean,
    selectedPost: Post?,
    currentUserId: String,
    state: ProfileScreenState,
    viewModel: ProfileViewModel,
    context: Context,
    onNavigateToEditPost: (String) -> Unit,
    onSummarize: () -> Unit,
    onDismiss: () -> Unit
) {
    if (showPostOptions && selectedPost != null) {
        val post = selectedPost
        PostOptionsBottomSheet(
            post = post,
            isOwner = (post.authorUid == currentUserId) && (state.viewAsMode == null),
            commentsDisabled = post.postDisableReplies == "true",
            onDismiss = onDismiss,
            onEdit = {
                onDismiss()
                onNavigateToEditPost(post.id)
            },
            onDelete = { viewModel.deletePost(post.id) },
            onShare = {
                PostShareUtils.sharePost(context, post.id)
            },
            onReshare = { if (!state.inFlightReshareIds.contains(post.id)) viewModel.resharePost(post) },
            onCopyLink = {
                PostShareUtils.copyPostLink(context, post.id)
            },
            onBookmark = {
                if (!state.inFlightBookmarkIds.contains(post.id)) {
                    viewModel.toggleSave(post)
                }
            },
            onToggleComments = { viewModel.toggleComments(post) },
            onReport = { viewModel.reportPost(post.id, context.getString(R.string.toast_reported_from_profile)) },
            onBlock = {
                viewModel.blockUser(post.authorUid)
            },
            onRevokeVote = {
                viewModel.revokeVote(post)
            }
        )
    }
}
