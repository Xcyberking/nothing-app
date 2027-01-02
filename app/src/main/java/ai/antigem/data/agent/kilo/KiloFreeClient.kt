package ai.antigem.data.agent.kilo

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class KiloMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String, // "user" | "assistant"
    val content: String,
    val timeMs: Long = System.currentTimeMillis(),
)

data class KiloThread(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New Chat",
    val updatedAtMs: Long = System.currentTimeMillis(),
    val messages: List<KiloMessage> = emptyList(),
)

/**
 * Free OpenAI-compatible AI client using Kilo AI Gateway:
 *   Base URL: https://api.kilo.ai/api/gateway
 *   Endpoint: https://api.kilo.ai/api/gateway/chat/completions
 *   Model:    upstage/solar-mini-4-5-free
 * No sign-in or API key required. Supports real SSE token streaming.
 */
object KiloFreeClient {
    const val BASE_URL = "https://api.kilo.ai/api/gateway"
    const val ENDPOINT = "$BASE_URL/chat/completions"
    const val MODEL = "upstage/solar-mini-4-5-free"
    const val DISPLAY_NAME = "Kilo Free"

    private const val PREFS = "kilo_free_chats"
    private const val K_THREADS = "threads_json"

    @Volatile private var activeConn: HttpURLConnection? = null
    private val cancelled = AtomicBoolean(false)

    fun stop() {
        cancelled.set(true)
        runCatching { activeConn?.disconnect() }
        activeConn = null
    }

