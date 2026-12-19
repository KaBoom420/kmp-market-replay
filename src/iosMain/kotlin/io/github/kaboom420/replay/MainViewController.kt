package io.github.kaboom420.replay

import androidx.compose.ui.window.ComposeUIViewController
import io.github.kaboom420.replay.ui.MarketReplay
import platform.UIKit.UIViewController

/** Entry point for the SwiftUI host. */
fun mainViewController(): UIViewController = ComposeUIViewController { MarketReplay() }
