# Changelog

## [0.3.0](https://github.com/KaBoom420/kmp-market-replay/releases/tag/v0.3.0) · 2026-12-20

- Built the demo against the three public 0.3.0 releases. All Binance reads share the same client API. Production trading remains unavailable in the app.
- Archived charts read immutable columns directly. A live chart shares a stable copy across full indicator calculations and repairs a missed candle close.
- Recalculate any backtest affected by the new HMA, Ichimoku or CVD conventions. The simulation fingerprint changes with 0.3.0. Existing paper journals keep their original receipts and are checked on open.
- Declare `backtest_fill_limits_assumption=N` in `strategy()` to fill limit entries and targets only after prices trade N ticks through the level. Reports and forward plans show the rule.
- A queued AI request no longer times out before the simulation starts.
- The ChatGPT connection accepts known Codex login messages only after the CLI reports success. Empty, mixed and unrecognized login states cannot start a subscription request.
- Public candle backfill reuses one client for all pages in a catch-up and closes it on completion, failure or cancellation.

## [0.1.2](https://github.com/KaBoom420/kmp-market-replay/releases/tag/v0.1.2)

- Added a pair sidebar with asset badges on desktop and a swipeable strip on smaller screens.
- Search active perpetual contracts, select an interval and add multiple timeframes for one symbol. Close and reopen tabs.
- View prices, rolling 24-hour changes and funding through a shared public subscription. Only the active live chart collects candles.
- Keep the tab list locally. Use independent chart edits per view and reuse pinned symbols in Backtest and Forward.

## [0.1.1](https://github.com/KaBoom420/kmp-market-replay/releases/tag/v0.1.1)

- Live chart opens first, followed by Backtest, Forward and Challenge on every screen size. The historical example loads in the background.
- Select a measurement by its interior. Remove added drawings and indicators with Delete, Backspace or a touch button. Undo and Redo remain visible above the chart.
- Distinguish original trade risk from realized gains and losses behind the candles with [Compose Market Chart 0.1.1](https://github.com/KaBoom420/compose-market-chart/releases/tag/v0.1.1).
- Each paper account keeps its own indicators and edit history. Loading a backtest preserves the live pair and interval.
- Simulation calculations and saved account formats are unchanged.

## [0.1.0](https://github.com/KaBoom420/kmp-market-replay/releases/tag/v0.1.0)

First public release of Market Replay on desktop, Android, iOS and WebAssembly.

- Load public USD-M minute archives with source checksums and optional funding.
- Write and save a strategy in the supported Pine subset. Choose from seven examples and use the indicator catalogue.
- Inspect entry conditions at two closes, move a stop and compare a rerun, audit ambiguous fills, search similar windows with controls and make blind predictions.
- Compare parameters on later windows and export a run with its assumptions.
- Run multiple independent virtual accounts from immutable saved revisions on live public quotes. Pause, resume and restore from journals.
- Draft and revise strategies with optional providers, offline desktop speech and a read-only stdio MCP server.
- Distribute a Linux x86-64 application bundle requiring Java 21, a static WebAssembly bundle and buildable mobile source projects.

[Platform matrix and limitations](docs/feature-matrix.md) · [Test record](docs/testing.md) · [Release files](https://github.com/KaBoom420/kmp-market-replay/releases/tag/v0.3.0)
