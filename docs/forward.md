# Forward tests on public prices

[Home](../README.md) · [Strategy editor](strategy-language.md) · [Fill rules](execution.md)

**Forward** applies a saved program to a live public market feed. Each virtual account starts flat and owns its balance. No order leaves the app.

## Start a comparison

1. Run a strategy under **Backtest**. Check **Inputs** and **Execution**, then use the save icon to name this revision.
2. Open **Forward → New forward test**. Choose the saved file. If you have only an editor draft, **Save editor as a revision** creates one first.
3. Enter `BTCUSDT, ETHUSDT` and select `5m` and `15m`. This produces **four** independent accounts. USDT and USDC contract symbols are accepted subject to public data availability. There is a per-batch limit of 48 accounts.
4. Review the initial capital, fee per fill, slippage and size. Script properties override the corresponding controls. Leave **Apply public Binance contract rules** on to check the current price tick, order size and minimum notional.
5. Start the accounts. Wait for **Live**. Look at the warm-up count and live closes before interpreting an empty position list.

![Paused accounts in the shared forward workspace](assets/forward-paused-1280.png)

*The interface test above replays a recorded sequence of candles. These account results are illustrative.*

## What stays fixed

The account pins the source, SHA-256 digest, input overrides, effective costs, sizing, instrument and interval. The contract rules, if selected, are a snapshot. Later saves create new revisions. To compare a modification, start a separate account. Two accounts on one symbol and interval share a snapshot and WebSocket feed, while each keeps its own interpreter, position and journal.

One strategy signal is evaluated per **live completed bar**. Startup candles warm the indicators. The initial snapshot cannot create a trade. During a live bar, price updates can fill an outstanding instruction or touch an existing protective bracket. A kline update describes a cumulative candle and can cover many prints. When two exits become eligible in a single update and their sequence cannot be inferred, the model takes the adverse outcome.

This release applies fees and simulated slippage. It omits periodic funding, leverage, liquidation, book depth and queue position in Forward. Historical runs can include funding. Disable it in Backtest for a closer comparison, and record any periods during which the live application missed quotes.

## Pause, close and resume

- **Pause** freezes fills for one account. **Pause all** stops the full set. A stopped account retains its open position, protective orders, closed trades and balance. Pending entry requests are cancelled.
- The app restores all accounts **paused**, including after an interrupted shutdown. Choose **Resume** or **Resume all**. Opening a saved file in the editor is unnecessary.
- Public candles that arrived during a pause or outage are replayed only to update the indicator state. The first new observable price rechecks stops on an existing position. A move through a stop and back during an outage can be missed. Never count the gap as observed performance.
- **Reconnecting** indicates a feed interruption or stale prices. A gap larger than 550,000 candles, incomplete history or a journal error can stop the account. Check the message, fix the cause and resume.
- Keep the app open and the mobile screen or browser tab active. Sleeping devices and hidden tabs can interrupt streams. This is a local simulator with no hosted execution service.

## Keep the evidence

On desktop, saved revisions live under `strategies/` and account plans and event logs under `paper-v1/` inside the [app data directory](building.md#local-data). Pause and exit before copying the whole directory for backup. A journal contains a verified plan, linked pages of 256 events and a checkpoint. Loading replays the events and checks the account receipt. An invalid record is reported separately and left in place. These checks detect corruption and do not authenticate the writer.

In the browser, storage belongs to the current origin and profile. Private browsing, storage quotas or clearing site data can remove saved work. Use desktop for a durable archive. Strategies and accounts are local to each device.

[Account engine](../src/commonMain/kotlin/io/github/kaboom420/replay/paper) · [Live public feed test](../src/publicNetworkTest/kotlin/io/github/kaboom420/replay/PublicMarketTest.kt)
