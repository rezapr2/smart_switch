package com.goldatlas.smartswitch.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.ui.theme.Palette

/** The on/off switch of the design: an orange track with a black power knob when on. */
@Composable
fun PowerToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    large: Boolean = false,
) {
    val width = if (large) 64.dp else 54.dp
    val height = if (large) 36.dp else 30.dp
    val knob = height - 6.dp
    val offset by animateDpAsState(if (checked) width - knob - 3.dp else 3.dp, spring(stiffness = 700f), label = "knob")
    val track by animateColorAsState(if (checked) Palette.Orange else Palette.Track, label = "track")
    val knobColor by animateColorAsState(if (checked) Palette.Ink else Color.White, label = "knobColor")
    val iconColor by animateColorAsState(if (checked) Color.White else Palette.InkSoft, label = "icon")
    Box(
        modifier
            .size(width, height)
            .clip(CircleShape)
            .background(track.copy(alpha = if (enabled) 1f else 0.45f))
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset { IntOffset(offset.roundToPx(), 0) }
                .size(knob)
                .shadow(if (checked) 0.dp else 2.dp, CircleShape)
                .background(knobColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.PowerSettingsNew, null, tint = iconColor, modifier = Modifier.size(knob * 0.55f))
        }
    }
}

@Composable
fun PillChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val bg by animateColorAsState(if (selected) Palette.Orange else Palette.Card, label = "chip")
    val fg by animateColorAsState(if (selected) Color.White else Palette.Ink, label = "chipText")
    Row(
        modifier
            .height(44.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
        Text(text, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
fun CircleIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    container: Color = Palette.Card,
    content: Color = Palette.Ink,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(container.copy(alpha = if (enabled) container.alpha else container.alpha * 0.5f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, contentDescription,
            tint = if (enabled) content else content.copy(alpha = 0.4f),
            modifier = Modifier.size(size * 0.44f),
        )
    }
}

@Composable
fun SoftCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: PaddingValues = PaddingValues(20.dp),
    color: Color = Palette.Card,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier
            .clip(shape)
            .background(color, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
    ) { content() }
}

/** The title row of a screen: round back button, centered title, and room for one round action. */
@Composable
fun TopBar(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, action: @Composable () -> Unit = { Spacer(Modifier.size(48.dp)) }) {
    Row(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIconButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back), onBack)
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        action()
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        action()
    }
}

/** The main action of a screen. */
@Composable
fun OrangeButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, dark: Boolean = false) {
    val bg = if (dark) Palette.Ink else Palette.Orange
    Row(
        modifier
            .height(56.dp)
            .clip(CircleShape)
            .background(if (enabled) bg else bg.copy(alpha = 0.35f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

/** A quiet button, white or grey. */
@Composable
fun SoftButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, color: Color = Palette.Fill, content: Color = Palette.Ink, enabled: Boolean = true) {
    Row(
        modifier
            .height(48.dp)
            .clip(CircleShape)
            .background(color)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (enabled) content else content.copy(alpha = 0.4f), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = if (enabled) content else content.copy(alpha = 0.4f), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(8.dp).background(color, CircleShape))
}

/** An icon in a soft circle: orange when [active]. */
@Composable
fun IconBadge(icon: ImageVector, active: Boolean, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    val bg by animateColorAsState(if (active) Palette.OrangeSoft else Palette.Fill, label = "badge")
    val fg by animateColorAsState(if (active) Palette.Orange else Palette.InkSoft, label = "badgeIcon")
    Box(modifier.size(size).background(bg, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(size * 0.5f))
    }
}

/** Off / unchanged / on, for one switch in a scene or schedule. */
@Composable
fun TriStateSelector(value: Boolean?, onChange: (Boolean?) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(CircleShape)
            .background(Palette.Fill)
            .padding(3.dp),
    ) {
        listOf(false to R.string.relay_state_off, null to R.string.relay_state_keep, true to R.string.relay_state_on).forEach { (v, label) ->
            val selected = value == v
            val bg = when {
                !selected -> Color.Transparent
                v == true -> Palette.Orange
                v == false -> Palette.Ink
                else -> Palette.Card
            }
            val fg = if (selected && v != null) Color.White else if (selected) Palette.Ink else Palette.InkSoft
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(bg)
                    .clickable(role = Role.RadioButton) { onChange(v) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(label), color = fg, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** A labelled box that opens a picker, like the time boxes of the design. */
@Composable
fun ValueBox(label: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(20.dp),
        color = Palette.Fill,
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.InkSoft)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    value,
                    style = MaterialTheme.typography.titleLarge,
                    color = if (enabled) Palette.Ink else Palette.InkSoft,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
                Icon(Icons.Rounded.KeyboardArrowDown, null, tint = Palette.InkSoft)
            }
        }
    }
}
