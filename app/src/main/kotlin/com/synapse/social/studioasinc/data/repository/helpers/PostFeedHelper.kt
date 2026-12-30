package com.synapse.social.studioasinc.data.repository.helpers

import com.synapse.social.studioasinc.domain.usecase.post.PopulatePostPollsUseCase
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import com.synapse.social.studioasinc.data.paging.FeedPagingSource
import com.synapse.social.studioasinc.data.paging.PostPagingSource
import com.synapse.social.studioasinc.domain.model.FeedItem
import com.synapse.social.studioasinc.domain.model.Post
import com.synapse.social.studioasinc.shared.data.local.database.PostDao
import com.synapse.social.studioasinc.shared.domain.repository.OfflineActionRepository
import com.synapse.social.studioasinc.data.repository.IdentityBadgeRpc
import com.synapse.social.studioasinc.data.repository.PostMapper
import com.synapse.social.studioasinc.data.repository.PostSelectDto
import com.synapse.social.studioasinc.data.repository.toDomain
import io.github.jan.supabase.SupabaseClient as JanSupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PostFeedHelper(
    private val postDao: PostDao,
    private val client: JanSupabaseClient,
    private val offlineActionRepository: OfflineActionRepository,
    private val utils: PostRepositoryUtils
) {

    private val reactionRepository = com.synapse.social.studioasinc.data.repository.ReactionRepositoryImpl(client)
    private val pollRepository = com.synapse.social.studioasinc.data.repository.PollRepositoryImpl(client)

    fun getPostsPaged(): Flow<PagingData<Post>> {
        return Pager(
            config = PagingConfig(
                pageSize = 20,
                enablePlaceholders = false
            ),
            pagingSourceFactory = { PostPagingSource(client.from("posts"), client) }
        ).flow
    }

    fun getFeedPaged(): Flow<PagingData<FeedItem>> {
        return Pager(
            config = PagingConfig(
                pageSize = 20,
                enablePlaceholders = false
            ),
            pagingSourceFactory = { FeedPagingSource(client, postDao) }
        ).flow
    }

    fun getPosts(): Flow<Result<List<Post>>> = flow {
        // Observe local DB
        val dbFlow = postDao.getAllPostsAsFlow().map { entities ->
            val posts = entities.map { PostMapper.toModel(it) }
            Result.success(populatePostPolls(posts))
        }

        // Trigger refresh and emit DB flow
        coroutineScope {
            launch {
                val result = refreshPosts(0, 20)
                if (result.isFailure) {
                    android.util.Log.e(PostRepositoryUtils.TAG, "Background refresh failed", result.exceptionOrNull())
                }
            }
            emitAll(dbFlow)
        }
    }

    fun getReelsPaged(): Flow<PagingData<Post>> {
        return Pager(
            config = PagingConfig(
                pageSize = 20,
                enablePlaceholders = false
            ),
            pagingSourceFactory = { PostPagingSource(client.from("posts"), client) }
        ).flow
    }

    suspend fun refreshPosts(page: Int, pageSize: Int): Result<Unit> {
        return try {
            val offset = page * pageSize

            val response = client.from("posts")
                .select(
                    columns = Columns.raw("""
                        *,
                        users!author_uid(uid, username, display_name, avatar, verify),
                        latest_comments:comments(id, content, user_id, created_at, users(username)),
                        quoted_post:posts!quoted_post_id(*, users!author_uid(uid, username, display_name, avatar, verify))
                    """.trimIndent())
                ) {
                    range(offset.toLong(), (offset + pageSize - 1).toLong())
                }
                .decodeList<PostSelectDto>()

            val posts = response.map { postDto ->
                postDto.toDomain(PostRepositoryUtils.Companion::constructMediaUrl, PostRepositoryUtils.Companion::constructAvatarUrl).withSignedStorageMediaUrls().also { post ->
                    postDto.user?.let { user ->
                        if (user.uid.isNotEmpty()) {
                            utils.putProfile(
                                user.uid,
                                CacheEntry(
                                    ProfileData(
                                        username = if (!user.displayName.isNullOrBlank()) user.displayName else user.username,
                                        avatarUrl = user.avatarUrl?.let { PostRepositoryUtils.constructAvatarUrl(it) },
                                        isVerified = user.isVerified ?: false
                                    )
                                )
                            )
                        }
                    }
                }
            }

            val postsWithBadges = attachBadges(posts)
            val postsWithReactions = populatePostReactions(postsWithBadges)
            val postsWithPolls = populatePostPolls(postsWithReactions)

            // Insert into DB
            // Batch insert using Dao
            val entities = postsWithPolls.map { PostMapper.toEntity(it) }
            postDao.insertAll(entities)

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e(PostRepositoryUtils.TAG, "Failed to fetch user posts: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun getUserPosts(userId: String): Result<List<Post>> = withContext(Dispatchers.IO) {
        try {
            val response = client.from("posts")
                .select(
                    columns = Columns.raw("""
                        *,
                        users!author_uid(uid, username, display_name, avatar, verify),
                        latest_comments:comments(id, content, user_id, created_at, users(username)),
                        quoted_post:posts!quoted_post_id(*, users!author_uid(uid, username, display_name, avatar, verify))
                    """.trimIndent())
                ) {
                    filter { eq("author_uid", userId) }
                    order("timestamp", order = Order.DESCENDING)
                }
                .decodeList<PostSelectDto>()
            val posts = response.map { postDto ->
                postDto.toDomain(PostRepositoryUtils.Companion::constructMediaUrl, PostRepositoryUtils.Companion::constructAvatarUrl).withSignedStorageMediaUrls().also { post ->
                    // Cache user profile
                     postDto.user?.let { user ->
                        if (user.uid.isNotEmpty()) {
                            utils.putProfile(
                                user.uid,
                                CacheEntry(
                                    ProfileData(
                                        username = if (!user.displayName.isNullOrBlank()) user.displayName else user.username,
                                        avatarUrl = user.avatarUrl?.let { PostRepositoryUtils.constructAvatarUrl(it) },
                                        isVerified = user.isVerified ?: false
                                    )
                                )
                            )
                        }
                    }
                }
            }
            val postsWithBadges = attachBadges(posts)
            val postsWithReactions = populatePostReactions(postsWithBadges)
            val postsWithPolls = populatePostPolls(postsWithReactions)
            Result.success(postsWithPolls)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e(PostRepositoryUtils.TAG, "Failed to fetch user posts: ${e.message}", e)
            Result.failure(e)
        }
    }

    private suspend fun attachBadges(posts: List<Post>): List<Post> {
        val badgeTypes = IdentityBadgeRpc.loadOrEmpty(
            client,
            posts.flatMap { listOfNotNull(it.authorUid, it.quotedPost?.authorUid) }
        )
        return posts.map { post ->
            post.copy(
                badgeType = badgeTypes[post.authorUid],
                quotedPost = post.quotedPost?.copy(badgeType = post.quotedPost?.authorUid?.let(badgeTypes::get))
            )
        }
    }

    private suspend fun populatePostReactions(posts: List<Post>): List<Post> {
        return reactionRepository.populatePostReactions(posts)
    }

    private val populatePostPolls = PopulatePostPollsUseCase(pollRepository)
}
