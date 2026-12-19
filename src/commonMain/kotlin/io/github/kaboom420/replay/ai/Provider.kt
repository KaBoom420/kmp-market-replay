package io.github.kaboom420.replay.ai

import kotlinx.serialization.json.*

/** A prompt is written only as a result of an explicit UI action. No application tools are exposed. */
internal interface Provider {
    val label: String
    suspend fun ask(prompt: String): String
}

internal fun answer(text: String): String {
    val trimmed = text.trim()
    require(trimmed.isNotBlank()) { "Empty response. Try a different model or a shorter prompt." }
    require(trimmed.length <= 60_000) { "Response exceeds 60,000 characters." }
    return trimmed
}

internal data class Reply(val status: Int, val body: String)

/** No redirect, inherited URL proxy, auth in URLs or verbose HTTP error messages. */
internal fun interface Endpoint {
    suspend fun request(url: String, bearer: String?, content: JsonObject?): Reply
}
internal expect val directEndpoint: Endpoint

/**
 * OpenAI Responses with caller-supplied API key or a loopback Chat Completions server.
 * Both routes are fixed. A local model can never receive the OpenAI key.
 *
 * @see <a href="https://developers.openai.com/api/reference/resources/responses/methods/create/">Responses</a>
 */
internal class DirectModel private constructor(
    private val base: String,
    private val model: String,
    private val key: String?,
    private val endpoint: Endpoint,
) : Provider {
    private val local get() = key == null
    override val label = (if (local) "Local " else "OpenAI ") + model.replace(Regex("[^A-Za-z0-9._/-]"), "-").take(50)

    private suspend fun call(path: String, data: JsonObject? = null): JsonObject {
        val reply = endpoint.request(base + path, key, data)
        check(reply.status in 200..299) {
            when (reply.status) {
                401, 403 -> "Access denied. Verify the key and model access."
                404 -> "Endpoint or model unavailable. Verify the model ID."
                429 -> "Rate limit or quota reached. No automatic retry."
                else -> "Model service returned HTTP ${reply.status}."
            }
        }
        return try {
            Json.parseToJsonElement(reply.body).jsonObject
        } catch (_: Exception) {
            error("Model service returned invalid JSON.")
        }
    }

    /** Test connectivity without making a generation request or sending a strategy. */
    suspend fun verify() {
        if (local) {
            val ids = call("models")["data"] as? JsonArray
            check(ids?.any { (it as? JsonObject)?.value("id") == model } == true) {
                "This model isn't listed by the local server. Copy an exact ID from /v1/models."
            }
        } else {
            check(call("models/$model").value("id") == model) { "The server did not confirm this model." }
        }
    }

    override suspend fun ask(prompt: String): String {
        require(prompt.isNotBlank() && prompt.length <= 96_000) { "Prompt length is outside 1–96,000 characters." }
        return if (local) {
            val result = call("chat/completions", buildJsonObject {
                put("model", model)
                put("stream", false)
                put("max_tokens", 4096)
                putJsonArray("messages") {
                    addJsonObject { put("role", "user"); put("content", prompt) }
                }
            })
            val choice = (result["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
            check(choice?.value("finish_reason") != "length") { "Local generation reached its limit. Simplify the request." }
            answer((choice?.get("message") as? JsonObject)?.value("content").orEmpty())
        } else {
            val result = call("responses", buildJsonObject {
                put("model", model)
                put("input", prompt)
                put("store", false)
                put("max_output_tokens", 8192)
            })
            check(result.value("status") == "completed") { "Generation was incomplete. Simplify the request." }
            val items = result["output"] as? JsonArray ?: error("No output was returned.")
            answer(items.filterIsInstance<JsonObject>().filter { it.value("type") == "message" }
                .flatMap { (it["content"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>() }
                .filter { it.value("type") == "output_text" }.joinToString("\n") { it.value("text").orEmpty() })
        }
    }

    companion object {
        const val DEFAULT_MODEL = "gpt-6-luna"
        private fun clean(model: String, extra: String = ""): String {
            val id = model.trim()
            require(id.length in 1..160 && id.all { it.isLetterOrDigit() && it.code < 128 || it in "._-$extra" } &&
                ".." !in id && id != ".") { "Enter a valid model name." }
            return id
        }

        fun api(key: String, model: String, endpoint: Endpoint = directEndpoint): DirectModel {
            val secret = key.trim()
            require(secret.length in 12..1000 && secret.all { it.code in 33..126 }) { "Enter an OpenAI API key." }
            return DirectModel("https://api.openai.com/v1/", clean(model), secret, endpoint)
        }

        fun local(port: String, model: String, endpoint: Endpoint = directEndpoint): DirectModel {
            val number = port.toIntOrNull()
            require(number != null && number in 1..65535) { "Enter a valid local port." }
            return DirectModel("http://127.0.0.1:$number/v1/", clean(model, ":/"), null, endpoint)
        }
    }
}

private fun JsonObject.value(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
