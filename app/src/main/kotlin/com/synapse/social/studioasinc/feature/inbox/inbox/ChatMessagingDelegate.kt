package com.synapse.social.studioasinc.feature.inbox.inbox

import com.synapse.social.studioasinc.feature.inbox.inbox.models.ChatListItem
import com.synapse.social.studioasinc.feature.inbox.inbox.models.MessageEntranceRequest
import com.synapse.social.studioasinc.shared.domain.model.chat.ContentStatus
import com.synapse.social.studioasinc.shared.domain.model.chat.DeliveryStatus
import com.synapse.social.studioasinc.shared.domain.model.chat.Message
import com.synapse.social.studioasinc.shared.domain.model.chat.MessageType
import com.synapse.social.studioasinc.shared.domain.util.EncryptedPayloadDetector
import com.synapse.social.studioasinc.shared.domain.usecase.chat.BulkDeleteMessagesForMeUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.chat.BulkDeleteMessagesUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.chat.DeleteMessageForMeUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.chat.DeleteMessageUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.chat.EditMessageUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.chat.PopulateMessageReactionsUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.chat.SendMessageUseCase
import com.synapse.social.studioasinc.shared.data.mapper.ChatMapper
import com.synapse.social.studioasinc.shared.data.mapper.ChatMapper.mergeMonotonic
import com.synapse.social.studioasinc.shared.util.TimeProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class ChatMessagingDelegate(
    private val sendMessageUseCase: SendMessageUseCase,
    private val editMessageUseCase: EditMessageUseCase,
    private val deleteMessageUseCase: DeleteMessageUseCase,
    private val deleteMessageForMeUseCase: DeleteMessageForMeUseCase,
    private val bulkDeleteMessagesUseCase: BulkDeleteMessagesUseCase,
    private val bulkDeleteMessagesForMeUseCase: BulkDeleteMessagesForMeUseCase,
    private val populateMessageReactionsUseCase: PopulateMessageReactionsUseCase,
    private val viewModelScope: CoroutineScope,
    private val currentUserIdProvider: () -> String?,
    private val isScreenVisibleProvider: () -> Boolean
) {

    val _messages = MutableStateFlow<List<Message>>(emptyList())
    val messages: StateFlow<List<Message>> = _messages.asStateFlow()

    private val unpublishedEntrances = ConcurrentHashMap<String, MessageEntranceRequest>()

    val chatItems: StateFlow<List<ChatListItem>> = _messages
        .scan(emptyList<ChatListItem>()) { previous, messages ->
            val previousMessages = previous.filterIsInstance<ChatListItem.MessageItem>()
                .associateBy { it.message.clientId }
            ChatItemsMapper.buildChatItems(messages, currentUserIdProvider() ?: "").map { item ->
                if (item is ChatListItem.MessageItem) {
                    item.copy(entrance = unpublishedEntrances.remove(item.message.clientId)
                        ?: previousMessages[item.message.clientId]?.entrance)
                } else {
                    item
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val pendingTempIds = MutableStateFlow<Set<String>>(emptySet())

    /** True while a bulk-delete-for-everyone operation is in flight; guards against rapid-tap duplicate requests. */
    private val _isBulkDeletingForEveryone = MutableStateFlow(false)

    /** True while a bulk-delete-for-me operation is in flight; guards against rapid-tap duplicate requests. */
    private val _isBulkDeletingForMe = MutableStateFlow(false)

    // Transfer the request to its timeline item before lazy composition can start.
    fun markLiveInsert(clientId: String) {
        if (isScreenVisibleProvider() && _messages.value.none { it.clientId == clientId }) {
            unpublishedEntrances.putIfAbsent(clientId, MessageEntranceRequest())
        }
    }

    fun clearPendingMessageEntrances() {
        unpublishedEntrances.values.forEach { it.consume() }
        unpublishedEntrances.clear()
        chatItems.value.filterIsInstance<ChatListItem.MessageItem>().forEach { it.entrance?.consume() }
    }

    private val sendMutexes = ConcurrentHashMap<String, Mutex>()

    // Chat IDs with a send operation currently in flight. Scoped per chat so that a rapid tap on
    // one chat's send button never blocks sends on a different chat. Set synchronously before the
    // coroutine launches to avoid a TOCTOU race; cleared on both success and failure.
    private val inFlightSendChatIds = MutableStateFlow<Set<String>>(emptySet())

    // True while a bulk-delete-for-me operation is in flight; guards against duplicate concurrent
    // requests from rapid taps. Set via compareAndSet before the coroutine launches to avoid a
    // TOCTOU race; cleared on both success and failure.
    private val isBulkDeletingForMe = java.util.concurrent.atomic.AtomicBoolean(false)

    // True while a bulk-delete-for-everyone operation is in flight; guards against duplicate
    // concurrent requests from rapid taps. Set via compareAndSet before the coroutine launches to
    // avoid a TOCTOU race; cleared on both success and failure.
    private val isBulkDeletingForEveryone = java.util.concurrent.atomic.AtomicBoolean(false)

    // Message IDs with a single-message delete-for-everyone operation currently in flight. Scoped
    // per message so that a rapid tap on one message's delete never blocks deletes on a different
    // message. Set synchronously before the coroutine launches to avoid a TOCTOU race; cleared on
    // both success and failure.
    private val inFlightDeleteIds = MutableStateFlow<Set<String>>(emptySet())

    // Message IDs with a single-message delete-for-me operation currently in flight. Scoped per
    // message so that a rapid tap on one message's delete-for-me never blocks deletes on a
    // different message. Set synchronously before the coroutine launches to avoid a TOCTOU race;
    // cleared on both success and failure.
    private val inFlightDeleteForMeIds = MutableStateFlow<Set<String>>(emptySet())

    private val paginationCursorLock = Any()
    private var _oldestLoadedPageMessage: Message? = null

    /** Oldest message returned by a regular history-page fetch, excluding quote-only lookups. */
    val oldestLoadedPageMessage: Message?
        get() = synchronized(paginationCursorLock) { _oldestLoadedPageMessage }

    /** Atomically records the earliest message returned by a normal history-page fetch. */
    fun recordFetchedPage(page: List<Message>) {
        val ordering = ChatMapper.MessageChronologicalComparator
        val candidate = page.minWithOrNull(ordering) ?: return
        synchronized(paginationCursorLock) {
            val current = _oldestLoadedPageMessage
            if (current == null || ordering.compare(candidate, current) < 0) {
                _oldestLoadedPageMessage = candidate
            }
        }
    }

    fun insertChronologically(current: List<Message>, message: Message): List<Message> =
        ChatMapper.insertChronologically(current, message)

    fun replaceChronologically(current: List<Message>, targetId: String, message: Message): List<Message> =
        ChatMapper.replaceChronologically(current, targetId, message)

    fun mergeChronologically(current: List<Message>, incoming: List<Message>): List<Message> =
        ChatMapper.mergeChronologically(current, incoming)

    /** Adds a fetched reply target to the timeline without moving the regular-page cursor. */
    fun addQuotedMessageToTimeline(message: Message) {
        _messages.update { current ->
            if (current.any { it.id == message.id }) current
            else insertChronologically(current, message)
        }
    }

    suspend fun setMessages(messages: List<Message>) {
        val populated = populateMessageReactionsUseCase(messages)
        _messages.update { current -> mergeChronologically(current, populated) }
        recordFetchedPage(messages)
    }

    fun clearMessages() {
        pendingTempIds.value = emptySet()
        clearPendingMessageEntrances()
        _messages.value = emptyList()
        synchronized(paginationCursorLock) { _oldestLoadedPageMessage = null }
    }

    fun cleanup() {
        clearMessages()
        sendMutexes.clear()
        // Reset in-flight bulk-delete flags so a delegate reused after cleanup is not
        // silently blocked by a flag left true when a cancelled coroutine never ran its finally.
        _isBulkDeletingForEveryone.value = false
        _isBulkDeletingForMe.value = false
    }

    fun markAllIncomingAsRead(currentUserId: String) {
        _messages.update { current ->
            var changed = false
            val updated = current.map { msg ->
                if (msg.senderId != currentUserId && currentUserId !in msg.readBy) {
                    changed = true
                    msg.copy(readBy = (msg.readBy + currentUserId).distinct())
                } else {
                    msg
                }
            }
            if (changed) updated else current
        }
    }

    fun splitIntoChunks(text: String, chunkSize: Int): List<String> {
        if (text.length <= chunkSize) return listOf(text)
        return text.chunked(chunkSize)
    }

    fun performSendMessage(
        chatId: String,
        text: String,
        expiresAt: String?,
        replyToId: String?,
        awaitReady: suspend () -> Unit = {},
        onError: (String?) -> Unit,
        replaceMessageId: String? = null
    ) {
        // Guard against rapid-tap duplicate retries on the same message. Only applies when this
        // is a retry (replaceMessageId is set); fresh sends are not affected. The check-and-set is
        // performed synchronously before the coroutine launches so a near-simultaneous second tap
        // cannot pass the guard before the marker is recorded (TOCTOU-safe). Other messages remain
        // retryable. The marker is cleared in the finally block inside the coroutine.
        // Guard against rapid-tap duplicate sends on the same chat: ignore a second send while a
        // send for this chatId is already in flight. Other chats remain sendable. Set synchronously
        // before the coroutine launches to avoid a TOCTOU race; cleared in the finally block.
        if (inFlightSendChatIds.value.contains(chatId)) return
        inFlightSendChatIds.value = inFlightSendChatIds.value + chatId

        val isRetry = replaceMessageId != null
        if (isRetry) {
            val id = replaceMessageId!!
            if (inFlightRetryIds.value.contains(id)) return
            inFlightRetryIds.value = inFlightRetryIds.value + id
        }
        viewModelScope.launch {
            try {
                val tempId = UUID.randomUUID().toString()
            pendingTempIds.update { it + tempId }

            val latestTimestamp = _messages.value.lastOrNull()?.createdAt
            val now = TimeProvider.nowInstant()
            val nowInstant = if (latestTimestamp != null) {
                try {
                    val parsedLatest = kotlin.time.Instant.parse(latestTimestamp)
                    if (now <= parsedLatest) {
                        kotlin.time.Instant.fromEpochMilliseconds(parsedLatest.toEpochMilliseconds() + 1)
                    } else {
                        now
                    }
                } catch (_: Exception) { now }
            } else {
                now
            }
            val nowStr = nowInstant.toString()

            val newMessage = Message(
                id = tempId,
                chatId = chatId,
                senderId = currentUserIdProvider() ?: "",
                content = text,
                messageType = MessageType.TEXT,
                deliveryStatus = DeliveryStatus.SENDING,
                contentStatus = ContentStatus.ACTIVE,
                createdAt = nowStr,
                sentAt = nowStr,
                expiresAt = expiresAt,
                replyToId = replyToId,
                clientId = tempId
            )
            markLiveInsert(tempId)
            _messages.update { current ->
                val base = if (replaceMessageId != null) current.filterNot { it.id == replaceMessageId } else current
                // Clean up the replaced message's entrance so a retried failed message is swapped in
                // place atomically instead of being removed and re-added in separate state commits.
                val replaced = current.firstOrNull { it.id == replaceMessageId }
                replaced?.clientId?.let { clientId ->
                    unpublishedEntrances.remove(clientId)?.consume()
                    chatItems.value.filterIsInstance<ChatListItem.MessageItem>()
                        .filter { it.message.clientId == clientId }
                        .forEach { it.entrance?.consume() }
                }
                insertChronologically(base, newMessage)
            }

            val sendMutex = sendMutexes.computeIfAbsent(chatId) { Mutex() }
            val sendResult: Result<Message> = try {
                kotlinx.coroutines.withTimeout(30_000L) {
                    sendMutex.withLock {
                        awaitReady()
                        sendMessageUseCase(
                            chatId = chatId,
                            content = text,
                            messageType = "text",
                            expiresAt = expiresAt,
                            replyToId = replyToId
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }

            sendResult.onSuccess { actualMessage ->
                completeOptimisticSend(tempId, actualMessage)
            }.onFailure { e ->
                pendingTempIds.update { it - tempId }
                onError(e.message)
                _messages.update { current ->
                    current.updateById(tempId) { tempMsg ->
                        tempMsg.copy(
                            deliveryStatus = DeliveryStatus.FAILED,
                            failureReason = e.message
                        )
                    }
                }
            }
        } finally {
            // Always clear the send in-flight marker so the user can send again on this chat after
            // the current request settles, even if the coroutine is cancelled or an exception is thrown.
            if (inFlightSendChatIds.value.contains(chatId)) {
                inFlightSendChatIds.value = inFlightSendChatIds.value - chatId
            }
            // Always clear the retry in-flight marker so the user can retry after the first attempt
            // settles, even if the coroutine is cancelled or an exception is thrown.
            if (isRetry) {
                val id = replaceMessageId!!
                if (inFlightRetryIds.value.contains(id)) {
                    inFlightRetryIds.value = inFlightRetryIds.value - id
                }
            }
        }
    }
}

    fun completeOptimisticSend(tempId: String, actualMessage: Message) {
        pendingTempIds.update { it - tempId }
        val confirmedMessage = if (actualMessage.deliveryStatus == DeliveryStatus.SENDING) {
            actualMessage.copy(deliveryStatus = DeliveryStatus.SENT)
        } else {
            actualMessage
        }

        _messages.update { current ->
            val optimisticMessage = current.firstOrNull { it.id == tempId }
            val existingServerMessage = current.firstOrNull { it.id == confirmedMessage.id }
            val sourceMessage = optimisticMessage ?: existingServerMessage ?: return@update current
            val stableClientId = sourceMessage.clientId
            val merged = sourceMessage.mergeMonotonic(confirmedMessage.copy(clientId = stableClientId))
            val base = if (optimisticMessage != null && existingServerMessage != null && optimisticMessage.id != existingServerMessage.id) {
                current.filterNot { it.id == tempId }
            } else {
                current
            }
            val targetId = existingServerMessage?.id ?: optimisticMessage?.id ?: confirmedMessage.id
            replaceChronologically(base, targetId, merged)
        }
    }

    fun retrySendMessage(
        message: Message,
        onError: (String?) -> Unit
    ) {
        // Only text payloads are re-sent verbatim; media needs a fresh upload from the composer.
        if (message.deliveryStatus != DeliveryStatus.FAILED || message.messageType != MessageType.TEXT) return
        // Replace the failed bubble with the new optimistic "sending" bubble in a single atomic
        // state commit so the message never vanishes from the conversation while the retry runs.
        performSendMessage(
            chatId = message.chatId,
            text = message.content,
            expiresAt = message.expiresAt,
            replyToId = message.replyToId,
            onError = onError,
            replaceMessageId = message.id
        )
    }

    // Message IDs with a message edit save currently in flight. Scoped per message so that a rapid
    // tap on one message's edit never blocks edit saves on a different message.
    private val inFlightEditIds = MutableStateFlow<Set<String>>(emptySet())

<<<<<<< HEAD
    // Message IDs with a message retry send currently in flight. Scoped per message so that a rapid
    // tap on one message's retry never blocks retries on a different message.
    private val inFlightRetryIds = MutableStateFlow<Set<String>>(emptySet())
=======
    // Message IDs with a delete-for-me request currently in flight. Scoped per message so that a
    // rapid tap on one message's delete never blocks deletes on a different message.
    private val inFlightDeleteForMeIds = MutableStateFlow<Set<String>>(emptySet())

    // Message IDs with a delete-for-everyone request currently in flight. Scoped per message so that
    // a rapid tap on one message's delete never blocks deletes on a different message.
    private val inFlightDeleteIds = MutableStateFlow<Set<String>>(emptySet())
>>>>>>> origin/06-12-2026

    fun saveEdit(
        message: Message,
        newContent: String,
        onError: (String?) -> Unit,
        onSuccess: () -> Unit
    ) {
        val messageId = message.id.takeIf { it.isNotBlank() } ?: return

        // Guard against rapid-tap duplicate requests: ignore a second save on the same message while its
        // edit is in flight. Other messages remain editable.
        if (inFlightEditIds.value.contains(messageId)) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot pass
        // the guard before the coroutine sets the marker (TOCTOU).
        inFlightEditIds.value = inFlightEditIds.value + messageId
        viewModelScope.launch {
            try {
                val nowStr = TimeProvider.nowInstant().toString()
                _messages.update { current ->
                    current.updateById(messageId) {
                        it.copy(
                            content = newContent,
                            isEdited = true,
                            contentStatus = ContentStatus.EDITED,
                            editedAt = nowStr
                        )
                    }
                }

                editMessageUseCase(messageId, newContent).onSuccess {
                    onSuccess()
                }.onFailure { e ->
                    onError(e.message)
                    _messages.update { current ->
                        current.replaceById(messageId, message)
                    }
                }
            } finally {
                // Always clear the in-flight marker so the user can retry after success or failure.
                inFlightEditIds.value = inFlightEditIds.value - messageId
            }
        }
    }

    fun editMessage(messageId: String, newContent: String) {
        // Guard against rapid-tap duplicate edit requests: ignore a second edit on the same
        // message while its edit is in flight. Other messages remain editable.
        if (inFlightEditIds.value.contains(messageId)) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot
        // pass the guard before the coroutine sets the marker (TOCTOU).
        inFlightEditIds.value = inFlightEditIds.value + messageId
        viewModelScope.launch {
            try {
                editMessageUseCase(messageId, newContent)
            } finally {
                // Always clear the in-flight marker so the user can retry after success or failure.
                inFlightEditIds.value = inFlightEditIds.value - messageId
            }
        }
    }

    fun deleteMessage(
        messageId: String,
        onError: (String?) -> Unit = {},
        onSuccess: () -> Unit = {}
    ) {
<<<<<<< HEAD
        // Guard against rapid-tap duplicate delete requests: ignore a second delete on the same
        // message while its deletion is in flight. Other messages remain deletable.
        if (inFlightDeleteIds.value.contains(messageId)) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot
        // pass the guard before the coroutine sets the marker (TOCTOU).
=======
        // Guard against rapid-tap duplicate delete requests on the same message.
        // Other messages remain deletable while one message's deletion is in flight.
        if (inFlightDeleteIds.value.contains(messageId)) return
        // Mark in flight synchronously before launching to prevent a TOCTOU race where two
        // rapid taps both pass the guard before either sets the marker.
>>>>>>> origin/06-12-2026
        inFlightDeleteIds.value = inFlightDeleteIds.value + messageId
        viewModelScope.launch {
            try {
                val original = _messages.value.firstOrNull { it.id == messageId } ?: return@launch
                if (original.senderId != currentUserIdProvider()) return@launch
                val nowStr = TimeProvider.nowInstant().toString()
                _messages.update { current ->
                    current.updateById(messageId) {
                        it.copy(
                            isDeleted = true,
                            contentStatus = ContentStatus.DELETED,
                            deletedAt = nowStr
                        )
                    }
                }
                deleteMessageUseCase(messageId)
                    .onSuccess {
                        _messages.update { current ->
                            current.updateById(messageId) { it.redactedForDeletion() }
                        }
                        onSuccess()
                    }
                    .onFailure { e ->
                        _messages.update { current -> current.replaceById(messageId, original) }
                        onError(e.message ?: "Failed to delete message")
                    }
            } finally {
                // Always clear the in-flight marker so the user can retry after success or failure.
                inFlightDeleteIds.value = inFlightDeleteIds.value - messageId
            }
        }
    }

    private fun Message.redactedForDeletion(): Message = copy(
        content = "",
        mediaUrl = null,
        attachments = emptyList(),
        metadataContainer = null
    )

    private fun removeMessages(messageIds: Set<String>) {
        _messages.update { current ->
            val removedClientIds = current.filter { it.id in messageIds }.map { it.clientId }.toSet()
            removedClientIds.forEach { unpublishedEntrances.remove(it)?.consume() }
            chatItems.value.filterIsInstance<ChatListItem.MessageItem>()
                .filter { it.message.clientId in removedClientIds }
                .forEach { it.entrance?.consume() }
            current.filterNot { it.id in messageIds }
        }
    }

    fun deleteMessageForMe(
        messageId: String,
        onError: (String?) -> Unit = {},
        onSuccess: () -> Unit = {}
    ) {
<<<<<<< HEAD
        // Guard against rapid-tap duplicate delete-for-me requests: ignore a second delete on the
        // same message while its deletion is in flight. Other messages remain deletable.
        if (inFlightDeleteForMeIds.value.contains(messageId)) return
        // Mark in flight synchronously before launching so a near-simultaneous second tap cannot
        // pass the guard before the coroutine sets the marker (TOCTOU).
=======
        // Guard against rapid-tap duplicate delete-for-me requests on the same message.
        // Other messages remain deletable while one message's delete is in flight.
        if (inFlightDeleteForMeIds.value.contains(messageId)) return
        // Mark in flight synchronously before launching to prevent a TOCTOU race where two
        // rapid taps both pass the guard before either sets the marker.
>>>>>>> origin/06-12-2026
        inFlightDeleteForMeIds.value = inFlightDeleteForMeIds.value + messageId
        viewModelScope.launch {
            try {
                deleteMessageForMeUseCase(messageId)
                    .onSuccess {
                        removeMessages(setOf(messageId))
                        onSuccess()
                    }
                    .onFailure { e ->
                        onError(e.message ?: "Failed to delete message")
                    }
            } finally {
<<<<<<< HEAD
                // Always clear the in-flight marker so the user can retry after success or failure.
=======
>>>>>>> origin/06-12-2026
                inFlightDeleteForMeIds.value = inFlightDeleteForMeIds.value - messageId
            }
        }
    }

    fun deleteSelectedMessagesForMe(
        selectedIds: List<String>,
        onError: (String?) -> Unit,
        onSuccess: () -> Unit
    ) {
        if (selectedIds.isEmpty()) return
<<<<<<< HEAD
        // Guard against rapid-tap duplicate bulk-delete-for-me requests.
        if (!isBulkDeletingForMe.compareAndSet(false, true)) return

=======
        // Guard against rapid-tap duplicate requests: ignore a second bulk-delete-for-me while one is in flight.
        if (_isBulkDeletingForMe.value) return
        _isBulkDeletingForMe.value = true
>>>>>>> origin/06-12-2026
        viewModelScope.launch {
            try {
                bulkDeleteMessagesForMeUseCase(selectedIds)
                    .onSuccess {
                        removeMessages(selectedIds.toSet())
                        onSuccess()
                    }
                    .onFailure { e ->
                        onError(e.message ?: "Failed to delete messages")
                    }
            } finally {
<<<<<<< HEAD
                isBulkDeletingForMe.set(false)
=======
                // Always clear the in-flight flag so the user can retry after success or failure.
                _isBulkDeletingForMe.value = false
>>>>>>> origin/06-12-2026
            }
        }
    }

    fun deleteSelectedMessagesForEveryone(
        selectedIds: List<String>,
        onError: (String?) -> Unit,
        onSuccess: () -> Unit
    ) {
        if (selectedIds.isEmpty()) return

        val currentUserId = currentUserIdProvider()
        val ownIds = selectedIds.filter { id ->
            _messages.value.any { it.id == id && it.senderId == currentUserId }
        }
        if (ownIds.size != selectedIds.size) {
            onError("You can only delete your own messages for everyone")
            return
        }
<<<<<<< HEAD
        // Guard against rapid-tap duplicate bulk-delete-for-everyone requests.
        if (!isBulkDeletingForEveryone.compareAndSet(false, true)) return

=======
        // Guard against rapid-tap duplicate requests: ignore a second bulk-delete-for-everyone while one is in flight.
        if (_isBulkDeletingForEveryone.value) return
        _isBulkDeletingForEveryone.value = true
>>>>>>> origin/06-12-2026
        viewModelScope.launch {
            try {
                bulkDeleteMessagesUseCase(ownIds)
                    .onSuccess {
                        val nowStr = TimeProvider.nowInstant().toString()
                        val ids = ownIds.toSet()
                        _messages.update { current ->
                            current.map { message ->
                                if (message.id in ids) {
                                    message.redactedForDeletion().copy(
                                        isDeleted = true,
                                        contentStatus = ContentStatus.DELETED,
                                        deletedAt = nowStr
                                    )
                                } else {
                                    message
                                }
                            }
                        }
                        onSuccess()
                    }
                    .onFailure { e ->
                        onError(e.message ?: "Failed to delete messages")
                    }
            } finally {
<<<<<<< HEAD
                isBulkDeletingForEveryone.set(false)
=======
                // Always clear the in-flight flag so the user can retry after success or failure.
                _isBulkDeletingForEveryone.value = false
>>>>>>> origin/06-12-2026
            }
        }
    }

    fun List<Message>.replaceById(id: String, newMessage: Message): List<Message> {
        val index = indexOfFirst { it.id == id }
        return if (index != -1) {
            toMutableList().apply { set(index, newMessage) }
        } else {
            this
        }
    }

    fun List<Message>.updateById(id: String, transform: (Message) -> Message): List<Message> {
        val index = indexOfFirst { it.id == id }
        return if (index != -1) {
            toMutableList().apply { set(index, transform(get(index))) }
        } else {
            this
        }
    }

    companion object {
        /** True when [message] must not be rendered or cached as plaintext. */
        fun isUndecryptable(message: Message): Boolean =
            EncryptedPayloadDetector.isUndecryptable(message.content, message.encryptionFailureReason)
    }
}
