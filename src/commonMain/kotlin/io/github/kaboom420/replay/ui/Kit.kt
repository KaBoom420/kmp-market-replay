package io.github.kaboom420.replay.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.github.kaboom420.replay.resources.*
import org.jetbrains.compose.resources.Font
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.composables.icons.lucide.*
import io.github.kaboom420.chart.ChartColors
import kotlinx.coroutines.delay

internal val inter: FontFamily @Composable get() = FontFamily(
    Font(Res.font.inter_regular, FontWeight.Normal),
    Font(Res.font.inter_medium, FontWeight.Medium),
    Font(Res.font.inter_semibold, FontWeight.SemiBold),
    Font(Res.font.inter_bold, FontWeight.Bold),
)
internal val mono: FontFamily @Composable get() = FontFamily(
    Font(Res.font.jetbrainsmononl_regular, FontWeight.Normal),
    Font(Res.font.jetbrainsmononl_medium, FontWeight.Medium),
)
internal val medium = FontWeight.Medium
internal val strong = FontWeight.SemiBold
internal val bold = FontWeight.Bold
internal val clear = Color.Transparent
internal val canvas = Color(0xFF0C1119)
internal val panel = Color(0xFF101720)
internal val rail = Color(0xFF10161F)
internal val elevated = Color(0xFF18212E)
internal val hover = Color(0xFF1F2B39)
internal val divider = Color(0xFF222D3B)
internal val outline = Color(0xFF303F50)
internal val ink = Color(0xFFE9EFF7)
internal val subtle = Color(0xFFA6B4C7)
internal val dim = Color(0xFF8494A9)
internal val quiet = Color(0xFF66788F)
internal val mint = Color(0xFF3BDFC1)
internal val green = Color(0xFF27C6A0)
internal val red = Color(0xFFFF647D)
internal val blue = Color(0xFF70AEFF)
internal val violet = Color(0xFFBB9AFF)
internal val gold = Color(0xFFFFBB65)
internal val onMint = Color(0xFF06241D)
internal val tealSurface = Color(0xFF13322F)
internal val chartColors = ChartColors(background = canvas, text = ink, muted = dim, grid = Color(0xFF19222E),
    border = divider, selection = mint, surface = hover, panel = panel, up = green, down = red)
internal fun pnlColor(x: Double) = if (x > 0) mint else if (x < 0) red else subtle
internal fun corner(n: Int = 7) = RoundedCornerShape(n.dp)
internal fun Modifier.tap(label: String? = null, action: () -> Unit): Modifier = this
    .then(if (label == null) Modifier else Modifier.semantics { contentDescription = label })
    .pointerHoverIcon(PointerIcon.Hand)
    .clickable(role = Role.Button, onClick = action)

