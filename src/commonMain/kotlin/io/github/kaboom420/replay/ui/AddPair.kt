package io.github.kaboom420.replay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.*
import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.paper.Instrument

/** Keep exact symbol and base matches first, then prefixes and partial names. */
internal fun matchingPairs(
    query: String, quote: String, contracts: Set<String>, open: List<Instrument>,
): List<String> {
    val term = query.uppercase().filter(Char::isLetterOrDigit)
    val typed = term.takeIf { contracts.isEmpty() && symbolPattern.matches(it) }
    val pool = if (contracts.isEmpty()) (watchlist + open.map { it.symbol } + listOfNotNull(typed)).distinct()
        else (watchlist.filter(contracts::contains) + contracts).distinct()
    return pool.filter { it.endsWith(quote) && term in it }.sortedBy {
        when {
            term == it -> 0
            term == it.dropLast(4) -> 1
            it.startsWith(term) -> 2
            else -> 3
        }
    }
}

@Composable
internal fun AddPair(d: Desk, close: () -> Unit) {
    val tabs = d.pairs
    val current = if (d.live) tabs.active else d.market?.let {
        if (symbolPattern.matches(it.symbol)) Instrument(it.symbol, it.bars.minutes) else null
    }
    var value by remember { mutableStateOf("") }
    var quote by remember { mutableStateOf("") }
    var minutes by remember { mutableIntStateOf(current?.minutes ?: 15) }
    var picked by remember { mutableStateOf<String?>(null) }
    val choices = remember(value, quote, tabs.contracts, tabs.rows) {
        matchingPairs(value, quote, tabs.contracts.keys, tabs.rows)
    }
    val candidate = picked?.takeIf { it in choices } ?: if (value.isNotBlank()) choices.firstOrNull() else
        choices.firstOrNull { Instrument(it, minutes) !in tabs.rows } ?: choices.firstOrNull()
    val key = candidate?.let { Instrument(it, minutes) }
    val opened = key in tabs.rows
    val enabled = key != null && (d.live || d.busy == null)
    val list = rememberLazyListState()
    LaunchedEffect(value, quote) { if (choices.isNotEmpty()) list.scrollToItem(0) }
    fun submit() {
        if (key != null && enabled) d.openPair(key)
    }

    Sheet("Add pair", close, 484) {
        Input("USD-M perpetual", value, Modifier.fillMaxWidth().onPreviewKeyEvent {
            if (it.key == Key.Enter && it.type == KeyEventType.KeyDown) { submit(); true } else false
        }, placeholder = "Search BTC, ETH, SOL…", tag = "pair-search") {
            value = it.uppercase().filter(Char::isLetterOrDigit).take(22)
            picked = null
        }
        V(10)
        Row(verticalAlignment = Alignment.CenterVertically) {
            for (currency in listOf("", "USDT", "USDC")) {
                Action(currency.ifEmpty { "All" }, size = 12, height = 28, active = currency == quote,
                    tag = "quote-$currency") { quote = currency; picked = null }
            }
            Spacer(Modifier.weight(1f))
            T(count(choices.size), color = dim, size = 11, code = true)
        }
        V(9)
        Box(Modifier.fillMaxWidth().height(if (d.small) 178.dp else 211.dp).clip(corner(9)).background(canvas)
            .border(1.dp, divider, corner(9)), contentAlignment = Alignment.Center) {
            LazyColumn(Modifier.fillMaxSize().testTag("pair-results"), state = list,
                contentPadding = PaddingValues(4.dp)) {
                items(choices, key = { it }) { symbol ->
                    val item = Instrument(symbol, minutes)
                    val selected = symbol == candidate
                    val existing = item in tabs.rows
                    Row(Modifier.fillMaxWidth().clip(corner()).background(if (selected) tealSurface else clear)
                        .tap(symbol) { picked = symbol }.testTag("choice-$symbol")
                        .padding(horizontal = 10.dp).height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                        AssetBadge(symbol, 22)
                        H(9)
                        T(symbol, Modifier.weight(1f), color = if (selected) mint else ink, weight = medium)
                        if (existing) {
                            T("Open", size = 11, color = subtle)
                            H(6)
                            if (tabs.rows.size > 1 && (d.live || current != item)) {
                                ToolButton(Lucide.X, "Remove ${item.label}", glyph = 15, n = 29,
                                    tag = "unpin-${item.key}") { tabs.close(item, d.small) }
                            }
                        }
                        if (selected) Glyph(Lucide.Check, mint, 16) else H(16)
                    }
                }
            }
            if (choices.isEmpty()) T("No matching contracts", color = dim)
        }
        V(14)
        T("Timeframe", color = subtle, size = 12, weight = medium)
        V(7)
        for (row in intervals.chunked(if (d.small) 4 else 6)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (n in row) {
                    Action(intervalName(n), modifier = Modifier.weight(1f), height = 29, size = 12,
                        fill = canvas, active = n == minutes, tag = "pair-frame-$n") { minutes = n }
                }
            }
            V(5)
        }
        V(8)
        T(when {
            !d.live && d.market?.origin == Origin.ARCHIVE -> "Uses the same dates and script. Missing archives will be downloaded."
            !d.live -> "Runs the current script on recent completed candles for this pair."
            tabs.contracts.isEmpty() -> "Showing common pairs. You can also enter a full USDT or USDC symbol."
            else -> "Add a second timeframe for the same pair to keep both charts available."
        }, color = dim, size = 12, lines = 3)
        V(13)
        Button(when {
            key == null -> "Choose a pair"
            opened -> "Open ${key.label}"
            else -> "Add ${key.label}"
        }, if (opened) Lucide.ArrowRight else Lucide.Plus, Modifier.fillMaxWidth(), tag = "confirm-pair",
            height = 40, enabled = enabled, onClick = ::submit)
    }
}
