package io.github.kaboom420.replay.ai

import io.github.kaboom420.replay.JvmStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** No shell, no interpolation, no inherited API keys. The CLI controls its own login material. */
internal class Subprocess(val directory: Path, val program: String, val env: Map<String, String> = emptyMap()) {
    fun run(
        arguments: List<String>,
        stdin: ByteArray = byteArrayOf(),
        timeout: Long = 120,
        status: Path? = null,
    ): Int {
        val proc = ProcessBuilder(listOf(program) + arguments).apply {
            directory(directory.toFile())
            redirectErrorStream(status != null)
            redirectOutput(status?.let { ProcessBuilder.Redirect.to(it.toFile()) } ?: ProcessBuilder.Redirect.DISCARD)
            if (status == null) redirectError(ProcessBuilder.Redirect.DISCARD)
            environment().apply {
                keys.retainAll(setOf("PATH", "HOME", "LANG", "USER", "LC_ALL", "LC_CTYPE", "TMPDIR", "TEMP", "TMP",
                    "SystemRoot", "SYSTEMROOT", "APPDATA", "USERPROFILE", "LOCALAPPDATA", "XDG_RUNTIME_DIR",
                    "XAUTHORITY", "DISPLAY", "WAYLAND_DISPLAY", "DBUS_SESSION_BUS_ADDRESS"))
                putAll(env)
            }
        }
        val child = try {
            proc.start()
        } catch (_: IOException) {
            error("Could not launch ${Path.of(program).fileName}. Install it first and restart the app.")
        }
        val source = if (stdin.isEmpty()) null else Thread.startVirtualThread {
            // Do not block cancellation while a stalled child is not reading from its stdin.
            try {
                child.outputStream.use { it.write(stdin) }
            } catch (_: IOException) { /* Process stopped early. Check the exit code below. */ }
        }
        try {
            if (source == null) child.outputStream.close()
            check(child.waitFor(timeout, TimeUnit.SECONDS)) { "The local program timed out." }
            return child.exitValue()
        } finally {
            if (child.isAlive) {
                val tree = child.descendants().use { it.toList() }
                tree.asReversed().forEach { it.destroyForcibly() }
                child.destroyForcibly()
            }
            source?.interrupt()
        }
    }
}

internal fun <T> scratch(root: Path, block: (Path) -> T): T {
    val directory = Files.createTempDirectory(JvmStorage.directory(root), "task-")
    return try {
        block(directory)
    } finally {
        Files.walk(directory).use { files ->
            files.sorted(Comparator.reverseOrder()).forEach { file -> Files.deleteIfExists(file) }
        }
    }
}

/**
 * Use the official login flow in a dedicated CODEX_HOME. Never inspect, copy or parse an auth file.
 * No fallback to a paid API key. The only generated file consumed is the final answer.
 *
 * @see <a href="https://developers.openai.com/codex/auth/">Sign in with ChatGPT</a>
 * @see <a href="https://developers.openai.com/codex/noninteractive/">Non-interactive mode</a>
 */
internal class Subscription(
    private val root: Path = JvmStorage.root,
    private val executable: String = "codex",
) : Account {
    override val label = "ChatGPT via Codex"
    private val cliHome get() = JvmStorage.directory(root.resolve("codex")).toAbsolutePath()

    private fun cli(directory: Path) = Subprocess(directory, executable, mapOf("CODEX_HOME" to cliHome.toString()))

    private fun signedIn(directory: Path): Boolean {
        val output = directory.resolve("status")
        if (cli(directory).run(listOf("login", "status"), timeout = 15, status = output) != 0) return false
        // A successful CLI status also covers access tokens and other providers. Require a
        // positive ChatGPT status. Never log the status text, which can include a key hint.
        val message = ANSI_STYLE.replace(JvmStorage.readText(output, 8192), "").trim()
        return CHATGPT_STATUS.matches(message)
    }

    override suspend fun connect() = runInterruptible(Dispatchers.IO) {
        scratch(root) { folder ->
            if (!signedIn(folder)) {
                check(cli(folder).run(listOf("login"), timeout = 300) == 0 && signedIn(folder)) {
                    "ChatGPT login did not complete. Check the browser and the Codex CLI version."
                }
            }
        }
    }

    override suspend fun logout() = runInterruptible(Dispatchers.IO) {
        scratch(root) { folder ->
            check(cli(folder).run(listOf("logout"), timeout = 15) == 0) { "Could not log out of this profile." }
        }
    }

    override suspend fun ask(prompt: String): String = runInterruptible(Dispatchers.IO) {
        require(prompt.isNotBlank() && prompt.length <= 96_000) { "Prompt length is outside 1–96,000 characters." }
        scratch(root) { folder ->
            check(signedIn(folder)) { "Reconnect with ChatGPT. API-key sessions are separate." }
            val result = folder.resolve("draft.txt")
            val command = listOf(
                "--ask-for-approval", "never", "exec", "--ephemeral", "--skip-git-repo-check",
                "--ignore-user-config", "--ignore-rules", "--sandbox", "read-only", "--color", "never",
                "--disable", "shell_tool", "--disable", "unified_exec", "--disable", "plugins", "--disable", "apps",
                "--disable", "image_generation", "--disable", "multi_agent", "-c", "web_search=\"disabled\"",
                "--output-last-message", result.toAbsolutePath().toString(), "-",
            )
            val code = cli(folder).run(command, stdin = prompt.encodeToByteArray(), timeout = 200)
            check(code == 0 && Files.exists(result)) {
                "Codex could not finish. Check your subscription limits, login and CLI version. No fallback was used."
            }
            answer(JvmStorage.readText(result, 240_000))
        }
    }
}

private val ANSI_STYLE = Regex("""\u001b\[[0-9;]*m""")
private val CHATGPT_STATUS = Regex(
    """(?:logged|signed) in (?:using|with) (?:your )?ChatGPT(?: account)?\.?""",
    RegexOption.IGNORE_CASE,
)
