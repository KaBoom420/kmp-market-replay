# How to audit a run

[Home](../README.md) · [Pine subset](strategy-language.md) · [Forward tests](forward.md) · [Reproduction tests](testing.md)

## Data and clock

Live chart opens on public BTCUSDT prices. Backtest starts with a deterministic generated market or a locally cached BTCUSDT month. The generated sample works offline. Use **Load history** to switch to public Binance USD-M futures candles.

- The date picker includes the **Through** day in UTC. The command line and MCP use a start-inclusive, end-exclusive interval. For November use `2026-11-01` through `2026-11-30` in the UI, or `2026-11-01` until `2026-12-01` via MCP.
- A historical download checks [public archives](https://github.com/binance/binance-public-data) against the published SHA-256 files, validates the time grid and OHLCV values, and stops on a gap or duplicate. Archives can lag a completed day. Select an earlier period if a file is missing.
- The underlying minute data supplies the chart bars. Supported intervals are 1, 3, 5, 15 and 30 minutes, 1, 2, 4, 6, 8 and 12 hours, and one day. **Latest 499** takes a REST snapshot of completed candles at the chosen resolution. That snapshot lacks the minute history available in longer archive bars.
- Prices, volumes and indicator values use double precision. A contract's current tick and lot rules can differ from its historical rules. The optional [contract filters](https://developers.binance.com/en/docs/catalog/core-trading-derivatives-trading-usd-s-m-futures/api/rest-api/market-data#exchange-information) use one snapshot across the requested period. Without filters, review the indicated tick and lot size manually.

## From signal to fill

1. A completed bar updates the program once. In **Trades**, select a rectangle or row to compare signal values at the previous and current closes. Inspect the guard and order lines independently.
2. Instructions from that close become eligible on the **next** bar. At a funding boundary an existing position receives its debit or credit before the new instructions. A signal at the final close has no next bar to fill on.
3. Market orders fill at the next open with adverse slippage. Stop orders can fill through their trigger in a gap. Limit instructions use the limit or a better opening price. A target is a limit exit. By default a limit fills when price touches it, which is optimistic because the queue ahead of the order is unknown. Declare `backtest_fill_limits_assumption=N` in `strategy()` to require prices N ticks through the level. A qualifying gap fills at the improved opening price. An intrabar crossing fills at the original limit price. The model assumes full liquidity for accepted quantities.
4. Only one net position and one pending entry are supported. A same-direction entry cannot add size. An opposite market order closes the old position and sizes the new one against the remaining balance. Both transactions incur fees. Use one bracket per entry.
5. The broker processes eligible exits in chronological source intervals, then marks equity at the chart close. The default end-of-run value includes the open position at the last close. Forced settlement adds an exit with costs. Win rate counts **closed** trades only.

![Comparison of prior and signal values with strategy source lines](assets/explain.png)

## Costs and interpretation

The defaults are **1,000 quote units**, **100% of equity**, **5 bp commission per fill** and **1 bp adverse market slippage**. These are adjustable simulator settings. One basis point is 0.01%. Entry and exit are billed independently on their actual notionals. Slippage is embedded in the fill price. The separate slippage figure measures that effect, so subtracting it twice understates equity.

- Percentage sizing compounds against current equity. Order size is rounded down to the selected quantity step. An order exceeding available capital or violating the enabled limits is rejected. With zero lot size and no filters, very small fractional orders can continue after practical exhaustion.
- Funding uses [historical rates](https://developers.binance.com/en/docs/catalog/core-trading-derivatives-trading-usd-s-m-futures/api/rest-api/market-data#get-funding-rate-history) and the position held across the funding boundary. A positive rate debits a long. When historical marks are missing, the loader looks for the corresponding UTC hourly mark-price open. A missing mark can fall back to the source opening price. Approximations are flagged. The model does not reconstruct the exchange's balance settlement process.
- Reported drawdown uses the equity curve sampled at bar closes. Intrabar adverse movement can be larger. An annualized daily statistic requires enough observations and can be unstable for short samples.
- There is no leverage, maintenance margin, liquidation, bid/ask simulation, order queue, impact model or guaranteed execution. A short position can still lose more than its initial collateral in an extreme gap. Execution costs here are hypothetical.

## Intrabar order

A chart candle can touch both stop and target. OHLC alone can leave their order unknown. **Fill audit** distinguishes evidence from a fill assumption.

1. With intrabar refinement enabled, the broker visits the underlying minute candles in order. A gap at an observed open has priority.
2. When uncertainty remains, **Check prints** requests public [aggregate trades](https://developers.binance.com/en/docs/catalog/core-trading-derivatives-trading-usd-s-m-futures/api/rest-api/market-data#compressed-aggregate-trades-list) for the source candle where available. On desktop, **Import CSV** in the trade inspector also accepts a single candle of prints in `id,time_ms,price,quantity` order.
3. A sequence must have consecutive IDs, ordered timestamps in the interval, positive quantities and matching open, high, low, close and total base volume. The limit is 80,000 rows. Missing or inconsistent evidence cannot resolve a conflict.
4. If the order remains ambiguous, the default is the adverse alternative. The report retains the alternative value. A conditional entry within a source candle may also leave a question about whether an exit occurred **after** the trigger.

An audit spread compares local alternatives. Summing local gaps does not recover the final equity of a different path. Run a complete alternative scenario for that.

## Change one stop

Select a position with an initial stop in a completed backtest. Drag its stop boundary to a valid loss-side price to rerun the same history with the selected stop changed. Inspect the isolated trade result, the difference for the full account, missing signals, additional trades and altered exits. Later trades are matched by signal identity, since ordinal numbers can change. **Return to original** discards the comparison.

![A changed stop and its effect on later entries](assets/stop-comparison.png)

## Similar entries

**Find similar entries** searches prior windows in the current history and eligible cached watchlist markets on the same interval. Download the same date range and any necessary funding for other pairs before comparing them. The search caps work based on memory and data volume.

The default input spans 24 bars. Shape, returns, ranges, activity and local volatility are computed from each window. The search samples candidate windows, ranks them without subsequent returns and separates their dates across pairs. Each control uses the same instrument, the same six-hour UTC session and nearby pre-event volatility. Controls and matches cannot reuse overlapping windows. A full holding period and an extra separation bar precede the reference input.

**Reveal outcomes** compares a fixed-direction holding period of 12 bars by default, using percentage returns with common costs and fractional sizing. This is a matched historical comparison. It does not estimate the odds of a future win or replay every exit from the original strategy.

## Walk-forward validation

Choose **Validate**, select a numeric input and provide a small list of candidate values. The saved baseline value joins the list. The UI fits on a rolling window covering half of the sample and scores three disjoint later slices. For each slice it selects the best earlier net result, then favors lower drawdown and a smaller change from the original in a tie. Indicators see the prefix for warm-up. Each separate scoring interval starts flat and closes its position at the end with costs. The baseline uses the same boundaries and assumptions.

The final percentage compounds the test-slice returns. Searching repeatedly against one sample can overfit it. Reserve fresh data for any prospective comparison.

## Challenge

The human, optional model and strategy see a truncated history. The vote is **long**, **flat** or **short**. A local record commits the choices before reveal. The strategy is recomputed on the displayed prefix. A pending price order cannot look at the next open to cast its vote. All votes are scored at a common horizon from the next open to the last close with the same costs. Flat earns zero. The game tests a direction decision, not a full sequence of bracket orders. Local commitment detects accidental changes and cannot prove fairness against a modified client.

## Take a run with you

Export a ZIP from the results pane. It contains `strategy.pine`, `run.txt`, `trades.csv`, `decisions.csv` and `evidence.csv`. The optional `equity.csv` can make a long report much larger. The archive describes the data sources without redistributing the price history. If sharing an export, review all source comments and inputs for private material.

[Broker](../src/commonMain/kotlin/io/github/kaboom420/replay/engine/Broker.kt) · [Conflict resolution](../src/commonMain/kotlin/io/github/kaboom420/replay/engine/Position.kt) · [Source checks](../src/commonMain/kotlin/io/github/kaboom420/replay/engine/Prints.kt) · [Tests](../src/commonTest/kotlin/io/github/kaboom420/replay/EngineTest.kt)
