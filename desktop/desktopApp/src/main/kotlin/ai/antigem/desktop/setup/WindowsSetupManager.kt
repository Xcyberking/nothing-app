package ai.antigem.desktop.setup

import ai.antigem.desktop.transport.WindowsLocalBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.awt.Desktop
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

enum class ToolCategory { CORE, AGENT }

data class SetupItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val command: String,
    val category: ToolCategory,
    val installed: Boolean = false,
    val version: String? = null,
    val installCmd: List<String>? = null,
    val installLabel: String = "Install",
    val launchCmd: String? = null,
    val docsUrl: String? = null,
)

@Serializable
private data class SetupPrefs(val completed: Boolean = false)

data class WindowsSetupState(
    val scanning: Boolean = false,
    val installingId: String? = null,
    val setupCompleted: Boolean = false,
    val items: List<SetupItem> = emptyList(),
    val logs: List<String> = emptyList(),
    val lastError: String? = null,
    val lastMessage: String? = null,
    val projects: List<File> = emptyList(),
    val projectsDir: String = "",
)

/**
 * Standalone Windows setup & tool manager — mirrors Android's first-launch environment setup
 * using native Windows tools (winget, npm, PowerShell / CMD) with zero phone pairing needed.
 */
object WindowsSetupManager {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val logRing = ArrayDeque<String>()

    private val _state = MutableStateFlow(
        WindowsSetupState(
            setupCompleted = readSetupCompleted(),
            projectsDir = defaultProjectsDir().absolutePath,
        )
    )
    val state: StateFlow<WindowsSetupState> = _state.asStateFlow()

    private fun appDataDir(): Path {
        val local = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
            ?: File(System.getProperty("user.home"), "AppData/Local").absolutePath
        return Path.of(local, "Nothing").also { Files.createDirectories(it) }
    }

    private fun setupFile(): File = appDataDir().resolve("setup.json").toFile()

    fun defaultProjectsDir(): File {
        val dir = File(System.getProperty("user.home"), "NothingProjects")
        runCatching { dir.mkdirs() }
        return dir
    }

    private fun readSetupCompleted(): Boolean = runCatching {
        val f = setupFile()
        if (f.isFile) json.decodeFromString(SetupPrefs.serializer(), f.readText()).completed else false
    }.getOrDefault(false)

    fun markSetupCompleted(done: Boolean = true) {
        runCatching { setupFile().writeText(json.encodeToString(SetupPrefs.serializer(), SetupPrefs(done))) }
        _state.value = _state.value.copy(setupCompleted = done)
    }

    private fun appendLog(line: String) {
        synchronized(logRing) {
            logRing.addLast(line.take(260))
            while (logRing.size > 120) logRing.removeFirst()
            _state.value = _state.value.copy(logs = logRing.toList())
        }
    }

    fun clearLogs() {
        synchronized(logRing) {
            logRing.clear()
            _state.value = _state.value.copy(logs = emptyList(), lastError = null, lastMessage = null)
        }
    }

    private fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    private fun catalog(): List<SetupItem> = listOf(
        // Core Tools
        SetupItem(
            id = "winget",
            name = "WinGet",
            subtitle = "Windows Package Manager (built into Windows 10/11)",
            command = "winget",
            category = ToolCategory.CORE,
            docsUrl = "https://aka.ms/getwinget",
        ),
        SetupItem(
            id = "git",
            name = "Git",
            subtitle = "Version control, checkpoints & GitHub cloning",
            command = "git",
            category = ToolCategory.CORE,
            installCmd = listOf("winget", "install", "--id", "Git.Git", "-e", "--accept-source-agreements", "--accept-package-agreements"),
        ),
        SetupItem(
            id = "node",
            name = "Node.js LTS",
            subtitle = "Required for Claude Code, Codex, OpenCode & MCP servers",
            command = "node",
            category = ToolCategory.CORE,
            installCmd = listOf("winget", "install", "--id", "OpenJS.NodeJS.LTS", "-e", "--accept-source-agreements", "--accept-package-agreements"),
        ),
        SetupItem(
            id = "python",
            name = "Python 3",
            subtitle = "Scripting, automation, local servers & tooling",
            command = "python",
            category = ToolCategory.CORE,
            installCmd = listOf("winget", "install", "--id", "Python.Python.3.12", "-e", "--accept-source-agreements", "--accept-package-agreements"),
        ),
        // AI Coding Agents
        SetupItem(
            id = "agy",
            name = "Antigravity CLI",
            subtitle = "Google Antigravity agent (agy --hub)",
            command = "agy",
            category = ToolCategory.AGENT,
            launchCmd = "agy",
            docsUrl = "https://xcyberking.github.io/nothing-app/",
        ),
        SetupItem(
            id = "codex",
            name = "Codex CLI",
            subtitle = "OpenAI Codex coding agent with plan mode & /btw",
            command = "codex",
            category = ToolCategory.AGENT,
            installCmd = listOf("npm", "install", "-g", "@openai/codex"),
            launchCmd = "codex",
        ),
        SetupItem(
            id = "claude",
            name = "Claude Code",
            subtitle = "Anthropic Claude CLI for coding, diffs & tools",
            command = "claude",
            category = ToolCategory.AGENT,
            installCmd = listOf("npm", "install", "-g", "@anthropic-ai/claude-code"),
            launchCmd = "claude",
        ),
        SetupItem(
            id = "opencode",
            name = "OpenCode",
            subtitle = "Open-source agent supporting 200+ providers & free tiers",
            command = "opencode",
            category = ToolCategory.AGENT,
            installCmd = listOf("npm", "install", "-g", "opencode-ai"),
            launchCmd = "opencode",
        ),
        SetupItem(
            id = "dsh",
            name = "DeepSeek Harness",
            subtitle = "Multi-provider agent CLI (DeepSeek, OpenAI, Gemini, Anthropic)",
            command = "dsh",
            category = ToolCategory.AGENT,
            launchCmd = "dsh",
        ),
    )

