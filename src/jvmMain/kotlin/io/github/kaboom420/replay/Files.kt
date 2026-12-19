package io.github.kaboom420.replay

import okio.Path
import okio.Path.Companion.toPath
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal actual suspend fun copyText(value: String) {
    java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(value), null)
}

/** Desktop-only file actions initiated by the local user. Never available to an MCP client. */
internal actual fun selectFile(title: String): Path? {
    val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
    return try {
        dialog.isVisible = true
        dialog.files.singleOrNull()?.absolutePath?.toPath()
    } finally {
        dialog.dispose()
    }
}

internal actual fun showDirectory(directory: Path) {
    require(Desktop.isDesktopSupported()) { "Open $directory in your file manager" }
    Desktop.getDesktop().open(JvmStorage.directory(directory.toFile().toPath()).toFile())
}

internal actual suspend fun writeBundle(file: Path, export: Export, check: () -> Unit) {
    val target = file.toFile().toPath()
    val root = JvmStorage.directory(target.parent)
    val part = Files.createTempFile(root, ".run-", ".zip.part")
    try {
        ZipOutputStream(Files.newOutputStream(part)).use { zip ->
            val out = BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8), 128 * 1024)
            export { name, emit ->
                check()
                zip.putNextEntry(ZipEntry(name))
                out.emit()
                out.flush()
                zip.closeEntry()
            }
        }
        Files.move(part, target)
    } finally {
        Files.deleteIfExists(part)
    }
}
