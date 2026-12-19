# Market Replay as an MCP server

[Home](../README.md) · [Build guide](building.md) · [Assistant](assistant.md) · [Execution rules](execution.md)

The desktop executable includes a local [Model Context Protocol](https://modelcontextprotocol.io/) server. It communicates over standard input and output, without opening a listening port or starting the UI. The seven tools accept generated data or a local archive already in the app cache.

## Connect a client

Unpack the Linux application or build the desktop launcher. Use the absolute executable path in a client that supports stdio. Adapt the enclosing configuration key to your client.

```json
{
  "mcpServers": {
    "market-replay": {
      "command": "/opt/MarketReplay/MarketReplay",
      "args": ["--mcp"]
    }
  }
}
```

An equivalent server entry for a client with a TOML server table is

```toml
[mcp_servers.market-replay]
command = "/opt/MarketReplay/MarketReplay"
args = ["--mcp"]
```

The server uses your desktop data location by default. To isolate test history, set `MARKET_REPLAY_HOME` to the same directory in the preparatory command and the MCP client environment. Only expose the data you intend the client to see. It needs no exchange credentials or AI key.

## First request

> Use the Market Replay server. Check the EMA cross example, backtest it on DEMO at 15 minutes, inspect the first fill, then compare fastLength values 6, 9 and 12 over three walk-forward slices. Include fees, drawdown and the unchanged control. Report any ambiguous fills.

| Tool | Minimal arguments |
| --- | --- |
| `market_catalog` | `{}` lists cached months and intervals. An optional `symbol` narrows the search. |
| `examples` | `{}` or `{"name":"EMA cross"}` for source |
| `strategy_check` | `{"example":"EMA cross"}` or a full script in `code` |
| `backtest` | `{"symbol":"DEMO","example":"EMA cross"}` |
| `inspect_trade` | Same run fields plus `"trade":1` (one-based) |
| `compare_stop` | Same run fields plus `trade` and a numeric absolute `stop` on the loss side of the entry |
| `walk_forward` | Same run fields plus `"key":"fastLength","values":[6,12],"folds":3` |

Requests are independent. Repeat the same market, script, inputs, dates and costs for the same run. Page through trades with `offset` and `limit` (0–50). Calls accept exactly one of `example` and `code` where a strategy is needed. `inputs` maps keys from `strategy_check` to numbers, using 1 and 0 for toggles. A diagnostic includes the offending source location when available.

## Real history, virtual fills

First download a completed interval in the app or use the command line. The final UTC date is **exclusive**.

```sh
./MarketReplay --prepare BTCUSDT 2026-11-01 2026-12-01 --funding --filters
```

Then use these arguments with `backtest`.

```json
{
  "symbol": "BTCUSDT",
  "from": "2026-11-01",
  "until": "2026-12-01",
  "minutes": 15,
  "example": "EMA cross",
  "capital": 1000,
  "allocationPct": 100,
  "feeBps": 5,
  "slippageBps": 1,
  "tickSize": 0.1,
  "funding": true,
  "settle": false,
  "limit": 5
}
```

For a cached contract snapshot, omit `tickSize` and pass `"filters":true`. The selected filters are applied to the full interval. The historical query limit is 1,462 days. `DEMO` takes no dates or funding. The server will report a missing cache rather than making an exchange request.

## Boundaries and verification

No tool places orders, changes scripts, accesses a user-selected file path, starts a live account or calls a model. A client may share the returned data and any source you provide with another service. Inspect the client settings first. Requests use bounded JSON lines and time-limited computation. The server supports discovery in the [2026-07-28 protocol](https://modelcontextprotocol.io/specification/2026-07-28/server/discover) and initialization by older clients.

To check the wire protocol with the Python SDK in a temporary environment, run these commands from the source checkout. Add `--history` to the final command only after preparing both periods described in [Testing](testing.md).

```sh
python3 -m venv .venv
.venv/bin/python -m pip install 'mcp==1.30.0'
.venv/bin/python tools/check_mcp.py /opt/MarketReplay/MarketReplay
```

[Tool definitions](../src/jvmMain/kotlin/io/github/kaboom420/replay/mcp/Schema.kt) · [Protocol tests](../src/jvmTest/kotlin/io/github/kaboom420/replay/McpTest.kt)
