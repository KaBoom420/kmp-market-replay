#!/usr/bin/env python3
"""Check the installed desktop launcher with the official Python MCP client.

Run in an isolated environment with mcp==1.30.0 installed. The default exercise
uses generated data. --history additionally requires a prefetched archive.
"""
import argparse
import asyncio
import json
import math
import os
import re
from pathlib import Path

from mcp import ClientSession, StdioServerParameters
from mcp.client.stdio import stdio_client


async def run(path: Path, history: bool):
    env = {k: os.environ[k] for k in ("HOME", "USERPROFILE", "MARKET_REPLAY_HOME", "XDG_DATA_HOME",
                                     "LOCALAPPDATA", "PATH", "SystemRoot") if k in os.environ}
    params = StdioServerParameters(command=str(path.resolve(strict=True)), args=["--mcp"], env=env)
    async with stdio_client(params) as (source, sink), ClientSession(source, sink) as client:
        handshake = await client.initialize()
        assert handshake.serverInfo.name == "kmp-market-replay"
        tools = (await client.list_tools()).tools
        assert {t.name for t in tools} == {"market_catalog", "examples", "strategy_check", "backtest",
                                             "inspect_trade", "compare_stop", "walk_forward"}
        assert all(t.annotations.readOnlyHint and not t.annotations.openWorldHint for t in tools)
        print(handshake.protocolVersion, len(tools), "read-only tools")

        async def call(tool, **kw):
            reply = await client.call_tool(tool, kw)
            assert not reply.isError, reply.content
            item = json.loads(reply.content[0].text)
            assert item == reply.structuredContent
            return item

        # Exercise the actual documentation snippets through the published client interface.
        guide = Path(__file__).resolve().parents[1] / "docs" / "strategy-language.md"
        if guide.exists():
            base, risk, bracket, plots = re.findall(r"```pinescript\n(.+?)\n```", guide.read_text("utf-8"), re.S)
            extended = base.split("\nif go")[0] + "\n" + risk + "\n" + bracket + "\n" + plots
            for source_text in (base, extended):
                await call("strategy_check", code=source_text)
                run = await call("backtest", symbol="DEMO", code=source_text)
                assert run["entries"] > 0

        catalog = await call("market_catalog", symbol="BTCUSDT")
        assert 1 in catalog["intervalsMinutes"]
        examples = (await call("examples"))["strategies"]
        name = examples[0]["name"]
        source_code = (await call("examples", name=name))["strategies"][0]["code"]
        script = await call("strategy_check", code=source_code)
        assert script["valid"] and script["inputs"]
        settings = {"symbol": "DEMO", "code": source_code, "minutes": 15}
        sample = await call("backtest", **settings)
        assert sample["origin"] == "SAMPLE" and sample["bars"] == 2688
        assert (await call("backtest", **settings, limit=1))["run"] == sample["run"]
        first = sample["trades"][0]
        audit = await call("inspect_trade", **settings, trade=1)
        assert audit["run"] == sample["run"] and audit["entry"]["signal"]["orderLine"] > 0
        stop = first["entryPrice"] * (0.95 if first["side"] == "LONG" else 1.05)
        branch = await call("compare_stop", **settings, trade=1, stop=stop)
        assert sample["run"] == branch["base"] != branch["revised"]
        assert math.isclose(branch["totalNetChange"], branch["isolatedNetChange"] + branch["laterNetChange"],
                            abs_tol=1e-8)
        validation = await call("walk_forward", **settings, key=script["inputs"][0]["key"], values=[6, 12])
        assert len(validation["folds"]) == 3
        print("DEMO", sample["bars"], "bars", sample["entries"], "entries", len(validation["folds"]), "folds")
        invalid = await client.call_tool("strategy_check", {"code": "strategy(\"Bad\")\nunsupported()"})
        assert invalid.isError and invalid.structuredContent["line"] == 2
        if history:
            for start, frame in (("2026-11-01", 15), ("2022-12-01", 1)):
                args = {"symbol": "BTCUSDT", "from": start, "until": "2026-12-01", "minutes": frame,
                        "funding": True, "tickSize": 0.1, "example": name}
                actual = await call("backtest", **args)
                assert actual["bars"] == (2880 if frame == 15 else 2_103_840)
                assert actual["origin"] == "ARCHIVE" and actual["fundingEvents"] > 0
                print(start, actual["bars"], actual["entries"], actual["metrics"]["net"], actual["run"])
        await client.send_ping()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("executable", type=Path)
    parser.add_argument("--history", action="store_true")
    args = parser.parse_args()
    asyncio.run(run(args.executable, args.history))
