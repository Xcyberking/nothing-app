package ai.antigem.data.agent.kilo

import android.app.Application
import ai.antigem.data.agent.AgentChatBackend
import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.agent.queue.PendingMessage
import ai.antigem.data.agent.queue.QueueDelivery
import ai.antigem.data.agent.queue.QueueTurn
import ai.antigem.data.checkpoint.ProjectCheckpoints
import ai.antigem.data.memory.AgentMemory
import ai.antigem.data.remote.AntiGemGuide
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.AiModel
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import ai.antigem.domain.model.MessageRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * First-class native backend for Kilo Free AI (`upstage/solar-mini-4-5-free`).
 * Runs directly inside the main chat screen, sidebar history, folders, search, and
 * shares full app memory ([AgentMemory] + `MemorySync`) with every other agent.
 */
class KiloChatBackend(
    private val application: Application,
    private val backendScope: CoroutineScope,
    private val store: ChatSessionStore
) : AgentChatBackend {

    override val kind = AgentKind.KILO

    private val chats = KiloChatStore(application)

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()
    override val currentConversation: StateFlow<Conversation?> = store.currentConversation.asStateFlow()
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _isStreaming = MutableStateFlow(false)
    override val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()
    private val _queueTurn = MutableStateFlow<QueueTurn?>(null)
    override val queueTurn: StateFlow<QueueTurn?> = _queueTurn.asStateFlow()
    private val _isLoadingConversation = MutableStateFlow(false)
    override val isLoadingConversation: StateFlow<Boolean> = _isLoadingConversation.asStateFlow()
    private val _conversationError = MutableStateFlow<String?>(null)
    override val conversationError: StateFlow<String?> = _conversationError.asStateFlow()

    val availableModels: StateFlow<List<AiModel>> = MutableStateFlow(
        listOf(
            AiModel(
                id = KiloFreeClient.MODEL,
                displayName = "Solar Mini 4.5 Free",
                description = "Free gateway via api.kilo.ai · Shared Agent Memory",
                supportsThinking = false,
                supportsImages = false,
                contextLimit = 32_768
            )
        )
    ).asStateFlow()

    private val _selectedModelId = MutableStateFlow(KiloFreeClient.MODEL)
    val selectedModelId: StateFlow<String> = _selectedModelId.asStateFlow()

    private val _isRefreshingModels = MutableStateFlow(false)
    val isRefreshingModels: StateFlow<Boolean> = _isRefreshingModels.asStateFlow()

    @Volatile var conversationsProvider: () -> List<Conversation> = { _conversations.value }
    @Volatile var loadMessagesProvider: suspend (Conversation) -> List<ChatMessage> = { emptyList() }
    private val toolEngine by lazy {
        KiloToolEngine(
            conversationsProvider = { conversationsProvider() },
            loadMessagesProvider = { conv -> loadMessagesProvider(conv) }
        )
    }

    @Volatile private var chat: KiloChat? = null
    @Volatile private var openId: String? = null
    private var turnJob: Job? = null
    private val turnLock = Mutex()
    @Volatile private var live: ChatMessage? = null
    @Volatile private var streamingId: String? = null

    internal val engineBusy = MutableStateFlow(false)

    private fun syncStreaming() {
        engineBusy.value = streamingId != null
        _isStreaming.value = streamingId != null && streamingId == openId
    }

    fun start() {
        reloadList()
    }

    fun stop() {
        stopStreaming()
    }

    fun detach() {
        openId = null
        chat = null
        syncStreaming()
        _isLoadingConversation.value = false
        _messages.value = emptyList()
        _conversationError.value = null
    }

    private fun reloadList() {
        backendScope.launch(Dispatchers.IO) {
            _conversations.value = chats.list().map { it.toConversation() }
        }
    }

    private fun KiloChat.toConversation() = Conversation(
        id = id,
        title = title,
        modelId = modelId.ifBlank { KiloFreeClient.MODEL },
        sessionId = id,
        workspaceUri = workspaceUri,
        createdAt = createdAt,
        updatedAt = updatedAt,
        agent = AgentKind.KILO,
        archived = archived
    )

    override fun startNewChat(draft: Conversation?) {
        val id = draft?.id ?: (NEW_PREFIX + UUID.randomUUID())
        chat = null
        openId = id
        _selectedModelId.value = draft?.modelId?.takeIf { it.isNotBlank() } ?: KiloFreeClient.MODEL
        store.currentConversation.value = draft ?: Conversation(
            id = id,
            title = "New Chat",
            modelId = _selectedModelId.value,
            sessionId = id,
            agent = AgentKind.KILO
        )
        syncStreaming()
        _isLoadingConversation.value = false
        _messages.value = emptyList()
        _conversationError.value = null
    }

    override fun selectConversation(id: String) {
        openId = id
        chat = null
        _messages.value = emptyList()
        _conversationError.value = null
        _isLoadingConversation.value = true
        _conversations.value.find { it.id == id }?.let { conv ->
            store.currentConversation.value = conv
            if (conv.modelId.isNotBlank()) _selectedModelId.value = conv.modelId
        }
        syncStreaming()
        backendScope.launch(Dispatchers.IO) {
            val loaded = chats.load(id)
            if (openId != id) return@launch
            if (loaded == null) {
                startNewChat()
                return@launch
            }
            chat = loaded
            store.currentConversation.value = loaded.toConversation()
            _selectedModelId.value = loaded.modelId.ifBlank { KiloFreeClient.MODEL }
            emit()
            _isLoadingConversation.value = false
        }
    }

    override fun deleteConversation(id: String) {
        backendScope.launch(Dispatchers.IO) {
            chats.delete(id)
            reloadList()
        }
        if (openId == id) startNewChat()
    }

    override fun forkConversation(id: String) {
        backendScope.launch(Dispatchers.IO) {
            val src = chats.load(id) ?: return@launch
            val copy = src.copy(
                id = CHAT_PREFIX + UUID.randomUUID(),
                title = src.title + " (fork)",
                createdAt = now(),
                updatedAt = now()
            )
            chats.save(copy)
            reloadList()
            selectConversation(copy.id)
        }
    }

    fun renameConversation(id: String, title: String) = edit(id) { it.copy(title = title) }

    fun setArchived(id: String, archived: Boolean) = edit(id) { it.copy(archived = archived) }

    private fun edit(id: String, change: (KiloChat) -> KiloChat) {
        backendScope.launch(Dispatchers.IO) {
            val c = (if (chat?.id == id) chat else chats.load(id)) ?: return@launch
            val changed = change(c)
            chats.save(changed)
            if (chat?.id == id) {
                chat = changed
                store.currentConversation.value = changed.toConversation()
            }
            reloadList()
        }
    }

    suspend fun loadMessages(id: String): List<ChatMessage> =
        chats.load(id)?.messages?.map { it.toChatMessage(id) }.orEmpty()

    fun selectModel(modelId: String) {
        val chosen = modelId.ifBlank { KiloFreeClient.MODEL }
        _selectedModelId.value = chosen
        val c = chat
        if (c != null) {
            val changed = c.copy(modelId = chosen)
            chat = changed
            backendScope.launch(Dispatchers.IO) { chats.save(changed); reloadList() }
            store.currentConversation.value = changed.toConversation()
        } else {
            store.currentConversation.value?.takeIf { it.agent == AgentKind.KILO }?.let {
                store.currentConversation.value = it.copy(modelId = chosen)
            }
        }
    }

    override fun sendMessage(content: String, delivery: QueueDelivery?) {
        val text = content.trim()
        if (text.isEmpty()) {
            delivery?.rejected()
            return
        }
        if (streamingId != null) {
            delivery?.rejected()
            _conversationError.value = if (streamingId == openId) "Wait for the current answer to finish."
            else "Another Kilo Free chat is still answering."
            return
        }
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.KILO } ?: return
        if (delivery == null) store.attachments.value = emptyList()
        val finalId = if (conv.id.startsWith(NEW_PREFIX)) CHAT_PREFIX + conv.id.removePrefix(NEW_PREFIX) else conv.id
        val base = chat ?: KiloChat(
            id = finalId,
            title = text.lineSequence().firstOrNull()?.take(48)?.takeIf { it.isNotBlank() } ?: "Kilo Free Chat",
            modelId = _selectedModelId.value.ifBlank { KiloFreeClient.MODEL },
            workspaceUri = conv.workspaceUri
        )
        val withUser = base.copy(
            messages = base.messages + KiloStoredMessage(
                role = "user",
                content = text,
                modelId = _selectedModelId.value
            ),
            updatedAt = now(),
            modelId = _selectedModelId.value
        )
        runTurn(withUser, delivery)
    }

    fun regenerate(messageId: String) {
        val c = chat ?: return
        if (streamingId != null) return
        val i = c.messages.indexOfFirst { it.id == messageId }
        if (i < 0) return
        val cut = if (c.messages[i].role == "assistant") i else i + 1
        val kept = c.messages.take(cut)
        if (kept.lastOrNull()?.role != "user") return
        runTurn(c.copy(messages = kept, updatedAt = now()))
    }

    fun editMessage(messageId: String, onRestored: (String) -> Unit) {
        val c = chat ?: return
        if (streamingId != null) return
        val i = c.messages.indexOfFirst { it.id == messageId && it.role == "user" }
        if (i < 0) return
        val text = c.messages[i].content
        val changed = c.copy(messages = c.messages.take(i), updatedAt = now())
        chat = changed
        backendScope.launch(Dispatchers.IO) { chats.save(changed); reloadList() }
        emit()
        onRestored(text)
    }

    override suspend fun interruptForQueue(turn: QueueTurn, message: PendingMessage): Boolean {
        if (openId != turn.chat || store.currentConversation.value?.id != turn.chat ||
            _queueTurn.value != turn || streamingId != turn.chat) return false
        val job = turnJob ?: return false
        KiloFreeClient.stop()
        kotlinx.coroutines.withTimeoutOrNull(1500) { job.join() }
        return openId == turn.chat && streamingId == null
    }

    override fun stopStreaming() {
        KiloFreeClient.stop()
    }

    private fun runTurn(start0: KiloChat, delivery: QueueDelivery? = null) {
        var c = start0
        chat = c
        openId = c.id
        store.currentConversation.value = c.toConversation()
        _conversationError.value = null
        streamingId = c.id
        syncStreaming()
        val liveMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            conversationId = c.id,
            role = MessageRole.ASSISTANT,
            content = "",
            isStreaming = true,
            modelId = c.modelId
        )
        live = liveMsg
        _queueTurn.value = QueueTurn(c.id, liveMsg.id)
        emit()

        turnJob = backendScope.launch(Dispatchers.IO) {
            turnLock.withLock {
                try {
                    chats.save(c)
                    delivery?.accepted()
                    reloadList()

                    val lastUser = c.messages.lastOrNull { it.role == "user" }?.content.orEmpty()
                    val projectPath = ProjectCheckpoints.pathOf(c.workspaceUri).orEmpty()

                    // Live full snapshot: FULL saved memory contents, ALL recent chats across EVERY agent,
                    // ~/projects folder, connected MCP servers, and live Railway status when relevant!
                    live = live?.copy(content = "Loading memories & live app context…", isStreaming = true)
                    if (openId == c.id) emit()

                    val liveSnapshot = runCatching { toolEngine.buildLiveSnapshot(projectPath, lastUser) }.getOrDefault("")
                    var memText = c.memoryContext
                    if (AgentMemory.isOnFor(AgentKind.KILO)) {
                        val refreshed = AgentMemory.contextFor(AgentKind.KILO, c.workspaceUri, lastUser)
                        if (!refreshed.isNullOrBlank()) {
                            memText = refreshed
                            c = c.copy(memoryContext = memText)
                            AgentMemory.markSent(c.id)
                        }
                    }

                    val guideText = AntiGemGuide.question(lastUser)?.let { q ->
                        AntiGemGuide.local(application, q, 2200)
                    }
                    val systemPrompt = buildSystemPrompt(liveSnapshot, memText, projectPath, guideText)

                    val apiHistory = c.messages
                        .filter { !it.error && (it.role == "user" || it.role == "assistant") }
                        .map { KiloMessage(id = it.id, role = it.role, content = it.content, timeMs = it.createdAt) }

                    val started = now()
                    val result = KiloFreeClient.chatWithTools(
                        history = apiHistory,
                        systemPrompt = systemPrompt,
                        modelId = c.modelId.ifBlank { KiloFreeClient.MODEL },
                        tools = toolEngine.toolDefinitions(),
                        onStatus = { statusText ->
                            live = live?.copy(content = statusText, isStreaming = true)
                            if (openId == c.id) emit()
                        },
                        onChunk = { partial ->
                            live = live?.copy(content = partial, isStreaming = true)
                            if (openId == c.id) emit()
                        },
                        onExecuteTool = { toolName, argsJson ->
                            toolEngine.executeTool(toolName, argsJson, projectPath)
                        }
                    )

                    result.onSuccess { finalText ->
                        val cleaned = finalText.trim()
                        val msg = KiloStoredMessage(
                            id = liveMsg.id,
                            role = "assistant",
                            content = cleaned.ifEmpty { "(Stopped)" },
                            durationMs = now() - started,
                            modelId = c.modelId
                        )
                        val done = c.copy(messages = c.messages + msg, updatedAt = now())
                        live = null
                        save(done)
                        // Triggers MemorySync so any ```antigem-memory block Kilo Free outputs is saved to shared memory!
                        store.onTurnEnded(kind, c.id, false, false)
                    }.onFailure { err ->
                        val partial = live?.content.orEmpty().trim()
                        val msg = KiloStoredMessage(
                            id = liveMsg.id,
                            role = "assistant",
                            content = partial.ifEmpty { "Kilo Free error: ${err.message ?: "Request failed"}" },
                            durationMs = now() - started,
                            modelId = c.modelId,
                            error = partial.isEmpty()
                        )
                        live = null
                        save(c.copy(messages = c.messages + msg, updatedAt = now()))
                        if (openId == c.id) _conversationError.value = err.message ?: "Kilo Free request failed"
                        store.onTurnEnded(kind, c.id, true, false)
                    }
                } catch (_: CancellationException) {
                    val partial = live?.content.orEmpty().trim()
                    live = null
                    if (partial.isNotEmpty()) {
                        save(c.copy(messages = c.messages + KiloStoredMessage(
                            id = liveMsg.id,
                            role = "assistant",
                            content = partial,
                            modelId = c.modelId
                        ), updatedAt = now()))
                    }
                } finally {
                    live = null
                    _queueTurn.value = null
                    streamingId = null
                    syncStreaming()
                    if (openId == c.id) emit()
                }
            }
        }
    }

    private fun buildSystemPrompt(liveSnapshot: String, memoryContext: String, projectPath: String, guideText: String?): String = buildString {
        append("You are Kilo Free (model: ").append(KiloFreeClient.MODEL).append("), a built-in AI assistant inside the Nothing app.\n")
        append("You run inside the same main chat screen as Antigravity, Claude Code, OpenCode, Codex, and DeepSeek Harness.\n")
        append("Be concise, accurate, helpful, and reply in the user's language (English/Hinglish/Hindi/etc.).\n")
        append("IMPORTANT: You DO have live tools! Always use them when the user asks about their real Railway projects/deployments, past chats, what they have built/done so far, saved memories, connected MCP servers, or project files:\n")
        append("- `railway_status`: live Railway account, workspaces, projects, services & deployment status.\n")
        append("- `search_memory_and_chats`: search ALL saved memories and past chat transcripts.\n")
        append("- `list_past_chats` & `read_past_chat`: inspect what the user did in previous chats across Antigravity, Claude, Codex, OpenCode, DSH, Kilo & Local.\n")
        append("- `list_files` & `read_file`: browse ~/projects and read non-secret files.\n")
        append("- `list_mcp_servers` & `call_http_mcp_tool`: interact with connected HTTP MCP servers.\n")
        append("- `save_memory`: permanently save facts to shared Agent Memory.\n")
        append("NEVER invent or guess project counts, deployment status, or past work. Always rely on the live snapshot below or call the right tool first. If a service is not connected, say so honestly.\n")
        if (projectPath.isNotBlank()) {
            append("\nActive project folder: ").append(projectPath).append('\n')
        }
        if (liveSnapshot.isNotBlank()) {
            append("\n--- LIVE APP CONTEXT SNAPSHOT ---\n").append(liveSnapshot).append("\n--- END SNAPSHOT ---\n")
        }
        if (memoryContext.isNotBlank()) {
            append("\n").append(memoryContext.trim()).append('\n')
        }
        if (!guideText.isNullOrBlank()) {
            append("\n").append(guideText.trim()).append('\n')
        }
    }

    private fun save(c: KiloChat) {
        chats.save(c)
        if (openId == c.id || chat?.id == c.id) chat = c
        reloadList()
        if (openId == c.id) emit()
    }

    private fun emit() {
        val c = chat
        val list = c?.messages?.map { it.toChatMessage(c.id) }.orEmpty()
        _messages.value = live?.takeIf { c != null && it.conversationId == c.id }?.let { list + it } ?: list
    }

    private fun KiloStoredMessage.toChatMessage(chatId: String) = ChatMessage(
        id = id,
        conversationId = chatId,
        role = if (role == "user") MessageRole.USER else MessageRole.ASSISTANT,
        content = content,
        createdAt = createdAt,
        modelId = modelId.ifBlank { KiloFreeClient.MODEL }
    )

    override fun retryConnections() {
        reloadList()
    }

    override fun onAppForegrounded() {
        reloadList()
    }

    private fun now() = System.currentTimeMillis()

    companion object {
        const val NEW_PREFIX = "kilo-new-"
        const val CHAT_PREFIX = "kilo-"
    }
}
