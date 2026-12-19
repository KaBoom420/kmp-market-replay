package io.github.kaboom420.replay

import android.content.Context
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import okio.Path
import okio.Path.Companion.toPath

private lateinit var application: Context

internal actual suspend fun copyText(value: String) {
    val service = application.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    service.setPrimaryClip(android.content.ClipData.newPlainText("Market Replay", value))
}

/** Bind a sandboxed application directory before creating the first window. */
fun initializeReplay(context: Context) {
    application = context.applicationContext
}
internal actual val platformName: String get() = "Android"
internal actual fun hostRoot(): Path = application.filesDir.absolutePath.toPath() / "market-replay"

internal actual suspend fun saveReport(file: Path, bytes: ByteArray) {
    if (Build.VERSION.SDK_INT < 29) {
        val root = application.getExternalFilesDir(null)?.absolutePath?.toPath()
        Storage.save(root?.resolve(file.name) ?: file, bytes)
        return
    }
    val resolver = application.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, file.name)
        put(MediaStore.Downloads.MIME_TYPE, "application/zip")
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val target = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    try {
        requireNotNull(resolver.openOutputStream(target)).use { it.write(bytes) }
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        check(resolver.update(target, values, null, null) == 1) { "Cannot finish the export" }
    } catch (e: Exception) {
        resolver.delete(target, null, null)
        throw e
    }
}
