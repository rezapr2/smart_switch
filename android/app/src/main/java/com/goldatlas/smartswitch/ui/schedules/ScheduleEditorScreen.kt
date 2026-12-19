package com.goldatlas.smartswitch.ui.schedules

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.data.SwitchInfo
import com.goldatlas.smartswitch.device.DeviceTime
import com.goldatlas.smartswitch.device.RelayPattern
import com.goldatlas.smartswitch.device.Schedule
import com.goldatlas.smartswitch.ui.AppState
import com.goldatlas.smartswitch.ui.AppViewModel
import com.goldatlas.smartswitch.ui.BottomActions
import com.goldatlas.smartswitch.ui.TimePickerDialog
import com.goldatlas.smartswitch.ui.components.CircleIconButton
import com.goldatlas.smartswitch.ui.components.IconBadge
import com.goldatlas.smartswitch.ui.components.OrangeButton
import com.goldatlas.smartswitch.ui.components.PillChip
import com.goldatlas.smartswitch.ui.components.SectionHeader
import com.goldatlas.smartswitch.ui.components.SoftCard
import com.goldatlas.smartswitch.ui.components.TopBar
import com.goldatlas.smartswitch.ui.components.TriStateSelector
import com.goldatlas.smartswitch.ui.components.ValueBox
import com.goldatlas.smartswitch.ui.components.image
import com.goldatlas.smartswitch.ui.formatDate
import com.goldatlas.smartswitch.ui.formatTime
import com.goldatlas.smartswitch.ui.switchName
import com.goldatlas.smartswitch.ui.theme.Palette
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset

private enum class Kind { DAILY, ONCE, DATE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleEditorScreen(controllerId: String, id: Int, state: AppState, viewModel: AppViewModel, onBack: () -> Unit) {
    val live = state.live[controllerId]
    val existing = live?.schedules?.firstOrNull { it.id == id }
    val switches = state.home.switchesOf(controllerId)

    var initialized by rememberSaveable { mutableStateOf(id == 0) }
    var kind by rememberSaveable { mutableStateOf(Kind.DAILY) }
    val now = LocalTime.now()
    var hour by rememberSaveable { mutableIntStateOf((now.hour + 1) % 24) }
    var minute by rememberSaveable { mutableIntStateOf(0) }
    var dateEpochDay by rememberSaveable { mutableStateOf(LocalDate.now().toEpochDay()) }
    // Kept as the device's own pattern text, so it survives the screen being recreated.
    var pattern by rememberSaveable { mutableStateOf("") }
    val actions = RelayPattern.actions(pattern)
    fun setActions(new: Map<Int, Boolean>) {
        pattern = RelayPattern.build(new)
    }
    var saving by remember { mutableStateOf(false) }
    var pickingTime by remember { mutableStateOf(false) }
    var pickingDate by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(controllerId) { if (id != 0 && live?.schedules == null) viewModel.loadSchedules(controllerId) }
    LaunchedEffect(existing, initialized) {
        if (!initialized && existing != null) {
            when (existing.tp) {
                Schedule.TYPE_ONCE_AT -> {
                    val at = DeviceTime.toLocal(existing.rt)
                    kind = Kind.DATE
                    hour = at.hour
                    minute = at.minute
                    dateEpochDay = at.toLocalDate().toEpochDay()
                }
                else -> {
                    kind = if (existing.rp == 1) Kind.DAILY else Kind.ONCE
                    hour = DeviceTime.hour(existing.rt)
                    minute = DeviceTime.minute(existing.rt)
                }
            }
            setActions(existing.actions)
            initialized = true
        }
    }

    val date = LocalDate.ofEpochDay(dateEpochDay)
    val inPast = kind == Kind.DATE && !LocalDateTime.of(date, LocalTime.of(hour, minute)).isAfter(LocalDateTime.now())

