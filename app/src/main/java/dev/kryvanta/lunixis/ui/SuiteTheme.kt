// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kryvanta.suite.SuiteColors as Palette

/**
 * Kryvanta VM Suite - Pure-Dark Solid Matte palette (Kryvanta Blue accent).
 */
object SuiteColors {
    val Bg = Color(Palette.Bg)
    val NavBg = Color(Palette.NavBg)
    val Surface = Color(Palette.Surface)
    val SurfaceElevated = Color(Palette.SurfaceElevated)
    val SurfaceInteractive = Color(Palette.SurfaceInteractive)
    val SurfaceSelected = Color(Palette.SurfaceSelected)
    val Border = Color(Palette.Border)
    val BorderMedium = Color(Palette.BorderMedium)
    val Divider = Color(Palette.Divider)
    val Accent = Color(Palette.Accent)
    val AccentBg = Color(Palette.AccentBg)
    val GlassSurface = Color(Palette.GlassSurface)
    val GlassBorder = Color(Palette.GlassBorder)
    val OnAccent = Color(Palette.OnAccent)
    val AccentBright = Color(Palette.AccentBright)
    val PrimaryBtn = Color(Palette.Accent)
    val TextPrimary = Color(Palette.TextPrimary)
    val TextMuted = Color(Palette.TextMuted)
    val TextSubtle = Color(Palette.TextSubtle)
    val Success = Color(Palette.Success)
    val SuccessBg = Color(Palette.SuccessBg)
    val Warn = Color(Palette.Warn)
    val WarnBg = Color(Palette.WarnBg)
    val Error = Color(Palette.Error)
    val ErrorBg = Color(Palette.ErrorBg)
}

object SuiteRadius {
    val Small = 8.dp
    val Control = 10.dp
    val Card = 16.dp
}

enum class SuiteHubTab {
    MACHINES,
    GET_OS,
    CONFIG,
}

@Composable
fun SuiteBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(SuiteColors.Bg),
        content = content,
    )
}

@Composable
fun SuiteDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(SuiteColors.Divider),
    )
}

@Composable
fun SuiteSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text.uppercase(),
        color = SuiteColors.TextSubtle,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.9.sp,
        modifier = modifier.padding(top = 6.dp, bottom = 2.dp, start = 4.dp),
    )
}

@Composable
fun SuiteCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = SuiteRadius.Card,
    padding: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Surface(
        color = SuiteColors.Surface,
        shape = shape,
        border = BorderStroke(1.dp, SuiteColors.Border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

@Composable
fun SuiteSelectableItem(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(SuiteRadius.Control)
    val bg = if (selected) SuiteColors.SurfaceSelected else SuiteColors.SurfaceElevated
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .then(
                if (selected) Modifier.border(1.dp, SuiteColors.Accent, shape) else Modifier,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        content()
    }
}

@Composable
fun SuiteSettingRow(
    title: String,
    subtitle: String? = null,
    selected: Boolean = false,
    onSelect: () -> Unit,
    control: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(SuiteRadius.Control)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) SuiteColors.SurfaceSelected else SuiteColors.SurfaceElevated)
            .then(
                if (selected) Modifier.border(1.dp, SuiteColors.Accent.copy(alpha = 0.7f), shape) else Modifier,
            )
            .clickable(onClick = onSelect)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        ) {
            Text(
                text = title,
                color = SuiteColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = SuiteColors.TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
        }
        control()
    }
}

@Composable
fun <T> SuiteSegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelected: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(SuiteRadius.Control))
            .background(SuiteColors.Bg)
            .border(1.dp, SuiteColors.Border, RoundedCornerShape(SuiteRadius.Control))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for ((value, label) in options) {
            val active = value == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (active) SuiteColors.Accent else Color.Transparent)
                    .clickable { onSelected(value) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = label,
                    color = if (active) SuiteColors.OnAccent else SuiteColors.TextMuted,
                    fontSize = 12.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun SuiteStepper(
    valueText: String,
    canDecrement: Boolean,
    canIncrement: Boolean,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StepperBtn("-", enabled = canDecrement, onClick = onDecrement)
        Text(
            text = valueText,
            color = SuiteColors.TextPrimary,
            fontFamily = FontFamily.Monospace,
            style = TextStyle(fontFeatureSettings = "tnum"),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 42.dp),
        )
        StepperBtn("+", enabled = canIncrement, onClick = onIncrement)
    }
}

