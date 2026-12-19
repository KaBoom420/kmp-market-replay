package io.github.kaboom420.replay.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.composables.icons.lucide.*
import io.github.kaboom420.replay.*
import kotlinx.serialization.json.*

/** The complete replay and paper-trading workbench. Compose this once per application. */
@Composable
fun MarketReplay() {
    val scope = rememberCoroutineScope()
    val desk = remember(scope) { Desk(scope, pairs = PairTabs.restore()) }
    if (!desktop) {
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
            desk.playing = false
            desk.station.pauseAll()
        }
    }
    LaunchedEffect(desk) { desk.start() }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        AppContent(desk)
    }
}

@Composable
internal fun AppContent(d: Desk) {
    WorkspaceSurface(d, { tool ->
        when (tool) {
            Drawer.STRATEGY -> StrategyPanel(d)
            Drawer.ASSISTANT -> AssistantPanel(d)
            Drawer.TRADE -> Inspect(d, d.assistant::showEntry)
            Drawer.COMPARE -> ComparePanel(d)
            Drawer.VALIDATE -> ValidationPanel(d)
            Drawer.MATCHES -> MatchesPanel(d)
        }
    }, { item -> Dialogs(d, item) { Integrations(d) } }, { Game(d) })
}

internal expect fun applicationPath(): String?
private val formatted = Json { prettyPrint = true }

@Composable
private fun Integrations(d: Desk) {
    val uri = LocalUriHandler.current
    Sheet("Model Context Protocol", { d.modal = null }, width = 548) {
        T("Let a local AI client check strategies, run historical tests and inspect their results. " +
            "The server uses the desktop cache. It never submits orders, saves drafts or starts forward tests.",
            color = subtle, lines = 9)
        V(14)
        Subtitle("Desktop · standard input and output")
        V(8)
        val command = remember { applicationPath() }
        val example = remember(command) {
            val file = command ?: "/absolute/path/to/MarketReplay"
            val settings = buildJsonObject {
                putJsonObject("mcpServers") {
                    putJsonObject("market-replay") {
                        put("command", file)
                        putJsonArray("args") { add("--mcp") }
                    }
                }
            }
            formatted.encodeToString(JsonObject.serializer(), settings)
        }
        Payload(d, "JSON configuration", example)
        V(10)
        if (command == null) {
            T("Use the full path of the installed desktop launcher on your computer.", color = gold, lines = 4)
            V(9)
        }
        T("Only enable this server for a client you trust. Requests can pass strategy text and numerical results " +
            "to that client. The app does not open a port.", color = dim, size = 12, lines = 7)
        V(12)
        Row(Modifier.fillMaxWidth()) {
            Action("Setup guide", Lucide.BookOpen, color = blue, border = outline) {
                uri.openUri("https://github.com/KaBoom420/kmp-market-replay/blob/v$APP_VERSION/docs/mcp.md")
            }
        }
        V(3)
    }
}