    fun loadThreads(context: Context): List<KiloThread> = runCatching {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(K_THREADS, null).orEmpty()
        if (raw.isBlank()) return@runCatching emptyList()
        val arr = JSONArray(raw)
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val msgsArr = o.optJSONArray("messages") ?: JSONArray()
            val msgs = List(msgsArr.length()) { j ->
                val m = msgsArr.getJSONObject(j)
                KiloMessage(
                    id = m.optString("id", UUID.randomUUID().toString()),
                    role = m.optString("role", "user"),
                    content = m.optString("content", ""),
                    timeMs = m.optLong("timeMs", 0L),
                )
            }
            KiloThread(
                id = o.optString("id", UUID.randomUUID().toString()),
                title = o.optString("title", "New Chat"),
                updatedAtMs = o.optLong("updatedAtMs", 0L),
                messages = msgs,
            )
        }.sortedByDescending { it.updatedAtMs }
    }.getOrDefault(emptyList())

    fun saveThreads(context: Context, threads: List<KiloThread>) {
        runCatching {
            val arr = JSONArray()
            threads.take(60).forEach { t ->
                val mArr = JSONArray()
                t.messages.takeLast(120).forEach { m ->
                    mArr.put(
                        JSONObject()
                            .put("id", m.id)
                            .put("role", m.role)
                            .put("content", m.content)
                            .put("timeMs", m.timeMs)
                    )
                }
                arr.put(
                    JSONObject()
                        .put("id", t.id)
                        .put("title", t.title)
                        .put("updatedAtMs", t.updatedAtMs)
                        .put("messages", mArr)
                )
            }
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(K_THREADS, arr.toString()).apply()
        }
    }

    suspend fun streamChat(
        history: List<KiloMessage>,
        systemPrompt: String? = null,
        modelId: String = MODEL,
        onChunk: (String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        cancelled.set(false)
        val full = StringBuilder()
        var conn: HttpURLConnection? = null
        try {
            val msgsJson = JSONArray()
            if (!systemPrompt.isNullOrBlank()) {
                msgsJson.put(JSONObject().put("role", "system").put("content", systemPrompt))
            }
            history.takeLast(40).forEach { m ->
                if (m.role == "user" || m.role == "assistant") {
                    msgsJson.put(JSONObject().put("role", m.role).put("content", m.content))
                }
            }
            val body = JSONObject()
                .put("model", modelId.ifBlank { MODEL })
                .put("messages", msgsJson)
                .put("stream", true)
                .toString()

            conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 90_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "text/event-stream")
                setRequestProperty("User-Agent", "Nothing-Android/1.0")
            }
            activeConn = conn
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(240)
                return@withContext Result.failure(Exception("HTTP $code${if (errBody.isNotBlank()) ": $errBody" else ""}"))
            }

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (!cancelled.get()) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    if (data.isEmpty()) continue
                    val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    val choices = obj.optJSONArray("choices") ?: continue
                    if (choices.length() == 0) continue
                    val delta = choices.getJSONObject(0).optJSONObject("delta") ?: continue
                    val piece = delta.optString("content", "")
                    if (piece.isNotEmpty()) {
                        full.append(piece)
                        withContext(Dispatchers.Main) { onChunk(full.toString()) }
                    }
                }
            }
            Result.success(full.toString())
        } catch (e: Exception) {
            if (cancelled.get()) Result.success(full.toString())
            else Result.failure(e)
        } finally {
            activeConn = null
            runCatching { conn?.disconnect() }
        }
    }

    /**
     * Multi-step OpenAI tool-calling loop for Kilo Free (`upstage/solar-mini-4-5-free`).
     * Runs up to [maxRounds] tool calls (live Railway status, full memories, past chats,
     * MCP tools, files, save_memory), then streams the final answer via SSE.
     */
    suspend fun chatWithTools(
        history: List<KiloMessage>,
        systemPrompt: String,
        modelId: String = MODEL,
        tools: JSONArray,
        maxRounds: Int = 4,
        onStatus: (String) -> Unit = {},
        onChunk: (String) -> Unit,
        onExecuteTool: suspend (name: String, argumentsJson: String) -> String,
    ): Result<String> = withContext(Dispatchers.IO) {
        cancelled.set(false)
        val conversation = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemPrompt))
            history.takeLast(40).forEach { m ->
                if (m.role == "user" || m.role == "assistant") {
                    put(JSONObject().put("role", m.role).put("content", m.content))
                }
            }
        }

        try {
            var rounds = 0
            while (rounds < maxRounds && !cancelled.get()) {
                val resp = postJson(
                    JSONObject()
                        .put("model", modelId.ifBlank { MODEL })
                        .put("messages", conversation)
                        .put("tools", tools)
                        .put("tool_choice", "auto")
                        .put("stream", false)
                ).getOrElse { return@withContext Result.failure(it) }

                val choices = resp.optJSONArray("choices") ?: return@withContext Result.failure(Exception("Empty choices"))
                if (choices.length() == 0) return@withContext Result.failure(Exception("No response choices"))
                val msg = choices.getJSONObject(0).optJSONObject("message") ?: return@withContext Result.failure(Exception("No message"))
                val toolCalls = msg.optJSONArray("tool_calls")
                if (toolCalls == null || toolCalls.length() == 0) {
                    val content = msg.optString("content", "").trim()
                    if (content.isNotEmpty()) {
                        withContext(Dispatchers.Main) { onChunk(content) }
                    }
                    return@withContext Result.success(content)
                }

                // Append assistant tool-call message
                conversation.put(msg)

                // Execute every requested tool locally in Kotlin and return results
                for (i in 0 until toolCalls.length()) {
                    if (cancelled.get()) break
                    val tc = toolCalls.getJSONObject(i)
                    val tcId = tc.optString("id")
                    val fn = tc.optJSONObject("function") ?: continue
                    val name = fn.optString("name")
                    val args = fn.optString("arguments", "{}")
                    withContext(Dispatchers.Main) { onStatus("Checking $name…") }
                    val resultText = runCatching { onExecuteTool(name, args) }
                        .getOrElse { "Tool error: ${it.message}" }
                    conversation.put(
                        JSONObject()
                            .put("role", "tool")
                            .put("tool_call_id", tcId)
                            .put("content", resultText.take(8000))
                    )
                }
                rounds++
            }

            // Final streamed answer after tool results are in context
            streamFromMessages(conversation, modelId, onChunk)
        } catch (e: Exception) {
            if (cancelled.get()) Result.success("")
            else Result.failure(e)
        } finally {
            activeConn = null
        }
    }

    private fun postJson(payload: JSONObject): Result<JSONObject> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 60_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "Nothing-Android/5.4")
            }
            activeConn = conn
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) return Result.failure(Exception("HTTP $code: ${text.take(240)}"))
            Result.success(JSONObject(text))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            activeConn = null
            runCatching { conn?.disconnect() }
        }
    }

    private suspend fun streamFromMessages(
        messages: JSONArray,
        modelId: String,
        onChunk: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val full = StringBuilder()
        var conn: HttpURLConnection? = null
        try {
            val body = JSONObject()
                .put("model", modelId.ifBlank { MODEL })
                .put("messages", messages)
                .put("stream", true)
                .toString()
            conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 90_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "text/event-stream")
                setRequestProperty("User-Agent", "Nothing-Android/5.4")
            }
            activeConn = conn
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(240)
                return@withContext Result.failure(Exception("HTTP $code: $errBody"))
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (!cancelled.get()) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    if (data.isEmpty()) continue
                    val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    val choices = obj.optJSONArray("choices") ?: continue
                    if (choices.length() == 0) continue
                    val delta = choices.getJSONObject(0).optJSONObject("delta") ?: continue
                    val piece = delta.optString("content", "")
                    if (piece.isNotEmpty()) {
                        full.append(piece)
                        withContext(Dispatchers.Main) { onChunk(full.toString()) }
                    }
                }
            }
            Result.success(full.toString())
        } catch (e: Exception) {
            if (cancelled.get()) Result.success(full.toString())
            else Result.failure(e)
        } finally {
            activeConn = null
            runCatching { conn?.disconnect() }
        }
    }
}