@Composable
private fun StepperBtn(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .width(34.dp)
            .height(30.dp)
            .clip(RoundedCornerShape(SuiteRadius.Small))
            .background(SuiteColors.SurfaceInteractive)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (enabled) SuiteColors.TextPrimary else SuiteColors.TextSubtle.copy(alpha = 0.45f),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
        )
    }
}

@Composable
fun SuiteToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = SuiteColors.OnAccent,
            checkedTrackColor = SuiteColors.Success,
            uncheckedThumbColor = SuiteColors.TextMuted,
            uncheckedTrackColor = SuiteColors.SurfaceInteractive,
            uncheckedBorderColor = SuiteColors.Border,
        ),
    )
}

@Composable
fun SuitePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingPlayIcon: Boolean = false,
) {
    val shape = RoundedCornerShape(SuiteRadius.Control)
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(shape)
            .background(SuiteColors.PrimaryBtn)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = text,
                color = SuiteColors.OnAccent,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (trailingPlayIcon) {
                PlayArrowIcon(tint = SuiteColors.OnAccent, size = 12.dp)
            }
        }
    }
}

@Composable
fun SuiteSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp),
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(SuiteRadius.Control)
    val borderColor = if (danger) SuiteColors.Error else SuiteColors.Border
    val contentColor = if (danger) SuiteColors.Error else SuiteColors.TextPrimary
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(shape)
            .background(if (danger) SuiteColors.ErrorBg else SuiteColors.SurfaceElevated)
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (leadingIcon != null) {
                leadingIcon()
            }
            Text(
                text = text,
                color = contentColor,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun <T> SuiteSegmentedBar(
    options: List<Pair<T, String>>,
    selected: T,
    onSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(SuiteRadius.Control)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(SuiteColors.Surface)
            .border(1.dp, SuiteColors.Border, shape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for ((value, label) in options) {
            val active = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(SuiteRadius.Small))
                    .background(if (active) SuiteColors.Accent else Color.Transparent)
                    .clickable { onSelected(value) }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (active) SuiteColors.OnAccent else SuiteColors.TextMuted,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun SuiteBottomNav(
    activeTab: SuiteHubTab,
    machinesLabel: String,
    getOsLabel: String,
    configLabel: String,
    onSelect: (SuiteHubTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SuiteColors.NavBg),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(SuiteColors.Divider),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavDockItem(
                label = machinesLabel,
                selected = activeTab == SuiteHubTab.MACHINES,
                onClick = { onSelect(SuiteHubTab.MACHINES) },
                icon = { tint -> MonitorIcon(tint = tint, size = 20.dp) },
                modifier = Modifier.weight(1f),
            )
            NavDockItem(
                label = getOsLabel,
                selected = activeTab == SuiteHubTab.GET_OS,
                onClick = { onSelect(SuiteHubTab.GET_OS) },
                icon = { tint -> DownloadCircleIcon(tint = tint, size = 20.dp) },
                modifier = Modifier.weight(1f),
            )
            NavDockItem(
                label = configLabel,
                selected = activeTab == SuiteHubTab.CONFIG,
                onClick = { onSelect(SuiteHubTab.CONFIG) },
                icon = { tint -> SettingsGearIcon(tint = tint, size = 20.dp) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun NavDockItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentTint = if (selected) SuiteColors.AccentBright else SuiteColors.TextSubtle
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .padding(bottom = 6.dp)
                .width(28.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (selected) SuiteColors.AccentBright else Color.Transparent),
        )
        icon(contentTint)
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            color = contentTint,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
