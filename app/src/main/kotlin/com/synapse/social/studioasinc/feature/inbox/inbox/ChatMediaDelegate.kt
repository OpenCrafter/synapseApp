package com.synapse.social.studioasinc.feature.inbox.inbox

import com.synapse.social.studioasinc.core.util.UploadProgressManager
import com.synapse.social.studioasinc.feature.shared.components.picker.PickedFile
import com.synapse.social.studioasinc.shared.domain.model.chat.DeliveryStatus
import com.synapse.social.studioasinc.shared.domain.model.chat.Message
import com.synapse.social.studioasinc.shared.domain.model.chat.MessageType
import com.synapse.social.studioasinc.shared.domain.model.settings.MediaUploadQuality
import com.synapse.social.studioasinc.shared.domain.repository.FileUploader
import com.synapse.social.studioasinc.shared.domain.service.MediaCompressor
import com.synapse.social.studioasinc.shared.domain.usecase.chat.SendMessageUseCase
import com.synapse.social.studioasinc.shared.domain.usecase.chat.UploadMediaUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.synapse.social.studioasinc.shared.util.TimeProvider
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class ChatMediaDelegate(
    private val uploadMediaUseCase: UploadMediaUseCase,
    private val sendMessageUseCase: SendMessageUseCase,
    private val fileUploader: FileUploader,
    private val uploadProgressManager: UploadProgressManager,
    private val viewModelScope: CoroutineScope,
    private val currentUserIdProvider: () -> String?,
    private val chatIdProvider: () -> String?,
    private val onOptimisticMessageAdded: (Message, String) -> Unit,
    private val onOptimisticMessageUpdated: (String, String) -> Unit,
    private val onOptimisticMessageSuccess: (String, Message) -> Unit,
    private val onOptimisticMessageFailed: (String, String?) -> Unit,
    private val onError: (String?) -> Unit,
    private val mediaCompressor: MediaCompressor? = null,
    private val replyToMessageIdProvider: () -> String? = { null },
    private val onReplyConsumed: (String?) -> Unit = {}
) {

    private val activeUploadJobs = ConcurrentHashMap<Job, Unit>()

    /** True while any media upload/send job is in flight. Exposed as a StateFlow so UI can collect
     *  reactively and guard buttons/dialog dismissal while uploads are running. */
    private val _isMediaUploading = MutableStateFlow(false)
    val isMediaUploading: StateFlow<Boolean> = _isMediaUploading.asStateFlow()

    private fun jobStarted(job: Job) {
        activeUploadJobs[job] = Unit
        _isMediaUploading.value = true
    }

    private fun jobCompleted(job: Job) {
        activeUploadJobs.remove(job)
        _isMediaUploading.value = activeUploadJobs.isNotEmpty()
    }

    /** Guard against duplicate concurrent media-send requests from rapid taps. */
    private val isMediaSending = AtomicBoolean(false)

    /** File paths currently being uploaded, used to guard against duplicate concurrent
     *  upload requests from rapid taps. Scoped per file so different files can upload in parallel. */
    private val inFlightUploads = MutableStateFlow<Set<String>>(emptySet())

    /** File paths currently being uploaded, used to guard against duplicate concurrent
     *  upload requests from rapid taps. Scoped per file so different files can upload in parallel. */
    private val inFlightUploads = MutableStateFlow<Set<String>>(emptySet())

    suspend fun uploadAndSendVoiceMessageSuspend(
        audioFile: java.io.File,
        durationMs: Long = 0L,
        storageConfig: com.synapse.social.studioasinc.shared.domain.model.StorageConfig,
        voiceUploadService: com.synapse.social.studioasinc.feature.inbox.inbox.voice.VoiceUploadService,
        sendMessageUseCase: com.synapse.social.studioasinc.shared.domain.usecase.chat.SendMessageUseCase = this.sendMessageUseCase,
        currentUserIdProvider: () -> String? = this.currentUserIdProvider,
        chatIdProvider: () -> String? = this.chatIdProvider,
        onResult: ((Boolean, String?) -> Unit)? = null,
        replyToId: String? = replyToMessageIdProvider(),
        clearReplySelection: Boolean = true
    ) {
        val chatId = chatIdProvider()
        val currentUserId = currentUserIdProvider()

        if (chatId.isNullOrBlank() || currentUserId.isNullOrBlank()) {
            val err = "Missing chat or user ID"
            onError(err)
            onResult?.invoke(false, err)
            return
        }

        val encryptionResult = sendMessageUseCase.ensureE2EEReadyForChat(chatId)
        if (encryptionResult.isFailure) {
            val err = encryptionResult.exceptionOrNull()?.message ?: "End-to-end encryption is unavailable."
            onError(err)
            onResult?.invoke(false, err)
            return
        }

        val selectedReplyToId = replyToId
        val durationSeconds = (durationMs / 1000).toInt().coerceAtLeast(1)
        val tempId = UUID.randomUUID().toString()
        val audioAttachment = com.synapse.social.studioasinc.shared.domain.model.chat.MessageAttachment(
            url = audioFile.absolutePath,
            type = com.synapse.social.studioasinc.shared.domain.model.chat.AttachmentType.AUDIO,
            size = audioFile.length(),
            duration = durationSeconds,
            uploadProgress = 0.0f
        )
        val optimisticMessage = Message(
            id = tempId,
            chatId = chatId,
            senderId = currentUserId,
            content = "",
            mediaUrl = audioFile.absolutePath,
            messageType = MessageType.AUDIO,
            deliveryStatus = DeliveryStatus.SENDING,
            createdAt = TimeProvider.nowInstant().toString(),
            attachments = listOf(audioAttachment),
            replyToId = selectedReplyToId
        )
        onOptimisticMessageAdded(optimisticMessage, tempId)

        try {
            val uploadResult = voiceUploadService.upload(
                audioFile = audioFile,
                chatId = chatId,
                config = storageConfig
            )

            uploadResult.onSuccess { uploadedVoice ->
                sendMessageUseCase(
                    chatId = chatId,
                    content = "",
                    mediaUrl = uploadedVoice.mediaReference,
                    messageType = MessageType.AUDIO.name.lowercase(),
                    attachments = null,
                    replyToId = selectedReplyToId,
                    requireE2EE = true
                ).onSuccess { actualMessage ->
                    onOptimisticMessageSuccess(tempId, actualMessage)
                    audioFile.delete()
                    if (clearReplySelection) onReplyConsumed(selectedReplyToId)
                    onResult?.invoke(true, null)
                }.onFailure { e ->
                    val err = "Failed to send: ${e.message}"
                    onOptimisticMessageFailed(tempId, err)
                    onResult?.invoke(false, err)
                }
            }.onFailure { e ->
                val err = "Voice upload failed: ${e.message}"
                onOptimisticMessageFailed(tempId, err)
                onResult?.invoke(false, err)
            }
        } catch (e: CancellationException) {
            onOptimisticMessageFailed(tempId, "Cancelled")
            onResult?.invoke(false, "Cancelled")
            throw e
        } catch (e: Exception) {
            val err = "Upload error: ${e.message}"
            onOptimisticMessageFailed(tempId, err)
            onResult?.invoke(false, err)
        }
    }

    fun uploadAndSendVoiceMessage(
        audioFile: java.io.File,
        durationMs: Long = 0L,
        storageConfig: com.synapse.social.studioasinc.shared.domain.model.StorageConfig,
        voiceUploadService: com.synapse.social.studioasinc.feature.inbox.inbox.voice.VoiceUploadService,
        sendMessageUseCase: com.synapse.social.studioasinc.shared.domain.usecase.chat.SendMessageUseCase = this.sendMessageUseCase,
        currentUserIdProvider: () -> String? = this.currentUserIdProvider,
        chatIdProvider: () -> String? = this.chatIdProvider,
        viewModelScope: kotlinx.coroutines.CoroutineScope = this.viewModelScope,
        onResult: ((Boolean, String?) -> Unit)? = null
    ): Job {
        // Guard against duplicate concurrent voice-message send requests from rapid taps.
        if (!isMediaSending.compareAndSet(false, true)) return viewModelScope.launch {}
        val selectedReplyToId = replyToMessageIdProvider()
        val job = viewModelScope.launch {
            try {
                uploadAndSendVoiceMessageSuspend(
                    audioFile = audioFile,
                    durationMs = durationMs,
                    storageConfig = storageConfig,
                    voiceUploadService = voiceUploadService,
                    sendMessageUseCase = sendMessageUseCase,
                    currentUserIdProvider = currentUserIdProvider,
                    chatIdProvider = chatIdProvider,
                    replyToId = selectedReplyToId,
                    clearReplySelection = true,
                    onResult = onResult
                )
            } finally {
                isMediaSending.set(false)
            }
        }
        jobStarted(job)
        job.invokeOnCompletion { jobCompleted(job) }
        return job
    }

    fun sendMediaMessage(
        mediaUrl: String,
        fileName: String,
        contentType: String,
        messageType: String,
        caption: String? = null
    ) {
        // Guard against duplicate concurrent media-send requests from rapid taps.
        if (!isMediaSending.compareAndSet(false, true)) return
        val chatId = chatIdProvider() ?: run { isMediaSending.set(false); return }
        val replyToId = replyToMessageIdProvider()

        // Guard against rapid-tap duplicate media-send requests: ignore a second call for the same
        // media URL while its send is in flight. Other media remain sendable.
        // Atomic check-and-add (compareAndSet) to prevent duplicate concurrent
        // media sends without a TOCTOU race between the contains check and the write.
        while (true) {
            val current = inFlightUploads.value
            if (current.contains(mediaUrl)) return
            if (inFlightUploads.compareAndSet(current, current + mediaUrl)) break
        }
        val job = viewModelScope.launch {
<<<<<<< HEAD
            val tempId = UUID.randomUUID().toString()
            val type = when (messageType) {
                "image" -> MessageType.IMAGE
                "video" -> MessageType.VIDEO
                "audio" -> MessageType.AUDIO
                else -> MessageType.FILE
            }
            val newMessage = Message(
                id = tempId,
                chatId = chatId,
                senderId = currentUserIdProvider() ?: "",
                content = "Sending...",
                messageType = type,
                deliveryStatus = DeliveryStatus.SENDING,
                createdAt = TimeProvider.nowInstant().toString(),
                replyToId = replyToId
            )
            onOptimisticMessageAdded(newMessage, tempId)
            sendMessageUseCase(
                chatId = chatId,
                content = if (!caption.isNullOrBlank()) caption else fileName,
                mediaUrl = mediaUrl,
                messageType = messageType,
                replyToId = replyToId
            ).onSuccess { actualMessage ->
                onOptimisticMessageSuccess(tempId, actualMessage)
                onReplyConsumed(replyToId)
            }.onFailure { e ->
                onOptimisticMessageFailed(tempId, "Failed to send: ${e.message}")
=======
            try {
                val tempId = UUID.randomUUID().toString()
                val type = when (messageType) {
                    "image" -> MessageType.IMAGE
                    "video" -> MessageType.VIDEO
                    "audio" -> MessageType.AUDIO
                    else -> MessageType.FILE
                }
                val newMessage = Message(
                    id = tempId,
                    chatId = chatId,
                    senderId = currentUserIdProvider() ?: "",
                    content = "Sending...",
                    messageType = type,
                    deliveryStatus = DeliveryStatus.SENDING,
                    createdAt = Instant.now().toString(),
                    replyToId = replyToId
                )
                onOptimisticMessageAdded(newMessage, tempId)
                sendMessageUseCase(
                    chatId = chatId,
                    content = if (!caption.isNullOrBlank()) caption else fileName,
                    mediaUrl = mediaUrl,
                    messageType = messageType,
                    replyToId = replyToId
                ).onSuccess { actualMessage ->
                    onOptimisticMessageSuccess(tempId, actualMessage)
                    onReplyConsumed(replyToId)
                }.onFailure { e ->
                    onOptimisticMessageFailed(tempId, "Failed to send: ${e.message}")
                }
            } finally {
                isMediaSending.set(false)
>>>>>>> origin/06-12-2026
            }
        }
        jobStarted(job)
        job.invokeOnCompletion { jobCompleted(job) }
    }

    fun uploadAndSendMedia(
        filePath: String,
        fileName: String,
        contentType: String,
        messageType: String,
        caption: String? = null,
        quality: MediaUploadQuality = MediaUploadQuality.STANDARD
    ) {
        // Guard against duplicate concurrent media-upload/send requests from rapid taps.
        if (!isMediaSending.compareAndSet(false, true)) return
        val chatId = chatIdProvider() ?: run { isMediaSending.set(false); return }
        val replyToId = replyToMessageIdProvider()

        // Guard against rapid-tap duplicate upload requests: ignore a second call for the same
        // file while its upload is in flight. Other files remain uploadable.
        // Atomic check-and-add (compareAndSet) to prevent duplicate concurrent
        // uploads without a TOCTOU race between the contains check and the write.
        while (true) {
            val current = inFlightUploads.value
            if (current.contains(filePath)) return
            if (inFlightUploads.compareAndSet(current, current + filePath)) break
        }

        val job = viewModelScope.launch {
            try {
                var uploadPath = filePath
                if (messageType == "image" && mediaCompressor != null) {
                    mediaCompressor.compress(filePath, quality).onSuccess { compressedPath ->
                        uploadPath = compressedPath
                    }
                }

                val fileSize = fileUploader.getFileSize(uploadPath)
                val maxVideoSize = 50 * 1024 * 1024L // 50MB
                val maxImageSize = 10 * 1024 * 1024L // 10MB

<<<<<<< HEAD
            if (messageType == "video" && fileSize > maxVideoSize) {
                onError("Video file size exceeds 50MB limit")
                return@launch
            }
            if (messageType == "image" && fileSize > maxImageSize) {
                onError("Image file size exceeds 10MB limit")
                return@launch
            }

            val tempId = UUID.randomUUID().toString()

            val type = when(messageType) {
                "image" -> MessageType.IMAGE
                "video" -> MessageType.VIDEO
                "audio" -> MessageType.AUDIO
                else -> MessageType.FILE
            }
            val newMessage = Message(
                id = tempId,
                chatId = chatId,
                senderId = currentUserIdProvider() ?: "",
                content = "Uploading...",
                mediaUrl = filePath,
                messageType = type,
                deliveryStatus = DeliveryStatus.SENDING,
                createdAt = TimeProvider.nowInstant().toString(),
                replyToId = replyToId
            )
            onOptimisticMessageAdded(newMessage, tempId)

            uploadMediaUseCase(
                chatId = chatId,
                filePath = uploadPath,
                fileName = fileName,
                contentType = contentType,
                onProgress = { progress ->
                    uploadProgressManager.updateProgress(chatId, fileName, progress)
                    onOptimisticMessageUpdated(tempId, "Uploading... $progress%")
=======
                if (messageType == "video" && fileSize > maxVideoSize) {
                    onError("Video file size exceeds 50MB limit")
                    return@launch
>>>>>>> origin/06-12-2026
                }
                if (messageType == "image" && fileSize > maxImageSize) {
                    onError("Image file size exceeds 10MB limit")
                    return@launch
                }

                val tempId = UUID.randomUUID().toString()

                val type = when(messageType) {
                    "image" -> MessageType.IMAGE
                    "video" -> MessageType.VIDEO
                    "audio" -> MessageType.AUDIO
                    else -> MessageType.FILE
                }
                val newMessage = Message(
                    id = tempId,
                    chatId = chatId,
                    senderId = currentUserIdProvider() ?: "",
                    content = "Uploading...",
                    mediaUrl = filePath,
                    messageType = type,
                    deliveryStatus = DeliveryStatus.SENDING,
                    createdAt = Instant.now().toString(),
                    replyToId = replyToId
                )
                onOptimisticMessageAdded(newMessage, tempId)

                uploadMediaUseCase(
                    chatId = chatId,
                    filePath = uploadPath,
                    fileName = fileName,
                    contentType = contentType,
                    onProgress = { progress ->
                        uploadProgressManager.updateProgress(chatId, fileName, progress)
                        onOptimisticMessageUpdated(tempId, "Uploading... $progress%")
                    }
                ).onSuccess { mediaUrl ->
                    val finalContent = if (!caption.isNullOrBlank()) caption else fileName
                    sendMessageUseCase(
                        chatId = chatId,
                        content = finalContent,
                        mediaUrl = mediaUrl,
                        messageType = messageType,
                        replyToId = replyToId
                    ).onSuccess { actualMessage ->
                        onOptimisticMessageSuccess(tempId, actualMessage)
                        onReplyConsumed(replyToId)
                        uploadProgressManager.dismissProgress(chatId, fileName)
                    }.onFailure { e ->
                        uploadProgressManager.finishProgress(chatId, fileName, false, "Upload Failed")
                        onOptimisticMessageFailed(tempId, "Failed to send: ${e.message}")
                    }
                }.onFailure { e ->
                    uploadProgressManager.finishProgress(chatId, fileName, false, "Upload Failed")
                    onOptimisticMessageFailed(tempId, "Upload failed: ${e.message}")
                }
            } finally {
                isMediaSending.set(false)
            }
        }
        jobStarted(job)
        job.invokeOnCompletion { jobCompleted(job) }
    }

    fun uploadAndSendMultipleMedia(
        files: List<Pair<String, PickedFile>>,
        caption: String? = null,
        quality: MediaUploadQuality = MediaUploadQuality.STANDARD
    ) {
        if (files.isEmpty()) return
        // Guard against duplicate concurrent multi-media send requests from rapid taps.
        if (!isMediaSending.compareAndSet(false, true)) return
        if (files.size == 1) {
            val (filePath, pickedFile) = files.first()
            val type = when {
                pickedFile.mimeType.startsWith("image/") -> "image"
                pickedFile.mimeType.startsWith("video/") -> "video"
                pickedFile.mimeType.startsWith("audio/") -> "audio"
                else -> "file"
            }
            // Release the guard so uploadAndSendMedia() can acquire it and manage the flag
            // for the duration of the upload (including its finally-block reset).
            isMediaSending.set(false)
            uploadAndSendMedia(
                filePath = filePath,
                fileName = pickedFile.fileName,
                contentType = pickedFile.mimeType,
                messageType = type,
                caption = caption,
                quality = quality
            )
            return
        }

        val chatId = chatIdProvider() ?: run { isMediaSending.set(false); return }
        val replyToId = replyToMessageIdProvider()

        // Guard against rapid-tap duplicate multi-media upload requests: ignore a second call
        // while any of the same files are already being uploaded.
        val fileUris = files.map { (_, pickedFile) -> pickedFile.uri.toString() }.toSet()
        // Atomic check-and-add (compareAndSet) to prevent duplicate concurrent
        // multi-media uploads without a TOCTOU race between the contains check and the write.
        while (true) {
            val current = inFlightUploads.value
            if (current.intersect(fileUris).isNotEmpty()) return
            if (inFlightUploads.compareAndSet(current, current + fileUris)) break
        }
        val job = viewModelScope.launch {
            try {
                val batchMediaGroupId = UUID.randomUUID().toString()
                val tempId = UUID.randomUUID().toString()

<<<<<<< HEAD
            var currentAttachments = files.map { (_, pickedFile) ->
                val type = if (pickedFile.mimeType.startsWith("video/")) com.synapse.social.studioasinc.shared.domain.model.chat.AttachmentType.VIDEO else com.synapse.social.studioasinc.shared.domain.model.chat.AttachmentType.IMAGE
                com.synapse.social.studioasinc.shared.domain.model.chat.MessageAttachment(
                    url = pickedFile.uri.toString(),
                    type = type,
                    size = pickedFile.size,
                    mediaGroupId = batchMediaGroupId,
                    uploadProgress = 0.0f
                )
            }

            var optimisticMessage = Message(
                id = tempId,
                chatId = chatId,
                senderId = currentUserIdProvider() ?: "",
                content = if (!caption.isNullOrBlank()) caption else "",
                messageType = MessageType.MEDIA_GROUP,
                deliveryStatus = DeliveryStatus.SENDING,
                createdAt = TimeProvider.nowInstant().toString(),
                attachments = currentAttachments,
                mediaGroupId = batchMediaGroupId,
                replyToId = replyToId
            )
            onOptimisticMessageAdded(optimisticMessage, tempId)

            val uploadedAttachments = mutableListOf<com.synapse.social.studioasinc.shared.domain.model.chat.MessageAttachment>()
            var hasError = false
            var errorMessageStr: String? = null

            for (index in files.indices) {
                val (filePath, pickedFile) = files[index]
                val isImage = pickedFile.mimeType.startsWith("image/")
                val isVideo = pickedFile.mimeType.startsWith("video/")

                var uploadPath = filePath
                if (isImage && mediaCompressor != null) {
                    mediaCompressor.compress(filePath, quality).onSuccess { compressedPath ->
                        uploadPath = compressedPath
                    }
=======
                var currentAttachments = files.map { (_, pickedFile) ->
                    val type = if (pickedFile.mimeType.startsWith("video/")) com.synapse.social.studioasinc.shared.domain.model.chat.AttachmentType.VIDEO else com.synapse.social.studioasinc.shared.domain.model.chat.AttachmentType.IMAGE
                    com.synapse.social.studioasinc.shared.domain.model.chat.MessageAttachment(
                        url = pickedFile.uri.toString(),
                        type = type,
                        size = pickedFile.size,
                        mediaGroupId = batchMediaGroupId,
                        uploadProgress = 0.0f
                    )
>>>>>>> origin/06-12-2026
                }

                var optimisticMessage = Message(
                    id = tempId,
                    chatId = chatId,
                    senderId = currentUserIdProvider() ?: "",
                    content = if (!caption.isNullOrBlank()) caption else "",
                    messageType = MessageType.MEDIA_GROUP,
                    deliveryStatus = DeliveryStatus.SENDING,
                    createdAt = Instant.now().toString(),
                    attachments = currentAttachments,
                    mediaGroupId = batchMediaGroupId,
                    replyToId = replyToId
                )
                onOptimisticMessageAdded(optimisticMessage, tempId)

                val uploadedAttachments = mutableListOf<com.synapse.social.studioasinc.shared.domain.model.chat.MessageAttachment>()
                var hasError = false
                var errorMessageStr: String? = null

                for (index in files.indices) {
                    val (filePath, pickedFile) = files[index]
                    val isImage = pickedFile.mimeType.startsWith("image/")
                    val isVideo = pickedFile.mimeType.startsWith("video/")

                    var uploadPath = filePath
                    if (isImage && mediaCompressor != null) {
                        mediaCompressor.compress(filePath, quality).onSuccess { compressedPath ->
                            uploadPath = compressedPath
                        }
                    }

                    val fileSize = fileUploader.getFileSize(uploadPath)
                    val maxVideoSize = 50 * 1024 * 1024L
                    val maxImageSize = 10 * 1024 * 1024L

                    if (isVideo && fileSize > maxVideoSize) {
                        hasError = true
                        errorMessageStr = "Video file size exceeds 50MB limit"
                        currentAttachments = currentAttachments.mapIndexed { idx, att ->
                            if (idx == index) att.copy(isUploadFailed = true) else att
                        }
                        onOptimisticMessageAdded(optimisticMessage.copy(attachments = currentAttachments), tempId)
                        break
                    }
                    if (isImage && fileSize > maxImageSize) {
                        hasError = true
                        errorMessageStr = "Image file size exceeds 10MB limit"
                        currentAttachments = currentAttachments.mapIndexed { idx, att ->
                            if (idx == index) att.copy(isUploadFailed = true) else att
                        }
                        onOptimisticMessageAdded(optimisticMessage.copy(attachments = currentAttachments), tempId)
                        break
                    }

                    val uploadResult = uploadMediaUseCase(
                        chatId = chatId,
                        filePath = uploadPath,
                        fileName = pickedFile.fileName,
                        contentType = pickedFile.mimeType,
                        onProgress = { progress ->
                            val floatProgress = (progress / 100f).coerceIn(0f, 1f)
                            currentAttachments = currentAttachments.mapIndexed { idx, att ->
                                if (idx == index) att.copy(uploadProgress = floatProgress) else att
                            }
                            onOptimisticMessageAdded(optimisticMessage.copy(attachments = currentAttachments), tempId)
                        }
                    )

                    if (uploadResult.isSuccess) {
                        val mediaUrl = uploadResult.getOrThrow()
                        val attachmentType = if (isVideo) com.synapse.social.studioasinc.shared.domain.model.chat.AttachmentType.VIDEO else com.synapse.social.studioasinc.shared.domain.model.chat.AttachmentType.IMAGE
                        currentAttachments = currentAttachments.mapIndexed { idx, att ->
                            if (idx == index) att.copy(url = mediaUrl, uploadProgress = 1.0f) else att
                        }
                        uploadedAttachments.add(
                            com.synapse.social.studioasinc.shared.domain.model.chat.MessageAttachment(
                                url = mediaUrl,
                                type = attachmentType,
                                size = fileSize,
                                mediaGroupId = batchMediaGroupId,
                                uploadProgress = 1.0f
                            )
                        )
                        onOptimisticMessageAdded(optimisticMessage.copy(attachments = currentAttachments), tempId)
                    } else {
                        val err = uploadResult.exceptionOrNull()
                        hasError = true
                        errorMessageStr = "Upload failed: ${err?.message}"
                        currentAttachments = currentAttachments.mapIndexed { idx, att ->
                            if (idx == index) att.copy(isUploadFailed = true) else att
                        }
                        onOptimisticMessageAdded(optimisticMessage.copy(attachments = currentAttachments), tempId)
                        break
                    }
                }

                if (hasError) {
                    onError(errorMessageStr)
                    onOptimisticMessageFailed(tempId, errorMessageStr)
                    return@launch
                }

                val finalContent = if (!caption.isNullOrBlank()) caption else ""
                sendMessageUseCase(
                    chatId = chatId,
                    content = finalContent,
                    mediaUrl = uploadedAttachments.firstOrNull()?.url,
                    messageType = "media_group",
                    attachments = uploadedAttachments,
                    replyToId = replyToId
                ).onSuccess { actualMessage ->
                    onOptimisticMessageSuccess(tempId, actualMessage)
                    onReplyConsumed(replyToId)
                }.onFailure { e ->
                    onOptimisticMessageFailed(tempId, "Failed to send: ${e.message}")
                }
            } finally {
                isMediaSending.set(false)
            }
        }
        jobStarted(job)
        job.invokeOnCompletion { jobCompleted(job) }
    }

    fun cleanup() {
        activeUploadJobs.keys.forEach { it.cancel() }
        activeUploadJobs.clear()
        _isMediaUploading.value = false
    }
}
