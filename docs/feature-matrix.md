# What runs where

[Home](../README.md) · [Build guide](building.md) · [Testing](testing.md)

Version 0.3.0 uses Kotlin Multiplatform and a common Compose workspace, with separate launchers, networking engines, storage and system integrations.

| Capability | Desktop JVM | Android | iOS | WebAssembly |
| --- | :---: | :---: | :---: | :---: |
| Generated sample, seven editable strategies | Yes | Yes | Yes | Yes |
| Pine subset, diagnostics and input controls | Yes | Yes | Yes | Yes |
| Public USD-M history and live charts | Yes | Yes | Yes | Subject to browser and regional access |
| Saved pair list and multiple intervals | Sidebar | Swipeable tabs | Swipeable tabs | Responsive |
| Candles, studies, drawings and trade overlays | Yes | Yes | Yes | Yes |
| Local library and paper accounts on multiple pairs | Yes | Foreground | Foreground | Visible tab |
| Trade inspection, stop comparisons and fill audit | Yes | Yes | Yes | Yes |
| Retrieve public aggregate trades when available | Yes | Yes | Yes | Yes |
| Import a local CSV of prints | Yes | — | — | — |
| Similar windows, walk-forward tests, blind rounds | Yes | Yes | Yes | Yes |
| Export run ZIP | Local file | App files or Downloads | Documents | Browser download |
| Prompt preview and paste a generated script | Yes | Yes | Yes | Yes |
| OpenAI key supplied for the session | Yes | Yes | Yes | — |
| ChatGPT via Codex, local model and MCP server | Yes | — | — | — |
| Speech input | Optional whisper.cpp | Keyboard | Keyboard | OS dictation |
| Public release | Linux x86-64 ZIP | Source | Source | Hosted demo and ZIP |

## Chart, studies and transport

All four targets use the published [Compose Market Chart](https://github.com/KaBoom420/compose-market-chart) and [KMP Market Indicators](https://github.com/KaBoom420/kmp-market-indicators) artifacts. The chart queries an indexed viewport and draws a bounded number of samples for the visible width. Scrolling does not create one UI component per historical candle. Loading, calculating a strategy, indexing the dataset and holding its arrays still consume time and memory.

The [Binance KMP Connector](https://github.com/KaBoom420/binance-kmp-connector) provides typed public market calls and streams. Archive downloads use Ktor and Binance Data Vision. Desktop and Android use OkHttp, iOS uses Darwin, and the browser uses its own Fetch and WebSocket implementations. The browser enforces CORS and local quota rules. Each device owns its data. There is no cloud synchronization.

## Scope of this release

- The simulation covers one instrument per independent account and one net position at a time. There is no live order routing, shared cross-margin account, liquidation engine, L2 order queue or continuous background service.
- The [strategy language](strategy-language.md) is a documented subset. Multi-timeframe requests, external script libraries, unbounded programs and exact replication of another broker emulator are outside this version.
- The chart provides native controls, indicator panes, drawing tools and trade inspection. This application does not implement every chart type, script feature, alert, screener, broker, collaboration or publishing feature of TradingView.
- **Four years of one-minute data** was tested on a desktop. Try a month first on a phone or browser. Available heap, storage quotas, trade count, plot count and concurrent accounts all matter. Large browser calculations can temporarily block input.
- The simulation, local comparison tools and editor require no paid subscription. External services remain subject to their own terms and limits.

[Supported strategy syntax](strategy-language.md) · [AI options and privacy](assistant.md) · [Backtest semantics](execution.md)

## Pair tabs

Each entry is keyed by contract and candle interval. Only the active live tab streams candles. Inactive tabs retain a bounded buffer and the chart restores matching candle timestamps when possible. A drawing expires if an anchor is outside the resynchronized history. Only one chart is mounted. A new backtest does not retain previous multi-year price arrays for other tabs.

The pair rail shares a combined public ticker and mark-price subscription. Multiple intervals of one symbol share a single card quote. Above 32 symbols the app switches to the two all-market streams and filters locally. The ticker percentage is the rolling 24-hour change. Funding is the reported rate for the contract and can have a different period. Neither value feeds the simulator. An unrefreshed ticker falls back to the mark if available. A stale card is flagged.

The selector discovers trading USD-M perpetuals with USDT or USDC quotes and supported symbol names. When the catalogue is offline, a short built-in list and manual entry remain available. Manually entered symbols may be unavailable. The application stores the list, interval, current live tab and compact mode in local pair preferences. It does not store or restore the live quote buffer across app launches.
