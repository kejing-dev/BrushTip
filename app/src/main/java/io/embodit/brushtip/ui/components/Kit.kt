package io.embodit.brushtip.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentControlDefaults
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import io.embodit.brushtip.ui.debug.probe
import io.embodit.brushtip.ui.theme.BtColors
import io.embodit.brushtip.ui.theme.BtType

// ================================================================================================= building blocks

enum class KeyKind { PRIMARY, NORMAL, DANGER }

/** True on the dark Stage plates: plain keys turn light there. */
internal val LocalOnDark = staticCompositionLocalOf { false }

/** Height of every key (profile B31 / ui_gates button-height: >= 64 dp). */
internal val KEY_H = 64.dp

/** Gap between keys side by side (ui_gates button-gap: >= 16 dp). */
internal val GAP = 16.dp

/**
 * A text key, 64 dp high, always with words (B19). Primary = 朱砂 + white (one per screen, design M3); danger = coral +
 * dark ink; normal = an opaque dark key with white ink on the glass, a light key with dark ink on a plate.
 */
@Composable
internal fun Key(text: String, name: String, kind: KeyKind = KeyKind.NORMAL, icon: Int? = null, enabled: Boolean = true, modifier: Modifier = Modifier, height: Dp = KEY_H, onClick: () -> Unit) {
    val onDark = LocalOnDark.current
    val (fill, ink) = when (kind) {
        KeyKind.PRIMARY -> BtColors.Accent to BtColors.OnAccent
        KeyKind.DANGER -> BtColors.DangerKey to BtColors.OnFill
        KeyKind.NORMAL -> if (onDark) BtColors.KeyFillLight to BtColors.OnFill else BtColors.KeyFill to BtColors.KeyInk
    }
    val colors = ButtonDefaults.buttonColors(containerColor = if (enabled) fill else fill.copy(alpha = 0.45f), contentColor = if (enabled) ink else ink.copy(alpha = 0.7f))
    Button(
        onClick = onClick,
        modifier = modifier.probe(name).height(height),
        enabled = enabled,
        size = ButtonDefaults.Regular.copy(height = 64.dp),
        shape = CircleShape,
        colors = colors,
    ) {
        if (icon != null) {
            Icon(painter = painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp), tint = ink)
            Spacer(Modifier.width(6.dp))
        }
        Text(text = text, maxLines = 2, color = ink, style = BtType.button, textAlign = TextAlign.Center, onTextLayout = fits("key/$name"))
    }
}

/** An icon key with its function in [description] (mute, back); 64 x 64 dp. */
@Composable
internal fun IconKey(icon: Int, description: String, name: String, enabled: Boolean = true, onClick: () -> Unit) {
    val onDark = LocalOnDark.current
    val fill = if (onDark) BtColors.KeyFillLight else BtColors.KeyFill
    val ink = if (onDark) BtColors.OnFill else BtColors.KeyInk
    IconButton(
        onClick = onClick,
        modifier = Modifier.probe(name),
        colors = IconButtonDefaults.iconButtonColors(containerColor = fill, contentColor = ink),
        size = IconButtonDefaults.iconButtonSize(width = 64.dp, height = 64.dp),
        enabled = enabled,
    ) {
        Icon(painter = painterResource(icon), contentDescription = description, modifier = Modifier.size(26.dp), tint = ink)
    }
}

@Composable
private fun segColors() =
    SegmentControlDefaults.colors(
        itemBackgroundColor = Color.Transparent,
        itemContentColor = BtColors.OnFill,
        selectedItemBackgroundColor = BtColors.Warning,
        selectedItemContentColor = BtColors.OnFill,
    )

/**
 * Options inside a page (D8: never to switch pages; always inside a labelled row). Every item takes the widest label +
 * 28 dp, at least [itemWidth]; 56 dp high (profile D44: segment controls >= 48 dp).
 */
@Composable
internal fun <T> Segments(options: List<Pair<T, String>>, selected: T?, name: String, itemWidth: Int, enabled: Boolean = true, onPick: (T) -> Unit) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = BtType.label
    val w = remember(options.map { it.second }, itemWidth, style, density) {
        options.maxOf { (_, label) -> maxOf(itemWidth.dp, with(density) { (measurer.measure(label, style, maxLines = 1).size.width * 1.1f).toDp() } + 28.dp) }
    }
    // gate:allow tabs-segment in-page option wrapper, only ever called inside a labelled row (never to switch pages)
    SegmentControl(modifier = Modifier.width(w * options.size + 8.dp).height(56.dp), backgroundColor = BtColors.KeyFillLight) {
        options.forEach { (v, label) ->
            val sel = v == selected
            SegmentItem(
                selected = sel,
                onClick = { if (enabled) onPick(v) },
                modifier = Modifier.width(w).height(48.dp).probe("${name}_$v"),
                textStyle = BtType.label,
                colors = segColors(),
                title = { Text(text = label, maxLines = 1, color = BtColors.OnFill.copy(alpha = if (sel || enabled) 1f else 0.45f), style = BtType.label, onTextLayout = fits("seg/${name}_$v")) },
            )
        }
    }
}

