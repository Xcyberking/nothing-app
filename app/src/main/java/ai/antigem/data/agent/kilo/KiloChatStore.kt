package ai.antigem.data.agent.kilo

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** One message stored inside a Kilo Free chat. */
@Serializable
data class KiloStoredMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String, // "user" | "assistant"
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
    val durationMs: Long = 0,
    val modelId: String = KiloFreeClient.MODEL,
    val error: Boolean = false
)

/**
 * A Kilo Free conversation saved directly on the phone inside filesDir/kilo_chats/.
 * Keeps [memoryContext] cached so stateless HTTP requests to api.kilo.ai remember
 * shared AgentMemory across every turn and app restart.
 */
@Serializable
data class KiloChat(
    val id: String,
    val title: String,
    val modelId: String = KiloFreeClient.MODEL,
    val workspaceUri: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val archived: Boolean = false,
    val memoryContext: String = "",
    val messages: List<KiloStoredMessage> = emptyList()
)

class KiloChatStore(private val context: Context) {
    private val dir = File(context.applicationContext.filesDir, "kilo_chats").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    init {
        migrateLegacyPrefsIfNeeded()
    }

    private fun file(id: String) = File(dir, id.replace(Regex("[^A-Za-z0-9_.-]"), "_") + ".json")

    /** One-time import of chats saved by the old v5.2.0 KiloFreeChatDialog SharedPreferences store. */
    private fun migrateLegacyPrefsIfNeeded() {
        val prefs = context.applicationContext.getSharedPreferences("kilo_free_chats", Context.MODE_PRIVATE)
        if (prefs.getBoolean("migrated_to_native", false)) return
        val legacy = runCatching { KiloFreeClient.loadThreads(context) }.getOrDefault(emptyList())
        legacy.forEach { t ->
            if (t.messages.isEmpty()) return@forEach
            val id = if (t.id.startsWith("kilo-")) t.id else "kilo-${t.id}"
            if (file(id).exists()) return@forEach
            val chat = KiloChat(
                id = id,
                title = t.title.ifBlank { "Kilo Free Chat" },
                modelId = KiloFreeClient.MODEL,
                createdAt = t.messages.firstOrNull()?.timeMs?.takeIf { it > 0 } ?: t.updatedAtMs,
                updatedAt = t.updatedAtMs.takeIf { it > 0 } ?: System.currentTimeMillis(),
                messages = t.messages.map { m ->
                    KiloStoredMessage(
                        id = m.id,
                        role = m.role,
                        content = m.content,
                        createdAt = m.timeMs.takeIf { it > 0 } ?: t.updatedAtMs,
                        modelId = KiloFreeClient.MODEL
                    )
                }
            )
            runCatching { save(chat) }
        }
        prefs.edit().putBoolean("migrated_to_native", true).apply()
    }

    fun list(): List<KiloChat> = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        .mapNotNull { f -> runCatching { json.decodeFromString(KiloChat.serializer(), f.readText()) }.getOrNull() }
        .sortedByDescending { it.updatedAt }

    fun load(id: String): KiloChat? = file(id).takeIf { it.isFile }?.let { f ->
        runCatching { json.decodeFromString(KiloChat.serializer(), f.readText()) }.getOrNull()
    }

    fun save(chat: KiloChat) {
        val f = file(chat.id)
        val tmp = File(f.path + ".tmp")
        tmp.writeText(json.encodeToString(KiloChat.serializer(), chat))
        tmp.renameTo(f)
    }

    fun delete(id: String) {
        file(id).delete()
    }
}
