package io.github.kaboom420.replay.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.net.SocketTimeoutException

internal actual val directEndpoint: Endpoint = Endpoint { url, bearer, content ->
    runInterruptible(Dispatchers.IO) {
        val conn = URI(url).toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            conn.connectTimeout = 8_000
            conn.readTimeout = if (content == null) 10_000 else 150_000
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.setRequestProperty("Accept", "application/json")
            bearer?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            if (content != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                val payload = content.toString().encodeToByteArray()
                conn.setFixedLengthStreamingMode(payload.size)
                conn.outputStream.use { it.write(payload) }
            }
            val status = conn.responseCode
            // Avoid echoing provider error bodies or request headers into the UI.
            val bytes = if (status !in 200..299) byteArrayOf()
                else conn.getInputStream().use { it.readNBytes(2_000_001) }
            require(bytes.size <= 2_000_000) { "Provider returned an oversized response." }
            Reply(status, bytes.decodeToString())
        } catch (_: SocketTimeoutException) {
            error("Model request timed out. Check the service and try again.")
        } catch (_: IOException) {
            error("Cannot reach the model service. Check the connection.")
        } finally {
            conn.disconnect()
        }
    }
}
