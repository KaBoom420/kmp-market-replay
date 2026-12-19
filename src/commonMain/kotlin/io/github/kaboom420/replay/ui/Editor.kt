package io.github.kaboom420.replay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import io.github.kaboom420.replay.*
import io.github.kaboom420.replay.engine.*
import io.github.kaboom420.replay.script.*
import kotlin.math.*

@Composable
internal fun PaneTitle(
    title: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color = subtle, close: () -> Unit, actions: @Composable RowScope.() -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().height(51.dp).padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        H(3)
        Glyph(icon, tint, 18)
        H(9)
        T(title, Modifier.weight(1f), weight = strong, size = 14)
        actions()
        ToolButton(Lucide.X, "Close panel", n = 29, glyph = 16, tag = "close-drawer", onClick = close)
    }
    Rule()
}

@Composable
internal fun StrategyPanel(d: Desk) {
    PaneTitle("Strategy", Lucide.CodeXml, mint, { d.drawer = null }) {
        ToolButton(if (d.wideEditor) Lucide.Minimize2 else Lucide.Expand, "Change editor width", n = 30,
            glyph = 15, tag = "editor-size") { d.wideEditor = !d.wideEditor }
        ToolButton(Lucide.FolderOpen, "Open a strategy", n = 30, glyph = 16, tag = "load-script") { d.modal = Modal.OPEN }
        ToolButton(Lucide.Save, "Save strategy", n = 30, glyph = 16, tag = "save-script") { d.modal = Modal.SAVE }
        H(3)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 15.dp, bottom = 3.dp)) {
        Row(Modifier.fillMaxWidth().height(41.dp).clip(corner()).background(elevated).border(1.dp, outline, corner())
            .tap("Choose strategy example") { d.modal = Modal.EXAMPLES }.testTag("examples")
            .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(Lucide.FileCode2, dim, 16)
            H(9)
            T(d.assessment.name, Modifier.weight(1f), weight = medium)
            H(5)
            if (d.dirty) { Dot(gold, 6); H(7) }
            Glyph(Lucide.ChevronDown, subtle, 15)
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).horizontalScroll(rememberScrollState())) {
        for ((page, title) in listOf(Editor.CODE to "Code", Editor.INPUTS to "Inputs", Editor.EXECUTION to "Execution")) {
            Nav(title, page == d.editor, tag = "editor-$page") { d.editor = page }
        }
    }
    Rule()
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (d.editor) {
                Editor.CODE -> CodeEditor(d)
                Editor.INPUTS -> InputForm(d)
                Editor.EXECUTION -> Execution(d)
            }
        }
        Rule()
        val error = d.assessment.error
        if (error == null) Row(Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Glyph(if (d.dirty) Lucide.CircleAlert else Lucide.CircleCheck, if (d.dirty) gold else mint, 14)
            H(7)
            T(if (d.dirty) "Modified · run to apply" else "Script valid", Modifier.weight(1f),
                if (d.dirty) gold else subtle, 12, medium)
            T("${d.source.text.count { it == '\n' } + 1} lines", color = dim, size = 11, code = true)
        } else Row(Modifier.fillMaxWidth().tap { d.editor = Editor.CODE; d.goTo(error.line) }
            .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(Lucide.CircleAlert, red)
            H(8)
            T(error.message.orEmpty(), color = red, lines = 4, size = 12)
        }
        Box(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
            Row(Modifier.fillMaxWidth().height(44.dp).clip(corner(9)).background(Color(0xFF1E2036))
                .border(1.dp, Color(0xFF3C355D), corner(9)).tap("Draft a strategy with AI") { d.drawer = Drawer.ASSISTANT }
                .testTag("voice-assist").padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Glyph(Lucide.Sparkles, violet, 17)
                H(9)
                T("Describe a strategy…", Modifier.weight(1f), color = Color(0xFFC9B7F1), size = 13, weight = medium)
                Glyph(if (desktop) Lucide.Mic else Lucide.ChevronRight, violet, 17)
            }
        }
    }
}

internal fun Desk.goTo(line: Int) {
    val code = source.text.toString()
    val start = code.lineSequence().take(max(0, line - 1)).sumOf { it.length + 1 }.coerceAtMost(code.length)
    val end = code.indexOf('\n', start).takeIf { it >= 0 } ?: code.length
    source.edit { selection = TextRange(start, end) }
    jumpLine = line
}

