package com.goldatlas.smartswitch.ui.switchdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowRight
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TimerOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.data.SwitchKey
import com.goldatlas.smartswitch.device.SwitchSchedules
import com.goldatlas.smartswitch.ui.AUTO_OFF_RELAY
import com.goldatlas.smartswitch.ui.AppState
import com.goldatlas.smartswitch.ui.AppViewModel
import com.goldatlas.smartswitch.ui.SwitchEditSheet
import com.goldatlas.smartswitch.ui.TimePickerDialog
import com.goldatlas.smartswitch.ui.components.ArcDial
import com.goldatlas.smartswitch.ui.components.CircleIconButton
import com.goldatlas.smartswitch.ui.components.PillChip
import com.goldatlas.smartswitch.ui.components.PowerToggle
import com.goldatlas.smartswitch.ui.components.SoftButton
import com.goldatlas.smartswitch.ui.components.SoftCard
import com.goldatlas.smartswitch.ui.components.TopBar
import com.goldatlas.smartswitch.ui.components.ValueBox
import com.goldatlas.smartswitch.ui.formatMinutes
import com.goldatlas.smartswitch.ui.formatTime
import com.goldatlas.smartswitch.ui.rememberTicker
import com.goldatlas.smartswitch.ui.switchName
import com.goldatlas.smartswitch.ui.theme.Palette
import com.goldatlas.smartswitch.ui.timeOfDay
import kotlin.math.roundToInt

private const val MIN_MINUTES = 5
private const val MAX_MINUTES = 180
private val Presets = listOf(15, 30, 60, 120)

@Composable
fun SwitchScreen(
    controllerId: String,
    relay: Int,
    state: AppState,
    viewModel: AppViewModel,
    onBack: () -> Unit,
    onOpenSchedules: () -> Unit,
) {
    val key = SwitchKey(controllerId, relay)
    val info = state.home.switch(key)
    if (info == null) {
        LaunchedEffect(Unit) { if (state.loaded) onBack() }
        return
    }
    LaunchedEffect(controllerId) { viewModel.loadSchedules(controllerId) }

    val live = state.live[controllerId]
    val controller = state.home.controller(controllerId)
    val online = state.isOnline(controllerId)
    val on = state.isOn(key)
    val mine = live?.schedules?.let { SwitchSchedules.of(it, relay) }
    var editing by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopBar(switchName(info), onBack) {
            CircleIconButton(Icons.Rounded.Edit, stringResource(R.string.edit_switch), { editing = true })
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            var minutes by rememberSaveable { mutableIntStateOf(30) }
            var touched by rememberSaveable { mutableStateOf(false) }

            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Presets.forEach { preset ->
                    PillChip(formatMinutes(preset), touched && minutes == preset, {
                        minutes = preset
                        touched = true
                    })
                }
            }

            TimerCard(
                name = switchName(info),
                subtitle = listOfNotNull(
                    state.home.room(info.roomId)?.name,
                    stringResource(R.string.relay_on_controller, relay, controller?.name.orEmpty()),
                ).joinToString(" · "),
                on = on,
                online = online,
                state = state,
                key = key,
                schedules = mine,
                minutes = minutes,
                touched = touched,
                onMinutes = {
                    minutes = it
                    touched = true
                },
                // Show the countdown of the timer just started.
                onStarted = { touched = false },
                viewModel = viewModel,
            )

            ScheduleCard(key, mine, online, viewModel, onOpenSchedules, live?.schedulesError != null && mine == null)
        }
    }

    if (editing) SwitchEditSheet(info, state.home, viewModel, onDismiss = { editing = false })
}

