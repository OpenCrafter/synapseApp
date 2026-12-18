package com.synapse.social.studioasinc.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.onesignal.OneSignal
import com.synapse.social.studioasinc.core.config.NotificationConfig
import com.synapse.social.studioasinc.shared.domain.model.sound.SoundPreferences
import com.synapse.social.studioasinc.shared.domain.repository.AuthRepository
import com.synapse.social.studioasinc.shared.domain.repository.NotificationRepository
import com.synapse.social.studioasinc.shared.domain.repository.SoundSettingsRepository
import com.synapse.social.studioasinc.shared.domain.model.NotificationPreferences as DomainNotificationPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import com.synapse.social.studioasinc.shared.core.util.getCurrentIsoTime
import javax.inject.Inject
import kotlinx.serialization.json.*

@HiltViewModel
class NotificationSettingsViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val notificationRepository: NotificationRepository,
    private val soundSettingsRepository: SoundSettingsRepository
) : ViewModel() {
    private val _notificationPreferences = MutableStateFlow(NotificationPreferences())
    val notificationPreferences: StateFlow<NotificationPreferences> = _notificationPreferences.asStateFlow()

    // Device-local, unlike the notification preferences above: these govern tones this hardware plays,
    // so they live in DataStore and never sync to the backend.
    val soundPreferences: StateFlow<SoundPreferences> = soundSettingsRepository.soundPreferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SoundPreferences())

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val preferencesUpdateMutex = Mutex()
    private var persistedPreferences = NotificationPreferences()
    private var preferencesLoaded = false
    private val latestPreferenceUpdateVersion = AtomicLong(0L)

    // Per-toggle rapid-tap guards for device-local sound-settings writes.
    // Each toggle tracks its own in-flight state so tapping one sound setting
    // never silently drops taps on a different toggle (unlike a shared flag).
    // AtomicBoolean.compareAndSet provides an atomic check-and-set that prevents
    // TOCTOU races where two rapid taps both pass a non-atomic guard check.
    private val isSoundEffectsBusy = AtomicBoolean(false)
    private val isMessageTonesBusy = AtomicBoolean(false)
    private val isCallTonesBusy = AtomicBoolean(false)
    private val isConversationTonesBusy = AtomicBoolean(false)

    init {
        loadNotificationPreferences()
    }

    private fun loadNotificationPreferences() {
        viewModelScope.launch {
            try {
                _isLoading.value = true
                val userId = authRepository.getCurrentUserId()
                    ?: throw IllegalStateException("User is not authenticated")
                val domainPrefs = notificationRepository.fetchPreferences(userId)
                val prefs = domainPrefs?.let(::mapDomainToPreferences) ?: NotificationPreferences()
                _notificationPreferences.value = prefs
                persistedPreferences = prefs
                preferencesLoaded = true
                updateOneSignalTags(prefs)
                _error.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("NotificationSettingsViewModel", "Failed to load notification preferences", e)
                _error.value = "Failed to load notification preferences"
            } finally {
                _isLoading.value = false
            }
        }
    }
    fun toggleGlobalNotifications(enabled: Boolean) {
        updatePreferences { it.copy(globalEnabled = enabled) }
    }

    fun toggleNotificationCategory(category: NotificationCategory, enabled: Boolean) {
        updatePreferences { it.withCategory(category, enabled) }
    }

    fun toggleDoNotDisturb(enabled: Boolean) {
        updatePreferences { it.copy(doNotDisturb = enabled) }
    }

    fun toggleQuietHours(enabled: Boolean) {
        updatePreferences { it.copy(quietHoursEnabled = enabled) }
    }

    fun toggleSoundEffects(enabled: Boolean) {
        // Guard against duplicate concurrent sound-effects requests from rapid taps.
        if (!isSoundEffectsBusy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                // Same-value early return: skip redundant DataStore write when value is already current.
                // Checked after acquiring the busy lock so a rapid A→B→A sequence does not
                // observe a stale StateFlow value and silently drop the second write.
                if (soundPreferences.value.masterEnabled == enabled) return@launch
                soundSettingsRepository.setMasterEnabled(enabled)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("NotificationSettingsViewModel", "Failed to update sound effects", e)
                _error.value = "Failed to update sound effects"
            } finally {
                isSoundEffectsBusy.set(false)
            }
        }
    }

    fun toggleMessageTones(enabled: Boolean) {
        // Guard against duplicate concurrent message-tones requests from rapid taps.
        if (!isMessageTonesBusy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                // Same-value early return: skip redundant DataStore write when value is already current.
                if (soundPreferences.value.messageTonesEnabled == enabled) return@launch
                soundSettingsRepository.setMessageTonesEnabled(enabled)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("NotificationSettingsViewModel", "Failed to update message tones", e)
                _error.value = "Failed to update message tones"
            } finally {
                isMessageTonesBusy.set(false)
            }
        }
    }

    fun toggleCallTones(enabled: Boolean) {
        // Guard against duplicate concurrent call-tones requests from rapid taps.
        if (!isCallTonesBusy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                // Same-value early return: skip redundant DataStore write when value is already current.
                if (soundPreferences.value.callTonesEnabled == enabled) return@launch
                soundSettingsRepository.setCallTonesEnabled(enabled)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("NotificationSettingsViewModel", "Failed to update call tones", e)
                _error.value = "Failed to update call tones"
            } finally {
                isCallTonesBusy.set(false)
            }
        }
    }

    fun toggleConversationTones(enabled: Boolean) {
        // Guard against duplicate concurrent conversation-tones requests from rapid taps.
        if (!isConversationTonesBusy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                // Same-value early return: skip redundant DataStore write when value is already current.
                if (soundPreferences.value.conversationTonesEnabled == enabled) return@launch
                soundSettingsRepository.setConversationTonesEnabled(enabled)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("NotificationSettingsViewModel", "Failed to update conversation tones", e)
                _error.value = "Failed to update conversation tones"
            } finally {
                isConversationTonesBusy.set(false)
            }
        }
    }

    fun toggleReminders(enabled: Boolean) {
        updatePreferences { it.copy(remindersEnabled = enabled) }
    }

    fun toggleHighPriority(enabled: Boolean) {
        updatePreferences { it.copy(highPriorityEnabled = enabled) }
    }

    fun toggleReactions(enabled: Boolean) {
        updatePreferences { it.copy(reactionNotificationsEnabled = enabled) }
    }

    fun setQuietHours(start: String, end: String, onResult: (Boolean) -> Unit) {
        updatePreferences(updateBlock = { it.copy(quietHoursStart = start, quietHoursEnd = end) }, onCompleted = onResult)
    }

    private fun updatePreferences(
        onCompleted: (Boolean) -> Unit = {},
        updateBlock: (NotificationPreferences) -> NotificationPreferences
    ) {
        if (!preferencesLoaded) {
            _error.value = "Notification preferences are not ready yet"
            onCompleted(false)
            return
        }

        val currentPreferences = _notificationPreferences.value
        val newPreferences = updateBlock(currentPreferences)

        // Same-value early return: skip repository write when the requested value already
        // matches the current UI value, avoiding redundant DataStore writes on redundant tap.
        if (newPreferences == currentPreferences) {
            onCompleted(true)
            return
        }

        // Guard against rapid-tap duplicate requests: ignore a second tap while a preference
        // update is already in flight. Mirrors the convention used by AccountSettingsViewModel
        // and other settings ViewModels (guard checked before launch, flag set inside).
        if (_isLoading.value) return
        // Mark loading synchronously before launching so a near-simultaneous second tap cannot
        // pass the guard before the flag is raised (TOCTOU).
        _isLoading.value = true

        _notificationPreferences.value = newPreferences
        val requestVersion = latestPreferenceUpdateVersion.incrementAndGet()

        viewModelScope.launch {
            try {
                val userId = authRepository.getCurrentUserId()
                    ?: throw IllegalStateException("User is not authenticated")
                preferencesUpdateMutex.withLock {
                    val preferencesToPersist = _notificationPreferences.value
                    val versionBeingPersisted = latestPreferenceUpdateVersion.get()
                    if (preferencesToPersist != persistedPreferences) {
                        notificationRepository.updatePreferences(userId, mapPreferencesToDomain(userId, preferencesToPersist))
                        persistedPreferences = preferencesToPersist
                        updateOneSignalTags(preferencesToPersist)
                    }
                    if (latestPreferenceUpdateVersion.get() == versionBeingPersisted) {
                        _error.value = null
                        onCompleted(true)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("NotificationSettingsViewModel", "Failed to update preferences", e)
                _error.value = "Failed to sync preferences"
                onCompleted(false)
                preferencesUpdateMutex.withLock {
                    if (latestPreferenceUpdateVersion.get() == requestVersion) {
                        _notificationPreferences.value = persistedPreferences
                    }
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    private fun mapDomainToPreferences(domainPrefs: DomainNotificationPreferences): NotificationPreferences {
        val settings = domainPrefs.settings
        val social = settings["social"] as? JsonObject ?: buildJsonObject { }
        val content = settings["content"] as? JsonObject ?: buildJsonObject { }
        val system = settings["system"] as? JsonObject ?: buildJsonObject { }
        val quietHours = domainPrefs.quietHours

        return NotificationPreferences(
            globalEnabled = domainPrefs.enabled,
            likesEnabled = social["likes"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_LIKES_ENABLED,
            commentsEnabled = social["comments"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_COMMENTS_ENABLED,
            messagesEnabled = social["messages"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_MESSAGES_ENABLED,
            repliesEnabled = social["replies"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_REPLIES_ENABLED,
            followsEnabled = social["follows"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_FOLLOWS_ENABLED,
            mentionsEnabled = social["mentions"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_MENTIONS_ENABLED,
            newPostsEnabled = content["new_posts"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_NEW_POSTS_ENABLED,
            sharesEnabled = content["shares"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_SHARES_ENABLED,
            securityEnabled = system["security"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_SECURITY_ENABLED,
            updatesEnabled = system["updates"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_UPDATES_ENABLED,
            quietHoursEnabled = quietHours["enabled"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_QUIET_HOURS_ENABLED,
            quietHoursStart = quietHours["start"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.contentOrNull ?: NotificationPreferences.DEFAULT_QUIET_HOURS_START,
            quietHoursEnd = quietHours["end"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.contentOrNull ?: NotificationPreferences.DEFAULT_QUIET_HOURS_END,
            remindersEnabled = settings["reminders"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_REMINDERS_ENABLED,
            highPriorityEnabled = settings["highPriority"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_HIGH_PRIORITY_ENABLED,
            reactionNotificationsEnabled = settings["reactions"]?.let { if (it is kotlinx.serialization.json.JsonPrimitive) it else null }?.booleanOrNull ?: NotificationPreferences.DEFAULT_REACTIONS_ENABLED,
            doNotDisturb = domainPrefs.doNotDisturb,
            dndUntil = domainPrefs.dndUntil
        )
    }

    private fun mapPreferencesToDomain(userId: String, prefs: NotificationPreferences): DomainNotificationPreferences {
        return DomainNotificationPreferences(
            userId = userId,
            enabled = prefs.globalEnabled,
            settings = buildJsonObject {
                put("social", buildJsonObject {
                    put("likes", prefs.likesEnabled)
                    put("comments", prefs.commentsEnabled)
                    put("messages", prefs.messagesEnabled)
                    put("replies", prefs.repliesEnabled)
                    put("follows", prefs.followsEnabled)
                    put("mentions", prefs.mentionsEnabled)
                })
                put("content", buildJsonObject {
                    put("new_posts", prefs.newPostsEnabled)
                    put("shares", prefs.sharesEnabled)
                })
                put("system", buildJsonObject {
                    put("security", prefs.securityEnabled)
                    put("updates", prefs.updatesEnabled)
                })
                put("reminders", prefs.remindersEnabled)
                put("highPriority", prefs.highPriorityEnabled)
                put("reactions", prefs.reactionNotificationsEnabled)
            },
            quietHours = buildJsonObject {
                put("enabled", prefs.quietHoursEnabled)
                put("start", prefs.quietHoursStart)
                put("end", prefs.quietHoursEnd)
            },
            doNotDisturb = prefs.doNotDisturb,
            dndUntil = prefs.dndUntil,
            updatedAt = getCurrentIsoTime()
        )
    }

    private fun updateOneSignalTags(prefs: NotificationPreferences) {
        val tags = mutableMapOf<String, String>()
        tags[NotificationConfig.TAG_LIKES] = prefs.likesEnabled.toString()
        tags[NotificationConfig.TAG_COMMENTS] = prefs.commentsEnabled.toString()
        tags[NotificationConfig.TAG_REPLIES] = prefs.repliesEnabled.toString()
        tags[NotificationConfig.TAG_FOLLOWS] = prefs.followsEnabled.toString()
        tags[NotificationConfig.TAG_MENTIONS] = prefs.mentionsEnabled.toString()
        tags[NotificationConfig.TAG_NEW_POSTS] = prefs.newPostsEnabled.toString()
        tags[NotificationConfig.TAG_SHARES] = prefs.sharesEnabled.toString()
        tags[NotificationConfig.TAG_MESSAGES] = prefs.messagesEnabled.toString()
        tags[NotificationConfig.TAG_GLOBAL_ENABLED] = prefs.globalEnabled.toString()

        try {
            OneSignal.User.addTags(tags)
        } catch (e: Exception) {
            android.util.Log.w("NotificationSettingsViewModel", "Failed to sync OneSignal preference tags", e)
        }
    }

    fun clearError() {
        _error.value = null
    }
}
