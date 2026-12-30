package com.synapse.social.studioasinc.data.repository

import android.util.Log
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Reads the authoritative, visibility-checked identity badge assignment for a batch of
 * user UIDs through the server-side `get_profile_badge_types` RPC.
 *
 * Badge values must never be sourced from client-editable profile columns or local cache:
 * a revoked or replaced badge has to disappear as soon as the authoritative read says so.
 */
internal object IdentityBadgeRpc {
    private const val TAG = "IdentityBadgeRpc"

    /** Strict variant: propagates failures so callers can fail closed instead of showing stale data. */
    suspend fun load(
        client: io.github.jan.supabase.SupabaseClient,
        uids: Collection<String>
    ): Map<String, String> {
        val distinct = uids.filter { it.isNotBlank() }.distinct()
        if (distinct.isEmpty()) return emptyMap()
        return client.postgrest.rpc(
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
    }

    /**
     * Best-effort variant for list surfaces: a failed lookup hides badges rather than keeping a
     * cached assignment that may have been revoked or replaced.
     */
    suspend fun loadOrEmpty(
        client: io.github.jan.supabase.SupabaseClient,
        uids: Collection<String>
    ): Map<String, String> = try {
        load(client, uids)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Failed to load authoritative identity badges; hiding badges", e)
        emptyMap()
    }
}
