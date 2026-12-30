package com.synapse.social.studioasinc.data.paging

import com.synapse.social.studioasinc.domain.usecase.post.PopulatePostPollsUseCase
import android.util.Log
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.synapse.social.studioasinc.shared.core.network.SupabaseClient
import com.synapse.social.studioasinc.data.repository.IdentityBadgeRpc
import com.synapse.social.studioasinc.data.repository.ReactionRepositoryImpl
import com.synapse.social.studioasinc.domain.model.Post
import com.synapse.social.studioasinc.data.repository.helpers.withSignedStorageMediaUrls
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.PostgrestQueryBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

private val json = Json { ignoreUnknownKeys = true }

class PostPagingSource(
    private val queryBuilder: PostgrestQueryBuilder,
    private val client: io.github.jan.supabase.SupabaseClient
) : PagingSource<Int, Post>() {

    private val reactionRepository = ReactionRepositoryImpl(SupabaseClient.client)
    private val pollRepository = com.synapse.social.studioasinc.data.repository.PollRepositoryImpl(client)

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Post> {
        val position = params.key ?: 0
        val pageSize = params.loadSize
        return try {
            Log.d("PostPagingSource", "Loading posts at position: $position, pageSize: $pageSize")

            val response = withContext(Dispatchers.IO) {
                queryBuilder
                    .select(
                        columns = Columns.raw("""
                            *,
                            users!author_uid(username, display_name, avatar, verify),
                            latest_comments:comments(id, content, user_id, created_at, users(username))
                        """.trimIndent())
                    ) {
                        order("timestamp", order = Order.DESCENDING)
                        range(position.toLong(), (position + pageSize - 1).toLong())
                    }
                    .decodeList<JsonObject>()
            }

            Log.d("PostPagingSource", "Loaded ${response.size} posts")

            val parsedPosts = response.map { jsonElement ->
                val post = json.decodeFromJsonElement<Post>(jsonElement)
                val userData = jsonElement["users"]?.jsonObject
                post.username = userData?.get("username")?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.contentOrNull
                post.displayName = userData?.get("display_name")?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.contentOrNull
                post.avatarUrl = userData?.get("avatar")?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.contentOrNull?.let { avatarPath ->
                    SupabaseClient.constructStorageUrl(SupabaseClient.BUCKET_USER_AVATARS, avatarPath)
                }
                post.isVerified = userData?.get("verify")?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: false


                val commentsArray = jsonElement["latest_comments"]?.jsonArray
                if (!commentsArray.isNullOrEmpty()) {

                    val latestComment = commentsArray.map { it.jsonObject }
                        .maxByOrNull { it["created_at"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.contentOrNull ?: "" }

                    if (latestComment != null) {

                        post.latestCommentText = latestComment["content"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.contentOrNull
                        val commentUser = latestComment["users"]?.jsonObject
                        post.latestCommentAuthor = commentUser?.get("username")?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.contentOrNull
                    }
                }

                post
            }

            val badgeTypes = IdentityBadgeRpc.loadOrEmpty(
                client,
                parsedPosts.flatMap { listOfNotNull(it.authorUid, it.quotedPost?.authorUid) }
            )
            val postsWithBadges = parsedPosts.map { post ->
                post.copy(
                    badgeType = badgeTypes[post.authorUid],
                    quotedPost = post.quotedPost?.copy(badgeType = post.quotedPost?.authorUid?.let(badgeTypes::get))
                )
            }
            val postsWithReactions = reactionRepository.populatePostReactions(postsWithBadges)
            val postsWithPolls = populatePostPolls(postsWithReactions)

            // Posts bucket is public, so media URLs are already resolvable HTTPS URLs.
            // This is a no-op for posts but kept for safety if buckets change in the future.
            val signedPosts = postsWithPolls.map { post ->
                post.withSignedStorageMediaUrls()
            }

            LoadResult.Page(
                data = signedPosts,
                prevKey = if (position == 0) null else (position - pageSize).coerceAtLeast(0),
                nextKey = if (postsWithReactions.isEmpty()) null else position + pageSize
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("PostPagingSource", "Error loading posts", e)
            LoadResult.Error(e)
        }
    }

    override fun getRefreshKey(state: PagingState<Int, Post>): Int? {
        return null
    }

    private val populatePostPolls = PopulatePostPollsUseCase(pollRepository)
}
