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
        viewModelScope.launch {
            try {
                authRepository.signOut()
                onSignedOut()
            } finally {
                _isSigningOut.value = false
                isSigningOutGuard.set(false)
            }
        }
    }
}
