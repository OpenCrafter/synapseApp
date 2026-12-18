package com.synapse.social.studioasinc.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.shared.domain.repository.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

@HiltViewModel
class SignOutViewModel @Inject constructor(
    private val authRepository: AuthRepository
) : ViewModel() {

    private val _isSigningOut = MutableStateFlow(false)
    val isSigningOut: StateFlow<Boolean> = _isSigningOut.asStateFlow()
    /** Atomic in-flight guard closing the TOCTOU window where two rapid taps both see
     *  _isSigningOut == false before either assignment lands. */
    private val isSigningOutGuard = AtomicBoolean(false)

    fun signOut(onSignedOut: () -> Unit) {
        if (!isSigningOutGuard.compareAndSet(false, true)) return
        _isSigningOut.value = true
        var completedSuccessfully = false
        val job = viewModelScope.launch {
            try {
                authRepository.signOut()
                completedSuccessfully = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("SignOutViewModel", "Failed to sign out", e)
            } finally {
                _isSigningOut.value = false
                isSigningOutGuard.set(false)
            }
        }
        job.invokeOnCompletion {
            // Invoke the callback only after the finally block has reset _isSigningOut and the
            // guard, and only when the sign-out completed successfully.
            if (completedSuccessfully) onSignedOut()
        }
        // Safety net: reset the atomic guard even if the coroutine is cancelled
        // before it ever runs (e.g. ViewModel torn down), so the guard cannot
        // be permanently stuck and block future sign-out attempts.
        job.invokeOnCompletion { isSigningOutGuard.set(false) }
    }
}