private val syntax = Regex("""//[^\n]*|"[^"\n]*"|'[^'\n]*'|#[0-9A-Fa-f]{6,8}|\b\d+(?:\.\d+)?\b|\b[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*|>=|<=|!=|==|:=|[=<>*/+\-]""")
private val controlWords = setOf("if", "else", "not", "or", "and", "var", "true", "false", "na")
private val prices = setOf("close", "open", "high", "low", "volume", "bar_index", "hl2", "hlc3")
private val highlighter = OutputTransformation {
    val source = asCharSequence().toString()
    syntax.findAll(source).forEach { m ->
        val s = m.value
        val color = when {
            s.startsWith("//") -> quiet
            s.startsWith('"') || s.startsWith('\'') -> Color(0xFFA8DCA3)
            s.first().isDigit() -> gold
            s in controlWords -> violet
            s in prices -> Color(0xFF88CBF5)
            s.startsWith("color.") || s.startsWith('#') -> Color(0xFFF19CAC)
            s.startsWith("strategy.") || s == "strategy" -> Color(0xFFC09FE9)
            s.startsWith("ta.") || s.startsWith("input.") || source.getOrNull(m.range.last + 1) == '(' -> mint
            !s.first().isLetterOrDigit() -> Color(0xFF91A9C6)
            else -> null
        }
        if (color != null) addStyle(SpanStyle(color = color), m.range.first, m.range.last + 1)
    }
}

@Composable
private fun CodeEditor(d: Desk) {
    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    val code = d.source
    val error = d.assessment.error?.line
    val text = code.text.toString()
    val count = text.count { it == '\n' } + 1
    val lineHeight = 21.sp
    val typography = TextStyle(fontFamily = mono, fontSize = 12.sp, lineHeight = lineHeight, color = Color(0xFFD4E0EF))
    val height = with(androidx.compose.ui.platform.LocalDensity.current) { lineHeight.toPx() }
    LaunchedEffect(d.jumpLine) {
        d.jumpLine?.let {
            vertical.scrollTo(((it - 3) * height).roundToInt().coerceAtLeast(0))
            horizontal.scrollTo(0)
            d.jumpLine = null
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(canvas).testTag("code-box")) {
        val contentHeight = maxHeight
        val contentWidth = (maxWidth - 57.dp).coerceAtLeast(80.dp)
        Row(Modifier.fillMaxSize().verticalScroll(vertical).padding(top = 12.dp, bottom = 18.dp)) {
            Column(Modifier.width(39.dp)) {
                val numbers = remember(count) { (1..count).joinToString("\n") }
                BasicText(numbers, Modifier.fillMaxWidth(), style = typography.copy(textAlign = TextAlign.End,
                    fontSize = 11.sp, color = if (error != null) red else quiet))
            }
            H(12)
            BasicTextField(code, Modifier.weight(1f).horizontalScroll(horizontal)
                .widthIn(min = contentWidth).heightIn(min = (contentHeight - 33.dp).coerceAtLeast(100.dp))
                .testTag("script-source").semantics { contentDescription = "Strategy source" }
                .onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown && it.key == Key.Tab && !it.isCtrlPressed && !it.isShiftPressed) {
                        code.edit { replace(selection.min, selection.max, "    ") }
                        true
                    } else false
                },
                textStyle = typography, cursorBrush = SolidColor(mint), outputTransformation = highlighter,
                inputTransformation = InputTransformation.maxLengthReject(32768))
        }
        CodeScroll(vertical, true, Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(10.dp))
        CodeScroll(horizontal, false,
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 50.dp).height(10.dp))
    }
}

/** Draggable on a desktop, with native touch scrolling in the underlying editor on phones. */
@Composable
private fun CodeScroll(scroll: ScrollState, vertical: Boolean, modifier: Modifier) {
    if (scroll.maxValue == Int.MAX_VALUE || scroll.maxValue <= 0) return
    var length by remember { mutableFloatStateOf(0f) }
    val minimum = with(androidx.compose.ui.platform.LocalDensity.current) { 26.dp.toPx() }
    val thumb = maxOf(minimum, length * scroll.viewportSize / (scroll.maxValue.toFloat() + scroll.viewportSize))
    val range = length - thumb
    val drag = rememberDraggableState { delta ->
        if (range > 0) scroll.dispatchRawDelta(delta * scroll.maxValue / range)
    }
    Canvas(modifier.onSizeChanged { length = (if (vertical) it.height else it.width).toFloat() }
        .draggable(drag, if (vertical) Orientation.Vertical else Orientation.Horizontal)) {
        if (range <= 0f || scroll.maxValue <= 0) return@Canvas
        val at = range * scroll.value / scroll.maxValue
        val w = 4.dp.toPx()
        val pad = 3.dp.toPx()
        drawRoundRect(if (scroll.isScrollInProgress) dim else outline,
            if (vertical) Offset(pad, at) else Offset(at, pad),
            if (vertical) Size(w, thumb) else Size(thumb, w), CornerRadius(w))
    }
}

private fun numeric(x: Double): String = if (x % 1.0 == 0.0 && abs(x) < 1e12) x.toLong().toString() else x.toString()

