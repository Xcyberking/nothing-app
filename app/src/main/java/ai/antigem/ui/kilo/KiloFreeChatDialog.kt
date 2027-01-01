package ai.antigem.ui.kilo

import ai.antigem.data.agent.kilo.KiloFreeClient
import ai.antigem.data.agent.kilo.KiloMessage
import ai.antigem.data.agent.kilo.KiloThread
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

val KiloAccent = Color(0xFF10B981)

@Composable
fun KiloFreeIcon(size: androidx.compose.ui.unit.Dp = 22.dp, tint: Color = KiloAccent) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(tint.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.Bolt, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.72f))
    }
}

@Composable
fun KiloFreeChatDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var threads by remember { mutableStateOf(KiloFreeClient.loadThreads(context)) }
    var activeId by remember { mutableStateOf(threads.firstOrNull()?.id) }
    var draft by remember { mutableStateOf("") }
    var streaming by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val activeThread = threads.firstOrNull { it.id == activeId }
    val messages = activeThread?.messages.orEmpty()

    DisposableEffect(Unit) {
        onDispose { KiloFreeClient.stop() }
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    fun persist(next: List<KiloThread>) {
        threads = next.sortedByDescending { it.updatedAtMs }
        KiloFreeClient.saveThreads(context, threads)
    }

    fun copyText(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Kilo Free", text))
        Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
    }

    fun sendMessage() {
        val text = draft.trim()
        if (text.isEmpty() || streaming) return
        draft = ""
        errorMsg = null

        val userMsg = KiloMessage(role = "user", content = text)
        val placeholder = KiloMessage(role = "assistant", content = "")
        val tid = activeId ?: run {
            val fresh = KiloThread(
                title = text.lineSequence().firstOrNull()?.take(38)?.ifBlank { "New Chat" } ?: "New Chat",
                messages = listOf(userMsg, placeholder),
            )
            activeId = fresh.id
            persist(listOf(fresh) + threads)
            fresh.id
        }
        val baseHistory = if (activeThread != null) {
            val updated = threads.map { t ->
                if (t.id == tid) t.copy(messages = t.messages + userMsg + placeholder, updatedAtMs = System.currentTimeMillis()) else t
            }
            persist(updated)
            activeThread.messages + userMsg
        } else listOf(userMsg)

        streaming = true
        scope.launch {
            val res = KiloFreeClient.streamChat(baseHistory) { partial ->
                val updated = threads.map { t ->
                    if (t.id != tid) t
                    else {
                        val ms = t.messages.toMutableList()
                        val idx = ms.indexOfLast { it.id == placeholder.id }
                        if (idx >= 0) ms[idx] = ms[idx].copy(content = partial)
                        t.copy(messages = ms, updatedAtMs = System.currentTimeMillis())
                    }
                }
                threads = updated
            }
            streaming = false
            res.onSuccess {
                KiloFreeClient.saveThreads(context, threads)
            }.onFailure { err ->
                errorMsg = err.message ?: "Request failed"
                val updated = threads.map { t ->
                    if (t.id != tid) t
                    else t.copy(messages = t.messages.filterNot { it.id == placeholder.id && it.content.isEmpty() })
                }
                persist(updated)
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().systemBarsPadding(), color = colors.background) {
            Column(Modifier.fillMaxSize()) {
                // Top Bar
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    KiloFreeIcon(26.dp)
                    Column(Modifier.weight(1f)) {
                        Text(KiloFreeClient.DISPLAY_NAME, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            "${KiloFreeClient.MODEL} · Free",
                            fontSize = 11.5.sp,
                            color = KiloAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { showHistory = true }) {
                        Icon(Icons.Outlined.History, contentDescription = "Chats")
                    }
                    IconButton(onClick = {
                        KiloFreeClient.stop()
                        streaming = false
                        activeId = null
                        errorMsg = null
                    }) {
                        Icon(Icons.Default.Add, contentDescription = "New chat")
                    }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                // Messages or Empty State
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (messages.isEmpty()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(28.dp),
                        ) {
                            KiloFreeIcon(64.dp)
                            Text("Kilo Free AI", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "Powered by ${KiloFreeClient.MODEL}\nFree gateway · Ready instantly · No login required",
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp,
                                color = colors.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(messages, key = { it.id }) { m ->
                                val isUser = m.role == "user"
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = if (isUser) colors.primaryContainer else colors.surfaceContainer,
                                        modifier = Modifier.widthIn(max = 310.dp).clickable {
                                            if (m.content.isNotBlank()) copyText(m.content)
                                        },
                                    ) {
                                        Text(
                                            m.content.ifBlank { "Thinking…" },
                                            fontSize = 14.5.sp,
                                            lineHeight = 21.sp,
                                            color = if (isUser) colors.onPrimaryContainer else colors.onSurface,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                errorMsg?.let {
                    Text(
                        it,
                        color = colors.error,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }

                // Bottom Composer
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = colors.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .imePadding()
                        .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(26.dp)),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.weight(1f).padding(vertical = 4.dp)) {
                            if (draft.isEmpty()) {
                                Text("Message Kilo Free…", color = colors.onSurfaceVariant.copy(alpha = 0.7f), fontSize = 15.sp)
                            }
                            BasicTextField(
                                value = draft,
                                onValueChange = { draft = it },
                                textStyle = TextStyle(color = colors.onSurface, fontSize = 15.sp, lineHeight = 21.sp),
                                cursorBrush = SolidColor(KiloAccent),
                                maxLines = 5,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (streaming) {
                            IconButton(
                                onClick = {
                                    KiloFreeClient.stop()
                                    streaming = false
                                },
                                modifier = Modifier.size(38.dp).clip(CircleShape).background(colors.error),
                            ) {
                                Icon(Icons.Default.Stop, "Stop", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        } else {
                            IconButton(
                                enabled = draft.isNotBlank(),
                                onClick = ::sendMessage,
                                modifier = Modifier.size(38.dp).clip(CircleShape)
                                    .background(if (draft.isNotBlank()) KiloAccent else colors.surfaceContainerHighest),
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Send,
                                    "Send",
                                    tint = if (draft.isNotBlank()) Color.White else colors.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showHistory) {
        AlertDialog(
            onDismissRequest = { showHistory = false },
            title = { Text("Kilo Free Chats") },
            text = {
                if (threads.isEmpty()) {
                    Text("No saved chats yet.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        threads.take(15).forEach { t ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        activeId = t.id
                                        showHistory = false
                                    }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(t.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                IconButton(onClick = {
                                    val next = threads.filterNot { it.id == t.id }
                                    persist(next)
                                    if (activeId == t.id) activeId = next.firstOrNull()?.id
                                }) {
                                    Icon(Icons.Outlined.Delete, "Delete", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showHistory = false }) { Text("Close") } },
        )
    }
}
