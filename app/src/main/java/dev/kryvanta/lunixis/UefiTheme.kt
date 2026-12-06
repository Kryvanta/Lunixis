// Koreon. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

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
 * Pure Dark Monolith palette aligned with Olyvexis, Trilith, iDesk, and Mirrovex.
 */
object UefiColors {
    val Bg = Color(0xFF000000)
    val Surface = Color(0xFF101010)
    val SurfaceElevated = Color(0xFF212121)
    val SurfaceInteractive = Color(0xFF292929)
    val SurfaceSelected = Color(0x220A84FF)
    val SurfaceAlt = Color(0xFF181818)
    val Border = Color(0xFF262626)
    val BorderMedium = Color(0x2EFFFFFF)
    val Divider = Color(0xFF202020)
    val Accent = Color(0xFF0A84FF)
    val PrimaryBtn = Color(0xFF0A84FF)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextMuted = Color(0xFFABABAB)
    val TextSubtle = Color(0xFF8E8E8E)
    val Success = Color(0xFF30D158)
    val SuccessBg = Color(0x2230D158)
    val Warn = Color(0xFFFF9F0A)
    val Error = Color(0xFFFF453A)
}

object DeskRadius {
    val Small = 8.dp
    val Control = 12.dp
    val Section = 16.dp
    val Card = 22.dp
}

@Composable
fun UefiBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(UefiColors.Bg),
        content = content,
    )
}

@Composable
fun UefiDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(UefiColors.Divider),
    )
}

@Composable
fun UefiTopBar(
    title: String,
    subtitle: String? = null,
    badge: String? = null,
    rightText: String? = null,
    trailingAction: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(UefiColors.Bg)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            UefiMarkIcon(size = 22.dp)
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    color = UefiColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    letterSpacing = (-0.3).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = UefiColors.TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!rightText.isNullOrBlank()) {
                Text(
                    text = rightText,
                    color = UefiColors.TextMuted,
                    fontFamily = FontFamily.Monospace,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    fontSize = 11.sp,
                )
            }
            if (!badge.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(UefiColors.Surface)
                        .border(1.dp, UefiColors.Border, RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = badge,
                        color = UefiColors.TextMuted,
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
fun UefiSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text.uppercase(),
        color = UefiColors.TextSubtle,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.9.sp,
        modifier = modifier.padding(top = 6.dp, bottom = 2.dp, start = 4.dp),
    )
}

@Composable
fun UefiCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = DeskRadius.Card,
    padding: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Surface(
        color = UefiColors.Surface,
        shape = shape,
        border = BorderStroke(1.dp, UefiColors.Border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

@Composable
fun UefiSelectableItem(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(DeskRadius.Control)
    val bg = if (selected) UefiColors.SurfaceSelected else UefiColors.SurfaceElevated
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .then(
                if (selected) Modifier.border(1.dp, UefiColors.Accent, shape) else Modifier,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        content()
    }
}

@Composable
fun UefiSettingRow(
    title: String,
    subtitle: String? = null,
    selected: Boolean = false,
    onSelect: () -> Unit,
    control: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(DeskRadius.Control)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) UefiColors.SurfaceSelected else UefiColors.SurfaceElevated)
            .then(
                if (selected) Modifier.border(1.dp, UefiColors.Accent.copy(alpha = 0.7f), shape) else Modifier,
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
                color = UefiColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = UefiColors.TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
        }
        control()
    }
}

@Composable
fun <T> UefiSegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelected: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(DeskRadius.Control))
            .background(UefiColors.Bg)
            .border(1.dp, UefiColors.Border, RoundedCornerShape(DeskRadius.Control))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for ((value, label) in options) {
            val active = value == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (active) UefiColors.Accent else Color.Transparent)
                    .clickable { onSelected(value) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = label,
                    color = if (active) Color.White else UefiColors.TextMuted,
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
fun UefiStepper(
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
            color = UefiColors.TextPrimary,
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
            .clip(RoundedCornerShape(DeskRadius.Small))
            .background(UefiColors.SurfaceInteractive)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (enabled) UefiColors.TextPrimary else UefiColors.TextSubtle.copy(alpha = 0.45f),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
        )
    }
}

@Composable
fun UefiToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = UefiColors.Accent,
            uncheckedThumbColor = UefiColors.TextMuted,
            uncheckedTrackColor = UefiColors.SurfaceInteractive,
            uncheckedBorderColor = UefiColors.Border,
        ),
    )
}

@Composable
fun UefiFooterBar(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(UefiColors.Bg)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
fun UefiPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingPlayIcon: Boolean = false,
) {
    val shape = RoundedCornerShape(DeskRadius.Control)
    Box(
        modifier = modifier
            .height(50.dp)
            .clip(shape)
            .background(UefiColors.PrimaryBtn)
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
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (trailingPlayIcon) {
                PlayArrowIcon(tint = Color.White, size = 12.dp)
            }
        }
    }
}

@Composable
fun UefiSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp),
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(DeskRadius.Control)
    val borderColor = if (danger) UefiColors.Error.copy(alpha = 0.65f) else UefiColors.BorderMedium
    val contentColor = if (danger) UefiColors.Error else UefiColors.TextPrimary
    Box(
        modifier = modifier
            .height(46.dp)
            .clip(shape)
            .background(UefiColors.SurfaceElevated)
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
