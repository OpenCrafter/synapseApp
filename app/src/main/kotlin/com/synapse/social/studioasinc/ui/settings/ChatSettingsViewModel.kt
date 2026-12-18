package com.synapse.social.studioasinc.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.util.Log
import com.synapse.social.studioasinc.shared.domain.model.settings.ChatListLayout
import com.synapse.social.studioasinc.shared.domain.model.settings.ChatSwipeGesture
import com.synapse.social.studioasinc.shared.domain.model.settings.ChatThemePreset
import com.synapse.social.studioasinc.shared.domain.model.settings.WallpaperType
import com.synapse.social.studioasinc.shared.domain.usecase.settings.ObserveChatSettingsUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.settings.SyncChatSettingsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import com.synapse.social.studioasinc.shared.domain.model.settings.ThemeMode
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ChatSettingsViewModel @Inject constructor(
    private val observeChatSettingsUseCase: ObserveChatSettingsUseCase,
    private val syncChatSettingsUseCase: SyncChatSettingsUseCase
) : ViewModel() {

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _isUpdatingFontScale = MutableStateFlow(false)
    val isUpdatingFontScale: StateFlow<Boolean> = _isUpdatingFontScale.asStateFlow()
    private val _isUpdatingMessageCornerRadius = MutableStateFlow(false)
    val isUpdatingMessageCornerRadius: StateFlow<Boolean> = _isUpdatingMessageCornerRadius.asStateFlow()
    private val _isUpdatingThemePreset = MutableStateFlow(false)
    val isUpdatingThemePreset: StateFlow<Boolean> = _isUpdatingThemePreset.asStateFlow()
    private val _isUpdatingWallpaperType = MutableStateFlow(false)
    val isUpdatingWallpaperType: StateFlow<Boolean> = _isUpdatingWallpaperType.asStateFlow()
    private val _isUpdatingWallpaperValue = MutableStateFlow(false)
    val isUpdatingWallpaperValue: StateFlow<Boolean> = _isUpdatingWallpaperValue.asStateFlow()
    private val _isUpdatingWallpaperBlur = MutableStateFlow(false)
    val isUpdatingWallpaperBlur: StateFlow<Boolean> = _isUpdatingWallpaperBlur.asStateFlow()
    private val _isUpdatingListLayout = MutableStateFlow(false)
    val isUpdatingListLayout: StateFlow<Boolean> = _isUpdatingListLayout.asStateFlow()
    private val _isUpdatingSwipeGesture = MutableStateFlow(false)
    val isUpdatingSwipeGesture: StateFlow<Boolean> = _isUpdatingSwipeGesture.asStateFlow()
    private val _isUpdatingThemeMode = MutableStateFlow(false)
    val isUpdatingThemeMode: StateFlow<Boolean> = _isUpdatingThemeMode.asStateFlow()

    val isLoading: StateFlow<Boolean> = combine(
        combine(
            _isUpdatingFontScale,
            _isUpdatingMessageCornerRadius,
            _isUpdatingThemePreset,
            _isUpdatingWallpaperType,
            _isUpdatingWallpaperValue,
        ) { a, b, c, d, e -> a || b || c || d || e },
        combine(
            _isUpdatingWallpaperBlur,
            _isUpdatingListLayout,
            _isUpdatingSwipeGesture,
            _isUpdatingThemeMode,
        ) { a, b, c, d -> a || b || c || d },
    ) { a, b -> a || b }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    val chatFontScale: StateFlow<Float> = observeChatSettingsUseCase.chatFontScale
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 1.0f
        )

    val chatMessageCornerRadius: StateFlow<Int> = observeChatSettingsUseCase.chatMessageCornerRadius
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 16
        )

    val chatThemePreset: StateFlow<ChatThemePreset> = observeChatSettingsUseCase.chatThemePreset
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ChatThemePreset.DEFAULT
        )

    val chatWallpaperType: StateFlow<WallpaperType> = observeChatSettingsUseCase.chatWallpaperType
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = WallpaperType.DEFAULT
        )


    val chatWallpaperValue: StateFlow<String?> = observeChatSettingsUseCase.chatWallpaperValue
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null
        )

    val chatWallpaperBlur: StateFlow<Float> = observeChatSettingsUseCase.chatWallpaperBlur
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0f
        )

    val chatListLayout: StateFlow<ChatListLayout> = observeChatSettingsUseCase.chatListLayout
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ChatListLayout.DOUBLE_LINE
        )

    val chatSwipeGesture: StateFlow<ChatSwipeGesture> = observeChatSettingsUseCase.chatSwipeGesture
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ChatSwipeGesture.ARCHIVE
        )

    val themeMode: StateFlow<ThemeMode> = observeChatSettingsUseCase.themeMode
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ThemeMode.SYSTEM
        )

    fun updateChatFontScale(scale: Float) {
        // Skip redundant repository write when the font scale is already applied.
        // Use epsilon comparison for Float to avoid slider/serialization rounding mismatches.
        if (_error.value == null && abs(chatFontScale.value - scale) < 1e-6f) return
        if (_isUpdatingFontScale.value) return
        // Skip redundant repository write when the font scale is already current.
        if (chatFontScale.value == scale) return
        _isUpdatingFontScale.value = true
        viewModelScope.launch {
            _error.value = null
            try {
                val result = syncChatSettingsUseCase.updateFontScale(scale)
                result.onFailure { error ->
                    _error.value = "Failed to save chat font scale"
                    Log.e("ChatSettingsViewModel", "updateFontScale failed", error)
                }
            } catch (e: Exception) {
                _error.value = "Failed to save chat font scale"
                Log.e("ChatSettingsViewModel", "updateFontScale failed", e)
            } finally {
                _isUpdatingFontScale.value = false
            }
        }
    }

    fun updateChatMessageCornerRadius(radius: Int) {
        // Skip redundant repository write when the corner radius is already applied.
        if (_error.value == null && chatMessageCornerRadius.value == radius) return
        if (_isUpdatingMessageCornerRadius.value) return
        // Skip redundant repository write when the corner radius is already current.
        if (chatMessageCornerRadius.value == radius) return
        _isUpdatingMessageCornerRadius.value = true
        viewModelScope.launch {
            _error.value = null
            try {
                val result = syncChatSettingsUseCase.updateMessageCornerRadius(radius)
                result.onFailure { error ->
                    _error.value = "Failed to save chat message corner radius"
                    Log.e("ChatSettingsViewModel", "updateMessageCornerRadius failed", error)
                }
            } catch (e: Exception) {
                _error.value = "Failed to save chat message corner radius"
                Log.e("ChatSettingsViewModel", "updateMessageCornerRadius failed", e)
            } finally {
                _isUpdatingMessageCornerRadius.value = false
            }
        }
    }

    fun updateChatThemePreset(preset: ChatThemePreset) {
        // Skip redundant repository write when the theme preset is already applied.
        if (_error.value == null && chatThemePreset.value == preset) return
        if (_isUpdatingThemePreset.value) return
        // Skip redundant repository write when the theme preset is already current.
        if (chatThemePreset.value == preset) return
        _isUpdatingThemePreset.value = true
        viewModelScope.launch {
            _error.value = null
            try {
                val result = syncChatSettingsUseCase.updateThemePreset(preset)
                result.onFailure { error ->
                    _error.value = "Failed to save chat theme preset"
                    Log.e("ChatSettingsViewModel", "updateThemePreset failed", error)
                }
            } catch (e: Exception) {
                _error.value = "Failed to save chat theme preset"
                Log.e("ChatSettingsViewModel", "updateThemePreset failed", e)
            } finally {
                _isUpdatingThemePreset.value = false
            }
        }
    }

    fun updateChatWallpaperType(type: WallpaperType) {
        // Skip redundant repository write when the wallpaper type is already applied.
        if (_error.value == null && chatWallpaperType.value == type) return
        if (_isUpdatingWallpaperType.value) return
        // Skip redundant repository write when the wallpaper type is already current.
        if (chatWallpaperType.value == type) return
        _isUpdatingWallpaperType.value = true
        viewModelScope.launch {
            _error.value = null
            try {
                val result = syncChatSettingsUseCase.updateWallpaperType(type)
                result.onFailure { error ->
                    _error.value = "Failed to save chat wallpaper type"
                    Log.e("ChatSettingsViewModel", "updateWallpaperType failed", error)
                }
            } catch (e: Exception) {
                _error.value = "Failed to save chat wallpaper type"
                Log.e("ChatSettingsViewModel", "updateWallpaperType failed", e)
            } finally {
                _isUpdatingWallpaperType.value = false
            }
        }
    }


    fun updateChatWallpaperValue(value: String?) {
        // Skip redundant repository write when the wallpaper value is already applied.
        if (_error.value == null && chatWallpaperValue.value == value) return
        if (_isUpdatingWallpaperValue.value) return
        // Skip redundant repository write when the wallpaper value is already current.
        if (chatWallpaperValue.value == value) return
        _isUpdatingWallpaperValue.value = true
        viewModelScope.launch {
            _error.value = null
            try {
                val result = syncChatSettingsUseCase.updateWallpaperValue(value)
                result.onFailure { error ->
                    _error.value = "Failed to save chat wallpaper value"
                    Log.e("ChatSettingsViewModel", "updateWallpaperValue failed", error)
                }
            } catch (e: Exception) {
                _error.value = "Failed to save chat wallpaper value"
                Log.e("ChatSettingsViewModel", "updateWallpaperValue failed", e)
            } finally {
                _isUpdatingWallpaperValue.value = false
            }
        }
    }

    fun updateChatWallpaperBlur(blur: Float) {
        // Skip redundant repository write when the wallpaper blur is already applied.
        // Use epsilon comparison for Float to avoid slider rounding mismatches.
        if (_error.value == null && abs(chatWallpaperBlur.value - blur) < 1e-6f) return
        if (_isUpdatingWallpaperBlur.value) return
        // Skip redundant repository write when the wallpaper blur is already current.
        if (chatWallpaperBlur.value == blur) return
        _isUpdatingWallpaperBlur.value = true
        viewModelScope.launch {
            _error.value = null
            try {
                val result = syncChatSettingsUseCase.updateWallpaperBlur(blur)
                result.onFailure { error ->
                    _error.value = "Failed to save chat wallpaper blur"
                    Log.e("ChatSettingsViewModel", "updateWallpaperBlur failed", error)
                }
            } catch (e: Exception) {
                _error.value = "Failed to save chat wallpaper blur"
                Log.e("ChatSettingsViewModel", "updateWallpaperBlur failed", e)
            } finally {
                _isUpdatingWallpaperBlur.value = false
            }
        }
    }

    fun updateChatListLayout(layout: ChatListLayout) {
        // Skip redundant repository write when the list layout is already applied.
        if (_error.value == null && chatListLayout.value == layout) return
        if (_isUpdatingListLayout.value) return
        // Skip redundant repository write when the list layout is already current.
        if (chatListLayout.value == layout) return
        _isUpdatingListLayout.value = true
        viewModelScope.launch {
            _error.value = null
            try {
                val result = syncChatSettingsUseCase.updateListLayout(layout)
                result.onFailure { error ->
                    _error.value = "Failed to save chat list layout"
                    Log.e("ChatSettingsViewModel", "updateListLayout failed", error)
                }
            } catch (e: Exception) {
                _error.value = "Failed to save chat list layout"
                Log.e("ChatSettingsViewModel", "updateListLayout failed", e)
            } finally {
                _isUpdatingListLayout.value = false
            }
        }
    }

    fun updateChatSwipeGesture(gesture: ChatSwipeGesture) {
        // Skip redundant repository write when the swipe gesture is already applied.
        if (_error.value == null && chatSwipeGesture.value == gesture) return
        if (_isUpdatingSwipeGesture.value) return
        // Skip redundant repository write when the swipe gesture is already current.
        if (chatSwipeGesture.value == gesture) return
        _isUpdatingSwipeGesture.value = true
        viewModelScope.launch {
            _error.value = null
            try {
                val result = syncChatSettingsUseCase.updateSwipeGesture(gesture)
                result.onFailure { error ->
                    _error.value = "Failed to save chat swipe gesture"
                    Log.e("ChatSettingsViewModel", "updateSwipeGesture failed", error)
                }
            } catch (e: Exception) {
                _error.value = "Failed to save chat swipe gesture"
                Log.e("ChatSettingsViewModel", "updateSwipeGesture failed", e)
            } finally {
                _isUpdatingSwipeGesture.value = false
            }
        }
    }

    fun updateThemeMode(mode: ThemeMode) {
        // Skip redundant repository write when the theme mode is already applied.
        if (_error.value == null && themeMode.value == mode) return
        if (_isUpdatingThemeMode.value) return
        // Skip redundant repository write when the theme mode is already current.
        if (themeMode.value == mode) return
        _isUpdatingThemeMode.value = true
        viewModelScope.launch {
            _error.value = null
            try {
                val result = syncChatSettingsUseCase.updateThemeMode(mode)
                result.onFailure { error ->
                    _error.value = "Failed to update theme mode"
                    Log.e("ChatSettingsViewModel", "updateThemeMode failed", error)
                }
            } catch (e: Exception) {
                _error.value = "Failed to update theme mode"
                Log.e("ChatSettingsViewModel", "updateThemeMode failed", e)
            } finally {
                _isUpdatingThemeMode.value = false
            }
        }
    }

    fun clearError() {
        _error.value = null
    }
}