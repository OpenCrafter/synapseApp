package com.synapse.social.studioasinc.ui.settings

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.synapse.social.studioasinc.data.repository.SettingsRepositoryImpl
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

@HiltViewModel
class AppearanceViewModel @Inject constructor(
    application: Application
) : AndroidViewModel(application) {
    private val settingsRepository = SettingsRepositoryImpl.getInstance(application)

    private val _appearanceSettings = MutableStateFlow(AppearanceSettings())
    val appearanceSettings: StateFlow<AppearanceSettings> = _appearanceSettings.asStateFlow()

    @Volatile
    private var settingsLoaded = false

    private val _selectedFontDisplayName = MutableStateFlow("Product Sans")
    val selectedFontDisplayName: StateFlow<String> = _selectedFontDisplayName.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
    // Per-method atomic in-flight guards for appearance settings writes. Each settings key is
    // independent, so a theme-mode write must not silently block a font-scale change.
    // compareAndSet provides an atomic check-and-set so two rapid-tap callers cannot both pass the
    // guard and launch duplicate repository coroutines. Reset with .set(false) in finally blocks.
    private val themeModeGuard = AtomicBoolean(false)
    private val dynamicColorGuard = AtomicBoolean(false)
    private val fontScaleGuard = AtomicBoolean(false)
    private val postViewStyleGuard = AtomicBoolean(false)

    /** True once the first appearance settings emission has been received from the repository. */
    private val _settingsLoaded = MutableStateFlow(false)
    val settingsLoaded: StateFlow<Boolean> = _settingsLoaded.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    // Atomic in-flight guard for appearance settings writes. Per-method guard so independent
    // appearance operations (theme mode, dynamic color, font scale, post view style) are never
    // blocked by each other, and each guard is released in finally even if the coroutine is
    // cancelled before the body runs.
    private val isLoadingGuard = AtomicBoolean(false)

    val isDynamicColorSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    init {
        loadAppearanceSettings()
    }

    private fun loadAppearanceSettings() {
        viewModelScope.launch {
            try {
                settingsRepository.appearanceSettings.collect { settings ->
                    _appearanceSettings.value = settings
                    _settingsLoaded.value = true
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("AppearanceViewModel", "Failed to load appearance settings", e)
                _error.value = "Failed to load appearance settings"
            }
        }
        viewModelScope.launch {
            try {
                settingsRepository.selectedFontId.collect { id ->
                    _selectedFontDisplayName.value = if (id.startsWith("custom_")) {
                        id.removePrefix("custom_")
                    } else {
                        "Product Sans"
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        // Skip redundant repository write and theme reapplication when already in requested state
        // and no error is pending (so a failed write can always be retried). Mirrors the
        // same-value guard already applied to setPostViewStyle, setFontScale and
        // setDynamicColorEnabled.
        if (_error.value == null && _appearanceSettings.value.themeMode == mode) return
        // Guard against duplicate concurrent theme-mode writes from rapid taps.
        if (_isLoading.value) return
        // Skip redundant theme change when the same mode is already active,
        // but only after settings have been loaded from the repository. On a fresh
        // launch, _appearanceSettings holds the in-memory default until the async
        // collector emits, so we must not short-circuit before the real value is known.
        if (_settingsLoaded.value && _appearanceSettings.value.themeMode == mode) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setThemeMode(mode)

                com.synapse.social.studioasinc.feature.shared.theme.ThemeManager.applyThemeMode(mode)
                android.util.Log.d("AppearanceViewModel", "Theme mode set to: $mode")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("AppearanceViewModel", "Failed to set theme mode", e)
                _error.value = "Failed to update theme mode"
            } finally {
                themeModeGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun getThemeModeDisplayName(mode: ThemeMode): String = when (mode) {
        ThemeMode.LIGHT -> "Light"
        ThemeMode.DARK -> "Dark"
        ThemeMode.SYSTEM -> "System Default"
    }

    fun getThemeModeOptions(): List<String> = listOf(
        getThemeModeDisplayName(ThemeMode.LIGHT),
        getThemeModeDisplayName(ThemeMode.DARK),
        getThemeModeDisplayName(ThemeMode.SYSTEM)
    )

    fun getThemeModeFromDisplayName(displayName: String): ThemeMode = when (displayName) {
        "Light" -> ThemeMode.LIGHT
        "Dark" -> ThemeMode.DARK
        "System Default" -> ThemeMode.SYSTEM
        else -> ThemeMode.SYSTEM
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        if (!isDynamicColorSupported) {
            android.util.Log.w("AppearanceViewModel", "Dynamic color not supported on this device")
            return
        }

        // Guard against duplicate concurrent dynamic-color writes from rapid taps using an atomic
        // check-and-set.
        if (!dynamicColorGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                // Skip redundant repository write and theme reapplication when already in requested state.
                val current = settingsRepository.dynamicColorEnabled.first()
                if (current == enabled) return@launch

                settingsRepository.setDynamicColorEnabled(enabled)
                android.util.Log.d("AppearanceViewModel", "Dynamic color ${if (enabled) "enabled" else "disabled"}")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("AppearanceViewModel", "Failed to toggle dynamic color", e)
                _error.value = "Failed to update dynamic color"
            } finally {
                dynamicColorGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun setFontScale(scale: FontScale) {
        // Guard against duplicate concurrent font-scale writes from rapid taps using an atomic
        // check-and-set.
        if (!fontScaleGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                // Skip redundant repository write when the font scale is already applied.
                // Read from the repository directly (not the cached StateFlow) so the
                // persisted value is used even before the first flow emission.
                val current = settingsRepository.appearanceSettings.first().fontScale
                if (current == scale) return@launch
                settingsRepository.setFontScale(scale)
                android.util.Log.d("AppearanceViewModel", "Font scale set to: $scale")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("AppearanceViewModel", "Failed to set font scale", e)
                _error.value = "Failed to update font scale"
            } finally {
                fontScaleGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun getFontScaleFromSliderValue(value: Float): FontScale = when (value.toInt()) {
        0 -> FontScale.SMALL
        1 -> FontScale.MEDIUM
        2 -> FontScale.LARGE
        3 -> FontScale.EXTRA_LARGE
        else -> FontScale.MEDIUM
    }

    fun getSliderValueFromFontScale(scale: FontScale): Float = when (scale) {
        FontScale.SMALL -> 0f
        FontScale.MEDIUM -> 1f
        FontScale.LARGE -> 2f
        FontScale.EXTRA_LARGE -> 3f
    }

    fun getFontScalePreviewText(scale: FontScale): String = scale.displayName()

    fun setPostViewStyle(style: PostViewStyle) {
        // Skip redundant repository write when the post view style is already applied
        // and no error is pending (so a failed write can always be retried).
        if (_error.value == null && _appearanceSettings.value.postViewStyle == style) return
        // Guard against duplicate concurrent post-view-style writes from rapid taps.
        // Atomic compare-and-set closes the TOCTOU window where two rapid taps both observe
        // _isLoading == false before either one sets the flag.
        if (!isLoadingGuard.compareAndSet(false, true)) return
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                settingsRepository.setPostViewStyle(style)
                android.util.Log.d("AppearanceViewModel", "Post view style set to: $style")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("AppearanceViewModel", "Failed to set post view style", e)
                _error.value = "Failed to update post view style"
            } finally {
                postViewStyleGuard.set(false)
                _isLoading.value = false
                isLoadingGuard.set(false)
            }
        }
    }

    fun getPostViewStyleOptions(): List<String> = listOf(
        PostViewStyle.SWIPE.displayName(),
        PostViewStyle.GRID.displayName()
    )

    fun getPostViewStyleFromDisplayName(displayName: String): PostViewStyle = when (displayName) {
        "Swipe" -> PostViewStyle.SWIPE
        "Grid" -> PostViewStyle.GRID
        else -> PostViewStyle.SWIPE
    }

    fun clearError() {
        _error.value = null
    }
}