    private fun probeCommand(command: String): Pair<Boolean, String?> = runCatching {
        val shell = if (isWindows()) listOf("cmd.exe", "/c", "$command --version") else listOf("sh", "-c", "$command --version")
        val proc = ProcessBuilder(shell).redirectErrorStream(true).start()
        val output = proc.inputStream.bufferedReader().use { it.readText().trim() }
        val finished = proc.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            return@runCatching false to null
        }
        if (proc.exitValue() == 0) {
            val firstLine = output.lineSequence().firstOrNull()?.trim()?.take(48)
            true to firstLine
        } else {
            // Check existence with where/which even if --version returns non-zero
            val check = if (isWindows()) listOf("where.exe", command) else listOf("which", command)
            val p2 = ProcessBuilder(check).redirectErrorStream(true).start()
            val ok = p2.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) && p2.exitValue() == 0
            ok to null
        }
    }.getOrDefault(false to null)

    suspend fun scan() = withContext(Dispatchers.IO) {
        _state.value = _state.value.copy(scanning = true, lastError = null)
        val probed = catalog().map { item ->
            val (found, ver) = probeCommand(item.command)
            item.copy(installed = found, version = ver)
        }
        val pDir = defaultProjectsDir()
        val projects = pDir.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()
        _state.value = _state.value.copy(
            scanning = false,
            items = probed,
            projects = projects,
            projectsDir = pDir.absolutePath,
        )
    }

    suspend fun install(item: SetupItem): Boolean = withContext(Dispatchers.IO) {
        val cmd = item.installCmd ?: return@withContext false
        _state.value = _state.value.copy(
            installingId = item.id,
            lastError = null,
            lastMessage = "Installing ${item.name}…",
        )
        appendLog("▶ Installing ${item.name}: ${cmd.joinToString(" ")}")
        try {
            val wrapped = if (isWindows()) listOf("cmd.exe", "/c") + cmd else cmd
            val proc = ProcessBuilder(wrapped)
                .directory(defaultProjectsDir())
                .redirectErrorStream(true)
                .start()
            proc.inputStream.bufferedReader().forEachLine { line ->
                if (line.isNotBlank()) appendLog(line)
            }
            val code = proc.waitFor()
            if (code == 0) {
                appendLog("✓ ${item.name} installed successfully.")
                _state.value = _state.value.copy(
                    installingId = null,
                    lastMessage = "${item.name} installed ✓ (restart app if PATH just updated).",
                )
                scan()
                true
            } else {
                appendLog("✗ ${item.name} exited with code $code.")
                _state.value = _state.value.copy(
                    installingId = null,
                    lastError = "${item.name} install failed (code $code). See log below.",
                )
                false
            }
        } catch (e: Exception) {
            appendLog("✗ Error: ${e.message}")
            _state.value = _state.value.copy(
                installingId = null,
                lastError = "Could not install ${item.name}: ${e.message}",
            )
            false
        }
    }

    suspend fun installAllMissingCore() {
        val missing = _state.value.items.filter { it.category == ToolCategory.CORE && !it.installed && it.installCmd != null }
        for (item in missing) {
            install(item)
        }
    }

    fun launchInShell(command: String? = null, dir: File? = null) {
        runCatching {
            val workdir = dir?.takeIf { it.isDirectory } ?: defaultProjectsDir()
            val (name, shellCmd) = WindowsLocalBridge.detectShell()
            if (!isWindows()) {
                WindowsLocalBridge.openShell(workdir)
                return@runCatching
            }
            val full = when {
                command.isNullOrBlank() -> listOf("cmd.exe", "/c", "start", "") + shellCmd
                name.contains("PowerShell", ignoreCase = true) ->
                    listOf("cmd.exe", "/c", "start", "", shellCmd.first(), "-NoExit", "-Command", command)
                else ->
                    listOf("cmd.exe", "/c", "start", "", "cmd.exe", "/k", command)
            }
            ProcessBuilder(full).directory(workdir).start()
        }
    }

    fun openProjectsFolder(dir: File? = null) {
        val target = dir?.takeIf { it.isDirectory } ?: defaultProjectsDir()
        runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(target)
            } else if (isWindows()) {
                ProcessBuilder("explorer.exe", target.absolutePath).start()
            }
        }
    }

    fun openUrl(url: String) {
        runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(java.net.URI(url))
            }
        }
    }
}
