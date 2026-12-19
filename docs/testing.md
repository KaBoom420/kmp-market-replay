# Release checks

[Home](../README.md) · [Build guide](building.md) · [Simulation rules](execution.md)

These are reproduction notes for 0.3.0. They distinguish public network checks from offline fixtures. All orders in the application and tests are virtual.

## What was exercised

| Target | Checks |
| --- | --- |
| Linux x86-64, Java 21 | 75 JVM tests with local archives, opt-in public network checks and speech fixtures. Includes headless screenshots, Compose interaction, paper journals, live recovery, interpreter and MCP tests. |
| Android API 34 emulator | 38 tests with public network checks enabled. Debug APK installed and launched separately. |
| iOS arm64 simulator | 38 tests with public network checks enabled. Xcode UI test separately launches the Swift app, checks tab order, adds ETHUSDT on 5m, switches to Backtest, makes a blind decision, reveals the next candles and rotates the simulator. |
| WebAssembly, Chrome headless | 38 tests with public network checks enabled. Browser smoke test of the packaged static site under a subpath, REST, WebSocket, archive and funding history. |
| MCP | JSON-RPC discovery and initialization checks. A Python MCP SDK client negotiated 2025-11-25 and exercised all seven tools, invalid input and a complete four-year run. |

The live pair checks cover ticker and funding updates over a shared subscription. The desktop run requested 50 symbols and received an update for each. The check waits for complete ticker and funding data on BTCUSDT and ETHUSDT only. A second run switched between BTCUSDT on 15m and ETHUSDT on 5m at desktop and phone widths.

The portable network suite checks a full public January 2025 BTCUSDT archive, a cached rerun and recoverable simulated positions on live streams. The injected test strategy creates a predictable entry for verification. A separate controlled feed checks that multiple accounts share a connection without sharing positions. Live data availability can change.

The assistant checks use isolated CLI and HTTP test doubles. The optional speech run uses a local whisper.cpp binary and synthetic Russian and English recordings. The checks do not require a paid model request, personal credentials or a physical microphone. Signed store builds and physical phones are outside this validation.

## Reproduce the offline suite

From a clean source checkout follow [the bootstrap steps](building.md). Install a compatible local Chrome or Chromium for browser tests. In a headless Linux environment provide a test display if your Compose installation needs one.

```sh
./gradlew jvmTest testAndroidHostTest wasmJsBrowserTest
./gradlew :androidApp:assembleDebug :assembleAndroidDeviceTest
```

Run instrumentation on an emulator or attached test device. On an Apple Silicon Mac run `./gradlew iosSimulatorArm64Test compileKotlinIosArm64` and the `MarketReplay` scheme's UI test. Chrome tests require WebAssembly GC. JVM archive acceptance cases are skipped unless you point them at a prepared cache.

## Reproduce the archive checks

Use a dedicated location for the downloaded public history. Allow disk space and time for roughly 144 monthly price archives plus mark, funding and checksum data. The UTC end date is exclusive.

```sh
export MARKET_REPLAY_HOME="$PWD/build/acceptance-data"
./gradlew prepareHistory --args="BTCUSDT,ETHUSDT,SOLUSDT 2022-12-01 2026-12-01 --funding --filters"
./gradlew prepareHistory --args="BTCUSDT 2026-11-01 2026-12-01 --funding --filters"
export REPLAY_CHECK_ARCHIVE="$MARKET_REPLAY_HOME/cache"
./gradlew jvmTest --rerun
python3 tools/check_ledgers.py "$REPLAY_CHECK_ARCHIVE"
```

An optional network pass can contact public Binance services. For each desired target enable the extra source set and run the test task with `REPLAY_CHECK_NETWORK=1`. The network tests wait for market activity. The emulator, simulator or browser must have network access.

```sh
REPLAY_CHECK_NETWORK=1 ./gradlew jvmTest --rerun
REPLAY_CHECK_NETWORK=1 ./gradlew wasmJsBrowserTest :assembleAndroidDeviceTest
REPLAY_CHECK_NETWORK=1 ./gradlew iosSimulatorArm64Test
```

With one emulator attached, `REPLAY_CHECK_NETWORK=1 ./gradlew connectedAndroidDeviceTest` installs and runs the Android network suite. The last Gradle command requires macOS. Run only the targets supported by your host.

## A reproducible negative control

**BTCUSDT**, 2022-12-01 inclusive to 2026-12-01 exclusive. EMA 9/21 crossover, ATR 14, stop at 1 ATR and target at 3 ATR. The initial account has 1,000 USDT and uses 100% of current equity, a 0.1 price step, 5 bp fee per fill, 1 bp market slippage, historical funding, minute refinement, adverse unresolved fills and mark-to-market at the end. The first two runs allow fractional quantities and ignore exchange minimums to stress the engine.

| Interval | Chart bars | Entries | Closed | Ending equity, USDT |
| --- | ---: | ---: | ---: | ---: |
| 15m | 140,256 | 5,318 | 5,317 | 3.70148 |
| 1m | 2,103,840 | 92,875 | 92,875 | Below 0.00001 |

This example exercises the full data path and shows why a generated sample cannot be treated as evidence of profitability. The fractional 1m run eventually simulates orders smaller than any practical lot. With the tested contract snapshot (0.001 step and 50 USDT minimum), the respective ending equities were about **59.97** and **49.97**, with many orders rejected. A future snapshot may differ. The historical data contained 4,383 funding events, including 1,003 estimated marks. [How funding is modeled](execution.md#costs-and-interpretation)

For a shorter cross-check, the November 2026 BTCUSDT 15m run with the same fractional settings produced 2,880 bars, 110 entries and 109 completed trades. Ending equity rounded to **852.64 USDT** in the browser and the desktop MCP server.

The [independent Python ledger](../tools/check_ledgers.py) reads the original archives for the EMA fixture. The [JVM benchmark](../src/jvmTest/kotlin/io/github/kaboom420/replay/BenchmarkTest.kt) writes scenario details to `build/reports/benchmark.txt`. Timings depend on the machine, JVM warm-up, cache and workload. A CPU simulation time excludes download, decompression, indexing, display and human interaction.

[Common tests](../src/commonTest/kotlin/io/github/kaboom420/replay) · [JVM tests](../src/jvmTest/kotlin/io/github/kaboom420/replay) · [Opt-in public tests](../src/publicNetworkTest/kotlin/io/github/kaboom420/replay) · [MCP verification](mcp.md#boundaries-and-verification)
