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
class ChangeNumberViewModel @Inject constructor(
    private val authRepository: AuthRepository
) : ViewModel() {

    private val _phoneNumber = MutableStateFlow("")
    val phoneNumber: StateFlow<String> = _phoneNumber.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    // Atomic in-flight guard preventing rapid-tap duplicate phone-change requests.
    // compareAndSet closes the TOCTOU window where two rapid taps both observe
    // _isLoading == false before either one sets the flag.
    private val isUpdatingGuard = AtomicBoolean(false)

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _isSuccess = MutableStateFlow(false)
    val isSuccess: StateFlow<Boolean> = _isSuccess.asStateFlow()

    fun updatePhoneNumberInput(input: String) {
        _phoneNumber.value = input
    }

    fun clearError() {
        _error.value = null
    }

    fun updatePhoneNumber() {
        val phone = _phoneNumber.value
        if (phone.isBlank()) {
            _error.value = "Phone number cannot be empty"
            return
        }
        // Basic validation
        if (phone.length < 8) {
            _error.value = "Phone number is too short"
            return
        }
        _error.value = null
        _isSuccess.value = false

        viewModelScope.launch {
            // Atomic in-flight guard: prevent rapid-tap duplicate phone-change requests.
            // compareAndSet closes the TOCTOU window where two rapid taps both see
            // _isLoading == false before either one sets the flag. Checked inside
            // the launch so that coroutine cancellation before the body starts
            // cannot leak the guard or leave _isLoading stuck at true.
            if (!isUpdatingGuard.compareAndSet(false, true)) return@launch
            _isLoading.value = true
            try {
                val result = authRepository.updatePhoneNumber(phone)

                if (result.isSuccess) {
                    _isSuccess.value = true
                } else {
                    _error.value = result.exceptionOrNull()?.message ?: "Failed to update phone number"
                }
            } finally {
                _isLoading.value = false
                isUpdatingGuard.set(false)
            }
        }
    }
}
