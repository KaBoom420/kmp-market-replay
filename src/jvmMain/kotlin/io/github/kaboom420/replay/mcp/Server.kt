package io.github.kaboom420.replay.mcp

import io.github.kaboom420.replay.APP_VERSION
import io.github.kaboom420.replay.script.ScriptError
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

private const val VERSION = "2026-07-28"
private const val NS = "io.modelcontextprotocol/"
private const val MAX_BYTES = 192 * 1024
private val legacy = listOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")
private val supported = buildJsonArray { add(VERSION); legacy.forEach { add(it) } }
private val product = buildJsonObject { put("name", "kmp-market-replay"); put("version", APP_VERSION) }
private val capabilities = buildJsonObject { putJsonObject("tools") { put("listChanged", false) } }
private val catalog = buildJsonObject { putJsonArray("tools") { toolsByName.values.forEach { add(it.schema()) } } }
private val empty = buildJsonObject {}
private val invalidFrame = buildJsonArray {}
private val jsonNumber = Regex("-?(0|[1-9][0-9]*)([.][0-9]+)?([Ee][+-]?[0-9]+)?")

// JsonElement also accepts some unquoted tokens. Do not treat them as protocol values.
private fun validLiterals(element: JsonElement): Boolean = when (element) {
    is JsonObject -> element.values.all(::validLiterals)
    is JsonArray -> element.all(::validLiterals)
    is JsonPrimitive -> element.isString || element == JsonNull ||
        element.content in setOf("true", "false") || jsonNumber.matches(element.content)
}
private fun JsonObject.str(name: String): String? =
    (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun errorReply(id: JsonElement?, code: Int, message: String, data: JsonObject? = null) = buildJsonObject {
    put("jsonrpc", "2.0")
    put("id", id ?: JsonNull)
    putJsonObject("error") {
        put("code", code)
        put("message", message)
        if (data != null) put("data", data)
    }
}

private fun success(id: JsonElement, data: JsonObject, modern: Boolean) = buildJsonObject {
    put("jsonrpc", "2.0")
    put("id", id)
    putJsonObject("result") {
        if (modern) put("resultType", "complete")
        for ((key, value) in data) put(key, value)
    }
}

private fun content(value: JsonObject, failed: Boolean = false) = buildJsonObject {
    put("isError", failed)
    putJsonArray("content") {
        addJsonObject { put("type", "text"); put("text", value.toString()) }
    }
    put("structuredContent", value)
}

private fun failure(message: String) = content(buildJsonObject { put("error", message.take(400)) }, true)

/**
 * The modern protocol carries its version on every request. Legacy clients instead
 * negotiate a version once via initialize. The simulation API itself is stateless.
 *
 * @see <a href="https://modelcontextprotocol.io/specification/2026-07-28/server/discover">Discovery</a>
 * @see <a href="https://modelcontextprotocol.io/specification/2025-11-25/basic/lifecycle">Legacy lifecycle</a>
 */
internal class Protocol(
    private val simulator: Simulation = Simulation(),
    private val timeoutMs: Long = 120_000L,
) {
    @Volatile private var initialized = false
    private val execution = Mutex()

    suspend fun handle(msg: JsonObject): JsonObject? {
        val id = msg["id"]
        val method = msg.str("method")
        if (msg.str("jsonrpc") != "2.0" || method.isNullOrBlank())
            return errorReply(null, -32600, "Invalid Request")
        if (id == null) return null
        if (id !is JsonPrimitive || (!id.isString && id.longOrNull == null) || id.content.length > 256)
            return errorReply(null, -32600, "Invalid request ID")
        val params = (msg["params"] ?: empty) as? JsonObject ?: return errorReply(id, -32602, "Expected params object")
        val meta = (params["_meta"] ?: empty) as? JsonObject ?: return errorReply(id, -32602, "Invalid metadata")
        val version = meta.str("${NS}protocolVersion")
        val modern = version != null || "${NS}protocolVersion" in meta || "${NS}clientCapabilities" in meta
        if (method == "initialize" && !modern) {
            val requested = params.str("protocolVersion")
                ?: return errorReply(id, -32602, "Missing protocolVersion")
            if (initialized) return errorReply(id, -32600, "Already initialized")
            initialized = true
            return success(id, buildJsonObject {
                put("protocolVersion", requested.takeIf { it in legacy } ?: legacy.first())
                put("capabilities", capabilities)
                put("serverInfo", product)
            }, false)
        }
        if (modern) {
            if (version == null || meta["${NS}clientCapabilities"] !is JsonObject)
                return errorReply(id, -32602, "Version and client capabilities are required")
            if (version != VERSION) return errorReply(id, -32022, "Unsupported protocol version", buildJsonObject {
                put("requested", version.take(128))
                put("supported", supported)
            })
        } else if (!initialized && method != "ping") {
            return errorReply(id, -32602, "Include per-request MCP metadata or initialize a legacy session")
        }
        val payload = when (method) {
            "server/discover" -> buildJsonObject {
                put("supportedVersions", supported)
                put("capabilities", capabilities)
                putJsonObject("_meta") { put("${NS}serverInfo", product) }
            }
            "ping" -> empty
            "tools/list" -> {
                if ("cursor" in params) return errorReply(id, -32602, "This server has only one page of tools")
                catalog
            }
            "tools/call" -> {
                val name = params.str("name")
                if (name == null || name !in toolsByName) return errorReply(id, -32602, "Unknown tool")
                val args = (params["arguments"] ?: empty) as? JsonObject
                    ?: return errorReply(id, -32602, "Expected arguments object")
                call(name, args)
            }
            else -> return errorReply(id, -32601, "Method not found")
        }
        return success(id, payload, modern)
    }

    private suspend fun call(name: String, args: JsonObject): JsonObject = try {
        execution.withLock {
            // The budget starts once this call holds the engine, so time spent queued behind
            // another simulation is not reported as a slow simulation. All expensive engine
            // loops check the request context. No two large archives are held at once.
            withTimeout(timeoutMs) {
                val result = simulator.call(name, args)
                currentCoroutineContext().ensureActive()
                content(result)
            }
        }
    } catch (_: TimeoutCancellationException) {
        failure("The local simulation exceeded its time budget. Use a smaller history.")
    } catch (e: CancellationException) {
        throw e
    } catch (e: ScriptError) {
        content(buildJsonObject {
            put("valid", false)
            put("line", e.line)
            put("column", e.column)
            put("error", e.detail.take(350))
        }, true)
    } catch (e: IllegalArgumentException) {
        failure(e.message ?: "Check the strategy or its parameters.")
    } catch (_: Exception) {
        failure("The local test did not complete. Check the cached dates, inputs and execution settings.")
    }
}

/** Limit bytes before decoding, and depth before parsing. Drain an oversized frame up to its newline. */
private class Frames(input: InputStream) {
    private val stream = BufferedInputStream(input)
    private val bytes = ByteArray(MAX_BYTES)

    fun next(): JsonElement? {
        var n = 0
        var tooLong = false
        while (true) {
            val c = stream.read()
            if (c == -1 && n == 0) return null
            if (c == -1 || c == 10) break
            if (n < bytes.size) bytes[n++] = c.toByte() else tooLong = true
        }
        if (tooLong) return invalidFrame
        return try {
            val text = bytes.decodeToString(0, n, throwOnInvalidSequence = true)
            var depth = 0
            var literal = false
            var escaped = false
            for (c in text) {
                if (escaped) escaped = false
                else if (c == '\\' && literal) escaped = true
                else if (c == '"') literal = !literal
                else if (!literal && (c == '[' || c == '{') && ++depth > 32) return invalidFrame
                else if (!literal && (c == ']' || c == '}')) depth--
            }
            Json.parseToJsonElement(text).takeIf(::validLiterals) ?: invalidFrame
        } catch (_: Exception) {
            invalidFrame
        }
    }
}

/**
 * Newline-delimited UTF-8 JSON-RPC over local stdio. Stdout carries only protocol data.
 * Reading is independent of the worker, so ping and cancellation remain responsive.
 *
 * @see <a href="https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/stdio">Stdio</a>
 */
internal fun serve(input: InputStream = System.`in`, output: OutputStream = System.out, api: Protocol = Protocol()) =
    runBlocking(Dispatchers.IO) {
        val reader = Frames(input)
        val active = ConcurrentHashMap<JsonElement, Job>()
        val writer = Mutex()
        suspend fun emit(msg: JsonObject?) {
            if (msg == null) return
            val data = (msg.toString() + "\n").encodeToByteArray()
            writer.withLock {
                output.write(data)
                output.flush()
            }
        }
        while (isActive) {
            val request = reader.next() ?: break
            if (request !is JsonObject) {
                emit(if (request === invalidFrame) errorReply(null, -32700, "Parse error")
                    else errorReply(null, -32600, "Invalid Request"))
                continue
            }
            val method = request.str("method")
            val id = request["id"]
            when {
                id == null && method == "notifications/cancelled" && request.str("jsonrpc") == "2.0" -> {
                    val key = (request["params"] as? JsonObject)?.get("requestId")
                    if (key != null) active[key]?.cancel()
                }
                id != null && id in active.keys -> emit(errorReply(id, -32600, "Duplicate request ID"))
                method != "tools/call" || id == null -> emit(api.handle(request))
                active.size >= 4 -> emit(errorReply(id, -32603, "Local queue is full. Retry after a call finishes."))
                else -> {
                    val job = launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
                        val response = api.handle(request)
                        ensureActive()
                        emit(response)
                    }
                    active[id] = job
                    job.invokeOnCompletion { active.remove(id, job) }
                    job.start()
                }
            }
        }
    }
