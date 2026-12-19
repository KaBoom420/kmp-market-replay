# What runs where

[Home](../README.md) · [Build guide](building.md) · [Testing](testing.md)

Version 0.1.1 uses Kotlin Multiplatform and a common Compose workspace, with separate launchers, networking engines, storage and system integrations.

| Capability | Desktop JVM | Android | iOS | WebAssembly |
| --- | :---: | :---: | :---: | :---: |
| Generated sample, seven editable strategies | Yes | Yes | Yes | Yes |
| Pine subset, diagnostics and input controls | Yes | Yes | Yes | Yes |
| Public USD-M history and live charts | Yes | Yes | Yes | Subject to browser and regional access |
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
