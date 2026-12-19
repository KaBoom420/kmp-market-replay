# Writing a strategy

[Back to Market Replay](../README.md) · [Fill rules](execution.md) · [Live paper accounts](forward.md)

Market Replay includes an independent interpreter for a **subset** of Pine Script v5 and v6. The same program evaluates completed candles in Backtest and Forward. It has no access to the filesystem, network, exchange credentials, JVM scripting or native code.

## A complete first script

Paste this into the strategy editor and run the generated sample. The moving averages update at every close. The strategy asks to enter on an upward crossing and to leave on the next downward crossing.

```pinescript
//@version=6
strategy("A small crossover", overlay=true)

fastLength = input.int(9, "Fast EMA", minval=2, maxval=250)
slowLength = input.int(21, "Slow EMA", minval=2, maxval=500)
fast = ta.ema(close, fastLength)
slow = ta.ema(close, slowLength)
go = ta.crossover(fast, slow)
leave = ta.crossunder(fast, slow)

plot(fast, "Fast EMA", color.aqua, 2)
plot(slow, "Slow EMA", color.orange, 2)

if go and strategy.position_size == 0
    strategy.entry("L", strategy.long)
if leave
    strategy.close("L")
```

For a bracket, compute the distances at the signal close. Add the definitions above the first `if` and place `strategy.exit` directly below `strategy.entry` in the same indented block.

```pinescript
risk = ta.atr(14) / syminfo.mintick
lossTicks = math.max(1, math.round(risk))
profitTicks = math.max(1, math.round(3 * risk))
```

```pinescript
if go and strategy.position_size == 0 and not na(risk)
    strategy.entry("L", strategy.long)
    strategy.exit("L bracket", "L", loss=lossTicks, profit=profitTicks)
```

Here `loss` and `profit` are distances **in ticks** from the actual entry fill. A distance of 10 ticks at a price step of 0.1 means one price unit. For absolute prices use `stop` and `limit`. The built-in **EMA cross** example includes both directions, a configurable ATR and protective exits. Browse all seven examples in [Examples.kt](../src/commonMain/kotlin/io/github/kaboom420/replay/Examples.kt).

## Language reference

| Area | Supported behavior |
| --- | --- |
| Structure | Optional `//@version=5` or `//@version=6` header, one `strategy(...)` declaration, line comments, multiline bracketed expressions, indented `if` / `else if` / `else` |
| Values | Numeric and Boolean series, literal strings, constant colors, named arguments, arithmetic, comparisons, `and`, `or`, `not`, ternaries with matching types |
| State | Declare at top level with `=`. Use `var` for persistent state, `:=` or compound assignments for updates. Unpack multiple outputs with `[a, b, _]`. |
| History | `close[1]` is the previous bar. Offsets must be constant integers from 0 to 8,192. Use `na(x)` and `nz(x, replacement)` for missing numeric data. |
| Inputs | Assign `input`, `input.int`, `input.float` or `input.bool` to a named variable. Bounds and step are optional. `tooltip`, `group` and `inline` accept text as metadata. |
| Candle | `open`, `high`, `low`, `close`, `volume`, `hl2`, `hlc3`, `ohlc4`, `syminfo.mintick`, `bar_index` |
| UTC | `time` and `time_close` in milliseconds, `hour`, `minute`, `dayofweek`, `timeframe.multiplier`, `timeframe.in_seconds()` and `timeframe.change("D")` or `"W"` |
| Execution clock | `barstate.isfirst` changes after the first candle. The evaluator treats a completed bar as confirmed history, even on live feeds. `barstate.isrealtime` is false. |
| Account | `strategy.position_size`, `position_avg_price`, `initial_capital`, `equity`, `openprofit`, `netprofit`, `opentrades`, `closedtrades`, `wintrades`, `losstrades` (each uses the `strategy.` prefix) |

### Streaming calculations

Write each series calculation at top level and use the result in conditions. Studies update once per bar even when an enclosing condition would be false. Do not rely on lazy evaluation or conditional history.