@Composable
private fun TimerCard(
    name: String,
    subtitle: String,
    on: Boolean,
    online: Boolean,
    state: AppState,
    key: SwitchKey,
    schedules: SwitchSchedules?,
    minutes: Int,
    touched: Boolean,
    onMinutes: (Int) -> Unit,
    onStarted: () -> Unit,
    viewModel: AppViewModel,
) {
    val live = state.live[key.controllerId]
    val timer = schedules?.timer
    val now = rememberTicker(timer != null || (key.relay == AUTO_OFF_RELAY && on))
    val deviceNow = live?.deviceTime(now)
    val left = if (timer != null && deviceNow != null) (timer.rt - deviceNow).coerceAtLeast(0) else null
    val clockSet = live?.status?.timeValid == true
    // Once the timer has run, the controller removes it: look again.
    LaunchedEffect(left == 0L) { if (left == 0L) viewModel.loadSchedules(key.controllerId) }

    SoftCard(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleLarge)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.InkSoft)
                }
                PowerToggle(on, { viewModel.setSwitch(key, it) }, enabled = online, large = true)
            }

            val showingTimer = left != null && !touched
            val dialMinutes = if (showingTimer) ((left + 59) / 60).toInt() else minutes
            ArcDial(
                value = ((dialMinutes - MIN_MINUTES).toFloat() / (MAX_MINUTES - MIN_MINUTES)).coerceIn(0f, 1f),
                onValueChange = { v ->
                    val raw = MIN_MINUTES + v * (MAX_MINUTES - MIN_MINUTES)
                    onMinutes(((raw / 5f).roundToInt() * 5).coerceIn(MIN_MINUTES, MAX_MINUTES))
                },
                enabled = online && clockSet,
                modifier = Modifier.fillMaxWidth().height(230.dp),
            ) {
                Column(Modifier.align(Alignment.Center).padding(top = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (showingTimer) formatLeft(left) else formatMinutes(dialMinutes),
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 34.sp,
                    )
                    Text(
                        stringResource(if (showingTimer) R.string.timer_left else R.string.timer_keep_on_for),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.InkSoft,
                    )
                }
                Text(
                    formatMinutes(MIN_MINUTES), style = MaterialTheme.typography.labelSmall, color = Palette.InkSoft,
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 24.dp, bottom = 8.dp),
                )
                Text(
                    formatMinutes(MAX_MINUTES), style = MaterialTheme.typography.labelSmall, color = Palette.InkSoft,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 8.dp),
                )
            }

            Spacer(Modifier.height(8.dp))
            // The pill row of the design: start on the left, cancel on the right.
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(Palette.Fill)
                    .padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val canStart = online && clockSet && schedules != null
                Row(
                    Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .clickable(enabled = canStart) {
                            viewModel.startTimer(key, minutes)
                            onStarted()
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(48.dp).background(if (canStart) Palette.Orange else Palette.Track, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Timer, null, tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                    Text(
                        when {
                            !clockSet && live?.status != null -> stringResource(R.string.timer_needs_clock)
                            timer != null && !touched -> stringResource(R.string.timer_running)
                            else -> stringResource(R.string.timer_start, formatMinutes(minutes))
                        },
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                    if (canStart) Icon(Icons.Rounded.KeyboardDoubleArrowRight, null, tint = Palette.InkSoft, modifier = Modifier.padding(end = 8.dp))
                }
                CircleIconButton(
                    Icons.Rounded.TimerOff,
                    stringResource(R.string.timer_cancel),
                    onClick = { timer?.let { viewModel.deleteSchedule(key.controllerId, it.id) } },
                    enabled = timer != null && online,
                    container = Color.White,
                )
            }
            if (!clockSet && live?.status != null) {
                Spacer(Modifier.height(10.dp))
                SoftButton(
                    stringResource(R.string.set_clock_from_phone),
                    onClick = { viewModel.syncClock(key.controllerId) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = online,
                )
            }
            if (key.relay == AUTO_OFF_RELAY) {
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(R.string.auto_off_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.InkSoft,
                )
            }
        }
    }
}

@Composable
private fun formatLeft(seconds: Long): String =
    if (seconds < 60) stringResource(R.string.duration_seconds, seconds.toInt())
    else formatMinutes(((seconds + 59) / 60).toInt())

@Composable
private fun ScheduleCard(
    key: SwitchKey,
    schedules: SwitchSchedules?,
    online: Boolean,
    viewModel: AppViewModel,
    onOpenSchedules: () -> Unit,
    failed: Boolean,
) {
    var picking by remember { mutableStateOf<Boolean?>(null) }
    val enabled = schedules?.dailyOn != null || schedules?.dailyOff != null
    val onAt = schedules?.dailyOn?.timeOfDay() ?: (18 to 0)
    val offAt = schedules?.dailyOff?.timeOfDay() ?: (23 to 0)

    SoftCard(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.schedule), style = MaterialTheme.typography.headlineSmall)
                    Text(
                        stringResource(if (failed) R.string.schedules_failed else R.string.every_day),
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.InkSoft,
                    )
                }
                PowerToggle(
                    enabled,
                    { viewModel.setDailySchedule(key, it, onAt, offAt) },
                    enabled = online && schedules != null,
                    large = true,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ValueBox(
                    stringResource(R.string.turn_on_at),
                    schedules?.dailyOn?.let { formatTime(onAt.first, onAt.second) } ?: stringResource(R.string.not_set),
                    onClick = { picking = true },
                    enabled = online && schedules != null,
                    modifier = Modifier.weight(1f),
                )
                ValueBox(
                    stringResource(R.string.turn_off_at),
                    schedules?.dailyOff?.let { formatTime(offAt.first, offAt.second) } ?: stringResource(R.string.not_set),
                    onClick = { picking = false },
                    enabled = online && schedules != null,
                    modifier = Modifier.weight(1f),
                )
            }
            val others = schedules?.others.orEmpty()
            if (others.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth().clip(CircleShape).clickable(onClick = onOpenSchedules).padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        pluralStringResource(R.plurals.other_schedules, others.size, others.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.InkSoft,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Palette.InkSoft)
                }
            }
        }
    }

    picking?.let { forOn ->
        val (h, m) = if (forOn) onAt else offAt
        TimePickerDialog(h, m, onDismiss = { picking = null }) { hour, minute ->
            viewModel.setDailyTime(key, forOn, hour, minute)
            picking = null
        }
    }
}

