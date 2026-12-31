package dev.vanutp.tgbridge.common

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.vanutp.tgbridge.common.models.*
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.kyori.adventure.text.Component
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetSocketAddress
import java.nio.file.Path
import java.util.*
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.*

class TelegramBridgeLifecycleTest {
    @TempDir
    lateinit var tempDir: Path

    private val activeBridges = mutableListOf<TestTelegramBridge>()
    private val activeServers = mutableListOf<MockTelegramServer>()

    @BeforeEach
    fun setUp() {
        resetStaticState()
    }

    @AfterEach
    fun tearDown() {
        activeBridges.forEach {
            runCatching { it.shutdown() }
        }
        activeBridges.clear()
        activeServers.forEach {
            runCatching { it.close() }
        }
        activeServers.clear()
        resetStaticState()
    }

    @Test
    fun `shutdown when init was never called does not throw`() {
        val bridge = createBridge()

        assertFalse(ConfigManager.isConfigInitialized)
        assertFalse(ConfigManager.isLangInitialized)

        bridge.shutdown()
        // Calling shutdown a second time must be idempotent
        bridge.shutdown()

        assertFalse(bridge.coroutineScope.isActive)
        assertTrue(bridge.testLogger.errors.isEmpty())
    }

    @Test
    fun `shutdown when starting without config does not throw`() {
        val bridge = createBridge()

        bridge.init()
        bridge.onServerStarted()
        bridge.shutdown()

        assertTrue(tempDir.resolve("config.yml").exists())
        assertTrue(bridge.testLogger.errors.any { it.contains("Can't run with default config values") })
        assertFalse(bridge.coroutineScope.isActive)
    }

    @Test
    fun `shutdown when init fails due to invalid config error does not throw`() {
        writeConfig(
            botToken = "123456:valid-token",
            chatsYaml = """
                chats:
                  - name: chat1
                    isDefault: false
                    chatId: -1001234567890
            """.trimIndent(),
        )
        val bridge = createBridge()

        bridge.init()
        bridge.shutdown()

        assertTrue(bridge.testLogger.errors.any { it.contains("exactly one default chat") })
        assertFalse(bridge.coroutineScope.isActive)
    }

    @Test
    fun `events and commands are safely handled when uninitialized`() {
        val player = TestPlayer(UUID.randomUUID(), "Steve")

        // Case 1: never initialized (ConfigManager uninitialized as well)
        val neverInitBridge = createBridge()
        invokeAllEvents(neverInitBridge, player)

        val replies1 = mutableListOf<String>()
        val ctx1 = TBCommandContext(player) { replies1.add(it) }
        assertFalse(neverInitBridge.onSendCommand(ctx1, "plain", "global", "hello"))
        assertFalse(neverInitBridge.onToggleMuteCommand(ctx1))
        assertFalse(neverInitBridge.onReloadCommand(ctx1))
        assertEquals(3, replies1.size)
        assertTrue(replies1.all { it.contains("not properly initialized") })
        neverInitBridge.shutdown()

        // Case 2: started without config (default config loaded, bot & MuteService uninitialized)
        resetStaticState()
        val unconfiguredBridge = createBridge(tempDir.resolve("unconfigured"))
        unconfiguredBridge.init()
        invokeAllEvents(unconfiguredBridge, player)

        val replies2 = mutableListOf<String>()
        val ctx2 = TBCommandContext(player) { replies2.add(it) }
        assertFalse(unconfiguredBridge.onSendCommand(ctx2, "plain", "global", "hello"))
        assertFalse(unconfiguredBridge.onToggleMuteCommand(ctx2))
        assertFalse(unconfiguredBridge.onReloadCommand(ctx2))
        assertEquals(3, replies2.size)
        assertTrue(replies2[0].contains("not properly initialized"))
        assertTrue(replies2[1].contains("not properly initialized"))
        assertTrue(replies2[2].contains("Can't run with default config values"))
        unconfiguredBridge.shutdown()
    }

    @Test
    fun `shutdown while async init is in progress cancels init and cleans up without stop message`() {
        val webhookReached = CountDownLatch(1)
        val releaseWebhook = CountDownLatch(1)
        val server = startMockServer(
            onDeleteWebhook = {
                webhookReached.countDown()
                releaseWebhook.await(10, TimeUnit.SECONDS)
            },
        )
        writeValidConfig(server.baseUrl)
        val bridge = createBridge()

        bridge.init(sync = false)
        assertTrue(webhookReached.await(5, TimeUnit.SECONDS), "Expected async init to reach deleteWebhook")

        bridge.shutdown()
        releaseWebhook.countDown()

        assertTrue(server.sentMessages.isEmpty(), "Stop message must not be sent when init never completed")
        assertFalse(bridge.coroutineScope.isActive)
        assertTrue(bridge.botInitialized())
    }

