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
    /** Atomic guard against duplicate concurrent quote-post requests from rapid taps. */
    private val isQuoting = AtomicBoolean(false)

    init {
        loadPost()
    }

    private fun loadPost() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)
            try {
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
            } finally {
                // Guarantee isLoading is reset even if viewModelScope is cancelled before
                // onSuccess/onFailure runs, preventing a perpetual loading spinner.
                _uiState.value = _uiState.value.copy(isLoading = false)
            }
        }
    }

    fun quotePost(text: String) {
        // Guard against rapid-tap duplicate requests: use an atomic compare-and-set so that
        // only one tap can enter the quote operation at a time. This closes the TOCTOU window
        // where two rapid taps could both pass the isLoading check before either sets it to true.
        if (!isQuoting.compareAndSet(false, true)) return

        _uiState.value = _uiState.value.copy(isLoading = true, error = null)

        viewModelScope.launch {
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
                // Guarantee isLoading is reset even if viewModelScope is cancelled before
                // onSuccess/onFailure runs, preventing a perpetual loading spinner.
                _uiState.value = _uiState.value.copy(isLoading = false)
                isQuoting.set(false)
            }
        }
    }
}
