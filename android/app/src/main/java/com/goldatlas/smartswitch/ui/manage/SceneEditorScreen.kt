package com.goldatlas.smartswitch.ui.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.data.Scene
import com.goldatlas.smartswitch.data.SceneAction
import com.goldatlas.smartswitch.data.SceneIcon
import com.goldatlas.smartswitch.ui.AppState
import com.goldatlas.smartswitch.ui.AppTextField
import com.goldatlas.smartswitch.ui.AppViewModel
import com.goldatlas.smartswitch.ui.BottomActions
import com.goldatlas.smartswitch.ui.GreyChip
import com.goldatlas.smartswitch.ui.components.CircleIconButton
import com.goldatlas.smartswitch.ui.components.IconBadge
import com.goldatlas.smartswitch.ui.components.OrangeButton
import com.goldatlas.smartswitch.ui.components.SectionHeader
import com.goldatlas.smartswitch.ui.components.SoftButton
import com.goldatlas.smartswitch.ui.components.SoftCard
import com.goldatlas.smartswitch.ui.components.SuggestedScenes
import com.goldatlas.smartswitch.ui.components.TopBar
import com.goldatlas.smartswitch.ui.components.image
import com.goldatlas.smartswitch.ui.schedules.ActionRow
import com.goldatlas.smartswitch.ui.theme.Palette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SceneEditorScreen(id: String, roomId: String?, suggestion: Int, state: AppState, viewModel: AppViewModel, onBack: () -> Unit) {
    val home = state.home
    val existing = if (id.isEmpty()) null else home.scene(id)
    val suggested = SuggestedScenes.getOrNull(suggestion)
    val suggestedName = suggested?.let { stringResource(it.second) }.orEmpty()

    var name by rememberSaveable { mutableStateOf(existing?.name ?: suggestedName) }
    var icon by rememberSaveable { mutableStateOf(existing?.icon ?: suggested?.first ?: SceneIcon.SPARKLE) }
    var room by rememberSaveable { mutableStateOf(existing?.roomId ?: roomId) }
    // "controllerId:relay" to on/off, as text so it survives the screen being recreated.
    var chosen by rememberSaveable {
        mutableStateOf(existing?.actions.orEmpty().joinToString(";") { "${it.controllerId}:${it.relay}:${if (it.on) 1 else 0}" })
    }
    var confirmDelete by remember { mutableStateOf(false) }
    if (id.isNotEmpty() && existing == null) {
        LaunchedEffect(Unit) { if (state.loaded) onBack() }
        return
    }

    val actions: Map<Pair<String, Int>, Boolean> = chosen.split(";").filter { it.isNotEmpty() }.associate {
        val (c, r, v) = it.split(":")
        (c to r.toInt()) to (v == "1")
    }
    fun setActions(new: Map<Pair<String, Int>, Boolean>) {
        chosen = new.entries.joinToString(";") { (k, v) -> "${k.first}:${k.second}:${if (v) 1 else 0}" }
    }

    // The room's switches first.
    val switches = home.orderedSwitches.sortedBy { if (room != null && it.roomId == room) 0 else 1 }

    Column(Modifier.fillMaxSize()) {
        TopBar(stringResource(if (existing == null) R.string.new_scene else R.string.edit_scene), onBack) {
            if (existing != null) CircleIconButton(Icons.Rounded.Delete, stringResource(R.string.delete), { confirmDelete = true })
            else Spacer(Modifier.width(48.dp))
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SoftCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    AppTextField(
                        name, { name = it.take(24) }, stringResource(R.string.name),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SceneIcon.entries.forEach { option ->
                            val description = option.name.lowercase()
                            IconBadge(
                                option.image, option == icon,
                                Modifier.clickable { icon = option }.semantics { contentDescription = description },
                                size = 46.dp,
                            )
                        }
                    }
                    Text(stringResource(R.string.show_with), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        GreyChip(stringResource(R.string.every_room), room == null) { room = null }
                        home.rooms.forEach { r -> GreyChip(r.name, room == r.id) { room = r.id } }
                    }
                }
            }

            SectionHeader(stringResource(R.string.switches)) {
                TextButton(onClick = {
                    setActions(switches.filter { room == null || it.roomId == room }.associate { (it.controllerId to it.relay) to state.isOn(it.key) })
                }) { Text(stringResource(R.string.use_current), color = Palette.Orange) }
                TextButton(onClick = { setActions(emptyMap()) }) { Text(stringResource(R.string.clear), color = Palette.InkSoft) }
            }
            SoftCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (switches.isEmpty()) {
                        Text(stringResource(R.string.no_relays_known), color = Palette.InkSoft, style = MaterialTheme.typography.bodyMedium)
                    }
                    switches.forEach { s ->
                        val k = s.controllerId to s.relay
                        ActionRow(s, state, actions[k]) { v -> setActions(if (v == null) actions - k else actions + (k to v)) }
                    }
                }
            }
        }

        val scene = Scene(
                id = existing?.id.orEmpty(),
                name = name.trim(),
                icon = icon,
                roomId = room,
                actions = actions.map { (k, v) -> SceneAction(k.first, k.second, v) },
            )
        BottomActions {
            SoftButton(
                stringResource(R.string.try_it),
                onClick = { viewModel.runScene(scene) },
                icon = Icons.Rounded.PlayArrow,
                enabled = actions.isNotEmpty(),
                modifier = Modifier.weight(1f),
            )
            OrangeButton(
                stringResource(R.string.save),
                onClick = {
                    viewModel.saveScene(scene)
                    onBack()
                },
                enabled = name.isNotBlank() && actions.isNotEmpty(),
                modifier = Modifier.weight(1.4f),
            )
        }
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = Palette.Card,
            title = { Text(stringResource(R.string.delete_scene_question, existing.name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.deleteScene(existing.id)
                    onBack()
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel), color = Palette.InkSoft) }
            },
        )
    }
}
