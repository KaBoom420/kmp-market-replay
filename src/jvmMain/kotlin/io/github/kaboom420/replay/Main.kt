package io.github.kaboom420.replay

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.kaboom420.replay.resources.Res
import io.github.kaboom420.replay.resources.app_icon
import io.github.kaboom420.replay.ui.AppContent
import org.jetbrains.compose.resources.painterResource
import io.github.kaboom420.replay.ui.Desk
import io.github.kaboom420.replay.ui.PairTabs
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import kotlinx.coroutines.launch

/** Desktop launcher. Headless commands never initialize a window. */
fun main(args: Array<String>) {
    when (args.firstOrNull()) {
        null -> desktopApplication()
        "--mcp" -> io.github.kaboom420.replay.mcp.serve()
        "--prepare" -> Prepare.main(args.drop(1).toTypedArray())
        "--help" -> println("MarketReplay [--mcp | --prepare SYMBOLS START UNTIL [--funding] [--filters] [--offline]]")
        else -> error("Unknown command. Run MarketReplay --help.")
    }
}

private fun desktopApplication() = application {
    val scope = rememberCoroutineScope()
    val desk = remember { Desk(scope, pairs = PairTabs.restore()) }
    var closing by remember { mutableStateOf(false) }
    val screen = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
    val state = rememberWindowState(width = minOf(1480, screen.width - 44).coerceAtLeast(420).dp,
        height = minOf(920, screen.height - 70).coerceAtLeast(360).dp)
    Window(title = "Market Replay $APP_VERSION", state = state, icon = painterResource(Res.drawable.app_icon), onCloseRequest = {
        if (!closing) {
            closing = true
            desk.cancel()
            desk.assistant.stop()
            scope.launch {
                try { desk.station.shutdown() }
                finally { exitApplication() }
            }
        }
    }) {
        LaunchedEffect(window) {
            window.minimumSize = Dimension(370, 340)
            desk.start()
        }
        AppContent(desk)
    }
}
