package io.github.kaboom420.replay.ai

import io.github.kaboom420.replay.bounded
import io.github.kaboom420.replay.browser
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException

// No shell, browser login credentials or embedded API keys on portable targets.
internal actual fun account(): Account? = null
internal actual fun recorder(): Recorder? = null
internal actual fun transcriber(): Transcriber? = null
internal actual fun apiEnvironment(): String? = null
internal actual fun initialLanguage(): Language = Language.AUTO

internal actual val directEndpoint: Endpoint = Endpoint { url, bearer, content ->
    check(!browser) { "The browser app never accepts a private API key." }
    require(bearer != null && url.startsWith("https://api.openai.com/v1/")) { "Use HTTPS on a phone." }
    val client = HttpClient {
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 8_000
            requestTimeoutMillis = if (content == null) 10_000 else 150_000
        }
    }
    try {
        client.prepareRequest(url) {
            accept(ContentType.Application.Json)
            bearerAuth(bearer)
            if (content != null) {
                method = HttpMethod.Post
                contentType(ContentType.Application.Json)
                setBody(content.toString())
            }
        }.execute { res ->
            Reply(res.status.value, if (!res.status.isSuccess()) "" else res.bounded(2_000_000).decodeToString())
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        error("Unable to reach the model service.")
    } finally {
        client.close()
    }
}
