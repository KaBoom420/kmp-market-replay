package io.github.kaboom420.replay

import com.sun.net.httpserver.HttpServer
import io.github.kaboom420.replay.ai.*
import io.github.kaboom420.replay.engine.*
import io.github.kaboom420.replay.script.Pine
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.*

class AssistantTest {
    private val fakeToken = "test-fixture-not-a-key"

    @Test fun directApiIsExplicitAndStoresNothing() = runBlocking {
        var count = 0
        val api = DirectModel.api(fakeToken, "example-model") { url, token, body ->
            assertEquals("https", java.net.URI(url).scheme)
            assertEquals("api.openai.com", java.net.URI(url).host)
            assertEquals(fakeToken, token)
            if (count++ == 0) {
                assertNull(body)
                assertEquals("/v1/models/example-model", java.net.URI(url).path)
                Reply(200, """{"id":"example-model"}""")
            } else {
                assertEquals("/v1/responses", java.net.URI(url).path)
                assertEquals(false, body?.get("store")?.jsonPrimitive?.boolean)
                assertEquals("draft", body?.get("input")?.jsonPrimitive?.content)
                assertFalse(body.toString().contains(fakeToken))
                assertNull(body?.get("tools"))
                Reply(200, """{"status":"completed","output":[{"type":"reasoning","content":[]},
                    {"type":"message","content":[{"type":"output_text","text":"done"}]}]}""")
            }
        }
        api.verify()
        assertEquals("done", api.ask("draft"))
        assertEquals(2, count)
        val deny = DirectModel.api(fakeToken, "example-model") { _, _, _ -> Reply(401, fakeToken) }
        val error = assertFails { deny.ask("test") }
        assertFalse(error.message.orEmpty().contains(fakeToken))
        assertFails { DirectModel.api("invalid\nkeytoken", "m") }
        assertFails { DirectModel.api(fakeToken, "../host") }
        assertFails { DirectModel.local("80/redirect", "m") }
        Unit
    }