    Column(Modifier.fillMaxSize()) {
        TopBar(stringResource(if (id == 0) R.string.new_schedule else R.string.edit_schedule), onBack) {
            if (id != 0) CircleIconButton(Icons.Rounded.Delete, stringResource(R.string.delete), { confirmDelete = true })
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
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillChip(stringResource(R.string.every_day), kind == Kind.DAILY, { kind = Kind.DAILY })
                PillChip(stringResource(R.string.once), kind == Kind.ONCE, { kind = Kind.ONCE })
                PillChip(stringResource(R.string.on_a_date), kind == Kind.DATE, { kind = Kind.DATE })
            }

            SoftCard(Modifier.fillMaxWidth()) {
                Column {
                    Text(
                        formatTime(hour, minute),
                        style = MaterialTheme.typography.displayMedium,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 52.sp,
                        modifier = Modifier.clickable { pickingTime = true },
                    )
                    Text(
                        when (kind) {
                            Kind.DAILY -> stringResource(R.string.runs_every_day)
                            Kind.ONCE -> stringResource(R.string.runs_once)
                            Kind.DATE -> stringResource(R.string.runs_on_date, formatDate(date))
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (inPast) MaterialTheme.colorScheme.error else Palette.InkSoft,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ValueBox(stringResource(R.string.time), formatTime(hour, minute), { pickingTime = true }, Modifier.weight(1f))
                        if (kind == Kind.DATE) {
                            ValueBox(stringResource(R.string.date), formatDate(date), { pickingDate = true }, Modifier.weight(1f))
                        }
                    }
                    if (inPast) {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.date_in_past), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            SectionHeader(stringResource(R.string.switches)) {
                TextButton(onClick = { setActions(switches.associate { it.relay to true }) }) { Text(stringResource(R.string.all_on), color = Palette.Orange) }
                TextButton(onClick = { setActions(switches.associate { it.relay to false }) }) { Text(stringResource(R.string.all_off), color = Palette.Ink) }
                TextButton(onClick = { setActions(emptyMap()) }) { Text(stringResource(R.string.clear), color = Palette.InkSoft) }
            }
            SoftCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (switches.isEmpty()) {
                        Text(stringResource(R.string.no_relays_known), color = Palette.InkSoft, style = MaterialTheme.typography.bodyMedium)
                    }
                    switches.forEach { s ->
                        ActionRow(s, state, actions[s.relay]) { v -> setActions(if (v == null) actions - s.relay else actions + (s.relay to v)) }
                    }
                }
            }
        }
        // Kept in sight, below the list of switches.
        BottomActions {
            OrangeButton(
                stringResource(R.string.save),
                onClick = {
                    saving = true
                    val chosen = actions
                    val schedule = when (kind) {
                        Kind.DAILY -> Schedule.daily(hour, minute, chosen, id)
                        Kind.ONCE -> Schedule.onceAtTimeOfDay(hour, minute, chosen, id)
                        Kind.DATE -> Schedule.onceAt(LocalDateTime.of(date, LocalTime.of(hour, minute)), chosen, id)
                    }
                    viewModel.saveSchedule(controllerId, schedule) { ok ->
                        saving = false
                        if (ok) onBack()
                    }
                },
                enabled = actions.isNotEmpty() && !saving && !inPast && state.isOnline(controllerId) && (id == 0 || existing != null),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (pickingTime) {
        TimePickerDialog(hour, minute, onDismiss = { pickingTime = false }) { h, m ->
            hour = h
            minute = m
            pickingTime = false
        }
    }
    if (pickingDate) {
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(onClick = {
                    picker.selectedDateMillis?.let {
                        dateEpochDay = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                    }
                    pickingDate = false
                }) { Text(stringResource(R.string.ok), color = Palette.Orange) }
            },
            dismissButton = {
                TextButton(onClick = { pickingDate = false }) { Text(stringResource(R.string.cancel), color = Palette.InkSoft) }
            },
            colors = DatePickerDefaults.colors(containerColor = Palette.Card),
        ) {
            DatePicker(
                picker,
                colors = DatePickerDefaults.colors(
                    containerColor = Palette.Card,
                    selectedDayContainerColor = Palette.Orange,
                    todayDateBorderColor = Palette.Orange,
                    todayContentColor = Palette.Orange,
                ),
            )
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = Palette.Card,
            title = { Text(stringResource(R.string.delete_schedule_question)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.deleteSchedule(controllerId, id) { ok -> if (ok) onBack() }
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel), color = Palette.InkSoft) }
            },
        )
    }
}

@Composable
internal fun ActionRow(info: SwitchInfo, state: AppState, value: Boolean?, onChange: (Boolean?) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBadge(info.icon.image, value == true, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(switchName(info), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                state.home.room(info.roomId)?.name ?: stringResource(R.string.relay_number, info.relay),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.InkSoft,
                maxLines = 1,
            )
        }
        TriStateSelector(value, onChange)
    }
}
