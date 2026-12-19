package io.github.kaboom420.replay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.ai.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun CopyLink(d: Desk, value: String, description: String) {
    ToolButton(Lucide.Copy, description, n = 30) {
        d.scope.launch {
            try {
                copyText(value)
                d.message("Copied to clipboard")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                d.message("Clipboard unavailable. Select and copy the text instead.", true)
            }
        }
    }
}

@Composable
internal fun Payload(d: Desk, label: String, value: String, code: Boolean = true) {
    Column(Modifier.fillMaxWidth().background(canvas, corner(8)).border(1.dp, divider, corner(8)).padding(11.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(label, Modifier.weight(1f), subtle, 12, strong)
            CopyLink(d, value, "Copy $label")
        }
        V(5)
        SelectionContainer {
            T(value, Modifier.fillMaxWidth().heightIn(max = 275.dp).verticalScroll(rememberScrollState()),
                ink, 12, code = code, lines = Int.MAX_VALUE)
        }
    }
}

@Composable
private fun Credentials(a: Assistant, enabled: Boolean) {
    if (desktop) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (method in Route.entries) {
                Action(method.title, modifier = Modifier.weight(1f), active = a.route == method, enabled = enabled,
                    border = outline, height = 32, size = 12) {
                    a.route = method
                    a.message = null
                    a.key = TextFieldState()
                }
            }
        }
        V(10)
    }
    when (a.route) {
        Route.ACCOUNT -> T("Use your ChatGPT plan through the Codex CLI. Sign in once in your browser. Plan limits apply.",
            color = subtle, size = 12, lines = 6)
        Route.API -> {
            T("Use your own OpenAI key. Billed separately by OpenAI. The app keeps the key in memory for this session.",
                color = subtle, size = 12, lines = 6)
            if (desktop) Toggle("Read OPENAI_API_KEY", a.useEnv, enabled) {
                a.useEnv = it
                a.key = TextFieldState()
            }
            if (!a.useEnv) {
                V(8)
                T("OpenAI API key", color = subtle, size = 12, weight = medium)
                V(6)
                BasicSecureTextField(a.key, Modifier.fillMaxWidth().heightIn(min = 36.dp)
                    .background(canvas, corner()).border(1.dp, outline, corner())
                    .semantics { contentDescription = "OpenAI API key" }.testTag("api-key")
                    .padding(10.dp), enabled = enabled, textObfuscationMode = TextObfuscationMode.Hidden,
                    cursorBrush = SolidColor(mint), textStyle = TextStyle(color = ink, fontFamily = mono, fontSize = 13.sp))
            }
            V(9)
            Input("Model", a.apiModel, Modifier.fillMaxWidth(), enabled = enabled) { a.apiModel = it }
        }
        Route.LOCAL -> {
            T("Use an OpenAI-compatible server on this computer at 127.0.0.1. No API key is sent.",
                color = subtle, size = 12, lines = 5)
            V(10)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Input("Port", a.port, Modifier.width(74.dp), enabled = enabled) { a.port = it }
                Input("Model ID", a.localModel, Modifier.weight(1f), placeholder = "Model name", enabled = enabled) { a.localModel = it }
            }
        }
    }
    V(13)
    Button(when (a.route) {
        Route.ACCOUNT -> "Connect ChatGPT"
        Route.API -> "Connect with API key"
        Route.LOCAL -> "Connect local model"
    }, Lucide.Plug, Modifier.fillMaxWidth(), enabled, "connect-model", onClick = a::connect)
}

@Composable
private fun Voice(a: Assistant, enabled: Boolean) {
    val speech = a.speech
    if (speech == null) {
        T("For voice input, use dictation on your keyboard. Review the text before sending it.", color = dim, size = 12, lines = 4)
    } else if (speech.ready) {
        val active = a.recording != null
        Row(verticalAlignment = Alignment.CenterVertically) {
            Action(if (active) "Finish" else "Dictate", if (active) Lucide.Square else Lucide.Mic,
                color = if (active) red else mint, border = outline, enabled = enabled || active,
                tag = "record", height = 31, onClick = a::record)
            H(5)
            ToolButton(Lucide.FileAudio, "Transcribe a WAV file", n = 31, enabled = enabled) {
                Library.choose("Open a WAV recording")?.let(a::import)
            }
            Spacer(Modifier.weight(1f))
            Action(a.language.code.uppercase(), Lucide.Languages, color = subtle, height = 31,
                tip = "Change recognition language", border = outline, enabled = enabled) {
                a.language = Language.entries[(a.language.ordinal + 1) % Language.entries.size]
            }
        }
        V(7)
        T("Speech stays on this device. Review the transcript before sending.", color = dim, size = 12, lines = 4)
    } else {
        val uri = LocalUriHandler.current
        Action("Set up offline dictation", Lucide.Mic, color = blue, height = 31) {
            uri.openUri("https://github.com/KaBoom420/kmp-market-replay/blob/v$APP_VERSION/docs/assistant.md#offline-dictation")
        }
    }
}