    @Test fun requestsAreLocalAndCredentialFree() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<String>()
        val failed = AtomicReference<Throwable?>()
        server.createContext("/v1/") { exchange ->
            try {
                assertNull(exchange.requestHeaders.getFirst("Authorization"))
                val path = exchange.requestURI.path
                requests += path
                val response = if (path.endsWith("models")) """{"data":[{"id":"local:test"}]}""" else {
                    val request = Json.parseToJsonElement(exchange.requestBody.reader().readText()).jsonObject
                    assertEquals("local:test", request.getValue("model").jsonPrimitive.content)
                    assertTrue(request["messages"].toString().contains("русский"))
                    """{"choices":[{"message":{"content":"SHORT"},"finish_reason":"stop"}]}"""
                }
                val bytes = response.encodeToByteArray()
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } catch (e: Throwable) {
                failed.set(e)
                exchange.sendResponseHeaders(500, -1)
            } finally { exchange.close() }
        }
        server.start()
        try {
            val model = DirectModel.local(server.address.port.toString(), "local:test")
            model.verify()
            assertEquals(Pick.SHORT, Prompts.vote(model.ask("русский")))
            assertEquals(listOf("/v1/models", "/v1/chat/completions"), requests)
        } finally {
            server.stop(0)
            failed.get()?.let { throw it }
        }
    }

    @Test fun insulatedCliLoginAndPrompt() = runBlocking {
        if (System.getProperty("os.name").startsWith("Windows")) return@runBlocking
        val folder = Files.createTempDirectory("replay-cli")
        try {
            scratch(folder) { root ->
                val mock = root.resolve("cli-double")
                val script = $$"""
                    #!/bin/sh
                    set -eu
                    test -z "${OPENAI_API_KEY-}${CODEX_API_KEY-}${GITHUB_TOKEN-}"
                    case "$1" in
                      login)
                        if [ "${2-}" = status ]; then
                            test -f "$CODEX_HOME/fixture"
                            cat "$CODEX_HOME/fixture" >&2
                        else
                            echo 'Signed in with your ChatGPT account' > "$CODEX_HOME/fixture"
                        fi;;
                      logout) echo 'Logged in using an API key' > "$CODEX_HOME/fixture";;
                      *)
                        echo "$*" | grep -q -- '--sandbox read-only'
                        echo "$*" | grep -q -- '--ephemeral'
                        echo "$*" | grep -q -- '--disable shell_tool'
                        echo "$*" | grep -q -- '--ignore-user-config'
                        if echo "$*" | grep -q 'PROMPT'; then exit 6; fi
                        while [ "$1" != '--output-last-message' ]; do shift; done
                        cat > "$2";;
                    esac
                """.trimIndent()
                Files.writeString(mock, script)
                check(mock.toFile().setExecutable(true))
                val ai = Subscription(root, mock.toString())
                runBlocking {
                    assertFails { ai.ask("hello") }
                    ai.connect()
                    assertEquals("PROMPT $(echo invalid)", ai.ask("PROMPT $(echo invalid)"))
                    val fixture = root.resolve("codex/fixture")
                    Files.writeString(fixture, " \u001b[1mLogged in using ChatGPT\u001b[0m\r\n")
                    assertEquals("hello", ai.ask("hello"))
                    for (status in listOf(
                        "", "Success", "Not logged in", "Logged in using access token",
                        "Logged in using workload identity", "Logged in using Amazon Bedrock AWS access keys",
                        "API key configured", "Logged in using ChatGPT\nLogged in using an API key",
                        "Not signed in with your ChatGPT account", "Logged in using ChatGPT (expired)",
                    )) {
                        Files.writeString(fixture, status)
                        assertFails { ai.ask("hello") }
                    }
                    ai.logout()
                    assertFails { ai.ask("hello") }
                    Files.list(root).use { assertEquals(2L, it.count()) }
                }
            }
        } finally { Files.delete(folder) }
    }

    @Test fun promptBoundariesAndVotes() {
        val source = Examples.rsi.code + "\n// private note"
        val r = Engine.run(Market.sample(), Request(Examples.average.code))
        val t = r.deals.first()
        val draft = Prompts.make(Goal.WRITE, "draft", source, result = r, deal = t)
        assertFalse(draft.contains("private note"))
        assertFalse(draft.contains(r.market.label))
        assertTrue(Prompts.make(Goal.REPAIR, "", source).contains("private note"))
        val trace = Prompts.make(Goal.EXPLAIN, "", source, result = r, deal = t)
        assertTrue(trace.contains(t.signal.guard))
        assertFalse(trace.contains("private note"))
        assertFalse(trace.contains("Metrics("))
        val fence = 96.toChar().toString().repeat(3)
        val code = Prompts.extract("An idea:\n${fence}pine\n$source\n$fence")
        Pine.compile(code)
        assertFails { Prompts.extract("${fence}a\nx\n$fence$fence") }
        assertFails { Prompts.vote("I choose SHORT, not LONG") }
        assertEquals(Pick.FLAT, Prompts.vote("flat\n"))
        assertTrue(similarityRequest("Найди похожие сделки на других монетах"))
        assertTrue(similarityRequest("Find similar entries"))
        assertFalse(similarityRequest("Close all positions"))
    }

    @Test fun optionalLocalSpeech() = runBlocking {
        val folder = System.getenv("REPLAY_SPEECH_TEST")?.let(Path::of) ?: return@runBlocking
        val dir = Files.createTempDirectory("voice-test")
        try {
            val voice = Speech(dir, folder.resolve("build/bin/whisper-cli"), folder.resolve("turbo.bin"))
            fun audio(name: String) = JvmStorage.read(folder.resolve("$name.wav"), Speech.MAX_BYTES)
            assertFails { voice.transcribe(byteArrayOf(1, 2), Language.AUTO) }
            val ru = voice.transcribe(audio("check-ru"), Language.RU)
            val en = voice.transcribe(audio("voice-check"), Language.EN)
            val find = voice.transcribe(audio("check-find"), Language.RU)
            assertTrue("скользящих средних" in ru.lowercase(), ru)
            assertTrue("moving averages" in en.lowercase(), en)
            assertTrue(similarityRequest(find), find)
            Files.list(dir).use { assertEquals(0L, it.count()) }
        } finally { Files.delete(dir) }
    }
}
