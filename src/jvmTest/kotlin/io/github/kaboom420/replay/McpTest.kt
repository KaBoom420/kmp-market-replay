package io.github.kaboom420.replay

import io.github.kaboom420.replay.mcp.Protocol
import io.github.kaboom420.replay.mcp.Simulation
import io.github.kaboom420.replay.mcp.serve
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okio.Path.Companion.toPath
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import kotlin.test.*

class McpTest {
    @get:Rule val folder = TemporaryFolder()
    private val meta = """"_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28","io.modelcontextprotocol/clientCapabilities":{}}"""
    private fun protocol(timeoutMs: Long = 120_000L) = Protocol(Simulation(Archive(folder.root.path.toPath()) { _, _ ->
        fail("No network calls from MCP")
    }), timeoutMs)
    private fun parse(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun msg(params: String = meta, method: String = "server/discover", id: String = "1") =
        parse("""{"jsonrpc":"2.0","id":$id,"method":"$method","params":{$params}}""")
    private fun call(tool: String, args: String, id: Int = 1) =
        msg("""$meta,"name":"$tool","arguments":{$args}""", "tools/call", id.toString())

    private fun JsonObject.result() = getValue("result").jsonObject
    private fun JsonObject.code() = getValue("error").jsonObject.getValue("code").jsonPrimitive.int
    private fun JsonObject.structured(failed: Boolean = false): JsonObject {
        val data = result()
        assertEquals(failed, data.getValue("isError").jsonPrimitive.boolean)
        val text = data.getValue("content").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content
        return data.getValue("structuredContent").jsonObject.also { assertEquals(it, parse(text)) }
    }

    @Test fun versionDiscoveryRequiresPerRequestCapabilitiesAndSupportsLegacy() = runBlocking {
        val api = protocol()
        val discovery = api.handle(msg())!!.result()
        assertEquals("complete", discovery.getValue("resultType").jsonPrimitive.content)
        assertTrue("tools" in discovery.getValue("capabilities").jsonObject)
        assertEquals(-32022, api.handle(msg(meta.replace("2026-07-28", "2099-01-01")))!!.code())
        assertEquals(-32602, api.handle(msg(meta.replace("clientCapabilities", "extra")))!!.code())
        assertEquals(-32602, api.handle(msg("", "tools/list"))!!.code())
        assertEquals(-32600, api.handle(msg(id = "true"))!!.code())
        val handshake = api.handle(msg(""""protocolVersion":"2025-11-25","capabilities":{}""", "initialize"))!!
        assertEquals("2025-11-25", handshake.result().getValue("protocolVersion").jsonPrimitive.content)
        val list = api.handle(msg("", "tools/list", "\"alpha\""))!!
        assertEquals("alpha", list.getValue("id").jsonPrimitive.content)
        assertEquals(7, list.result().getValue("tools").jsonArray.size)
        assertFalse("resultType" in list.result())
        assertNull(api.handle(parse("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")))
        assertEquals(-32601, api.handle(msg("", "invalid"))!!.code())
        Unit
    }

    @Test fun rejectPathsSecretsUnknownToolsUncachedDataAndBrokenCode() = runBlocking {
        val api = protocol()
        assertEquals(-32602, api.handle(call("order", ""))!!.code())
        val bad = listOf(
            call("market_catalog", """"symbol":"../BTCUSDT""""),
            call("backtest", """"symbol":"DEMO","example":"EMA cross","token":"should-not-echo""""),
            call("backtest", """"symbol":"DEMO","example":"EMA cross","code":"buy""""),
            call("backtest", """"symbol":"DEMO","example":"EMA cross","feeBps":"2""""),
            call("backtest", """"symbol":"DEMO","example":"EMA cross","limit":200"""),
            call("backtest", """"symbol":"DEMO","example":"EMA cross","funding":true"""),
            call("backtest", """"symbol":"BTCUSDT","example":"EMA cross","from":"2025-01-01","until":"2025-02-01""""),
        )
        for (request in bad) {
            val result = api.handle(request)!!.structured(true)
            assertFalse("should-not-echo" in result.toString())
            assertFalse(folder.root.toString() in result.toString())
        }
        val invalid = api.handle(call("strategy_check", """"code":"strategy(\"x\")\nunsupported()""""))!!.structured(true)
        assertEquals(2, invalid.getValue("line").jsonPrimitive.int)
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun resultIsReproducibleAndDetailIsBoundToSameRun() = runBlocking {
        val api = protocol()
        val common = """"symbol":"DEMO","example":"EMA cross""""
        val first = api.handle(call("backtest", "$common,\"limit\":1"))!!.structured()
        val next = api.handle(call("backtest", "$common,\"offset\":1,\"limit\":1"))!!.structured()
        assertEquals(first["run"], next["run"])
        assertNotEquals(first["trades"], next["trades"])
        val result = api.handle(call("inspect_trade", "$common,\"trade\":1"))!!.structured()
        assertEquals(first["run"], result["run"])
        assertTrue("signal" in result.getValue("entry").jsonObject)
        assertEquals(53, first.getValue("entries").jsonPrimitive.int)
        val timeout = protocol(0).handle(call("backtest", common))!!
        assertTrue("time budget" in timeout.structured(true).toString())
    }

    @Test fun lineFramingRejectsOversizeAndInvalidUtf8WithoutLosingNextRequest() {
        val start = listOf("bad", "null", "[".repeat(55) + "]".repeat(55), "x".repeat(300_000), "[]").joinToString("\n") + "\n"
        val end = listOf(
            """{"jsonrpc":"2.0","method":"notifications/initialized"}""",
            msg(meta, "ping", "17").toString(),
            call("strategy_check", """"example":"EMA cross"""", 99).toString(),
        ).joinToString("\n") + "\n"
        val bytes = start.encodeToByteArray() + byteArrayOf(0xFF.toByte(), 10) + end.encodeToByteArray()
        val dest = ByteArrayOutputStream()
        serve(bytes.inputStream(), dest, protocol())
        val responses = dest.toString("UTF-8").trim().lines().map(::parse)
        assertEquals(8, responses.size)
        assertEquals(listOf(-32700, -32600, -32700, -32700, -32600, -32700), responses.take(6).map { it.code() })
        assertEquals(17, responses[6].getValue("id").jsonPrimitive.int)
        assertEquals(99, responses[7].getValue("id").jsonPrimitive.int)
        assertTrue(responses[7].structured().getValue("valid").jsonPrimitive.boolean)
    }
}