    @Test
    fun `shutdown when initialized sends stop message and stops bot cleanly`() {
        val server = startMockServer()
        writeValidConfig(server.baseUrl, enableStartMessages = true, enableStopMessages = true)
        val bridge = createBridge()

        bridge.init(sync = true)
        bridge.onServerStarted()
        assertTrue(server.awaitMessageCount(1, 5), "Expected server startup message")

        bridge.shutdown()

        assertEquals(2, server.sentMessages.size)
        val stopPayload = Json.parseToJsonElement(server.sentMessages[1]).jsonObject
        assertEquals("-1001234567890", stopPayload["chat_id"]?.jsonPrimitive?.content)
        assertTrue(stopPayload["text"]?.jsonPrimitive?.content?.contains("Server stopped") == true)
        assertFalse(bridge.coroutineScope.isActive)
    }

    @Test
    fun `shutdown when initialized with stop messages disabled stops bot without sending stop message`() {
        val server = startMockServer()
        writeValidConfig(server.baseUrl, enableStartMessages = false, enableStopMessages = false)
        val bridge = createBridge()

        bridge.init(sync = true)
        bridge.onServerStarted()
        bridge.shutdown()

        assertTrue(server.sentMessages.isEmpty())
        assertFalse(bridge.coroutineScope.isActive)
    }

    @Test
    fun `reload recovers from missing config and then shuts down cleanly`() {
        val server = startMockServer()
        val bridge = createBridge()

        // Initial startup with missing config fails cleanly
        bridge.init()
        bridge.onServerStarted()
        assertFalse(bridge.botInitialized())

        // User fixes config and runs /tgbridge reload
        writeValidConfig(server.baseUrl, enableStartMessages = true, enableStopMessages = true)
        val replies = mutableListOf<String>()
        val ok = bridge.onReloadCommand(TBCommandContext(null) { replies.add(it) })
        assertTrue(ok)
        assertTrue(replies.any { it == "tgbridge initialized" })
        assertTrue(bridge.botInitialized())
        assertTrue(server.awaitMessageCount(1, 5), "Expected deferred server startup message")

        // Server shutdown now sends stop message and closes bot cleanly
        bridge.shutdown()
        assertEquals(2, server.sentMessages.size)
        assertTrue(server.sentMessages[1].contains("Server stopped"))
    }

    private fun invokeAllEvents(bridge: TelegramBridge, player: ITgbridgePlayer) {
        bridge.onChatMessage(TgbridgeMcChatMessageEvent(player, Component.text("hi"), null, null))
        bridge.onPlayerDeath(TgbridgeDeathEvent(player, Component.text("Steve died"), null))
        bridge.onPlayerJoin(TgbridgeJoinEvent(player, hasPlayedBefore = false, originalEvent = null))
        bridge.onPlayerLeave(TgbridgeLeaveEvent(player, originalEvent = null))
        bridge.onPlayerAdvancement(
            TgbridgeAdvancementEvent(
                player,
                "task",
                Component.text("Stone Age"),
                Component.text("Mine stone"),
                null,
            )
        )
    }

    private fun createBridge(configDir: Path = tempDir): TestTelegramBridge {
        return TestTelegramBridge(configDir).also { activeBridges.add(it) }
    }

    private fun startMockServer(onDeleteWebhook: (() -> Unit)? = null): MockTelegramServer {
        return MockTelegramServer(onDeleteWebhook).also { activeServers.add(it) }
    }

    private fun writeValidConfig(
        botApiUrl: String,
        enableStartMessages: Boolean = true,
        enableStopMessages: Boolean = true,
        dir: Path = tempDir,
    ) {
        writeConfig(
            botToken = "test-token",
            chatsYaml = """
                chats:
                  - name: global
                    isDefault: true
                    chatId: -1001234567890
            """.trimIndent(),
            extraYaml = """
                events:
                  enableStartMessages: $enableStartMessages
                  enableStopMessages: $enableStopMessages
                advanced:
                  botApiUrl: "$botApiUrl"
                  connectionRetry:
                    maxAttempts: 1
                    initialDelay: 10
                    maxDelay: 50
            """.trimIndent(),
            dir = dir,
        )
    }

    private fun writeConfig(
        botToken: String,
        chatsYaml: String,
        extraYaml: String = "",
        dir: Path = tempDir,
    ) {
        dir.toFile().mkdirs()
        val yaml = buildString {
            appendLine("version: 4")
            appendLine("botToken: \"$botToken\"")
            appendLine(chatsYaml)
            if (extraYaml.isNotBlank()) {
                appendLine(extraYaml)
            }
        }
        dir.resolve("config.yml").writeText(yaml)
    }

