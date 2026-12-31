package dev.vanutp.tgbridge.common.tg

import dev.vanutp.tgbridge.common.ConfigManager.config
import dev.vanutp.tgbridge.common.ILogger
import dev.vanutp.tgbridge.common.converters.TelegramFormattedText
import dev.vanutp.tgbridge.common.models.ProxyType
import dev.vanutp.tgbridge.common.resolveProxySocketAddresses
import dev.vanutp.tgbridge.common.withProxyConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.future.future
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.*
import java.net.*
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeoutException
import java.util.function.Consumer
import kotlin.time.Duration.Companion.milliseconds


@Serializable
data class TgUser(
    val id: Long,
    @SerialName("first_name")
    val firstName: String,
    @SerialName("last_name")
    val lastName: String? = null,
    val username: String? = null,
) {
    val fullName
        get() = (firstName + " " + (lastName ?: "")).trim()
}

@Serializable
enum class TgChatType {
    @SerialName("private")
    PRIVATE,

    @SerialName("group")
    GROUP,

    @SerialName("supergroup")
    SUPERGROUP,

    @SerialName("channel")
    CHANNEL,
}

@Serializable
data class TgChat(
    val id: Long,
    val type: TgChatType,
    val title: String = "",
    val username: String? = null,
)

@Serializable
class TgAny

@Serializable
data class TgPoll(
    val question: String,
)

@Serializable
data class TgVoice(
    @SerialName("file_id")
    val fileId: String,
    @SerialName("file_unique_id")
    val fileUniqueId: String,
    @SerialName("duration")
    val duration: Int,
    @SerialName("mime_type")
    val mimeType: String? = null,
    @SerialName("file_size")
    val fileSize: Int? = null,
)

@Serializable
data class TgMessageOrigin(
    @SerialName("sender_user")
    val senderUser: TgUser? = null,
    @SerialName("sender_user_name")
    val senderUserName: String? = null,
    @SerialName("sender_chat")
    val senderChat: TgChat? = null,
    val chat: TgChat? = null,
)

interface TgMessageMedia {
    val animation: TgAny?
    val photo: List<TgAny>?
    val audio: TgAny?
    val document: TgAny?
    val sticker: TgAny?
    val video: TgAny?
    val videoNote: TgAny?
    val voice: TgVoice?
    val poll: TgPoll?
}

@Serializable
data class TgExternalReplyInfo(
    val origin: TgMessageOrigin,
    val chat: TgChat? = null,
    override val animation: TgAny? = null,
    override val photo: List<TgAny>? = null,
    override val audio: TgAny? = null,
    override val document: TgAny? = null,
    override val sticker: TgAny? = null,
    override val video: TgAny? = null,
    @SerialName("video_note")
    override val videoNote: TgAny? = null,
    override val voice: TgVoice? = null,
    override val poll: TgPoll? = null,
) : TgMessageMedia {
    val senderName
        get() = origin.senderUser?.fullName
            ?: origin.senderUserName
            ?: origin.senderChat?.title
            ?: origin.chat?.title
            ?: ""
}

@Serializable
data class TgTextQuote(
    val text: String,
    val entities: List<TgEntity>? = emptyList(),
)

@Serializable
enum class TgEntityType {
    @SerialName("mention")
    MENTION,

    @SerialName("hashtag")
    HASHTAG,

    @SerialName("cashtag")
    CASHTAG,

    @SerialName("bot_command")
    BOT_COMMAND,

    @SerialName("url")
    URL,

    @SerialName("email")
    EMAIL,

    @SerialName("phone_number")
    PHONE_NUMBER,

    @SerialName("bold")
    BOLD,

    @SerialName("italic")
    ITALIC,

    @SerialName("underline")
    UNDERLINE,

    @SerialName("strikethrough")
    STRIKETHROUGH,

    @SerialName("spoiler")
    SPOILER,

