package io.github.kaboom420.replay.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.ai.*
import io.github.kaboom420.replay.engine.Deal
import io.github.kaboom420.replay.engine.Pick
import kotlinx.coroutines.*
import okio.Path

internal enum class Route(val title: String) { ACCOUNT("ChatGPT"), API("API key"), LOCAL("Local") }
internal data class Suggestion(
    val output: String, val author: String, val purpose: Goal, val version: String,
    val script: ValidationState?,
)

/**
 * The UI owns one in-memory provider. Nothing on startup connects to a model or opens a microphone.
 * Only visible, user-initiated actions can send prompts. Busy actions are never retried.
 */
internal class Assistant(private val desk: Desk) {
    var provider by mutableStateOf<Provider?>(null)
    var route by mutableStateOf(if (desktop) Route.ACCOUNT else Route.API)
    var goal by mutableStateOf(Goal.WRITE)
    var key by mutableStateOf(TextFieldState())
    var apiModel by mutableStateOf(DirectModel.DEFAULT_MODEL)
    var port by mutableStateOf("8080")
    var localModel by mutableStateOf("")
    var useEnv by mutableStateOf(false)
    val prompt = TextFieldState()
    var reply by mutableStateOf<Suggestion?>(null)
    var lastDraft by mutableStateOf<String?>(null)
    var preview by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf<String?>(null)
    private var job: Job? = null
    val speech = transcriber()
    var recording by mutableStateOf<Recorder?>(null)
    var language by mutableStateOf(initialLanguage())

    private fun execute(status: String, block: suspend () -> Unit) {
        if (job?.isActive == true) return
        busy = status
        preview = null
        message = null
        job = desk.scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message?.take(210) ?: "The request failed." }
            finally {
                recording = null
                busy = null
            }
        }
    }

    fun stop() { job?.cancel() }

    fun connect() {
        val choice = route
        execute(if (choice == Route.ACCOUNT) "Complete sign-in in your browser" else "Checking the model") {
            val service = when (choice) {
                Route.ACCOUNT -> requireNotNull(account()) { "Sign-in requires the desktop application." }.also { it.connect() }
                Route.API -> DirectModel.api(
                    if (useEnv) apiEnvironment().orEmpty() else key.text.toString(), apiModel,
                ).also { it.verify() }
                Route.LOCAL -> DirectModel.local(port, localModel).also { it.verify() }
            }
            key = TextFieldState()
            provider = service
        }
    }

    fun disconnect() {
        val service = provider
        execute("Disconnecting") {
            key = TextFieldState()
            provider = null
            if (service is Account) service.logout()
        }
    }

    fun showEntry(d: Deal) {
        desk.selected = d.trade.id
        desk.drawer = Drawer.ASSISTANT
        goal = Goal.EXPLAIN
        preview = null
        reply = null
        message = null
        prompt.setTextAndPlaceCursorAtEnd("What changed at this entry?")
    }

    fun payload() = Prompts.make(
        goal, prompt.text.toString(), desk.source.text.toString(), desk.assessment.error?.message,
        if (goal != Goal.ANALYZE || desk.complete) desk.result else null, desk.current,
    )

    fun inspect() {
        message = null
        try { preview = if (preview == null) payload() else null }
        catch (e: IllegalArgumentException) { message = e.message }
    }

    fun send() {
        val service = provider ?: return
        val choice = goal
        val revision = desk.source.text.toString()
        val tick = desk.costs.tickSize
        val request = try { payload() }
        catch (e: IllegalArgumentException) {
            message = e.message
            return
        }
        if (preview != null && request != preview) {
            preview = request
            message = "The input changed. Review the updated request, then send again."
            return
        }
        execute("Waiting for ${service.label}") {
            val response = service.ask(request)
            currentCoroutineContext().ensureActive()
            val strategy = choice in setOf(Goal.WRITE, Goal.REPAIR)
            val code = if (strategy) Prompts.extract(response) else response
            val check = if (strategy) withContext(Dispatchers.Default) { validate(code, tick) } else null
            reply = Suggestion(code, service.label, choice, revision, check)
        }
    }

    fun paste(text: String) {
        try {
            val code = Prompts.extract(answer(text))
            require(code.length <= 32_768) { "Maximum strategy length is 32,768 characters." }
            reply = Suggestion(code, "Imported", Goal.WRITE, desk.source.text.toString(), validate(code, desk.costs.tickSize))
            message = null
        } catch (e: Exception) {
            message = e.message ?: "Expected one complete strategy"
        }
    }

    fun apply(item: Suggestion) {
        if (item.script == null || item.script.error != null || item.output.length > 32_768) return
        if (item.version != desk.source.text.toString()) {
            message = "Editor changed since this request. Copy the suggestion or generate a new one."
            return
        }
        lastDraft = item.version
        desk.editCode(item.output)
        desk.drawer = Drawer.STRATEGY
        desk.message("Draft opened · run it when ready")
    }

    fun restore() {
        lastDraft?.let(desk::editCode)
        lastDraft = null
    }

    fun record() {
        val active = recording
        if (active != null) {
            active.finish()
            return
        }
        val microphone = recorder() ?: return
        execute("Recording · up to ${RECORD_LIMIT}s") {
            recording = microphone
            val bytes = microphone.record()
            recording = null
            transcribe(bytes)
        }
    }

    fun import(path: Path) = execute("Reading audio") {
        transcribe(withContext(fileDispatcher) { Storage.read(path, VOICE_LIMIT) })
    }

    private suspend fun transcribe(bytes: ByteArray) {
        busy = "Transcribing on this device"
        try {
            val words = requireNotNull(speech).transcribe(bytes, language)
            val prior = prompt.text.toString().trim()
            prompt.setTextAndPlaceCursorAtEnd(if (prior.isBlank()) words else "$prior $words")
        } finally { bytes.fill(0) }
    }

    fun lock(pick: Pick, includeModel: Boolean) {
        val round = desk.round ?: return
        val agent = if (includeModel) provider ?: return else null
        if (round.isLocked || busy != null) return
        desk.perform(if (agent == null) "Locking decisions" else "Requesting an independent vote") {
            val response = agent?.ask(round.view.prompt)
            val choice = response?.let(Prompts::vote)
            currentCoroutineContext().ensureActive()
            // Once the audit file is written, publish its locked state even if the UI cancels.
            withContext(NonCancellable) {
                val saved = withContext(fileDispatcher) {
                    round.commit(pick, choice, agent?.label ?: "Offline")
                }
                if (desk.round === round) desk.lock = saved
            }
        }
    }

}
