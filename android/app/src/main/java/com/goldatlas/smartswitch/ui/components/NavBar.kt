package com.goldatlas.smartswitch.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.goldatlas.smartswitch.ui.theme.Palette

data class NavItem(val icon: ImageVector, val label: String)

/** The floating dark pill of the design, with the current tab in orange. */
@Composable
fun FloatingNavBar(items: List<NavItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .shadow(16.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.3f))
            .clip(CircleShape)
            .background(Palette.NavPill)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, item ->
            val isSelected = index == selected
            val bg by animateColorAsState(if (isSelected) Palette.Orange else Palette.NavItem, label = "nav")
            val size by animateDpAsState(if (isSelected) 56.dp else 50.dp, label = "navSize")
            Box(
                Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(bg)
                    .clickable(role = Role.Tab) { onSelect(index) }
                    .semantics {
                        contentDescription = item.label
                        this.selected = isSelected
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(item.icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
    }
}
