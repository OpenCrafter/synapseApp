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
    /** Atomic in-flight guard for signOut() against rapid-tap duplicate requests (TOCTOU on _isSigningOut). */
    private val isSigningOutGuard = AtomicBoolean(false)

    /** Atomic in-flight guard for sign-out, preventing rapid-tap duplicate sign-out requests (TOCTOU). */
    private val isSigningOutGuard = AtomicBoolean(false)

    fun signOut(onSignedOut: () -> Unit) {
        // Atomic guard against duplicate concurrent sign-out requests from rapid taps.
        if (!isSigningOutGuard.compareAndSet(false, true)) return
        _isSigningOut.value = true
        var completedSuccessfully = false
        viewModelScope.launch {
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
        }.invokeOnCompletion {
            // Invoke the callback only after the finally block has reset _isSigningOut and the
            // guard, and only when the sign-out completed successfully.
            if (completedSuccessfully) onSignedOut()
        }
    }
}
