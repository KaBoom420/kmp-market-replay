package io.github.kaboom420.replay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.*
import io.github.kaboom420.chart.ChartLayer
import io.github.kaboom420.chart.ChartOptions
import io.github.kaboom420.chart.MarketChart
import io.github.kaboom420.chart.Stage
import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.engine.*

@Composable
private fun ResultLine(label: String, score: Score?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        T(label, Modifier.weight(1f), color = ink, weight = medium)
        if (score == null) T("No vote", color = dim) else {
            T(score.pick.name, color = subtle, code = true)
            T(signed(score.pnl), Modifier.width(104.dp), pnlColor(score.pnl), 14, strong, true,
                align = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}

@Composable
private fun Contest(d: Desk, round: BlindRound, modifier: Modifier) {
    val reply = d.outcome
    val locked = d.lock
    val chosen = d.roundSide
    val active = d.assistant.provider
    val ready = d.busy == null && d.assistant.busy == null
    val view = round.view
    var inspect by remember(round) { mutableStateOf(false) }
    Column(modifier.background(panel).verticalScroll(rememberScrollState()).padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Glyph(if (reply == null) Lucide.EyeOff else Lucide.Trophy, gold, 19)
            H(9)
            T(when {
                reply != null -> "Round complete"
                locked != null -> "Decisions locked"
                else -> "Make your call"
            }, color = ink, size = 17, weight = strong)
        }
        V(12)
        T("${view.bars.size} bars visible  ·  ${view.bars.minutes}m  ·  ${view.horizon} bars ahead",
            color = subtle, size = 12, lines = 2)
        V(14)
        Rule()
        V(15)
        if (reply == null) {
            T("Where will the market close in ${view.horizon} bars?", color = ink, size = 15, weight = strong, lines = 3)
            V(9)
            T("Each player takes one position at the next open and closes it at the last close. Staying flat earns zero.",
                color = subtle, lines = 6)
        } else {
            Subtitle("Net result · quote currency")
            V(4)
            ResultLine("You", reply.human)
            ResultLine("Model", reply.model)
            ResultLine("Strategy", reply.reference)
            V(6)
            Rule()
            V(10)
            ValueRow(reply.symbol, "${fmt(reply.open)} → ${fmt(reply.close)}")
            T("The shaded bars were hidden at decision time.", color = subtle, size = 12, lines = 3)
        }
        V(15)
        when {
            locked == null -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (pick in Pick.entries) {
                        val tint = when (pick) { Pick.LONG -> mint; Pick.FLAT -> subtle; Pick.SHORT -> red }
                        val activePick = chosen == pick
                        Action(pick.name.lowercase().replaceFirstChar { it.uppercase() }, modifier = Modifier.weight(1f),
                            color = tint, fill = if (activePick) tint.copy(alpha = 0.13f) else canvas,
                            border = if (activePick) tint else outline, enabled = ready,
                            height = 41, tag = "pick-${pick.name}") { d.roundSide = pick }
                    }
                }
                V(14)
                if (active != null) {
                    T(active.label, color = violet, weight = medium, lines = 2)
                    V(6)
                    T("Only the visible bars and scoring rules go to the model. Your pick stays private.", color = subtle,
                        size = 12, lines = 5)
                    V(10)
                    Button("Ask AI and lock", Lucide.Lock, Modifier.fillMaxWidth(), ready && chosen != null, "lock-model") {
                        if (chosen != null) d.assistant.lock(chosen, true)
                    }
                    V(7)
                } else if (!browser) {
                    Action("Connect an assistant", Lucide.Sparkles, Modifier.fillMaxWidth(), violet, border = outline) {
                        d.workspace = Workspace.REPLAY
                        d.drawer = Drawer.ASSISTANT
                    }
                    V(8)
                }
                val practice = { if (chosen != null) d.assistant.lock(chosen, false) }
                if (active == null) Button("Play against strategy", Lucide.Lock, Modifier.fillMaxWidth(),
                    ready && chosen != null, "lock-practice", onClick = practice)
                else Action("Play without AI", modifier = Modifier.fillMaxWidth(), enabled = ready && chosen != null,
                    tag = "lock-practice", onClick = practice)
            }
            reply == null -> {
                ValueRow("Your call", locked.human.name)
                ValueRow("Model", if (locked.model == null) "Offline" else "Sealed")
                ValueRow("Strategy", "Sealed")
                V(14)
                Button("Reveal next ${view.horizon} bars", Lucide.Eye, Modifier.fillMaxWidth(), tag = "reveal") {
                    d.outcome = round.reveal()
                    d.roundState.fit(view.bars.size + view.horizon)
                }
            }
            else -> Button("Play again", Lucide.RefreshCcw, Modifier.fillMaxWidth(), enabled = ready, onClick = d::newRound)
        }
        V(18)
        Rule()
        V(12)
        Subtitle("Same rules for each player")
        V(6)
        with(view.costs) {
            ValueRow("Starting capital", fmt(capital))
            ValueRow("Commission per side", "${fmt(feeBps)} bp")
            ValueRow("Slippage per side", slippageTicks?.let { "$it ticks" } ?: "${fmt(slippageBps)} bp")
            ValueRow("Funding events", if (funding) "Included" else "Excluded")
        }
        V(8)
        T("The strategy is evaluated again using only this prefix. This is a fixed-horizon exercise. " +
            "A model may recognize historical prices.", color = dim, size = 12, lines = 6)
        if (locked != null) {
            V(12)
            T(locked.provider, color = violet, size = 12, lines = 2)
            T("Lock  ·  ${locked.digest.take(20)}", color = subtle, size = 11, code = true)
        }
        V(9)
        Action(if (inspect) "Hide model input" else "View model input", Lucide.ScanText, color = blue) { inspect = !inspect }
        if (inspect) Payload(d, "Model input", view.prompt)
    }
}

@Composable
internal fun Game(d: Desk) {
    val round = d.round ?: return
    val result = d.outcome
    val prefix = round.view.bars
    val data = result?.path ?: prefix
    val layers = remember(round, result) {
        if (result == null) emptyList() else listOf(ChartLayer(Stage.UNDERLAY) {
            val left = (x(prefix.size - 1) + x(prefix.size)) / 2f
            val right = (x(data.size - 1) + x(data.size)) / 2f
            drawRect(mint.copy(alpha = 0.08f), Offset(left, top), Size(right - left, bottom - top))
            drawLine(mint.copy(alpha = 0.8f), Offset(left, top), Offset(left, bottom), 1.dp.toPx())
        })
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth < 715.dp
        val panelWidth = (maxWidth * 0.30f).coerceIn(325.dp, 465.dp)
        val options = remember(narrow) { ChartOptions(colors = chartColors, priceWidth = if (narrow) 77.dp else 98.dp) }
        @Composable fun graph(modifier: Modifier) {
            MarketChart(data.chart, modifier, d.roundState, options, layers = layers)
        }
        if (narrow) Column(Modifier.fillMaxSize()) {
            graph(Modifier.fillMaxWidth().weight(0.44f))
            Rule()
            Contest(d, round, Modifier.fillMaxWidth().weight(0.56f))
        } else Row(Modifier.fillMaxSize()) {
            graph(Modifier.fillMaxHeight().weight(1f))
            Box(Modifier.fillMaxHeight().width(1.dp).background(divider))
            Contest(d, round, Modifier.fillMaxHeight().width(panelWidth))
        }
    }
}