/** A switch inside a row that is at least 64 dp high (profile D44: the clickable row is the target). */
@Composable
internal fun SwitchRow(label: String, checked: Boolean, name: String, onChange: (Boolean) -> Unit) {
    LabelRow(label, name) { Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.probe("${name}_switch")) }
}

@Composable
internal fun Line(text: String, name: String, style: TextStyle = BtType.bodySmall, lines: Int = 2, color: Color = PicoTheme.colorScheme.labelPrimary, align: TextAlign? = null, modifier: Modifier = Modifier) {
    Text(text = text, style = style, color = color, maxLines = lines, textAlign = align ?: TextAlign.Start, modifier = modifier.probe(name), onTextLayout = fits("text/$name"))
}

/** An opaque inline bar: readable on any glass. [warn] = amber with dark ink. */
@Composable
internal fun InlineBar(text: String, name: String, warn: Boolean = false, trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(18.dp)).background(if (warn) BtColors.Warning else BtColors.BarBg).padding(horizontal = 16.dp, vertical = 6.dp).probe(name),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(GAP),
    ) {
        Text(text = text, style = BtType.bodySmall, color = if (warn) BtColors.OnFill else BtColors.BarInk, maxLines = 3, modifier = Modifier.weight(1f), onTextLayout = fits("bar/$name"))
        if (trailing != null) CompositionLocalProvider(LocalOnDark provides !warn) { trailing(this) }
    }
}

@Composable
internal fun TitleRow(title: String, name: String = "title", leading: (@Composable RowScope.() -> Unit)? = null, trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        leading?.invoke(this)
        Text(text = title, style = BtType.title, color = PicoTheme.colorScheme.labelPrimary, maxLines = 2, modifier = Modifier.weight(1f).probe(name), onTextLayout = fits("control/$name"))
        trailing?.invoke(this)
    }
}

/**
 * A page of the window: title row, the content vertically centred in the rest (profile D44 short pages: content
 * centred, blank <= 25 %), an optional bottom row. No scrolling: every page is designed to fit (design D16).
 */
@Composable
internal fun Page(title: String?, leading: (@Composable RowScope.() -> Unit)? = null, trailing: (@Composable RowScope.() -> Unit)? = null, bottom: (@Composable RowScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().probe("page")) {
        if (title != null) TitleRow(title, leading = leading, trailing = trailing)
        Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = EvenSpaced) { content() }
        if (bottom != null) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP), verticalAlignment = Alignment.CenterVertically) { bottom() }
        }
    }
}

/**
 * Vertical arrangement of a page's content (round 2, QA #1: short pages). The space left over is shared evenly above,
 * between and below the items (at least [GAP] between items), so a short page has no single large empty band and no
 * large margin; a full page is the plain [GAP] stack.
 */
internal object EvenSpaced : Arrangement.Vertical {
    override val spacing = GAP

    override fun androidx.compose.ui.unit.Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        if (sizes.isEmpty()) return
        val min = GAP.roundToPx()
        val used = sizes.sum()
        val free = totalSize - used
        val even = free / (sizes.size + 1)
        val (lead, gap) = if (even >= min) even to even else {
            val g = min
            val rest = (totalSize - used - g * (sizes.size - 1)).coerceAtLeast(0)
            rest / 2 to g
        }
        var y = lead
        sizes.forEachIndexed { i, h ->
            outPositions[i] = y
            y += h + gap
        }
    }
}

@Composable
internal fun LabelRow(label: String, name: String, control: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GAP)) {
        Text(text = label, style = BtType.bodySmall, color = PicoTheme.colorScheme.labelPrimary, maxLines = 2, modifier = Modifier.weight(1f).probe(name), onTextLayout = fits("label/$name"))
        control()
    }
}

/** A tappable card row (settings entries, "我的" cards): 72 dp, label left, chevron right. */
@Composable
internal fun EntryRow(text: String, sub: String?, name: String, icon: Int?, enabled: Boolean = true, onClick: () -> Unit) {
    Key(text = if (sub != null) "$text · $sub" else text, name = name, icon = icon, enabled = enabled, modifier = Modifier.fillMaxWidth(), onClick = onClick)
}

@Composable
internal fun Dot(color: Color, size: Dp = 8.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color))
}
