// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.ui

import dev.kryvanta.lunixis.*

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

/**
 * Kryvanta VM Suite - Pure-Dark Solid Matte palette (Kryvanta Blue accent).
 */
object SuiteColors {
    val Bg = Color(0xFF09090B)
    val NavBg = Color(0xFF0E0E11)
    val Surface = Color(0xFF151518)
    val SurfaceElevated = Color(0xFF222226)
    val SurfaceInteractive = Color(0xFF2B2B31)
    val SurfaceSelected = Color(0x220A84FF)
    val Border = Color(0xFF28282E)
    val BorderMedium = Color(0xFF35353D)
    val Divider = Color(0xFF202026)
    val Accent = Color(0xFF0A84FF)
    val OnAccent = Color(0xFFFFFFFF)
    val AccentBright = Color(0xFF409CFF)
    val PrimaryBtn = Color(0xFF0A84FF)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextMuted = Color(0xFFA1A1AA)
    val TextSubtle = Color(0xFF71717A)
    val Success = Color(0xFF22C55E)
    val SuccessBg = Color(0x2222C55E)
    val Warn = Color(0xFFF59E0B)
    val WarnBg = Color(0x22F59E0B)
    val Error = Color(0xFFEF4444)
    val ErrorBg = Color(0x22EF4444)
}

object SuiteRadius {
    val Small = 8.dp
    val Control = 10.dp
    val Section = 14.dp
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
fun SuiteTopBar(
    title: String,
    badge: String? = null,
    rightText: String? = null,
    trailingAction: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(SuiteColors.Bg)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            SuiteBrandIcon(size = 22.dp)
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = title,
                color = SuiteColors.TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                letterSpacing = (-0.3).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!rightText.isNullOrBlank()) {
                Text(
                    text = rightText,
                    color = SuiteColors.TextMuted,
                    fontFamily = FontFamily.Monospace,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    fontSize = 11.sp,
                )
            }
            if (!badge.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(SuiteColors.Surface)
                        .border(1.dp, SuiteColors.Border, RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = badge,
                        color = SuiteColors.TextMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                }
            }
            if (trailingAction != null) {
                trailingAction()
            }
        }
    }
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
fun SuiteFooterBar(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(SuiteColors.Bg)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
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