    private fun resetStaticState() {
        TelegramBridge::class.java.getDeclaredField("_INSTANCE").apply {
            isAccessible = true
            set(null, null)
        }
        listOf("config", "lang", "configDir").forEach { name ->
            ConfigManager::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(ConfigManager, null)
            }
        }
        MuteService.shutdown()
        listOf("filePath", "logger").forEach { name ->
            MuteService::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(MuteService, null)
            }
        }
    }

    private class TestLogger : ILogger {
        val infos = CopyOnWriteArrayList<String>()
        val warns = CopyOnWriteArrayList<String>()
        val errors = CopyOnWriteArrayList<String>()

        override fun info(message: Any) {
            infos.add(message.toString())
        }

        override fun warn(message: Any) {
            warns.add(message.toString())
        }

        override fun error(message: Any) {
            errors.add(message.toString())
        }

        override fun error(message: Any, exc: Throwable) {
            errors.add("$message: $exc")
        }
    }

    private class TestPlatform(override val configDir: Path) : IPlatform {
        override val name = "test"
        override val gameDir: Path = configDir
        override fun broadcastMessage(recipients: List<ITgbridgePlayer>, text: Component) {}
        override fun getOnlinePlayers(): List<ITgbridgePlayer> = emptyList()
        override fun getLanguageKey(key: String): String? = null
        override fun isModLoaded(modId: String): Boolean = false
        override fun getModResources(): List<IResourceContainer> = emptyList()
        override fun getMinecraftVersion(): String = "1.21.4"
        override fun playerToTgbridge(player: Any): ITgbridgePlayer? = null
    }

    private class TestPlayer(
        override val uuid: UUID,
        override val username: String,
        override val displayName: String? = null,
    ) : ITgbridgePlayer {
        override val nativePlayer: Any? = null
    }

    private class TestTelegramBridge(configDir: Path) : TelegramBridge() {
        val testLogger = TestLogger()
        override val logger: ILogger = testLogger
        override val platform: IPlatform = TestPlatform(configDir)

        fun botInitialized(): Boolean = try {
            bot
            true
        } catch (_: UninitializedPropertyAccessException) {
            false
        }
    }

    private class MockTelegramServer(
        private val onDeleteWebhook: (() -> Unit)? = null,
    ) : AutoCloseable {
        val sentMessages = CopyOnWriteArrayList<String>()
        private val stopLatch = CountDownLatch(1)
        private val messageLock = ReentrantLock()
        private val messageReceived = messageLock.newCondition()
        private var nextMessageId = 1
        private val executor = Executors.newCachedThreadPool { r ->
            Thread(r, "mock-tg-server").apply { isDaemon = true }
        }
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = this@MockTelegramServer.executor
            createContext("/") { exchange -> handle(exchange) }
            start()
        }

        val baseUrl: String
            get() = "http://127.0.0.1:${server.address.port}"

        fun awaitMessageCount(expected: Int, timeoutSeconds: Long): Boolean {
            var remainingNanos = TimeUnit.SECONDS.toNanos(timeoutSeconds)
            messageLock.withLock {
                while (sentMessages.size < expected) {
                    if (remainingNanos <= 0L) return false
                    remainingNanos = messageReceived.awaitNanos(remainingNanos)
                }
                return true
            }
        }

        private fun handle(exchange: HttpExchange) {
            val path = exchange.requestURI.path
            val body = exchange.requestBody.bufferedReader().use { it.readText() }
            try {
                when {
                    path.endsWith("/deleteWebhook") -> {
                        onDeleteWebhook?.invoke()
                        respondJson(exchange, """{"ok":true,"result":true}""")
                    }

                    path.endsWith("/getMe") -> {
                        respondJson(
                            exchange,
                            """{"ok":true,"result":{"id":999,"first_name":"TestBot","username":"test_bot"}}"""
                        )
                    }

                    path.endsWith("/getUpdates") -> {
                        stopLatch.await(5, TimeUnit.SECONDS)
                        respondJson(exchange, """{"ok":true,"result":[]}""")
                    }

                    path.endsWith("/sendMessage") -> {
                        sentMessages.add(body)
                        val msgId = messageLock.withLock {
                            messageReceived.signalAll()
                            nextMessageId++
                        }
                        respondJson(
                            exchange,
                            """{"ok":true,"result":{"chat":{"id":-1001234567890,"type":"supergroup"},"message_id":$msgId,"text":"ok"}}"""
                        )
                    }

                    else -> {
                        respondJson(exchange, """{"ok":false,"description":"unknown endpoint $path"}""", 404)
                    }
                }
            } finally {
                exchange.close()
            }
        }

        private fun respondJson(exchange: HttpExchange, json: String, status: Int = 200) {
            val bytes = json.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        override fun close() {
            stopLatch.countDown()
            server.stop(0)
            executor.shutdownNow()
        }
    }
}
