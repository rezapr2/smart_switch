package com.goldatlas.smartswitch.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.data.Scene
import com.goldatlas.smartswitch.data.SwitchInfo
import com.goldatlas.smartswitch.data.SwitchKey
import com.goldatlas.smartswitch.ui.AUTO_OFF_RELAY
import com.goldatlas.smartswitch.ui.AppState
import com.goldatlas.smartswitch.ui.AppTextField
import com.goldatlas.smartswitch.ui.AppViewModel
import com.goldatlas.smartswitch.ui.Avatar
import com.goldatlas.smartswitch.ui.components.CircleIconButton
import com.goldatlas.smartswitch.ui.components.IconBadge
import com.goldatlas.smartswitch.ui.components.LampIllustration
import com.goldatlas.smartswitch.ui.components.OrangeButton
import com.goldatlas.smartswitch.ui.components.PillChip
import com.goldatlas.smartswitch.ui.components.PowerToggle
import com.goldatlas.smartswitch.ui.components.SectionHeader
import com.goldatlas.smartswitch.ui.components.SoftCard
import com.goldatlas.smartswitch.ui.components.SuggestedScenes
import com.goldatlas.smartswitch.ui.components.image
import com.goldatlas.smartswitch.ui.formatCountdown
import com.goldatlas.smartswitch.ui.rememberTicker
import com.goldatlas.smartswitch.ui.switchName
import com.goldatlas.smartswitch.ui.switchPlace
import com.goldatlas.smartswitch.ui.tabContentPadding
import com.goldatlas.smartswitch.ui.theme.Palette
import java.time.LocalTime

@Composable
fun HomeScreen(
    state: AppState,
    viewModel: AppViewModel,
    onOpenSwitch: (SwitchKey) -> Unit,
    onVoice: () -> Unit,
    onAddController: () -> Unit,
    onNewScene: (roomId: String?, suggestion: Int) -> Unit,
    onEditScene: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val home = state.home
    var roomId by rememberSaveable { mutableStateOf<String?>(null) }
    if (roomId != null && home.room(roomId) == null) roomId = null
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    val visible = home.orderedSwitches.filter { !it.hidden }
    val inRoom = visible.filter { roomId == null || it.roomId == roomId }
    val shown = if (searching && query.isNotBlank()) {
        inRoom.filter { s ->
            viewModel.switchName(s).contains(query.trim(), ignoreCase = true) ||
                home.room(s.roomId)?.name?.contains(query.trim(), ignoreCase = true) == true
        }
    } else inRoom
    val offline = home.controllers.filter { !state.isConnecting(it.id) && !state.isOnline(it.id) }

    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = tabContentPadding().calculateBottomPadding()
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = top + 12.dp, bottom = bottom),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        full { Greeting(home.userName, onVoice) }
        full { TitleRow(searching) { searching = !searching; if (!searching) query = "" } }
        if (searching) {
            full {
                AppTextField(query, { query = it }, stringResource(R.string.search_switches))
            }
        }
        if (home.rooms.isNotEmpty() && home.controllers.isNotEmpty()) {
            full {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { PillChip(stringResource(R.string.all), roomId == null, { roomId = null }) }
                    items(home.rooms, key = { it.id }) { room ->
                        PillChip(room.name, roomId == room.id, { roomId = room.id })
                    }
                }
            }
        }
        offline.forEach { controller ->
            full {
                OfflineBanner(controller.name, onOpenSettings)
            }
        }
        if (state.loaded && home.controllers.isEmpty()) {
            full { WelcomeCard(onAddController) }
            return@LazyVerticalGrid
        }

        full {
            RoomCard(
                title = home.room(roomId)?.name,
                switches = inRoom,
                state = state,
                scenes = home.scenes.filter { it.roomId == null || it.roomId == roomId },
                onPower = { on -> viewModel.setSwitches(inRoom.filter { state.isOnline(it.controllerId) }.map { it.key }, on) },
                onScene = viewModel::runScene,
                onEditScene = onEditScene,
                onNewScene = { suggestion -> onNewScene(roomId, suggestion) },
            )
        }
        full {
            SectionHeader(stringResource(R.string.your_switches)) {
                CircleIconButton(
                    Icons.Rounded.Add, stringResource(R.string.add_controller), onAddController,
                    size = 40.dp, container = Palette.Orange, content = Color.White,
                )
            }
        }
        items(shown, key = { "${it.controllerId}:${it.relay}" }) { info ->
            SwitchCard(info, state, onOpen = { onOpenSwitch(info.key) }, onToggle = { viewModel.setSwitch(info.key, it) })
        }
        if (shown.isEmpty()) {
            full {
                Text(
                    stringResource(if (searching && query.isNotBlank()) R.string.no_search_results else R.string.no_switches_in_room),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.InkSoft,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                )
            }
        }
    }
}

private fun LazyGridScope.full(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

@Composable
private fun Greeting(name: String, onVoice: () -> Unit) {
    val hour = LocalTime.now().hour
    val greeting = when (hour) {
        in 5..11 -> R.string.good_morning
        in 12..16 -> R.string.good_afternoon
        in 17..21 -> R.string.good_evening
        else -> R.string.good_night
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Avatar(name, 52.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (name.isBlank()) stringResource(R.string.hi_there) else stringResource(R.string.hi_name, name.trim()),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(stringResource(greeting), style = MaterialTheme.typography.bodySmall, color = Palette.InkSoft)
        }
        CircleIconButton(Icons.Rounded.Mic, stringResource(R.string.voice_control), onVoice, size = 52.dp)
    }
}

@Composable
private fun TitleRow(searching: Boolean, onSearch: () -> Unit) {
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            buildAnnotatedString {
                append(stringResource(R.string.overview_title_1))
                append("\n")
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(stringResource(R.string.overview_title_2)) }
                append(stringResource(R.string.overview_title_3))
            },
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.weight(1f),
        )
        CircleIconButton(
            if (searching) Icons.Rounded.Close else Icons.Rounded.Search,
            stringResource(R.string.search_switches), onSearch, size = 56.dp,
        )
    }
}