    @SerialName("blockquote")
    BLOCKQUOTE,

    @SerialName("expandable_blockquote")
    EXPANDABLE_BLOCKQUOTE,

    @SerialName("code")
    CODE,

    @SerialName("pre")
    PRE,

    @SerialName("text_link")
    TEXT_LINK,

    @SerialName("text_mention")
    TEXT_MENTION,

    @SerialName("custom_emoji")
    CUSTOM_EMOJI,

    @SerialName("date_time")
    DATE_TIME,
}

@Serializable
data class TgEntity(
    val type: TgEntityType,
    val offset: Int,
    val length: Int,
    val url: String? = null,
)

@Serializable
data class TgVideoChatParticipantsInvited(
    val users: List<TgUser>,
)

@Serializable
data class TgMessage(
    val chat: TgChat,
    @SerialName("message_id")
    val messageId: Int,
    val from: TgUser? = null,
    @SerialName("sender_chat")
    val senderChat: TgChat? = null,
    @SerialName("forward_from")
    val forwardFrom: TgUser? = null,
    @SerialName("forward_from_chat")
    val forwardFromChat: TgChat? = null,
    @SerialName("reply_to_message")
    val replyToMessage: TgMessage? = null,
    @SerialName("external_reply")
    val externalReply: TgExternalReplyInfo? = null,
    val quote: TgTextQuote? = null,
    @SerialName("via_bot")
    val viaBot: TgUser? = null,
    @SerialName("message_thread_id")
    val messageThreadId: Int? = null,
    @SerialName("is_topic_message")
    val isTopicMessage: Boolean? = null,
    @SerialName("author_signature")
    val authorSignature: String? = null,
    val text: String? = null,
    @SerialName("entities")
    val textEntities: List<TgEntity>? = null,
    val caption: String? = null,
    @SerialName("caption_entities")
    val captionEntities: List<TgEntity>? = null,
    override val animation: TgAny? = null,
    override val photo: List<TgAny>? = null,
    override val audio: TgAny? = null,
    override val document: TgAny? = null,
    override val sticker: TgAny? = null,
    override val video: TgAny? = null,
    @SerialName("video_note")
    override val videoNote: TgAny? = null,
    override val voice: TgVoice? = null,
    override val poll: TgPoll? = null,
    @SerialName("pinned_message")
    val pinnedMessage: TgMessage? = null,

    @SerialName("new_chat_members")
    val newChatMembers: List<TgUser>? = null,
    @SerialName("left_chat_member")
    val leftChatMember: TgUser? = null,

    @SerialName("video_chat_scheduled")
    val videoChatScheduled: TgAny? = null,
    @SerialName("video_chat_started")
    val videoChatStarted: TgAny? = null,
    @SerialName("video_chat_ended")
    val videoChatEnded: TgAny? = null,
    @SerialName("video_chat_participants_invited")
    val videoChatParticipantsInvited: TgVideoChatParticipantsInvited? = null,

    ) : TgMessageMedia {
    @Transient
    private var _tgText: TelegramFormattedText? = null

    val senderName
        get() = authorSignature
            ?: senderChat?.title
            ?: from?.fullName
            ?: ""
    val effectiveText
        get() = text ?: caption
    val entities
        get() = textEntities ?: captionEntities ?: emptyList()

    val tgText
        get() = _tgText ?: effectiveText?.let {
            TelegramFormattedText(it, entities)
        }

    val hasMedia
        get() = listOf(animation, document, photo, audio, sticker, video, videoNote, voice, poll).any { it != null }

    fun withTgText(tgText: TelegramFormattedText) =
        copy().also { it._tgText = tgText }
}

@Serializable
data class TgFile(
    @SerialName("file_id")
    val fileId: String,
    @SerialName("file_unique_id")
    val fileUniqueId: String,
    @SerialName("file_size")
    val fileSize: Int? = null,
    @SerialName("file_path")
    val filePath: String? = null,
)

