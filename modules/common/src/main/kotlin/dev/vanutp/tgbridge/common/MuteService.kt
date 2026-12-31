package dev.vanutp.tgbridge.common

import com.google.gson.Gson
import java.nio.file.Files
import java.nio.file.Path
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

object MuteService {
    private val gson = Gson()
    private val mutedUsers = ConcurrentHashMap.newKeySet<UUID>()
    @Volatile
    private var executor: ExecutorService? = null
    private var listenerRegistered = false

    private lateinit var filePath: Path
    private lateinit var logger: ILogger

    /**
     * Mute user
     * @return true if user was successfully muted, false otherwise
     */
    fun mute(uuid: UUID): Boolean {
        if (mutedUsers.add(uuid)) {
            saveAsync()
            return true
        }
        return false
    }

    /**
     * Unmute user
     * @return true if user was successfully unmuted, false otherwise
     */
    fun unmute(uuid: UUID): Boolean {
        if (mutedUsers.remove(uuid)) {
            saveAsync()
            return true
        }
        return false
    }

    /**
     * Check if a user is muted
     */
    fun isMuted(uuid: UUID): Boolean = mutedUsers.contains(uuid)

    /**
     * Initialize storage
     */
    fun init(
        logger: ILogger,
        configPath: Path
    ) {
        this.logger = logger
        this.filePath = configPath.resolve("muted_users.json")
        if (executor == null || executor!!.isShutdown) {
            executor = Executors.newSingleThreadExecutor()
        }
        if (!Files.exists(filePath)) return

        try {
            Files.newBufferedReader(filePath).use { reader ->
                val loaded = gson.fromJson(reader, Array<UUID>::class.java) ?: return
                mutedUsers.clear()
                mutedUsers.addAll(loaded)
            }
        } catch (e: Exception) {
            logger.error("Failed to load muted users: ${e.message}", e)
        }

        if (!listenerRegistered) {
            listenerRegistered = true
            TgbridgeEvents.RECIPIENTS.addListener(EventPriority.LOW) { e ->
                e.recipients = e.recipients.filterNot { isMuted(it.uuid) }
            }
        }
    }

    /**
     * Async file saver
     */
    private fun saveAsync() {
        if (!::filePath.isInitialized) return
        val currentExecutor = executor ?: return
        if (currentExecutor.isShutdown) return
        val snapshot = mutedUsers.toSet()
        val path = filePath
        val currentLogger = if (::logger.isInitialized) logger else null

        currentExecutor.submit {
            try {
                Files.createDirectories(path.parent)
                Files.newBufferedWriter(path).use { writer ->
                    gson.toJson(snapshot, writer)
                }
            } catch (e: Exception) {
                currentLogger?.error("Failed to save muted users: ${e.message}", e)
            }
        }
    }

    /**
     * Shutdown muted users storage
     */
    fun shutdown() {
        executor?.shutdown()
        executor = null
    }
}
