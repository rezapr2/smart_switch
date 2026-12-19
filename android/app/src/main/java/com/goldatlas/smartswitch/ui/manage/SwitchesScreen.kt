package com.goldatlas.smartswitch.ui.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.data.Room
import com.goldatlas.smartswitch.data.SwitchInfo
import com.goldatlas.smartswitch.ui.AppState
import com.goldatlas.smartswitch.ui.AppViewModel
import com.goldatlas.smartswitch.ui.GreyChip
import com.goldatlas.smartswitch.ui.NameDialog
import com.goldatlas.smartswitch.ui.SwitchEditSheet
import com.goldatlas.smartswitch.ui.components.IconBadge
import com.goldatlas.smartswitch.ui.components.OrangeButton
import com.goldatlas.smartswitch.ui.components.SectionHeader
import com.goldatlas.smartswitch.ui.components.SoftCard
import com.goldatlas.smartswitch.ui.components.StatusDot
import com.goldatlas.smartswitch.ui.components.image
import com.goldatlas.smartswitch.ui.switchName
import com.goldatlas.smartswitch.ui.tabContentPadding
import com.goldatlas.smartswitch.ui.theme.Palette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SwitchesScreen(
    state: AppState,
    viewModel: AppViewModel,
    onEditScene: (String) -> Unit,
    onNewScene: () -> Unit,
    onAddController: () -> Unit,
) {
    val home = state.home
    var editing by remember { mutableStateOf<SwitchInfo?>(null) }
    var editingRoom by remember { mutableStateOf<Room?>(null) }
    var addingRoom by remember { mutableStateOf(false) }

    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = top + 12.dp, bottom = tabContentPadding().calculateBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column {
                Text(stringResource(R.string.rooms_and_switches), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.rooms_and_switches_intro), style = MaterialTheme.typography.bodySmall, color = Palette.InkSoft)
            }
        }

        if (home.controllers.isEmpty() && state.loaded) {
            item {
                SoftCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text(stringResource(R.string.no_controllers), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(12.dp))
                        OrangeButton(stringResource(R.string.add_controller), onAddController, Modifier.fillMaxWidth())
                    }
                }
            }
            return@LazyColumn
        }

        item { SectionHeader(stringResource(R.string.rooms)) }
        item {
            SoftCard(Modifier.fillMaxWidth()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    home.rooms.forEach { room ->
                        val count = home.switches.count { it.roomId == room.id }
                        GreyChip("${room.name}  $count", false) { editingRoom = room }
                    }
                    GreyChip(stringResource(R.string.add_room), false, icon = true) { addingRoom = true }
                }
            }
        }

        item {
            SectionHeader(stringResource(R.string.scenes)) {
                TextButton(onClick = onNewScene) { Text(stringResource(R.string.new_scene), color = Palette.Orange) }
            }
        }
        item {
            SoftCard(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 8.dp)) {
                Column {
                    if (home.scenes.isEmpty()) {
                        Text(
                            stringResource(R.string.no_scenes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Palette.InkSoft,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        )
                    }
                    home.scenes.forEachIndexed { i, scene ->
                        if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = Palette.Fill)
                        ListRow(
                            icon = scene.icon.image,
                            title = scene.name,
                            subtitle = listOf(
                                home.room(scene.roomId)?.name ?: stringResource(R.string.every_room),
                                pluralStringResource(R.plurals.switch_count, scene.actions.size, scene.actions.size),
                            ).joinToString(" · "),
                            onClick = { onEditScene(scene.id) },
                        )
                    }
                }
            }
        }

        home.controllers.forEach { controller ->
            item(key = "controller-${controller.id}") {
                SectionHeader(controller.name) {
                    StatusDot(if (state.isOnline(controller.id)) Palette.Online else Palette.InkSoft)
                    Spacer(Modifier.width(8.dp))
                    Text(controller.address, style = MaterialTheme.typography.bodySmall, color = Palette.InkSoft)
                }
            }
            item(key = "switches-${controller.id}") {
                val switches = home.switchesOf(controller.id)
                SoftCard(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 8.dp)) {
                    Column {
                        if (switches.isEmpty()) {
                            Text(
                                stringResource(R.string.no_relays_known),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Palette.InkSoft,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                            )
                        }
                        switches.forEachIndexed { i, s ->
                            if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = Palette.Fill)
                            ListRow(
                                icon = s.icon.image,
                                title = switchName(s),
                                subtitle = listOfNotNull(
                                    stringResource(R.string.relay_number, s.relay),
                                    home.room(s.roomId)?.name,
                                ).joinToString(" · "),
                                active = state.isOn(s.key),
                                hidden = s.hidden,
                                onClick = { editing = s },
                            )
                        }
                    }
                }
            }
        }
    }

    editing?.let { info -> SwitchEditSheet(info, home, viewModel, onDismiss = { editing = null }) }
    editingRoom?.let { room ->
        var confirming by remember(room.id) { mutableStateOf(false) }
        NameDialog(
            title = stringResource(R.string.rename_room),
            initial = room.name,
            onDismiss = { editingRoom = null },
            onSave = {
                viewModel.renameRoom(room.id, it)
                editingRoom = null
            },
            extraAction = {
                TextButton(onClick = {
                    if (confirming) {
                        viewModel.deleteRoom(room.id)
                        editingRoom = null
                    } else confirming = true
                }) {
                    Text(
                        stringResource(if (confirming) R.string.delete_confirm else R.string.delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }
    if (addingRoom) {
        NameDialog(
            title = stringResource(R.string.new_room),
            initial = "",
            onDismiss = { addingRoom = false },
            onSave = {
                viewModel.addRoom(it)
                addingRoom = false
            },
        )
    }
}

@Composable
private fun ListRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    active: Boolean = false,
    hidden: Boolean = false,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, active, size = 42.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.InkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (hidden) {
            Icon(Icons.Rounded.VisibilityOff, stringResource(R.string.hidden), tint = Palette.InkSoft, modifier = Modifier.padding(end = 6.dp))
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Palette.InkSoft)
    }
}