@Serializable
data class TgUpdate(
    @SerialName("update_id")
    val updateId: Int,
    val message: TgMessage? = null,
)

@Serializable
data class TgResponse<T>(
    val ok: Boolean,
    val result: T? = null,
    val description: String? = null,
)

@Serializable
data class TgSendMessageRequest(
    @SerialName("chat_id")
    val chatId: Long,
    @SerialName("text")
    val text: String,
    @SerialName("entities")
    val entities: List<TgEntity>? = null,
    @SerialName("reply_to_message_id")
    val replyToMessageId: Int? = null,
    @SerialName("parse_mode")
    val parseMode: String? = null,
    @SerialName("disable_web_page_preview")
    val disableWebPagePreview: Boolean,
    @SerialName("disable_notification")
    val disableNotification: Boolean = false,
)

@Serializable
data class TgEditMessageRequest(
    @SerialName("chat_id")
    val chatId: Long,
    @SerialName("message_id")
    val messageId: Int,
    @SerialName("text")
    val text: String,
    @SerialName("entities")
    val entities: List<TgEntity>? = null,
    @SerialName("parse_mode")
    val parseMode: String? = null,
    @SerialName("disable_web_page_preview")
    val disableWebPagePreview: Boolean,
)

@Serializable
data class TgDeleteMessageRequest(
    @SerialName("chat_id")
    val chatId: Long,
    @SerialName("message_id")
    val messageId: Int,
)

class TelegramException(val responseBody: String?) : Exception(
    "Telegram exception: ${responseBody ?: "no response body"}"
)

interface TgApi {
    @GET("getMe")
    suspend fun getMe(): TgResponse<TgUser>

    @POST("sendMessage")
    suspend fun sendMessage(@Body data: TgSendMessageRequest): TgResponse<TgMessage>

    @Multipart
    @POST("sendVoice")
    suspend fun sendVoice(
        @Part("chat_id") chatId: RequestBody,
        @Part voice: MultipartBody.Part,
        @Part("caption") caption: RequestBody?,
        @Part("caption_entities") captionEntities: RequestBody?,
        @Part("reply_to_message_id") replyToMessageId: RequestBody?,
        @Part("parse_mode") parseMode: RequestBody?,
    ): TgResponse<TgMessage>

    @Multipart
    @POST("sendDocument")
    suspend fun sendDocument(
        @Part("chat_id") chatId: RequestBody,
        @Part document: MultipartBody.Part,
        @Part("caption") caption: RequestBody?,
        @Part("caption_entities") captionEntities: RequestBody?,
        @Part("reply_to_message_id") replyToMessageId: RequestBody?,
        @Part("parse_mode") parseMode: RequestBody?,
    ): TgResponse<TgMessage>

    @POST("editMessageText")
    suspend fun editMessageText(@Body data: TgEditMessageRequest): TgResponse<TgMessage>

    @POST("deleteMessage")
    suspend fun deleteMessage(@Body data: TgDeleteMessageRequest): TgResponse<Boolean>

    @GET("getUpdates")
    suspend fun getUpdates(
        @Query("offset") offset: Int,
        @Query("timeout") timeout: Int,
        @Query("allowed_updates") allowedUpdates: List<String> = listOf("message"),
    ): TgResponse<List<TgUpdate>>

    @POST("deleteWebhook")
    suspend fun deleteWebhook(): TgResponse<Boolean>

    @GET("getFile")
    suspend fun getFile(@Query("file_id") fileId: String): TgResponse<TgFile>

    @Streaming
    @GET
    suspend fun downloadFile(@Url filePath: String): Response<ResponseBody>
}

const val POLL_TIMEOUT_SECONDS = 60

private val RETRY_EXCEPTIONS = setOf(
    UnknownHostException::class,
    ConnectException::class,
    SocketTimeoutException::class,
    SocketException::class,
    TimeoutException::class,
)