@Composable
internal fun T(
    text: String, modifier: Modifier = Modifier, color: Color = ink, size: Int = 13,
    weight: FontWeight = FontWeight.Normal, code: Boolean = false, lines: Int = 1,
    align: TextAlign = TextAlign.Start, spacing: Float = 0f,
) {
    BasicText(text, modifier, style = TextStyle(color = color, fontSize = size.sp,
        fontFamily = if (code) mono else inter, fontWeight = weight, textAlign = align,
        letterSpacing = spacing.sp, lineHeight = (size + if (lines == 1) 4 else 6).sp),
        maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Glyph(image: ImageVector, tint: Color = dim, n: Int = 16, modifier: Modifier = Modifier) {
    Icon(imageVector = image, contentDescription = null, modifier = modifier.size(n.dp), tint = tint)
}

@Composable
internal fun Brand(size: Int = 30) {
    Canvas(Modifier.size(size.dp)) {
        val width = this.size.width / 32
        fun slash(start: Float, y: Float, len: Float, color: Color) {
            val path = Path().apply {
                moveTo(start * width, y * width)
                lineTo((start + 6.4f) * width, (y - 4.0f) * width)
                lineTo((start + 6.4f) * width, (y + len - 4.0f) * width)
                lineTo(start * width, (y + len) * width)
                close()
            }
            drawPath(path, color)
        }
        slash(1.0f, 16f, 13f, Color(0xFF27AD9D))
        slash(10.0f, 9.5f, 20f, mint)
        slash(19.0f, 12f, 13f, Color(0xFF64F9DF))
        drawLine(mint, Offset(22.2f * width, 3f * width), Offset(22.2f * width, 27f * width), 1.65f * width)
        drawLine(mint, Offset(13.2f * width, 3.5f * width), Offset(13.2f * width, 30f * width), 1.65f * width)
    }
}

@Composable internal fun Rule(modifier: Modifier = Modifier) { Box(modifier.fillMaxWidth().height(1.dp).background(divider)) }
@Composable internal fun VRule(n: Int = 19) { Box(Modifier.height(n.dp).width(1.dp).background(divider)) }
@Composable internal fun H(n: Int) { Spacer(Modifier.width(n.dp)) }
@Composable internal fun V(n: Int) { Spacer(Modifier.height(n.dp)) }
@Composable internal fun Dot(color: Color, n: Int = 6) { Box(Modifier.size(n.dp).background(color, CircleShape)) }

@Composable
internal fun Hint(text: String, active: Boolean) {
    if (!active || text.isBlank()) return
    var show by remember(text) { mutableStateOf(false) }
    LaunchedEffect(text) { delay(480); show = true }
    if (show) Popup(Alignment.BottomCenter, IntOffset(0, 38), properties = PopupProperties(focusable = false)) {
        T(text, Modifier.shadow(10.dp, corner()).background(hover, corner()).border(1.dp, outline, corner())
            .padding(horizontal = 10.dp, vertical = 7.dp), size = 12, weight = medium)
    }
}

@Composable
internal fun Action(
    title: String, icon: ImageVector? = null, modifier: Modifier = Modifier,
    color: Color = subtle, fill: Color = clear, border: Color = clear, label: String = title,
    height: Int = 34, size: Int = 13, glyph: Int = 16, enabled: Boolean = true,
    active: Boolean = false, tag: String = "", down: Boolean = false, tip: String = "",
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hot by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val shape = corner()
    val bg = when {
        active -> tealSurface
        hot && enabled && fill == clear -> hover
        hot && enabled -> lerp(fill, ink, 0.1f)
        else -> fill
    }
    val fg = if (active) mint else if (hot && color == subtle) ink else color
    val edge = if (focused && enabled) mint else border
    val iconOnly = title.isEmpty() && !down
    Row(modifier.height(height.dp).then(if (iconOnly) Modifier.width(height.dp) else Modifier)
        .then(if (tag.isEmpty()) Modifier else Modifier.testTag(tag))
        .alpha(if (enabled) 1f else 0.45f).clip(shape).background(bg)
        .then(if (edge == clear) Modifier else Modifier.border(1.dp, edge, shape))
        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
        .then(if (label.isNotEmpty() && label != title) Modifier.semantics { contentDescription = label } else Modifier)
        .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = if (iconOnly) 0.dp else if (height <= 30) 8.dp else 12.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Glyph(icon, fg, glyph)
        if (icon != null && title.isNotEmpty()) H(7)
        if (title.isNotEmpty()) T(title, color = fg, size = size, weight = if (fill == mint) strong else medium)
        if (down) { H(5); Glyph(Lucide.ChevronDown, fg, 13) }
        Hint(if (tip.isNotEmpty()) tip else if (iconOnly) label else "", hot)
    }
}

@Composable
internal fun Button(
    title: String, icon: ImageVector? = null, modifier: Modifier = Modifier, enabled: Boolean = true,
    tag: String = "", height: Int = 36, onClick: () -> Unit,
) = Action(title, icon, modifier, onMint, mint, enabled = enabled, tag = tag, height = height, onClick = onClick)

@Composable
internal fun ToolButton(
    icon: ImageVector, label: String, active: Boolean = false, n: Int = 34, glyph: Int = 17,
    enabled: Boolean = true, color: Color = subtle, tag: String = "", onClick: () -> Unit,
) = Action("", icon, color = color, label = label, height = n, glyph = glyph, active = active,
    tag = tag, enabled = enabled, onClick = onClick)

@Composable
internal fun Nav(
    text: String, active: Boolean, icon: ImageVector? = null, count: String? = null,
    height: Int = 42, modifier: Modifier = Modifier, tag: String = "", onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hot by interaction.collectIsHoveredAsState()
    val fg = when { active -> mint; hot -> ink; else -> dim }
    Box(modifier.height(height.dp).background(if (hot) elevated else clear).drawBehind {
        if (active) drawRect(mint, topLeft = Offset(0f, size.height - 2.dp.toPx()))
    }
        .then(if (tag.isBlank()) Modifier else Modifier.testTag(tag)).pointerHoverIcon(PointerIcon.Hand)
        .clickable(interaction, indication = null, role = Role.Tab, onClick = onClick)) {
        Row(Modifier.align(Alignment.Center).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Glyph(icon, fg, 16); H(7) }
            T(text, color = fg, weight = if (active) strong else medium, size = 13)
            if (count != null) {
                H(6)
                T(count, Modifier.background(if (active) tealSurface else elevated, corner(5))
                    .padding(horizontal = 6.dp, vertical = 2.dp), fg, 11, medium, true)
            }
        }
    }
}

@Composable
internal fun EntryBox(
    field: TextFieldState, name: String, modifier: Modifier = Modifier, placeholder: String = "",
    tail: String = "", tag: String = "", multiline: Boolean = false, enabled: Boolean = true, code: Boolean = false,
) {
    val source = remember { MutableInteractionSource() }
    val focus by source.collectIsFocusedAsState()
    Row(modifier.heightIn(min = 36.dp).clip(corner()).background(canvas)
        .border(1.dp, if (focus) mint else outline, corner())
        .alpha(if (enabled) 1f else 0.55f).padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(field, Modifier.weight(1f).semantics { contentDescription = name }
            .then(if (tag.isBlank()) Modifier else Modifier.testTag(tag)),
            enabled = enabled,
            lineLimits = if (multiline) TextFieldLineLimits.MultiLine(minHeightInLines = 2, maxHeightInLines = 7)
                else TextFieldLineLimits.SingleLine,
            interactionSource = source, cursorBrush = SolidColor(mint),
            textStyle = TextStyle(color = ink, fontFamily = if (code) mono else inter, fontSize = 13.sp, lineHeight = 19.sp),
            decorator = { inner ->
                Box {
                    if (field.text.isEmpty()) T(placeholder, color = quiet, lines = if (multiline) 2 else 1)
                    inner()
                }
            })
        if (tail.isNotBlank()) { H(6); T(tail, color = quiet, size = 12, weight = medium) }
    }
}

@Composable
internal fun Input(
    label: String, value: String, modifier: Modifier = Modifier, suffix: String = "",
    placeholder: String = "", tag: String = "", enabled: Boolean = true, change: (String) -> Unit,
) {
    val state = rememberTextFieldState(value)
    val update by rememberUpdatedState(change)
    val item by rememberUpdatedState(value)
    LaunchedEffect(value) {
        if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { if (item != it) update(it) }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        T(label, color = subtle, size = 12, weight = medium)
        EntryBox(state, label, Modifier.fillMaxWidth(), placeholder, suffix, tag, enabled = enabled, code = true)
    }
}

@Composable
internal fun Toggle(title: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f)
        .clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        T(title, Modifier.weight(1f), color = subtle, weight = medium, lines = 2)
        Box(Modifier.size(33.dp, 19.dp).background(if (checked) mint else outline, CircleShape).padding(3.dp)) {
            Box(Modifier.align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                .size(13.dp).background(if (checked) onMint else dim, CircleShape))
        }
    }
}

@Composable
internal fun Subtitle(text: String, modifier: Modifier = Modifier) =
    T(text.uppercase(), modifier, dim, 11, strong, spacing = 0.8f)

@Composable
internal fun ValueRow(label: String, value: String, color: Color = ink, n: Int = 13) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        T(label, Modifier.weight(1f), color = dim, size = n)
        T(value, color = color, size = n, weight = medium, code = true)
    }
}

@Composable
internal fun Sheet(title: String, close: () -> Unit, width: Int = 510, body: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0x97040910)), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClick = close))
        Column(Modifier.padding(13.dp).widthIn(max = width.dp).fillMaxWidth().heightIn(max = 730.dp)
            .shadow(22.dp, corner(14)).background(panel, corner(14)).border(1.dp, outline, corner(14))
            .clickable(remember { MutableInteractionSource() }, null) {}.padding(20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                T(title, Modifier.weight(1f), ink, 18, strong)
                ToolButton(Lucide.X, "Close dialog", onClick = close)
            }
            V(14)
            Column(Modifier.verticalScroll(rememberScrollState())) { body() }
        }
    }
}