| Namespace | Functions |
| --- | --- |
| `ta.` smoothing | `sma`, `ema`, `rma`, `wma`, `hma`, `alma`, `vwma`, `vwap` |
| `ta.` ranges and volatility | `tr`, `atr`, `bb`, `bbw`, `highest`, `lowest`, `highestbars`, `lowestbars`, `stdev`, `variance`, `dev` |
| `ta.` direction and oscillators | `rsi`, `cci`, `cmo`, `roc`, `stoch`, `wpr`, `macd`, `dmi`, `supertrend`, `sar`, `rising`, `falling` |
| `ta.` events and statistics | `cross`, `crossover`, `crossunder`, `barssince`, `valuewhen`, `change`, `cum`, `correlation`, `median`, `percentrank`, `linreg` |
| `math.` | `abs`, `min`, `max`, `avg`, `sum`, `round`, `round_to_mintick`, `floor`, `ceil`, `pow`, `sqrt`, `log`, `log10`, `exp`, `sign`, `sin`, `cos`, `tan`, constants `pi` and `e` |
| Conversion | `int(x)`, `float(x)`, `bool(x)`, `color.new(color, transparency)` |

EMA starts at the first sample. The default VWAP anchor is the UTC session. A history starting mid-session can give a different value. Consult the [function signatures](../src/commonMain/kotlin/io/github/kaboom420/replay/script/Studies.kt) and [indicator conventions](https://github.com/KaBoom420/kmp-market-indicators/blob/v0.1.0/docs/calculation.md) for seed, warm-up and missing-value behavior.

### Orders

- `strategy.entry(id, direction)` accepts `strategy.long` or `strategy.short`. Optional `qty` is in units. Use **one** of `limit` or `stop` for a pending entry.
- `strategy.exit(id, from_entry, ...)` attaches a full bracket or a single boundary. `strategy.close(id)` and `strategy.close_all()` request market exits. `strategy.cancel(id)` and `strategy.cancel_all()` cancel pending instructions.
- Use an `if` block for conditions. A named `when` is also recognized on entry, exit and close calls in version 5.
- The script can override `initial_capital`, `commission_value` (percent of notional per fill), `slippage` (whole ticks), `backtest_fill_limits_assumption` (whole ticks a limit must trade through), and a paired `default_qty_type` / `default_qty_value`. Sizing choices are `strategy.fixed`, `strategy.cash` and `strategy.percent_of_equity`. The UI fee field uses basis points, so `commission_value=0.05` means **5 bp**.
- A single net position is permitted. Market orders from a completed candle are eligible at the following open. Review [execution details](execution.md) before comparing a result.

### Plots and extensions

Use `plot` or `hline` at global scope with constant colors. Line, step, area, circles and columns are supported. `plot.style_histogram` uses columns and `plot.style_linebr` uses the line renderer. `display.none` hides a plot. Nonzero plot offsets are disabled.

The following **Market Replay extensions** allow a separate pane and access to the [study catalogue](https://github.com/KaBoom420/kmp-market-indicators/blob/v0.1.0/docs/catalogue.md). The output column starts at zero. Pass up to six parameters in catalogue order. Omitted values keep their defaults.

```pinescript
plot(replay.study("SMA", 0, 20), "SMA 20", color.teal)
replay.pane(ta.rsi(close, 14), "Strength", color.purple, pane="RSI")
replay.pane(70, "Upper level", color.red, pane="RSI")
```

These helpers are local to the app. Remove or translate them before using a script elsewhere.

## Compatibility boundaries

The compiler limits a script to 32,768 characters, 768 operations per bar, 24 plots and bounded history. A smaller device may reject a plot-heavy run earlier. Shorten the range or reduce the number of plots.

Imported libraries, custom functions, loops, dynamic collections, remote data requests such as `request.security`, arbitrary drawing commands, pyramiding beyond one position, partial exits, stop-limit entries, margin, liquidation and per-tick recalculation are outside this release. Unsupported constructs produce diagnostics. A successful parse does not guarantee identical results on another platform.

[Interpreter source](../src/commonMain/kotlin/io/github/kaboom420/replay/script) · [Language tests](../src/commonTest/kotlin/io/github/kaboom420/replay/ScriptTest.kt) · [TradingView language reference](https://www.tradingview.com/pine-script-docs/)
