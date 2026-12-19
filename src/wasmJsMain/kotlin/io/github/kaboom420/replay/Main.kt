package io.github.kaboom420.replay

import androidx.compose.ui.window.ComposeViewport
import io.github.kaboom420.replay.ui.MarketReplay
import kotlinx.browser.document

fun main() {
    val root = requireNotNull(document.getElementById("replay"))
    document.getElementById("loading")?.remove()
    ComposeViewport(root) { MarketReplay() }
}
