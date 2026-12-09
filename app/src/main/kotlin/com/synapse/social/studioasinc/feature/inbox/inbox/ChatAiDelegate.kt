package com.synapse.social.studioasinc.feature.inbox.inbox

import com.synapse.social.studioasinc.shared.domain.usecase.ai.GenerateSmartRepliesUseCase
import com.synapse.social.studioasinc.domain.usecase.ai.SummarizeChatUseCase
import com.synapse.social.studioasinc.domain.usecase.ai.SummarizeMessageUseCase
import com.synapse.social.studioasinc.shared.domain.model.User
import com.synapse.social.studioasinc.shared.domain.model.chat.Message
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class ChatAiDelegate(
    private val generateSmartRepliesUseCase: GenerateSmartRepliesUseCase,
    private val summarizeChatUseCase: SummarizeChatUseCase,
    private val summarizeMessageUseCase: SummarizeMessageUseCase,
    private val viewModelScope: CoroutineScope,
    private val currentUserIdProvider: () -> String?,
    private val chatIdProvider: () -> String?,
    private val participantProfileProvider: () -> User?,
    private val messageSuggestionEnabledProvider: () -> Boolean,
    private val onError: (String?) -> Unit,
    private val onLoading: (Boolean) -> Unit
) {

    private val _smartReplies = MutableStateFlow<List<String>>(emptyList())
    val smartReplies: StateFlow<List<String>> = _smartReplies.asStateFlow()

    private val _chatSummary = MutableStateFlow<String?>(null)
    val chatSummary: StateFlow<String?> = _chatSummary.asStateFlow()

    private val _messageSummary = MutableStateFlow<String?>(null)
    val messageSummary: StateFlow<String?> = _messageSummary.asStateFlow()

    private val _isSummarizingMessage = MutableStateFlow(false)
    val isSummarizingMessage: StateFlow<Boolean> = _isSummarizingMessage.asStateFlow()

    private val _isSummarizingChat = MutableStateFlow(false)
    val isSummarizingChat: StateFlow<Boolean> = _isSummarizingChat.asStateFlow()

    private var smartRepliesJob: Job? = null
    private var smartRepliesGeneration = 0L
    private val activeJobs = ConcurrentHashMap<Job, Unit>()
    /** Guard against duplicate concurrent chat-summarization requests from rapid taps. */
    private val isSummarizingChatGuard = AtomicBoolean(false)
    /** Guard against duplicate concurrent message-summarization requests from rapid taps. */
    private val isSummarizingMessageGuard = AtomicBoolean(false)

    fun cancelPendingSmartReplies() {
        smartRepliesGeneration++
        smartRepliesJob?.cancel()
        smartRepliesJob = null
        _smartReplies.value = emptyList()
    }

    fun generateSmartReplies(currentMessages: List<Message>) {
        smartRepliesJob?.cancel()
        val generation = ++smartRepliesGeneration
        val chatId = chatIdProvider()

        if (!messageSuggestionEnabledProvider() || currentMessages.isEmpty()) {
            _smartReplies.value = emptyList()
            return
        }

        // Snapshot only the newest context. Realtime bursts cancel stale generations.
        val recentMessages = currentMessages.takeLast(10).map { msg ->
            val senderName = if (msg.senderId == currentUserIdProvider()) "Me" else participantProfileProvider()?.displayName ?: "Them"
            "$senderName: ${msg.content}"
        }

        val job = viewModelScope.launch {
            delay(SMART_REPLY_DEBOUNCE_MS)
            val result = generateSmartRepliesUseCase(recentMessages, chatId)
            if (generation != smartRepliesGeneration || chatId != chatIdProvider()) return@launch
            result.onSuccess { replies ->
                _smartReplies.value = replies
            }.onFailure {
                _smartReplies.value = emptyList()
            }
        }
        // Bind to a local: cancelPendingSmartReplies() nulls the field, and a later generation
        // replaces it, so re-reading smartRepliesJob at completion time would NPE or remove the
        // wrong entry and leak the finished job out of activeJobs forever.
        smartRepliesJob = job
        activeJobs[job] = Unit
        job.invokeOnCompletion { activeJobs.remove(job) }
    }

    private companion object {
        const val SMART_REPLY_DEBOUNCE_MS = 350L
    }

    fun summarizeChat(currentMessages: List<Message>) {
<<<<<<< HEAD
        // Guard against duplicate concurrent chat-summarization requests from rapid taps.
        if (!isSummarizingChatGuard.compareAndSet(false, true)) return
        val job = viewModelScope.launch {
            try {
                if (currentMessages.isEmpty()) {
                    _chatSummary.value = "No messages to summarize."
                    return@launch
                }

=======
        if (currentMessages.isEmpty()) {
            _chatSummary.value = "No messages to summarize."
            return
        }
        // Guard against rapid-tap duplicate requests: ignore a second tap while a chat summary
        // is in flight. Mark in flight synchronously before launching to close TOCTOU races.
        if (_isSummarizingChat.value) return
        _isSummarizingChat.value = true
        val job = viewModelScope.launch {
            try {
>>>>>>> origin/06-12-2026
                onLoading(true)

                // Consider recent messages to avoid prompt limits
                val messagesToSummarize = currentMessages.takeLast(50).map { msg ->
                    val senderName = if (msg.senderId == currentUserIdProvider()) "Me" else participantProfileProvider()?.displayName ?: "Them"
                    "$senderName: ${msg.content}"
                }

                summarizeChatUseCase(messagesToSummarize, chatIdProvider())
                    .onSuccess { summary ->
                        _chatSummary.value = summary
<<<<<<< HEAD
                        onLoading(false)
                    }
                    .onFailure { e ->
                        onError("Failed to summarize chat: ${e.message}")
                        onLoading(false)
                    }
            } finally {
                onLoading(false)
                isSummarizingChatGuard.set(false)
=======
                    }
                    .onFailure { e ->
                        onError("Failed to summarize chat: ${e.message}")
                    }
            } finally {
                // Always clear the in-flight marker and loading state so the user can retry
                // after success, failure, or coroutine cancellation.
                _isSummarizingChat.value = false
                onLoading(false)
>>>>>>> origin/06-12-2026
            }
        }
        activeJobs[job] = Unit
        job.invokeOnCompletion { activeJobs.remove(job) }
    }

    fun clearSummary() {
        _chatSummary.value = null
    }

    fun summarizeMessage(content: String) {
<<<<<<< HEAD
        // Guard against duplicate concurrent message-summarization requests from rapid taps.
        if (!isSummarizingMessageGuard.compareAndSet(false, true)) return
        val job = viewModelScope.launch {
            try {
                _isSummarizingMessage.value = true
=======
        // Guard against rapid-tap duplicate requests: ignore a second summarize while one is in flight.
        if (_isSummarizingMessage.value) return
        // Mark in flight synchronously before launching to prevent a TOCTOU race where two
        // near-simultaneous taps both pass the guard before either sets the flag.
        _isSummarizingMessage.value = true

        val job = viewModelScope.launch {
            try {
>>>>>>> origin/06-12-2026
                summarizeMessageUseCase(content, chatIdProvider())
                    .onSuccess { _messageSummary.value = it }
                    .onFailure { _messageSummary.value = "Failed to summarize: ${it.message}" }
            } finally {
<<<<<<< HEAD
                _isSummarizingMessage.value = false
                isSummarizingMessageGuard.set(false)
=======
                // Always reset the in-flight flag so coroutine cancellation cannot
                // permanently lock out future summarizeMessage calls.
                _isSummarizingMessage.value = false
>>>>>>> origin/06-12-2026
            }
        }
        activeJobs[job] = Unit
        job.invokeOnCompletion { activeJobs.remove(job) }
    }

    fun clearMessageSummary() {
        _messageSummary.value = null
    }

    fun cleanup() {
        cancelPendingSmartReplies()
        activeJobs.keys.forEach { it.cancel() }
        activeJobs.clear()
    }
}
