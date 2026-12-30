package com.synapse.social.studioasinc.shared.data.repository

import com.synapse.social.studioasinc.shared.core.network.SupabaseClient
import com.synapse.social.studioasinc.shared.core.util.AppDispatchers
import com.synapse.social.studioasinc.shared.domain.model.User
import com.synapse.social.studioasinc.shared.domain.repository.FollowRepository
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class FollowRepositoryImpl(
    private val client: io.github.jan.supabase.SupabaseClient = SupabaseClient.client
) : FollowRepository {

    override suspend fun getFollowers(userId: String): Result<List<User>> {
        return withContext(AppDispatchers.IO) {
            try {
                if (!SupabaseClient.isConfigured()) {
                    return@withContext Result.success(emptyList())
                }

                val followsResult = client.postgrest["follows"]
                    .select(columns = Columns.raw("follower_id")) {
                        filter { eq("following_id", userId) }
                        limit(50)
                    }
                    .decodeList<JsonObject>()

                val followerIds = followsResult.map {
                    it["follower_id"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.content ?: ""
                }.filter { it.isNotEmpty() }

                if (followerIds.isEmpty()) {
                    return@withContext Result.success(emptyList())
                }

                val usersResult = client.postgrest["users"]
                    .select(columns = Columns.raw("uid, username, display_name, avatar, verify")) {
                        filter { isIn("uid", followerIds) }
                    }
                    .decodeList<JsonObject>()

                val badgeTypes = loadBadgeTypes(followerIds)
                val followers = usersResult.map { jsonObject ->
                    val user = mapToUser(jsonObject)
                    user.copy(badgeType = badgeTypes[user.uid])
                }

                Result.success(followers)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    override suspend fun getFollowing(userId: String): Result<List<User>> {
        return withContext(AppDispatchers.IO) {
            try {
                if (!SupabaseClient.isConfigured()) {
                    return@withContext Result.success(emptyList())
                }

                val followsResult = client.postgrest["follows"]
                    .select(columns = Columns.raw("following_id")) {
                        filter { eq("follower_id", userId) }
                        limit(50)
                    }
                    .decodeList<JsonObject>()

                val followingIds = followsResult.map {
                    it["following_id"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.content ?: ""
                }.filter { it.isNotEmpty() }

                if (followingIds.isEmpty()) {
                    return@withContext Result.success(emptyList())
                }

                val usersResult = client.postgrest["users"]
                    .select(columns = Columns.raw("uid, username, display_name, avatar, verify")) {
                        filter { isIn("uid", followingIds) }
                    }
                    .decodeList<JsonObject>()

                val badgeTypes = loadBadgeTypes(followingIds)
                val following = usersResult.map { jsonObject ->
                    val user = mapToUser(jsonObject)
                    user.copy(badgeType = badgeTypes[user.uid])
                }

                Result.success(following)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private suspend fun loadBadgeTypes(uids: List<String>): Map<String, String> {
        val distinct = uids.filter { it.isNotBlank() }.distinct()
        if (distinct.isEmpty()) return emptyMap()
        return try {
            client.postgrest.rpc(
                function = "get_profile_badge_types",
                parameters = buildJsonObject {
                    put("p_uids", buildJsonArray { distinct.forEach { add(JsonPrimitive(it)) } })
                }
            ).decodeList<JsonObject>().mapNotNull { row ->
                val uid = row["uid"]?.let { if (it is JsonPrimitive) it.contentOrNull else null }
                    ?: return@mapNotNull null
                val badgeType = row["badge_type"]?.let { if (it is JsonPrimitive) it.contentOrNull else null }
                    ?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                uid to badgeType
            }.toMap()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun mapToUser(jsonObject: JsonObject): User {
        val uid = jsonObject["uid"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.content ?: ""
        val username = jsonObject["username"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.content ?: ""
        val displayName = jsonObject["display_name"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.content
        val avatarPath = jsonObject["avatar"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.content
        val verify = jsonObject["verify"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.content?.toBoolean() ?: false

        val avatarUrl = avatarPath?.let { SupabaseClient.constructAvatarUrl(it) }

        return User(
            uid = uid,
            username = username,
            displayName = displayName,
            avatar = avatarUrl,
            verify = verify
        )
    }
}