@Composable
private fun Proposal(d: Desk, item: Suggestion) {
    val a = d.assistant
    V(15)
    Payload(d, item.author, item.output, code = item.script != null)
    val validation = item.script ?: return
    V(9)
    val error = validation.error
    T(error?.message ?: "Validated  ·  ${validation.name}", color = if (error == null) mint else gold, size = 12, lines = 8)
    if (error == null) {
        V(10)
        Button("Open in editor", Lucide.FileCode, Modifier.fillMaxWidth(), tag = "apply-draft") { a.apply(item) }
        V(6)
        T("Replaces the draft. No test starts until you run it.", color = dim, size = 12, lines = 3)
    }
}

@Composable
internal fun AssistantPanel(d: Desk) {
    val a = d.assistant
    val enabled = a.busy == null
    val uri = LocalUriHandler.current
    PaneTitle("Assistant", Lucide.Sparkles, violet, { d.drawer = if (d.small) null else Drawer.STRATEGY }) {
        ToolButton(Lucide.BookOpen, "Assistant guide", n = 30) {
            uri.openUri("https://github.com/KaBoom420/kmp-market-replay/blob/v$APP_VERSION/docs/assistant.md")
        }
        if (desktop) ToolButton(Lucide.Unplug, "MCP integration", n = 30) { d.modal = Modal.INTEGRATIONS }
    }
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp)) {
        val provider = a.provider
        if (browser) {
            Subtitle("Use your own assistant")
            V(8)
            T("Copy a prompt into your AI tool, then paste its strategy here. This web app never requests an API key.",
                color = subtle, lines = 5)
        } else if (provider == null) Credentials(a, enabled) else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Glyph(Lucide.CircleCheck, mint, 16)
                H(9)
                T(provider.label, Modifier.weight(1f), ink, weight = strong, lines = 2)
                ToolButton(Lucide.Unplug, if (provider is Account) "Sign out of this profile" else "Disconnect",
                    enabled = enabled, onClick = a::disconnect)
            }
        }
        V(14)
        Rule()
        V(12)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Goal.entries.forEach { goal ->
                Nav(goal.title, a.goal == goal, height = 34, tag = "ask-${goal.name}") {
                    a.goal = goal
                    a.preview = null
                    a.message = null
                }
            }
        }
        V(11)
        EntryBox(a.prompt, "Prompt", Modifier.fillMaxWidth().heightIn(min = 100.dp),
            placeholder = when (a.goal) {
                Goal.WRITE -> "Describe your entries, exits and risk rules…"
                Goal.REPAIR -> "What should change in your draft?"
                Goal.EXPLAIN -> "Ask about the selected entry…"
                Goal.ANALYZE -> "Which assumptions deserve a second look?"
            }, tag = "prompt", multiline = true, enabled = enabled)
        V(9)
        Voice(a, enabled)
        if (similarityRequest(a.prompt.text.toString())) {
            val r = d.result
            val item = d.current ?: r?.deals?.getOrNull(r.countAt(d.revealed) - 1)
            V(8)
            Action(item?.let { "Find cases like ${it.trade.id}" } ?: "Select an entry first", Lucide.ScanSearch,
                Modifier.fillMaxWidth(), mint, border = outline, enabled = item != null && enabled && d.busy == null) {
                if (item != null) {
                    d.selected = item.trade.id
                    d.find(item)
                }
            }
            T("Local search · no model required", color = dim, size = 12)
        }
        V(14)
        T(a.goal.attachment, color = subtle, size = 12, lines = 4)
        V(9)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action(if (a.preview == null) "Preview" else "Hide", Lucide.Eye, Modifier.weight(1f),
                border = outline, enabled = enabled, tag = "preview", onClick = a::inspect)
            if (provider != null) Button("Send", Lucide.Send, Modifier.weight(1f), enabled, "send", onClick = a::send)
        }
        a.preview?.let { preview ->
            V(10)
            Payload(d, "Request", preview)
        }
        if (a.busy != null) {
            V(8)
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(a.busy.orEmpty(), Modifier.weight(1f), mint, size = 12, lines = 3)
                Action("Cancel", color = red, onClick = a::stop)
            }
        }
        a.message?.let { V(10); T(it, color = gold, lines = 8) }
        if (a.lastDraft != null) {
            V(9)
            Action("Restore previous draft", Lucide.Undo2, color = blue, onClick = a::restore)
        }
        if (a.goal == Goal.WRITE || a.goal == Goal.REPAIR) {
            var manual by remember { mutableStateOf(browser) }
            val code = remember { TextFieldState() }
            V(8)
            Action("Paste a generated strategy", Lucide.ClipboardPaste, color = subtle, tag = "paste") { manual = !manual }
            if (manual) {
                V(7)
                EntryBox(code, "Assistant reply", Modifier.fillMaxWidth(), "Full strategy…", multiline = true, code = true)
                V(8)
                Action("Check syntax", Lucide.FileCheck, color = mint, border = outline) { a.paste(code.text.toString()) }
            }
        }
        a.reply?.let { item ->
            Proposal(d, item)
            LaunchedEffect(item) { withFrameNanos {}; scroll.animateScrollTo(scroll.maxValue) }
        }
    }
}
