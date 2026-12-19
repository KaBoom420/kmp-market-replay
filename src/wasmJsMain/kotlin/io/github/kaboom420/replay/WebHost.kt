@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.github.kaboom420.replay

import kotlin.io.encoding.Base64
import kotlin.js.JsString
import kotlin.js.Promise
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.await
import okio.Path
import okio.Path.Companion.toPath

private fun copy(value: String): Promise<JsString> = js("""
    (async () => {
        try { await navigator.clipboard.writeText(value); return 'ok'; } catch { return ''; }
    })()
""")
internal actual suspend fun copyText(value: String) {
    check(copy(value).await().toString() == "ok") { "Select the text to copy it manually." }
}
internal actual val platformName: String get() = "Browser"
internal actual fun hostRoot(): Path = "market-replay".toPath()
internal actual val fileDispatcher: CoroutineDispatcher get() = Dispatchers.Default
internal actual fun memoryBudget(): Long = 680L shl 20
internal actual fun hostFiles(): Store = BrowserFiles

/** Small documents are local to the origin. ZIPs stay in a private, versioned Cache Storage bucket. */
private object BrowserFiles : Store {
    private const val PREFIX = "kmp-replay/1/"
    private fun key(file: Path): String = PREFIX + file.toString()
    private fun blobKey(file: Path) = "/.market-replay-data/v1/$file"
    override fun exists(path: Path): Boolean = hasItem(key(path))

    override fun list(directory: Path): List<Path> {
        val prefix = key(directory) + "/"
        return keys(prefix).lineSequence().filter { it.startsWith(prefix) && '/' !in it.removePrefix(prefix) }
            .map { it.removePrefix(PREFIX).toPath() }.toList().asReversed()
    }

    override fun read(file: Path, limit: Int): ByteArray {
        val text = requireNotNull(getItem(key(file))) { "Missing file ${file.name}" }
        require(text.length <= limit) { "Oversized ${file.name}" }
        return text.encodeToByteArray().also { require(it.size <= limit) }
    }
    override fun write(file: Path, bytes: ByteArray) {
        require(setItem(key(file), bytes.decodeToString(throwOnInvalidSequence = true))) {
            "Local storage unavailable or full. Export your work and free space for this site."
        }
    }
    override fun create(file: Path, bytes: ByteArray): Boolean {
        if (exists(file)) return false
        write(file, bytes)
        return true
    }
    override fun delete(file: Path) = removeItem(key(file))

    override suspend fun blob(file: Path, limit: Int): ByteArray {
        val bytes = loadBlob(blobKey(file), limit).await().toString()
        require(bytes.isNotEmpty()) { "Missing cached data for ${file.name}. Download the period again." }
        return Base64.decode(bytes).also { require(it.size <= limit) }
    }
    override suspend fun putBlob(file: Path, bytes: ByteArray) {
        val saved = storeBlob(blobKey(file), Base64.encode(bytes)).await().toString()
        require(saved == "ok") { "History cache unavailable. Use HTTPS or localhost and allow site storage." }
        write(file, bytes.size.toString().encodeToByteArray())
    }
}

private fun hasItem(key: String): Boolean = js("(() => { try { return localStorage.getItem(key) !== null; } catch { return false; } })()")
private fun getItem(key: String): String? = js("localStorage.getItem(key)")
private fun setItem(key: String, data: String): Boolean = js("""
    (() => {
        try {
            localStorage.setItem(key, data);
            return true;
        } catch { return false; }
    })()
""")
private fun removeItem(key: String): Unit = js("localStorage.removeItem(key)")
private fun keys(prefix: String): String = js("""
    (() => {
        try { return Object.keys(localStorage).filter(k => k.startsWith(prefix)).join('\n'); }
        catch { return ''; }
    })()
""")

private fun storeBlob(key: String, encoded: String): Promise<JsString> = js("""
    (async () => {
        try {
            const cache = await caches.open('market-replay-v1');
            const bytes = typeof Uint8Array.fromBase64 === 'function'
                ? Uint8Array.fromBase64(encoded)
                : Uint8Array.from(atob(encoded), c => c.charCodeAt(0));
            await cache.put(key, new Response(bytes));
            return 'ok';
        } catch { return ''; }
    })()
""")

private fun loadBlob(key: String, limit: Int): Promise<JsString> = js("""
    (async () => {
        try {
            const cache = await caches.open('market-replay-v1');
            const response = await cache.match(key);
            if (!response) return '';
            const data = await response.blob();
            if (data.size > limit) return '';
            const bytes = new Uint8Array(await data.arrayBuffer());
            if (typeof bytes.toBase64 === 'function') return bytes.toBase64();
            let text = '';
            for (let i = 0; i < bytes.length; i += 8192) text += String.fromCharCode(...bytes.subarray(i, i + 8192));
            return btoa(text);
        } catch { return ''; }
    })()
""")

private fun decompress(payload: String, size: Int): Promise<JsString> = js("""
    (async () => {
        try {
            const bytes = typeof Uint8Array.fromBase64 === 'function'
                ? Uint8Array.fromBase64(payload)
                : Uint8Array.from(atob(payload), c => c.charCodeAt(0));
            const input = new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate-raw')).getReader();
            const out = new Uint8Array(size);
            let current = 0;
            while (true) {
                const { done, value } = await input.read();
                if (done) break;
                if (current + value.byteLength > size) { await input.cancel(); return ''; }
                out.set(value, current);
                current += value.byteLength;
            }
            if (current !== size) return '';
            if (typeof out.toBase64 === 'function') return out.toBase64();
            let text = '';
            for (let i = 0; i < out.length; i += 8192) text += String.fromCharCode(...out.subarray(i, i + 8192));
            return btoa(text);
        } catch { return ''; }
    })()
""")

internal actual suspend fun inflateRaw(input: ByteArray, size: Int): ByteArray {
    val result = decompress(Base64.encode(input), size).await().toString()
    require(result.isNotEmpty()) { "Cannot read this archive. Use a browser with raw DEFLATE support." }
    return Base64.decode(result)
}

private fun offerDownload(name: String, encoded: String): Unit = js("""
    (() => {
        const bytes = typeof Uint8Array.fromBase64 === 'function'
            ? Uint8Array.fromBase64(encoded)
            : Uint8Array.from(atob(encoded), c => c.charCodeAt(0));
        const link = document.createElement('a');
        link.href = URL.createObjectURL(new Blob([bytes], {type:'application/zip'}));
        link.download = name;
        link.click();
        setTimeout(() => URL.revokeObjectURL(link.href), 30000);
    })()
""")
internal actual suspend fun saveReport(file: Path, bytes: ByteArray) = offerDownload(file.name, Base64.encode(bytes))
