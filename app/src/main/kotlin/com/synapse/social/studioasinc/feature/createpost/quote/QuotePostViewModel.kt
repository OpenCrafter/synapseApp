package com.synapse.social.studioasinc.feature.createpost.quote

import androidx.navigation.toRoute
import com.synapse.social.studioasinc.ui.navigation.AppDestination
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.domain.model.Post
import com.synapse.social.studioasinc.domain.usecase.post.GetPostUseCase
import com.synapse.social.studioasinc.domain.usecase.post.QuotePostUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

data class QuotePostUiState(
    val post: Post? = null,
    val isLoading: Boolean = true,
    val error: String? = null,
    val isSuccess: Boolean = false
)

@HiltViewModel
class QuotePostViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val getPostUseCase: GetPostUseCase,
    private val quotePostUseCase: QuotePostUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow(QuotePostUiState())
    val uiState: StateFlow<QuotePostUiState> = _uiState.asStateFlow()

    private val postId: String = savedStateHandle.toRoute<AppDestination.QuotePost>().postId
    /** Guard against rapid-tap duplicate quote-post requests from concurrent rapid taps. */
    private val isQuoting = AtomicBoolean(false)

    init {
        loadPost()
    }

    private fun loadPost() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)
            getPostUseCase(postId)
                .onSuccess { post ->
                    _uiState.value = _uiState.value.copy(
                        post = post,
                        isLoading = false
                    )
                }
                .onFailure { error ->
                    _uiState.value = _uiState.value.copy(
                        error = error.message ?: "Failed to load post",
                        isLoading = false
                    )
                }
        }
    }

    fun quotePost(text: String) {
        // Guard against rapid-tap duplicate quote-post requests: ignore a second submit while a
        // quote operation is already in flight. Atomic compare-and-set prevents TOCTOU races where
        // two taps both pass a non-atomic check before either flag is raised.
        if (!isQuoting.compareAndSet(false, true)) return

        _uiState.value = _uiState.value.copy(isLoading = true)

        val job = viewModelScope.launch {
            try {
                quotePostUseCase(postId, text)
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(
                            isSuccess = true,
                            isLoading = false
                        )
                    }
                    .onFailure { error ->
                        _uiState.value = _uiState.value.copy(
                            error = error.message ?: "Failed to quote post",
                            isLoading = false
                        )
                    }
            } finally {
                // Always clear the guard so the user can retry after success or failure.
                isQuoting.set(false)
            }
        }
        // If the ViewModel scope is cancelled before the coroutine body ever runs (for example the
        // user navigates away mid-tap), the finally block above never executes and the guard would
        // stay raised, silently blocking all future quote-post submissions. Reset it on any
        // non-normal completion so the user can retry.
        job.invokeOnCompletion { cause ->
            if (cause != null) isQuoting.set(false)
        }
    }
}
