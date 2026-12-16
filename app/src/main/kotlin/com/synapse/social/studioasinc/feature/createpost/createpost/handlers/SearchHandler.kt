package com.synapse.social.studioasinc.feature.createpost.createpost.handlers

import com.synapse.social.studioasinc.data.repository.LocationRepositoryImpl
import com.synapse.social.studioasinc.data.repository.UserRepositoryImpl
import com.synapse.social.studioasinc.domain.model.FeelingActivity
import com.synapse.social.studioasinc.domain.model.LocationData
import com.synapse.social.studioasinc.domain.model.User
import com.synapse.social.studioasinc.domain.model.UserProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

class SearchHandler @Inject constructor(
    private val userRepository: UserRepositoryImpl,
    private val locationRepository: LocationRepositoryImpl
) {
    private val activeJobs = mutableListOf<Job>()

    fun searchUsers(
        scope: CoroutineScope,
        query: String,
        onLoading: () -> Unit,
        onResult: (Result<List<User>>) -> Unit,
        onFinished: () -> Unit = {}
    ) {
        val job = scope.launch {
            try {
                onLoading()
                val result = userRepository.searchUsers(query)
                val userList = result.getOrNull()?.map { userProfile ->
                    User(
                        uid = userProfile.uid,
                        username = userProfile.username,
                        displayName = userProfile.displayName,
                        avatar = userProfile.avatar,
                        email = userProfile.email,
                        bio = userProfile.bio,
                        verify = userProfile.verify
                    )
                }?.let { Result.success(it) } ?: result.mapCatching { emptyList() }
                onResult(userList)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // Surface real failures through the existing onResult/onFailure path so the
                // loading flag is reset and the error is reported. CancellationException is
                // re-thrown above so cancellation falls through to the finally block which
                // resets the flag without surfacing a spurious error to the user.
                onResult(Result.failure(e))
            } finally {
                // Always notify completion so the loading flag resets even when the coroutine
                // is cancelled (e.g. navigation away or cancelAll()) before onResult fires.
                onFinished()
            }
        }
        activeJobs.add(job)
    }

    fun searchLocations(
        scope: CoroutineScope,
        query: String,
        onLoading: () -> Unit,
        onResult: (Result<List<LocationData>>) -> Unit,
        onFinished: () -> Unit = {}
    ) {
        val job = scope.launch {
            try {
                onLoading()
                val result = locationRepository.searchLocations(query)
                onResult(result)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                onResult(Result.failure(e))
            } finally {
                onFinished()
            }
        }
        activeJobs.add(job)
    }

    fun searchFeelings(query: String, allFeelings: List<FeelingActivity>): List<FeelingActivity> {
        if (query.isBlank()) return allFeelings
        return allFeelings.filter { feeling ->
            feeling.text.contains(query, ignoreCase = true) ||
            feeling.emoji.contains(query, ignoreCase = true)
        }
    }

    fun cancelAll() {
        activeJobs.forEach { it.cancel() }
        activeJobs.clear()
    }
}