class TelegramBot(botApiUrl: String, botToken: String, private val logger: ILogger, private val scope: CoroutineScope) {
    init {
        val proxy = config.advanced.proxy
        if (proxy.type == ProxyType.SOCKS5 && proxy.username != null && proxy.password != null) {
            val proxyHosts = resolveProxySocketAddresses(
                proxy.host,
                proxy.port
            )
                .mapNotNull { it.address?.hostAddress }
                .toSet() + proxy.host
            Authenticator.setDefault(object : Authenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication? =
                    if (
                        proxyHosts.any { it.equals(requestingHost, ignoreCase = true) }
                        && (requestingPort == proxy.port)
                    ) {
                        PasswordAuthentication(proxy.username, proxy.password.toCharArray())
                    } else {
                        null
                    }
            })
        }
    }

    private val okhttpClient = OkHttpClient.Builder()
        .readTimeout(Duration.ofSeconds((POLL_TIMEOUT_SECONDS + 10).toLong()))
        .withProxyConfig(logger)
        .build()
    private val fileBaseUrl = "$botApiUrl/file/bot$botToken/"
    private val json = Json {
        ignoreUnknownKeys = true

    }
    private val client = Retrofit.Builder()
        .client(okhttpClient)
        .baseUrl("$botApiUrl/bot$botToken/")
        .addConverterFactory(
            json.asConverterFactory("application/json; charset=UTF8".toMediaType())
        )
        .build()
        .create(TgApi::class.java)
    @Volatile
    private var pollTask: Job? = null
    private val commandHandlers: MutableList<suspend (TgMessage) -> Boolean> = mutableListOf()
    private val messageHandlers: MutableList<suspend (TgMessage) -> Unit> = mutableListOf()
    lateinit var me: TgUser
        private set

    fun registerMessageHandler(handler: suspend (TgMessage) -> Unit) {
        messageHandlers.add(handler)
    }

    fun registerMessageHandler(handler: Consumer<TgMessage>) {
        messageHandlers.add(handler::accept)
    }

    fun registerCommandHandler(command: String, handler: suspend (TgMessage) -> Unit) {
        val cmdRegex = Regex("^/$command(@${me.username})?(\\s|$)", RegexOption.IGNORE_CASE)
        commandHandlers.add {
            if (cmdRegex.matches(it.tgText?.text ?: "")) {
                handler(it)
                return@add true
            } else {
                return@add false
            }
        }
    }

    fun registerCommandHandler(command: String, handler: Consumer<TgMessage>) {
        registerCommandHandler(command) { handler.accept(it) }
    }

    suspend fun init() {
        retriableCall { client.deleteWebhook() }
        me = retriableCall { client.getMe() }
    }

    fun startPolling() {
        if (pollTask != null) {
            throw IllegalStateException("polling already started")
        }
        pollTask = scope.launch {
            var offset = -1
            logger.info("pollTask started")
            while (true) {
                val updates = try {
                    retriableCall(forUpdates = true) {
                        client.getUpdates(
                            offset,
                            timeout = POLL_TIMEOUT_SECONDS,
                        )
                    }
                } catch (e: CancellationException) {
                    logger.info("pollTask cancelled")
                    throw e
                } catch (e: Throwable) {
                    logger.error("Exception while getting updates", e)
                    delay(1000.milliseconds)
                    continue
                }
                if (updates.isEmpty()) {
                    continue
                }
                offset = updates.last().updateId + 1
                updates@ for ((_, msg) in updates) {
                    if (msg == null) {
                        continue
                    }
                    try {
                        for (handler in commandHandlers) {
                            if (handler.invoke(msg)) {
                                continue@updates
                            }
                        }
                        messageHandlers.forEach {
                            it.invoke(msg)
                        }
                    } catch (e: Throwable) {
                        if (e is CancellationException && !currentCoroutineContext().isActive) {
                            // only ever shut down if the coroutine is actually canceled
                            logger.info("pollTask cancelled")
                            throw e
                        }
                        logger.error("Error handling message ${msg.chat.id}/${msg.messageId}", e)
                    }
                }
            }
        }
    }

    suspend fun recoverPolling() {
        val task = pollTask
        if (task != null) {
            if (!task.isCompleted) {
                task.cancelAndJoin()
            }
            pollTask = null
        }
        startPolling()
    }

    suspend fun shutdown() {
        pollTask?.cancelAndJoin()
        pollTask = null
        okhttpClient.dispatcher.executorService.shutdown()
        okhttpClient.connectionPool.evictAll()
    }

    private suspend fun <T> call(f: suspend () -> TgResponse<T>): T {
        try {
            return f().result!!
        } catch (e: HttpException) {
            val resp = e.response() ?: throw e
            throw TelegramException(resp.errorBody()?.string())
        }
    }

    private suspend fun <T> retriableCall(forUpdates: Boolean = false, f: suspend () -> TgResponse<T>): T {
        val cfg = config.advanced.connectionRetry
        val infinite = forUpdates || cfg.maxAttempts < 1
        var attempt = 0
        var currDelay = cfg.initialDelay
        while (true) {
            try {
                return call(f)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!RETRY_EXCEPTIONS.contains(e::class)) {
                    if (!forUpdates) {
                        logger.error("Non-retryable exception", e)
                    }
                    throw e
                }
                attempt++

                if (!infinite && attempt >= cfg.maxAttempts) {
                    logger.error("Operation failed after ${cfg.maxAttempts} attempts", e)
                    throw e
                }

                val delay = if (currDelay >= cfg.maxDelay) {
                    cfg.maxDelay
                } else {
                    currDelay.also { currDelay *= 2 }
                }
                val attemptText = if (infinite) "attempt $attempt" else "attempt $attempt/${cfg.maxAttempts}"
                logger.warn("Operation failed ($attemptText), retrying in ${delay / 1000} seconds: ${e.javaClass.canonicalName}: ${e.message}")
                delay(delay.milliseconds)
            }
        }
    }

    suspend fun sendMessage(
        chatId: Long,
        text: String,
        entities: List<TgEntity>? = null,
        replyToMessageId: Int? = null,
        parseMode: String? = null,
        disableWebPagePreview: Boolean = true,
        disableNotification: Boolean = false,
    ): TgMessage = retriableCall {
        client.sendMessage(
            TgSendMessageRequest(
                chatId,
                text,
                entities,
                replyToMessageId,
                parseMode,
                disableWebPagePreview,
                disableNotification,
            )
        )
    }

    fun sendMessageAsync(
        chatId: Long,
        text: String,
        entities: List<TgEntity>? = null,
        replyToMessageId: Int? = null,
        parseMode: String? = null,
        disableWebPagePreview: Boolean = true,
    ) = scope.future { sendMessage(chatId, text, entities, replyToMessageId, parseMode, disableWebPagePreview) }

    // TODO: wtf
    suspend fun sendVoice(
        chatId: Long,
        voice: ByteArray,
        caption: String? = null,
        captionEntities: List<TgEntity>? = null,
        replyToMessageId: Int? = null,
        parseMode: String? = null,
    ): TgMessage = retriableCall {
        val requestVoiceFile = voice.toRequestBody(MultipartBody.FORM, 0, voice.size)
        val currentDateString = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"))
        val requestVoice = MultipartBody.Part.createFormData(
            "voice",
            "voice_$currentDateString.ogg",
            requestVoiceFile
        )
        val chatIdBody = chatId.toString().toRequestBody(MultipartBody.FORM)
        val captionBody = caption?.toRequestBody(MultipartBody.FORM)
        val captionEntitiesBody =
            captionEntities?.let { json.encodeToString(it).toRequestBody(MultipartBody.FORM) }
        val replyToMessageIdBody = replyToMessageId?.toString()?.toRequestBody(MultipartBody.FORM)
        val parseModeBody = parseMode?.toRequestBody(MultipartBody.FORM)
        client.sendVoice(
            chatIdBody,
            requestVoice,
            captionBody,
            captionEntitiesBody,
            replyToMessageIdBody,
            parseModeBody,
        )
    }

    fun sendVoiceAsync(
        chatId: Long,
        voice: ByteArray,
        caption: String? = null,
        captionEntities: List<TgEntity>? = null,
        replyToMessageId: Int? = null,
        parseMode: String? = null,
    ) = scope.future {
        sendVoice(
            chatId,
            voice,
            caption,
            captionEntities,
            replyToMessageId,
            parseMode
        )
    }

    suspend fun sendDocument(
        chatId: Long,
        document: ByteArray,
        documentFileName: String,
        caption: String? = null,
        captionEntities: List<TgEntity>? = null,
        replyToMessageId: Int? = null,
        parseMode: String? = null,
    ): TgMessage = retriableCall {
        val documentFile = document.toRequestBody(MultipartBody.FORM, 0, document.size)
        val requestDocument = MultipartBody.Part.createFormData(
            "document",
            documentFileName,
            documentFile
        )
        val chatIdBody = chatId.toString().toRequestBody(MultipartBody.FORM)
        val captionBody = caption?.toRequestBody(MultipartBody.FORM)
        val captionEntitiesBody =
            captionEntities?.let { json.encodeToString(it).toRequestBody(MultipartBody.FORM) }
        val replyToMessageIdBody = replyToMessageId?.toString()?.toRequestBody(MultipartBody.FORM)
        val parseModeBody = parseMode?.toRequestBody(MultipartBody.FORM)
        client.sendDocument(
            chatIdBody,
            requestDocument,
            captionBody,
            captionEntitiesBody,
            replyToMessageIdBody,
            parseModeBody,
        )
    }

    fun sendDocumentAsync(
        chatId: Long,
        document: ByteArray,
        documentFileName: String,
        caption: String? = null,
        captionEntities: List<TgEntity>? = null,
        replyToMessageId: Int? = null,
        parseMode: String? = null,
    ) = scope.future {
        sendDocument(
            chatId,
            document,
            documentFileName,
            caption,
            captionEntities,
            replyToMessageId,
            parseMode
        )
    }

    suspend fun editMessageText(
        chatId: Long,
        messageId: Int,
        text: String,
        entities: List<TgEntity>? = null,
        parseMode: String? = null,
        disableWebPagePreview: Boolean = true,
    ) = retriableCall {
        client.editMessageText(
            TgEditMessageRequest(
                chatId,
                messageId,
                text,
                entities,
                parseMode,
                disableWebPagePreview
            )
        )
    }

    fun editMessageTextAsync(
        chatId: Long,
        messageId: Int,
        text: String,
        entities: List<TgEntity>? = null,
        parseMode: String? = null,
        disableWebPagePreview: Boolean = true,
    ) = scope.future {
        editMessageText(chatId, messageId, text, entities, parseMode, disableWebPagePreview)
    }

    suspend fun deleteMessage(chatId: Long, messageId: Int) = retriableCall {
        client.deleteMessage(TgDeleteMessageRequest(chatId, messageId))
    }

    fun deleteMessageAsync(chatId: Long, messageId: Int) = scope.future {
        deleteMessage(chatId, messageId)
    }

    suspend fun downloadFile(fileId: String): Response<ResponseBody> {
        val file = call { client.getFile(fileId) }
        val filePath = file.filePath
        if (filePath == null) {
            // TODO: replace with custom exception class
            throw Exception("File path is null for $fileId")
        }
        return client.downloadFile(fileBaseUrl + filePath)
    }

    fun downloadFileAsync(fileId: String) = scope.future {
        downloadFile(fileId)
    }
}
