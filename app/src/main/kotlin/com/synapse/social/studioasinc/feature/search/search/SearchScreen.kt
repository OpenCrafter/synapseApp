package com.synapse.social.studioasinc.ui.search

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import com.synapse.social.studioasinc.R
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Mic
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.*
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.synapse.social.studioasinc.feature.search.search.components.AccountCard
import com.synapse.social.studioasinc.feature.search.search.components.HashtagCard
import com.synapse.social.studioasinc.feature.search.search.components.NewsCard
import com.synapse.social.studioasinc.feature.shared.components.post.PostActions
import com.synapse.social.studioasinc.feature.shared.components.post.PostOptionsBottomSheet
import com.synapse.social.studioasinc.feature.shared.components.post.PostSummarySheet
import com.synapse.social.studioasinc.feature.shared.components.post.SharedPostItem
import com.synapse.social.studioasinc.feature.shared.components.MediaViewer
import com.synapse.social.studioasinc.feature.shared.components.ReportPostDialog
import com.synapse.social.studioasinc.feature.shared.utils.PostShareUtils
import com.synapse.social.studioasinc.core.ui.animation.SkeletonMorphedContent
import com.synapse.social.studioasinc.ui.components.ExpressiveLoadingIndicator
import com.synapse.social.studioasinc.ui.components.ShimmerBox
import com.synapse.social.studioasinc.ui.components.ShimmerCircle
import com.synapse.social.studioasinc.shared.domain.model.SearchPost
import com.synapse.social.studioasinc.feature.shared.theme.Spacing
import com.synapse.social.studioasinc.feature.shared.theme.Sizes
import com.synapse.social.studioasinc.core.util.IntentUtils
import com.synapse.social.studioasinc.domain.model.Post
import com.synapse.social.studioasinc.domain.model.MediaItem
import com.synapse.social.studioasinc.domain.model.MediaType
import kotlinx.coroutines.launch
import com.synapse.social.studioasinc.ui.components.EmptyState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    onNavigateToProfile: (String) -> Unit,
    onNavigateToPost: (String) -> Unit,
    onNavigateToEditPost: (String) -> Unit,
    onNavigateToQuotePost: (String) -> Unit,
    onBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var selectedPost by remember { mutableStateOf<Post?>(null) }
    var showSummarySheet by remember { mutableStateOf(false) }
    var showMediaViewer by remember { mutableStateOf(false) }
    var selectedMediaUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedMediaIndex by remember { mutableIntStateOf(0) }


    val pagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { SearchTab.entries.size }
    )

    LaunchedEffect(pagerState.currentPage) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            if (uiState.selectedTab.ordinal != page) {
                viewModel.onTabSelected(SearchTab.entries[page])
            }
        }
    }

    LaunchedEffect(uiState.error) {
        uiState.error?.let { error ->
            snackbarHostState.showSnackbar(error)
        }
    }
    
    // Handle block success/error messages
    LaunchedEffect(uiState.blockSuccess, uiState.blockError) {
        when {
            uiState.blockSuccess -> {
                snackbarHostState.showSnackbar(
                    message = context.getString(com.synapse.social.studioasinc.R.string.block_success)
                )
                viewModel.clearBlockStatus()
            }
            uiState.blockError != null -> {
                snackbarHostState.showSnackbar(
                    message = uiState.blockError ?: context.getString(com.synapse.social.studioasinc.R.string.error_block_failed)
                )
                viewModel.clearBlockStatus()
            }
        }
    }

    // Handle report success/error messages
    LaunchedEffect(uiState.reportSuccess, uiState.reportError) {
        when {
            uiState.reportSuccess -> {
                snackbarHostState.showSnackbar(
                    message = context.getString(com.synapse.social.studioasinc.R.string.toast_report_submitted)
                )
                viewModel.clearReportStatus()
            }
            uiState.reportError != null -> {
                snackbarHostState.showSnackbar(
                    message = uiState.reportError ?: context.getString(com.synapse.social.studioasinc.R.string.report_error)
                )
                // reportError is intentionally left set so the inline error stays visible in the
                // still-open report dialog until the user dismisses or retries.
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                AnimatedVisibility(
                    visible = true,
                    enter = fadeIn(animationSpec = tween(600)) + expandVertically(animationSpec = tween(600))
                ) {
                    // M3 SearchBar/InputField are deprecated in favour of the state-driven redesign
                    // (SearchBarState + TextFieldState + Expanded*SearchBar). Adopting it is a UI rewrite
                    // with regression risk, not a warning fix — hence the documented suppression.
                    @Suppress("DEPRECATION")
                    SearchBar(
                        inputField = {
                            SearchBarDefaults.InputField(
                                query = uiState.query,
                                onQueryChange = viewModel::onQueryChange,
                                onSearch = viewModel::onSearch,
                                expanded = false,
                                onExpandedChange = {},
                                placeholder = { Text(stringResource(R.string.search_synapse_hint)) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Search,
                                        contentDescription = stringResource(R.string.search)
                                    )
                                },
                                trailingIcon = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (uiState.query.isNotEmpty()) {
                                            IconButton(onClick = viewModel::clearSearch) {
                                                Icon(
                                                    Icons.Default.Close,
                                                    contentDescription = stringResource(R.string.clear)
                                                )
                                            }
                                        }
                                    }
                                }
                            )
                        },
                        expanded = false,
                        onExpandedChange = {},
                        colors = SearchBarDefaults.colors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            dividerColor = MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Spacing.space16, vertical = Spacing.space8)
                    ) {
                        if (uiState.trendingHashtags.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.trending),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(
                                    horizontal = Spacing.space16,
                                    vertical = Spacing.space8
                                )
                            )
                            LazyRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = Spacing.space8),
                                contentPadding = PaddingValues(horizontal = Spacing.space16),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.space8)
                            ) {
                                items(uiState.trendingHashtags, key = { it.id }) { hashtag ->
                                    FilterChip(
                                        selected = false,
                                        onClick = { viewModel.onSearch("#${hashtag.tag}") },
                                        label = { Text(stringResource(R.string.common_hashtag_format, hashtag.tag)) },
                                        shape = RoundedCornerShape(Sizes.CornerLarge),
                                        colors = FilterChipDefaults.filterChipColors(
                                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f),
                                            labelColor = MaterialTheme.colorScheme.primary
                                        ),
                                        border = null
                                    )
                                }
                            }
                        }

                        val history = uiState.searchHistory
                        if (history.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.recent_searches),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(
                                    horizontal = Spacing.space16,
                                    vertical = Spacing.space8
                                )
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = Spacing.space16),
                                horizontalArrangement = Arrangement.spacedBy(Spacing.space8)
                            ) {
                                history.forEach { query ->
                                    FilterChip(
                                        selected = false,
                                        onClick = { viewModel.onSearch(query) },
                                        label = { Text(query) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            AnimatedVisibility(
                visible = true,
                enter = fadeIn(animationSpec = tween(800, delayMillis = 300)) + slideInVertically(
                    initialOffsetY = { it / 8 },
                    animationSpec = tween(800, delayMillis = 300)
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {

                    PrimaryScrollableTabRow(
                        selectedTabIndex = pagerState.currentPage,
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.primary,
                        edgePadding = Spacing.space8,
                        divider = { HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant) }
                    ) {
                        SearchTab.entries.forEach { tab ->
                            Tab(
                                selected = pagerState.currentPage == tab.ordinal,
                                onClick = {
                                    scope.launch {
                                        pagerState.animateScrollToPage(tab.ordinal)
                                    }
                                },
                                text = {
                                    Text(
                                        text = tab.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (pagerState.currentPage == tab.ordinal) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            )
                        }
                    }

                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.weight(1f)
                    ) { page ->
                        val tab = SearchTab.entries[page]

                        SkeletonMorphedContent(
                            isLoading = uiState.isLoading,
                            skeleton = { SearchLoadingShimmer() },
                            modifier = Modifier.fillMaxSize()
                        ) {
                            when (tab) {
                                SearchTab.FOR_YOU -> {
                                    if (uiState.posts.isEmpty() && uiState.accounts.isEmpty() && uiState.hashtags.isEmpty()) {
                                        EmptyState(
                                            icon = Icons.Default.SearchOff,
                                            title = stringResource(R.string.no_content_found),
                                            message = stringResource(R.string.no_content_found)
                                        )
                                    } else {
                                        LazyColumn(
                                            modifier = Modifier.fillMaxSize()
                                        ) {
                                            items(uiState.hashtags) { hashtag ->
                                                Card(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    shape = RoundedCornerShape(Sizes.CornerLarge),
                                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                                ) {
                                                    HashtagCard(
                                                        hashtag = hashtag,
                                                        onClick = { viewModel.onSearch("#${hashtag.tag}") }
                                                    )
                                                }
                                            }
                                            items(uiState.accounts) { account ->
                                                Card(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    shape = RoundedCornerShape(Sizes.CornerLarge),
                                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                                ) {
                                                    AccountCard(
                                                        account = account,
                                                        onClick = { onNavigateToProfile(account.id) },
                                                        onFollowClick = { if (account.id !in uiState.followingBusyAccountIds) viewModel.toggleFollow(account.id) },
                                                        isFollowingBusy = account.id in uiState.followingBusyAccountIds
                                                    )
                                                }
                                            }
                                            items(uiState.posts) { post ->
                                                val actions = remember(viewModel, context) {
                                                    PostActions(
                                                        onLike = viewModel::likePost,
                                                        onComment = { p -> onNavigateToPost(p.id) },
                                                        onShare = { p -> PostShareUtils.sharePost(context, p.id) },
                                                        onRepost = { p -> if (p.id !in uiState.resharingBusyPostIds) viewModel.resharePost(p) },
                                                        onQuote = { post -> onNavigateToQuotePost(post.id) },
                                                        onBookmark = { post -> if (post.id !in uiState.bookmarkBusyPostIds) viewModel.bookmarkPost(post) },
                                                        onOptionClick = { p -> selectedPost = p },
                                                        onPollVote = { p, i -> if (p.id !in uiState.votingBusyPostIds) viewModel.votePoll(p, i) },
                                                                 onUserClick = { userId -> onNavigateToProfile(userId) },
                                                                  onMediaClick = { post, index ->
                                                                      val urls = post.mediaItems?.mapNotNull { it.url } ?: emptyList()
                                                                      if (urls.isNotEmpty()) {
                                                                         selectedMediaIndex = index.coerceIn(0, urls.lastIndex)
                                                                         selectedMediaUrls = urls
                                                                         showMediaViewer = true
                                                                     }
                                                                 },
                                                                 onReactionSelected = { p, r -> viewModel.reactToPost(p, r) }
                                                    )
                                                }
                                                SharedPostItem(
                                                    post = post,
                                                    actions = actions,
                                                    isLikeLoading = uiState.reactingBusyPostIds.contains(post.id),
                                                    isRepostLoading = uiState.resharingBusyPostIds.contains(post.id),
                                                    isBookmarkLoading = uiState.bookmarkBusyPostIds.contains(post.id)
                                                )
                                            }
                                        }
                                    }
                                }
                                else -> {
                                    LazyColumn(
                                        modifier = Modifier.fillMaxSize(),
                                    ) {
                                        when (tab) {
                                            SearchTab.FOR_YOU -> {}
                                            SearchTab.PEOPLE -> {
                                                if (uiState.accounts.isEmpty()) {
                                                    item {
                                                        EmptyState(
                                                            icon = Icons.Default.SearchOff,
                                                            title = stringResource(R.string.no_accounts_found),
                                                            message = stringResource(R.string.no_accounts_found)
                                                        )
                                                    }
                                                } else {
                                                    itemsIndexed(uiState.accounts, key = { index, it -> "${it.id}_${index}" }) { index, account ->
                                                        AccountCard(
                                                            account = account,
                                                            onClick = { onNavigateToProfile(account.id) },
                                                            onFollowClick = { if (account.id !in uiState.followingBusyAccountIds) viewModel.toggleFollow(account.id) },
                                                            isFollowingBusy = account.id in uiState.followingBusyAccountIds
                                                        )
                                                        HorizontalDivider(
                                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                                            thickness = Sizes.BorderHairline
                                                        )
                                                    }
                                                }
                                            }
                                            SearchTab.TRENDING, SearchTab.LISTS -> {
                                                if (uiState.hashtags.isEmpty()) {
                                                    item {
                                                        EmptyState(
                                                            icon = Icons.Default.SearchOff,
                                                            title = stringResource(R.string.no_hashtags_found),
                                                            message = stringResource(R.string.no_hashtags_found)
                                                        )
                                                    }
                                                } else {
                                                    itemsIndexed(uiState.hashtags, key = { index, it -> "${it.id}_${index}" }) { index, hashtag ->
                                                        HashtagCard(
                                                            hashtag = hashtag,
                                                            onClick = { viewModel.onSearch("#${hashtag.tag}") }
                                                        )
                                                        HorizontalDivider(
                                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                                            thickness = Sizes.BorderHairline
                                                        )
                                                    }
                                                }
                                            }
                                            SearchTab.NEWS, SearchTab.SPORTS, SearchTab.ENTERTAINMENT -> {
                                                if (uiState.news.isEmpty()) {
                                                    item {
                                                        EmptyState(
                                                            icon = Icons.Default.SearchOff,
                                                            title = stringResource(R.string.no_news_found),
                                                            message = stringResource(R.string.no_news_found)
                                                        )
                                                    }
                                                } else {
                                                    itemsIndexed(uiState.news, key = { index, it -> "${it.id}_${index}" }) { index, news ->
                                                        NewsCard(
                                                            news = news,
                                                            onClick = {
                                                                news.url?.let { url ->
                                                                    IntentUtils.openUrl(context, url)
                                                                }
                                                            }
                                                        )
                                                        HorizontalDivider(
                                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                                            thickness = Sizes.BorderHairline
                                                        )
                                                    }
                                                }
                                            }
                                            SearchTab.TOP, SearchTab.LATEST, SearchTab.MEDIA -> {
                                                if (uiState.posts.isEmpty()) {
                                                    item {
                                                        EmptyState(
                                                            icon = Icons.Default.SearchOff,
                                                            title = stringResource(R.string.empty_posts_title),
                                                            message = stringResource(R.string.empty_posts_title)
                                                        )
                                                    }
                                                } else {
                                                    itemsIndexed(uiState.posts, key = { index, it -> "${it.id}_${index}" }) { index, post ->
                                                        val actions = remember(viewModel, context) {
                                                            PostActions(
                                                                onLike = viewModel::likePost,
                                                                onComment = { p -> onNavigateToPost(p.id) },
                                                                onShare = { p -> PostShareUtils.sharePost(context, p.id) },
                                                                onRepost = { p -> if (p.id !in uiState.resharingBusyPostIds) viewModel.resharePost(p) },
                                                                onQuote = { post -> onNavigateToQuotePost(post.id) },
                                                                onBookmark = { post -> if (post.id !in uiState.bookmarkBusyPostIds) viewModel.bookmarkPost(post) },
                                                                onOptionClick = { p -> selectedPost = p },
                                                                onPollVote = { p, i -> if (p.id !in uiState.votingBusyPostIds) viewModel.votePoll(p, i) },
                                                                onUserClick = { userId -> onNavigateToProfile(userId) },
onMediaClick = { post, index ->
                                                            val urls = post.mediaItems?.mapNotNull { it.url } ?: emptyList()
                                                            if (urls.isNotEmpty()) {
                                                                selectedMediaIndex = index.coerceIn(0, urls.lastIndex)
                                                                selectedMediaUrls = urls
                                                                showMediaViewer = true
                                                            }
                                                        },
                                                                onReactionSelected = { p, r -> viewModel.reactToPost(p, r) }
                                                            )
                                                        }

                                                        SharedPostItem(
                                                            post = post,
                                                            actions = actions,
                                                            isLikeLoading = uiState.reactingBusyPostIds.contains(post.id),
                                                            isRepostLoading = uiState.resharingBusyPostIds.contains(post.id),
                                                            isBookmarkLoading = uiState.bookmarkBusyPostIds.contains(post.id)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

    }

    selectedPost?.let { post ->
        PostOptionsBottomSheet(
            post = post,
            isOwner = viewModel.isPostOwner(post),
            commentsDisabled = viewModel.areCommentsDisabled(post),
            onDismiss = { selectedPost = null },
            onEdit = { onNavigateToEditPost(post.id) },
            onDelete = { viewModel.deletePost(post) },
            onShare = {
                PostShareUtils.sharePost(context, post.id)
                selectedPost = null
            },
            onReshare = { if (post.id !in uiState.resharingBusyPostIds) { viewModel.resharePost(post); selectedPost = null } },
            onCopyLink = {
                PostShareUtils.copyPostLink(context, post.id)
                selectedPost = null
            },
            onBookmark = {
                if (post.id !in uiState.bookmarkBusyPostIds) {
                    viewModel.bookmarkPost(post)
                    selectedPost = null
                }
            },
            onToggleComments = { val result = viewModel.toggleComments(post); if (result.isSuccess) { selectedPost = null }; result },
            onReport = { viewModel.reportPost(post) },
            onBlock = { val result = viewModel.blockUser(post.authorUid); if (result.isSuccess) { selectedPost = null }; result },
            onRevokeVote = {
                viewModel.revokeVote(post)
                selectedPost = null
            },
            onSummarize = {
                showSummarySheet = true
                viewModel.summarizePost(post)
            }
        )
    }

    if (uiState.isReportDialogShowing) {
        ReportPostDialog(
            onDismiss = {
                viewModel.dismissReportDialog()
            },
            onConfirm = { reason ->
                viewModel.submitReport(reason)
            },
            isLoading = uiState.isReportSubmitting,
            error = uiState.reportError
        )
    }

    if (showSummarySheet) {
        PostSummarySheet(
            isSummarizing = uiState.isSummarizing,
            summary = uiState.postSummary,
            error = uiState.summaryError,
            onDismiss = {
                showSummarySheet = false
                viewModel.clearPostSummary()
            }
        )
    }

    if (showMediaViewer && selectedMediaUrls.isNotEmpty()) {
        MediaViewer(
            mediaUrls = selectedMediaUrls,
            initialPage = selectedMediaIndex,
            onDismiss = { showMediaViewer = false }
        )
    }
}

@Composable
fun SearchLoadingShimmer() {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(Spacing.space16)
    ) {
        items(5) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = Spacing.space12),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ShimmerCircle(size = Sizes.AvatarDefault)
                Spacer(modifier = Modifier.width(Spacing.space16))
                Column {
                    ShimmerBox(modifier = Modifier.width(Sizes.ShimmerWidthLarge).height(Sizes.ShimmerLineHeight))
                    Spacer(modifier = Modifier.height(Spacing.space8))
                    ShimmerBox(modifier = Modifier.width(Sizes.WidthLarge).height(Sizes.ShimmerLineHeightSmall))
                }
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                thickness = Sizes.BorderHairline
            )
        }
    }
}
