<h1 align="center">
  <img src="docs/assets/cover.svg" alt="Market Replay" width="100%">
</h1>

<p align="center">
  <a href="https://github.com/KaBoom420/kmp-market-replay/releases/latest"><img src="https://img.shields.io/github/v/release/KaBoom420/kmp-market-replay?display_name=tag&amp;label=latest%20release&amp;labelColor=111e33&amp;color=38dfbd&amp;style=for-the-badge" alt="Latest GitHub release"></a>
</p>

<p align="center">
  <a href="https://kaboom420.github.io/kmp-market-replay/"><strong>Open the web app ↗</strong></a> &nbsp;·&nbsp;
  <a href="#first-replay">Quick start</a> &nbsp;·&nbsp;
  <a href="docs/strategy-language.md">Strategy language</a> &nbsp;·&nbsp;
  <a href="docs/forward.md">Forward tests</a> &nbsp;·&nbsp;
  <a href="docs/assistant.md">AI &amp; MCP</a> &nbsp;·&nbsp;
  <a href="docs/building.md">Build</a>
</p>

**Try a strategy on historical candles, then put the same saved rules to work on live prices with virtual money.** Inspect the two bars behind an entry, drag a stop to run an alternative scenario, or challenge the strategy on a chart with the future hidden.

**[v0.1.2](https://github.com/KaBoom420/kmp-market-replay/releases/tag/v0.1.2)** &nbsp; · &nbsp; [Linux x64 ZIP](https://github.com/KaBoom420/kmp-market-replay/releases/download/v0.1.2/kmp-market-replay-0.1.2-linux-x64.zip) &nbsp; · &nbsp; [Web ZIP](https://github.com/KaBoom420/kmp-market-replay/releases/download/v0.1.2/kmp-market-replay-0.1.2-web.zip) &nbsp; · &nbsp; [SHA-256](https://github.com/KaBoom420/kmp-market-replay/releases/download/v0.1.2/SHA256SUMS) &nbsp; · &nbsp; [Apache 2.0](LICENSE)

[![BTCUSDT chart with a long position, closed short, Pine editor and results after costs](docs/assets/desktop-1500.png)](https://kaboom420.github.io/kmp-market-replay/)

*BTCUSDT, 15 minutes, November 2026. The supplied EMA example lost 147.36 out of 1,000 USDT in this historical simulation. Live chart opens on public BTCUSDT prices. Backtest works offline with a generated sample or locally cached history.*

## Follow several markets

[![Live chart with BTC, ETH, SOL and XRP cards](docs/assets/pairs-1500.png)](https://kaboom420.github.io/kmp-market-replay/)

Click **+ Add pair**, search for a USDT or USDC perpetual and choose a timeframe. Try ETHUSDT on both 5m and 15m. Each tab keeps its own zoom, drawings, studies and undo history in this session. The pair list, active live tab and sidebar mode survive a restart. On phones, swipe the tabs above the chart. Use the **×** beside an open contract in the picker to remove it. You can reopen the most recently closed tab.

- **Live chart** shows last trades, 24-hour changes and funding. A mark-price fallback is labeled. [How data is shared](docs/feature-matrix.md#pair-tabs)
- **Backtest** uses the same shortcuts without showing live quotes. Selecting another contract reuses the loaded archive dates or requests recent closed candles. Check the symbol, interval and costs after switching.
- **Forward** offers pinned symbols as shortcuts when creating a virtual account. Adding or removing a chart tab never starts or stops a forward test.

## Reading and editing the chart

Live chart, Backtest and every forward account have their own chart and edit history. Click inside a measurement or select a drawing. Select an added indicator on its plot or in the legend. Use **Delete** on the toolbar, the Delete key or Backspace. **Undo** and **Redo** stay in view even on a phone. With the chart focused, use Ctrl/⌘ Z and Ctrl/⌘ Shift Z. The strategy editor handles its own shortcuts.

In Backtest and Forward, faint zones show the original stop and target. A brighter band spans the actual entry and exit. Green means a net gain, red a net loss. Open trades stay translucent. The result appears only when the replay reaches the exit. Trades and strategy plots are read-only.

[![A selected measurement with its Delete and Undo commands](docs/assets/measure-1500.png)](docs/assets/measure-1500.png)

## First replay

1. **[Open Market Replay](https://kaboom420.github.io/kmp-market-replay/)** or unzip the [Linux download](https://github.com/KaBoom420/kmp-market-replay/releases/latest) and run `./MarketReplay/MarketReplay` with Java 21 and a graphical desktop.
2. In **Backtest**, open **Sample · Load history**. Choose a USD-M pair, completed UTC dates and a chart interval. Select **Download & run**. If market data is unavailable, the generated sample still works.
3. Pick one of seven editable strategies. Try **RSI + VWAP**, change the levels under **Inputs**, review costs under **Execution** and click **Run backtest**.
4. Open **Trades** and choose an entry. Use the replay slider to inspect the signal before the fill. Open **Fill audit** to see whether a candle touched both exits.
5. Save the strategy in the editor. In **Forward**, start a **New forward test** with the saved revision. Try `BTCUSDT, ETHUSDT` on `5m` and `15m` to compare four independent accounts.

No registration or exchange credentials are required. The application cannot place real orders. Keep it open for live simulations. On mobile and web, keep it in the foreground. [How pausing works](docs/forward.md) · [Browser data and privacy](https://kaboom420.github.io/kmp-market-replay/about.html)

## What changes if I move this stop?

[![Stop comparison showing the selected trade and the full rerun](docs/assets/stop-comparison.png)](docs/execution.md#change-one-stop)

Drag the stop edge on a trade with a protective bracket. A wider stop can keep a position open long enough to miss the next signal. The comparison separates the impact on **this trade** from the impact on **the entire account**. Return to the original run at any time.

| Question | How to investigate |
| --- | --- |
| Why did the strategy enter here? | [Read the exact condition](docs/assets/explain.png) and compare the values at two consecutive closes. |
| Which exit came first? | Inspect the [fill audit](docs/execution.md#intrabar-order), step down to the source bars and compare both outcomes when the sequence is unknown. |
| Has this happened before? | Search prior non-overlapping windows and compare their outcomes with matched controls after the search is locked. |
| Will my settings hold up later? | Run [walk-forward validation](docs/execution.md#walk-forward-validation) with a rolling training period and separate test windows. |
| Would I have made a better call? | In **Challenge**, lock a long, short or flat decision before revealing the next bars. An optional model can play too. |
| Can I reproduce this result? | Export the script, parameters, trades, source hashes and fill audit. Use the [read-only MCP tools](docs/mcp.md) to repeat the run against local data. |

<p align="center">
  <img src="docs/assets/mobile-editor.png" width="31%" alt="Editing a strategy on a narrow screen">
  <img src="docs/assets/forward-setup-390.png" width="31%" alt="Choosing pairs and intervals for virtual accounts">
  <img src="docs/assets/game-390.png" width="31%" alt="Choosing a direction before the next candles are visible">
</p>

## One strategy on four platforms

The chart, interpreter, indicators, broker and paper accounts share Kotlin code. Desktop, Android, iOS and WebAssembly use Compose Multiplatform. [Platform differences](docs/feature-matrix.md) · [Run from source](docs/building.md) · [Test record](docs/testing.md)

- **Historical data** — public Binance USD-M archives, checksums, missing-minute detection, optional funding and contract filters. The desktop test covers **2,103,840 consecutive one-minute candles**. Smaller devices have memory and storage limits.
- **Strategy editor** — an independent [subset of Pine Script v5/v6](docs/strategy-language.md), input controls, plots, panes and diagnostics. Check the supported language before importing an existing script.
- **Virtual accounts** — independent balances, immutable strategy copies, shared live feeds and local journals. New edits never change a running account.
- **Optional AI** — [draft a script from text or speech](docs/assistant.md), revise a diagnostic, explain a trade or review a report. Core functionality works without a model. External providers may charge for use.

## Built with three public libraries

| Project | Role |
| --- | --- |
| [Binance KMP Connector 0.2.0](https://github.com/KaBoom420/binance-kmp-connector/releases/tag/v0.2.0) | Public REST data, candles and WebSocket streams |
| [KMP Market Indicators 0.1.0](https://github.com/KaBoom420/kmp-market-indicators/releases/tag/v0.1.0) | Streaming analytics and a catalogue of 102 studies |
| [Compose Market Chart 0.1.1](https://github.com/KaBoom420/compose-market-chart/releases/tag/v0.1.1) | Viewport rendering, drawings, trade rectangles and inspectors |

The [bootstrap script](tools/bootstrap.py) downloads the three release archives and checks pinned SHA-256 digests. A standalone checkout is enough.

## Contributing

Try a short replay on your device. If a number looks wrong, include the first affected UTC candle, script, costs, input values and app version in a [bug report](https://github.com/KaBoom420/kmp-market-replay/issues/new/choose). Keep credentials and private data out of reports.

[Contribution guide](CONTRIBUTING.md) · [Changelog](CHANGELOG.md) · [License](LICENSE) · [Notices](THIRD-PARTY-NOTICES.txt) · [Trademarks](TRADEMARKS.md)

Market Replay is an independent research tool. It has no affiliation with Binance, TradingView or OpenAI. Fill rules and indicator initialization can differ from other platforms. Historical and simulated results cannot establish future performance.

## Support the project

[![GitHub Sponsors](https://img.shields.io/badge/GitHub_Sponsors-242938?logo=githubsponsors&logoColor=ff73ad&style=flat-square)](https://github.com/sponsors/KaBoom420)
[![Buy Me a Coffee](https://img.shields.io/badge/Buy_Me_a_Coffee-FFDD00?logo=buymeacoffee&logoColor=171717&style=flat-square)](https://buymeacoffee.com/kaboom420)

Feedback, reproducible bug reports and examples help keep this project useful. Sponsorship is optional. All features remain available under the same open-source license.