@Composable
private fun OfflineBanner(name: String, onClick: () -> Unit) {
    SoftCard(Modifier.fillMaxWidth(), onClick = onClick, color = Palette.OrangeSoft, padding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.WifiOff, null, tint = Palette.Orange)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(stringResource(R.string.cant_reach, name), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.cant_reach_detail), style = MaterialTheme.typography.bodySmall, color = Palette.InkSoft)
            }
        }
    }
}

@Composable
private fun WelcomeCard(onAdd: () -> Unit) {
    SoftCard(Modifier.fillMaxWidth()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            LampIllustration(on = true, modifier = Modifier.size(150.dp, 180.dp))
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.welcome_body),
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.InkSoft,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            OrangeButton(stringResource(R.string.add_controller), onAdd, Modifier.fillMaxWidth(), icon = Icons.Rounded.Add)
        }
    }
}

/** The large card of the design: the room's lights, a master switch and its scenes. */
@Composable
private fun RoomCard(
    title: String?,
    switches: List<SwitchInfo>,
    state: AppState,
    scenes: List<Scene>,
    onPower: (Boolean) -> Unit,
    onScene: (Scene) -> Unit,
    onEditScene: (String) -> Unit,
    onNewScene: (suggestion: Int) -> Unit,
) {
    val onCount = switches.count { state.isOn(it.key) }
    val anyOnline = switches.any { state.isOnline(it.controllerId) }
    SoftCard(Modifier.fillMaxWidth(), padding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 14.dp)) {
        Column {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        buildAnnotatedString {
                            if (title == null) {
                                append(stringResource(R.string.whole_home_1))
                                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(stringResource(R.string.whole_home_2)) }
                            } else {
                                val words = title.trim()
                                val split = words.lastIndexOf(' ')
                                if (split > 0) {
                                    append(words.substring(0, split + 1))
                                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(words.substring(split + 1)) }
                                } else {
                                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(words) }
                                }
                            }
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        when {
                            switches.isEmpty() -> stringResource(R.string.no_switches_yet)
                            onCount == 0 -> pluralStringResource(R.plurals.all_off, switches.size, switches.size)
                            else -> pluralStringResource(R.plurals.some_on, switches.size, onCount, switches.size)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.InkSoft,
                    )
                }
                PowerToggle(
                    checked = onCount > 0,
                    onCheckedChange = { onPower(it) },
                    enabled = anyOnline,
                    large = true,
                )
            }
            Box(Modifier.fillMaxWidth().height(196.dp)) {
                LampIllustration(onCount > 0, Modifier.size(156.dp, 188.dp).align(Alignment.Center))
                Text(
                    stringResource(R.string.scenes),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            }
            Spacer(Modifier.height(8.dp))
            LazyRow(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Palette.Fill),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (scenes.isEmpty()) {
                    items(SuggestedScenes.size) { i ->
                        val (icon, label) = SuggestedScenes[i]
                        SceneButton(icon.image, stringResource(label), active = false, faded = true, onClick = { onNewScene(i) })
                    }
                } else {
                    items(scenes, key = { it.id }) { scene ->
                        val active = scene.actions.isNotEmpty() && scene.actions.all { state.isOn(it.key) == it.on }
                        SceneButton(
                            scene.icon.image, scene.name, active,
                            onClick = { onScene(scene) },
                            onLongClick = { onEditScene(scene.id) },
                        )
                    }
                }
                item { SceneButton(Icons.Rounded.Add, stringResource(R.string.new_scene_short), active = false, onClick = { onNewScene(-1) }) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SceneButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    faded: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Column(
        Modifier
            .width(74.dp)
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, role = Role.Button)
            .padding(vertical = 6.dp)
            .alpha(if (faded) 0.55f else 1f),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(38.dp)
                .background(if (active) Palette.Orange else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = if (active) Color.White else Palette.Ink, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) Palette.Ink else Palette.InkSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SwitchCard(info: SwitchInfo, state: AppState, onOpen: () -> Unit, onToggle: (Boolean) -> Unit) {
    val on = state.isOn(info.key)
    val online = state.isOnline(info.controllerId)
    val live = state.live[info.controllerId]
    val autoOff = if (info.relay == AUTO_OFF_RELAY && on) live?.status?.autoOff ?: 0 else 0
    val now = rememberTicker(autoOff > 0)
    SoftCard(onClick = onOpen, padding = PaddingValues(16.dp), modifier = Modifier.alpha(if (online) 1f else 0.6f)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(info.icon.image, on && online)
                Spacer(Modifier.weight(1f))
                PowerToggle(on, onToggle, enabled = online)
            }
            Spacer(Modifier.height(16.dp))
            Text(
                switchName(info),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = when {
                state.isConnecting(info.controllerId) -> stringResource(R.string.connecting)
                !online -> stringResource(R.string.offline)
                autoOff > 0 -> {
                    val left = (autoOff - (now - (live?.statusAt ?: now)) / 1000).coerceAtLeast(0)
                    stringResource(R.string.off_in, formatCountdown(left))
                }
                else -> switchPlace(state.home, info)
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (autoOff > 0 && online) Palette.Orange else Palette.InkSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
