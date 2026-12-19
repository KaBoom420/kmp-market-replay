package io.github.kaboom420.replay.ui

import java.io.File

internal actual fun applicationPath(): String? =
    System.getProperty("jpackage.app-path")?.takeIf { File(it).isFile }
