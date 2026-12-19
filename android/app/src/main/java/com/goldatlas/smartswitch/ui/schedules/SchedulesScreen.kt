package com.goldatlas.smartswitch.ui.schedules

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
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.data.Home
import com.goldatlas.smartswitch.device.DeviceTime
import com.goldatlas.smartswitch.device.Schedule
import com.goldatlas.smartswitch.ui.AppState
import com.goldatlas.smartswitch.ui.AppViewModel
import com.goldatlas.smartswitch.ui.components.CircleIconButton
import com.goldatlas.smartswitch.ui.components.OrangeButton
import com.goldatlas.smartswitch.ui.components.SectionHeader
import com.goldatlas.smartswitch.ui.components.SoftButton
import com.goldatlas.smartswitch.ui.components.SoftCard
import com.goldatlas.smartswitch.ui.components.StatusDot
import com.goldatlas.smartswitch.ui.formatDate
import com.goldatlas.smartswitch.ui.formatTime
import com.goldatlas.smartswitch.ui.switchName
import com.goldatlas.smartswitch.ui.tabContentPadding
import com.goldatlas.smartswitch.ui.theme.Palette

@Composable
fun SchedulesScreen(
    state: AppState,
    viewModel: AppViewModel,
    onOpen: (controllerId: String, id: Int) -> Unit,
    onAddController: () -> Unit,
) {
    val home = state.home
    val ids = home.controllers.map { it.id }
    LaunchedEffect(ids) { ids.forEach(viewModel::loadSchedules) }
    var choosing by remember { mutableStateOf(false) }

    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = top + 12.dp, bottom = tabContentPadding().calculateBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.tab_schedules), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.schedules_intro), style = MaterialTheme.typography.bodySmall, color = Palette.InkSoft)
                }
                if (home.controllers.isNotEmpty()) {
                    Box {
                        CircleIconButton(
                            Icons.Rounded.Add, stringResource(R.string.new_schedule),
                            onClick = { if (home.controllers.size == 1) onOpen(home.controllers.first().id, 0) else choosing = true },
                            size = 52.dp, container = Palette.Orange, content = Color.White,
                        )
                        DropdownMenu(choosing, { choosing = false }) {
                            home.controllers.forEach { c ->
                                DropdownMenuItem(text = { Text(c.name) }, onClick = { choosing = false; onOpen(c.id, 0) })
                            }
                        }
                    }
                }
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
        }

        home.controllers.forEach { controller ->
            val live = state.live[controller.id]
            val schedules = live?.schedules.orEmpty().sortedWith(compareBy({ it.tp != Schedule.TYPE_TIME_OF_DAY }, { it.rt }))
            item(key = "header-${controller.id}") {
                SectionHeader(controller.name) {
                    StatusDot(if (state.isOnline(controller.id)) Palette.Online else Palette.InkSoft)
                    if (live?.schedules != null && live.scheduleLimit != null) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.schedule_count, live.schedules.size, live.scheduleLimit),
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.InkSoft,
                        )
                    }
                }
            }
            if (live?.status != null && !live.status.timeValid) {
                item(key = "clock-${controller.id}") {
                    SoftCard(Modifier.fillMaxWidth(), color = Palette.OrangeSoft, padding = PaddingValues(16.dp)) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.AccessTime, null, tint = Palette.Orange)
                                Spacer(Modifier.width(10.dp))
                                Text(stringResource(R.string.clock_not_set_warning), style = MaterialTheme.typography.bodyMedium)
                            }
                            Spacer(Modifier.height(10.dp))
                            SoftButton(
                                stringResource(R.string.set_clock_from_phone),
                                onClick = { viewModel.syncClock(controller.id) },
                                color = Color.White,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
            when {
                live?.schedules == null && live?.schedulesError != null -> item(key = "error-${controller.id}") {
                    SoftCard(Modifier.fillMaxWidth()) {
                        Column {
                            Text(stringResource(AppViewModel.reasonText(live.schedulesError)), style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(10.dp))
                            SoftButton(stringResource(R.string.try_again), onClick = { viewModel.loadSchedules(controller.id) })
                        }
                    }
                }
                live?.schedules == null -> item(key = "loading-${controller.id}") {
                    Text(
                        stringResource(R.string.loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.InkSoft,
                        modifier = Modifier.padding(8.dp),
                    )
                }
                schedules.isEmpty() -> item(key = "empty-${controller.id}") {
                    SoftCard(Modifier.fillMaxWidth(), onClick = { onOpen(controller.id, 0) }) {
                        Text(stringResource(R.string.no_schedules), style = MaterialTheme.typography.bodyMedium, color = Palette.InkSoft)
                    }
                }
                else -> items(schedules, key = { "${controller.id}-${it.id}" }) { schedule ->
                    ScheduleCard(schedule, controller.id, home, onClick = { onOpen(controller.id, schedule.id) })
                }
            }
        }
    }
}

@Composable
private fun ScheduleCard(schedule: Schedule, controllerId: String, home: Home, onClick: () -> Unit) {
    val (time, repeat) = when (schedule.tp) {
        Schedule.TYPE_ONCE_AT -> {
            val at = DeviceTime.toLocal(schedule.rt)
            formatTime(at.hour, at.minute) to formatDate(at.toLocalDate())
        }
        else -> formatTime(DeviceTime.hour(schedule.rt), DeviceTime.minute(schedule.rt)) to
            stringResource(if (schedule.rp == 1) R.string.every_day else R.string.once)
    }
    val names = { on: Boolean ->
        schedule.actions.filterValues { it == on }.keys.sorted().map { relay ->
            home.switchesOf(controllerId).firstOrNull { it.relay == relay }
        }
    }
    val onNames = names(true).map { it?.let { s -> switchName(s) } }
    val offNames = names(false).map { it?.let { s -> switchName(s) } }

    SoftCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(time, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(repeat, style = MaterialTheme.typography.labelLarge, color = Palette.Orange)
            }
            Spacer(Modifier.height(6.dp))
            if (onNames.isNotEmpty()) ActionLine(stringResource(R.string.relay_state_on), onNames.map { it ?: "?" }, Palette.Orange)
            if (offNames.isNotEmpty()) ActionLine(stringResource(R.string.relay_state_off), offNames.map { it ?: "?" }, Palette.Ink)
        }
    }
}

@Composable
private fun ActionLine(label: String, names: List<String>, color: Color) {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold)) { append(label) }
            append("  ")
            append(names.joinToString(", "))
        },
        style = MaterialTheme.typography.bodyMedium,
        color = Palette.InkSoft,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}