@Composable
private fun NumberControl(
    title: String, value: Double, modifier: Modifier = Modifier, suffix: String = "",
    min: Double? = null, max: Double? = null, integer: Boolean = false, change: (Double) -> Unit,
) {
    var rendered by remember(title) { mutableStateOf(numeric(value)) }
    val current = rendered.replace(',', '.').toDoubleOrNull()
    val valid = current != null && current.isFinite() && (min == null || current >= min) &&
        (max == null || current <= max) && (!integer || current % 1.0 == 0.0)
    LaunchedEffect(value) {
        if (value != current) rendered = numeric(value)
    }
    Column(modifier) {
        Input(title, rendered, Modifier.fillMaxWidth(), suffix, tag = "value-$title") {
            rendered = it
            val v = it.replace(',', '.').toDoubleOrNull()
            if (v != null && v.isFinite() && (min == null || v >= min) && (max == null || v <= max) &&
                (!integer || v % 1.0 == 0.0)) change(v)
        }
        if (!valid) T("Using ${numeric(value)}", color = gold, size = 11)
    }
}

@Composable
private fun InputForm(d: Desk) {
    val fields = d.assessment.fields
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (fields.isEmpty()) T("Declare input.int, input.float or input.bool to edit parameters here.",
            color = subtle, lines = 4)
        for (f in fields) key(f.key, f.kind) {
            val value = d.overrides[f.key] ?: f.initial
            val change: (Double) -> Unit = { x ->
                d.overrides = if (x == f.initial) d.overrides - f.key else d.overrides + (f.key to x)
            }
            if (f.kind == InputKind.TOGGLE) Toggle(f.title, value == 1.0) { change(if (it) 1.0 else 0.0) }
            else NumberControl(f.title, value, Modifier.fillMaxWidth(), min = f.minimum, max = f.maximum,
                integer = f.kind == InputKind.INTEGER, change = change)
        }
        if (fields.isNotEmpty()) {
            Rule()
            Action("Restore defaults", Lucide.RotateCcw, border = outline) { d.overrides = emptyMap() }
            T("Inputs override the script defaults for the next run. The source stays unchanged.", color = dim, size = 12, lines = 4)
        }
    }
}

@Composable
private fun Execution(d: Desk) {
    val c = d.costs
    val m = d.market
    val limits = c.limits
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp)) {
        Subtitle("Virtual account")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NumberControl("Capital", c.capital, Modifier.weight(1f), m?.quote ?: "", min = 0.01, max = 1e12) {
                d.costs = d.costs.copy(capital = it)
            }
            NumberControl("Position", c.allocation, Modifier.weight(1f), "%", min = 0.001, max = 100.0) {
                d.costs = d.costs.copy(allocation = it)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NumberControl("Fee per fill", c.feeBps, Modifier.weight(1f), "bp", 0.0, 1000.0) {
                d.costs = d.costs.copy(feeBps = it)
            }
            NumberControl("Slippage", c.slippageBps, Modifier.weight(1f), "bp", 0.0, 1000.0) {
                d.costs = d.costs.copy(slippageBps = it)
            }
        }
        T("100 bp = 1%. Script properties override matching controls. No leverage or liquidation model.",
            color = dim, size = 12, lines = 4)
        Rule()
        Subtitle("Contract")
        if (limits == null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberControl("Price tick", c.tickSize, Modifier.weight(1f), min = 1e-12, max = 1e6) {
                    d.costs = d.costs.copy(tickSize = it)
                }
                NumberControl("Lot step", c.lot, Modifier.weight(1f), min = 0.0, max = 1e12) {
                    d.costs = d.costs.copy(lot = it)
                }
            }
            T("A zero lot step permits any fractional size.", color = dim, size = 12, lines = 2)
            if (m?.origin == Origin.ARCHIVE || m?.origin == Origin.REST) {
                Action("Load current Binance rules", Lucide.Download, border = outline,
                    tag = "read-filters", onClick = d::loadFilters)
            }
        } else {
            ValueRow("Minimum notional", compact(limits.minimum))
            ValueRow("Market lot", compact(limits.market.step))
            ValueRow("Tick", compact(limits.tick))
            T("Observed ${limits.observed.utc()} UTC. Historical rules may differ.", color = gold, size = 12, lines = 3)
            Action("Use custom rules", Lucide.Settings2, border = outline) { d.costs = d.costs.copy(limits = null) }
        }
        Rule()
        Subtitle("Fill assumptions")
        Toggle("Include funding", c.funding, m?.funding?.isNotEmpty() == true) { d.costs = d.costs.copy(funding = it) }
        if (m?.origin == Origin.ARCHIVE && m.funding.isEmpty()) {
            T("Enable funding when loading History to fetch the rates.", color = dim, size = 12, lines = 2)
        }
        Toggle("Use finer bars and prints", d.refine) { d.refine = it }
        Toggle("Close at end of test", d.settled) { d.settled = it }
        T("Unknown order within a candle", color = subtle, size = 12, weight = medium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((tie, label) in listOf(Tie.ADVERSE to "Adverse first", Tie.FAVORABLE to "Favorable first")) {
                Action(label, active = d.tie == tie, border = if (d.tie == tie) clear else outline,
                    height = 30, size = 12) { d.tie = tie }
            }
        }
    }
}
