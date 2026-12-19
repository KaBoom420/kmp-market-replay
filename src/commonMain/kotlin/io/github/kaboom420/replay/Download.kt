package io.github.kaboom420.replay

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.utils.io.readBuffer
import kotlinx.io.readByteArray
import okio.IOException

/** Shared engine with a fixed host per request and no session, cookies or credentials. */
internal val publicHttp by lazy {
    HttpClient {
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 12_000
            requestTimeoutMillis = 45_000
            socketTimeoutMillis = 30_000
        }
    }
}

internal suspend fun HttpResponse.bounded(limit: Int): ByteArray {
    require((contentLength() ?: 0L) <= limit) { "Unexpected response length" }
    val bytes = bodyAsChannel().readBuffer(limit.toLong() + 1L).readByteArray()
    require(bytes.size in 1..limit) { "Unexpected response length" }
    return bytes
}

internal class NotPublished(val name: String) : IOException("No published archive for $name")

/** Restricted to public USD-M files. No API key, account details or redirects. */
internal suspend fun download(relativePath: String, limit: Int): ByteArray {
    require(!relativePath.contains("..") && relativePath.all { it.isLetterOrDigit() || it in "_/.-" })
    val target = "https://data.binance.vision/data/futures/um/$relativePath"
    return publicHttp.prepareGet(target).execute { response ->
        when (val status = response.status.value) {
            200 -> response.bounded(limit)
            404 -> throw NotPublished(relativePath.substringAfterLast('/'))
            else -> throw IOException("Archive server returned HTTP $status")
        }
    }
}
