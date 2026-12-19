package com.goldatlas.smartswitch.ui

import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.data.Home
import com.goldatlas.smartswitch.data.SwitchIcon
import com.goldatlas.smartswitch.data.SwitchInfo
import com.goldatlas.smartswitch.ui.components.IconBadge
import com.goldatlas.smartswitch.ui.components.OrangeButton
import com.goldatlas.smartswitch.ui.components.image
import com.goldatlas.smartswitch.ui.components.label
import com.goldatlas.smartswitch.ui.theme.Palette
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The relay that switches itself off 5 minutes after being switched on (see the firmware's AUTO_OFF_RELAY). */
const val AUTO_OFF_RELAY = 8

@Composable
fun formatTime(hour: Int, minute: Int): String {
    val context = LocalContext.current
    val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
    return LocalTime.of(hour, minute).format(DateTimeFormatter.ofPattern(pattern))
}

fun formatDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

/** "45 min", "1 h 30 min". */
@Composable
fun formatMinutes(minutes: Int): String = when {
    minutes < 60 -> stringResource(R.string.duration_minutes, minutes)
    minutes % 60 == 0 -> stringResource(R.string.duration_hours, minutes / 60)
    else -> stringResource(R.string.duration_hours_minutes, minutes / 60, minutes % 60)
}

/** "4:05" */
fun formatCountdown(seconds: Long): String = "%d:%02d".format(seconds / 60, seconds % 60)

/** [SystemClock.elapsedRealtime], updated every second while [running]. */
@Composable
fun rememberTicker(running: Boolean): Long {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(running) {
        while (running) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    return now
}

@Composable
fun switchName(info: SwitchInfo): String = info.name.ifBlank { stringResource(R.string.switch_default_name, info.relay) }

/** Room, else "Relay 3"; with the controller's name when there are several. */
@Composable
fun switchPlace(home: Home, info: SwitchInfo): String {
    val room = home.room(info.roomId)?.name
    val relay = stringResource(R.string.relay_number, info.relay)
    val controller = home.controller(info.controllerId)?.name?.takeIf { home.controllers.size > 1 }
    return listOfNotNull(room ?: relay, controller).joinToString(" · ")
}

@Composable
fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    trailingIcon: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    supportingText: String? = null,
    placeholder: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        keyboardOptions = keyboardOptions,
        trailingIcon = trailingIcon,
        isError = isError,
        placeholder = placeholder?.let { { Text(it, color = Palette.InkSoft) } },
        supportingText = supportingText?.let { { Text(it) } },
        colors = fieldColors,
    )
}

private val fieldColors
    @Composable get() = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Palette.Orange,
        unfocusedBorderColor = Palette.Track,
        focusedLabelColor = Palette.Orange,
        cursorColor = Palette.Orange,
        focusedContainerColor = Palette.Fill,
        unfocusedContainerColor = Palette.Fill,
    )

/** A password field, hidden unless [visible]. */
@Composable
fun AppPasswordField(
    state: TextFieldState,
    label: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    supportingText: String? = null,
) {
    OutlinedSecureTextField(
        state = state,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    stringResource(if (visible) R.string.hide_password else R.string.show_password),
                )
            }
        },
        supportingText = supportingText?.let { { Text(it) } },
        isError = isError,
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        shape = RoundedCornerShape(18.dp),
        colors = fieldColors,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerDialog(hour: Int, minute: Int, onDismiss: () -> Unit, onPick: (Int, Int) -> Unit) {
    val context = LocalContext.current
    val picker = rememberTimePickerState(hour, minute, DateFormat.is24HourFormat(context))
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Card,
        confirmButton = {
            TextButton(onClick = { onPick(picker.hour, picker.minute) }) {
                Text(stringResource(R.string.ok), color = Palette.Orange)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = Palette.InkSoft) }
        },
        text = {
            TimePicker(
                picker,
                colors = TimePickerDefaults.colors(
                    clockDialColor = Palette.Fill,
                    selectorColor = Palette.Orange,
                    timeSelectorSelectedContainerColor = Palette.OrangeSoft,
                    timeSelectorSelectedContentColor = Palette.Orange,
                    periodSelectorSelectedContainerColor = Palette.OrangeSoft,
                    periodSelectorSelectedContentColor = Palette.Orange,
                    periodSelectorBorderColor = Palette.Track,
                ),
            )
        },
    )
}

/** The user's initial in a soft orange circle, or a person when they have not given a name. */
@Composable
fun Avatar(name: String, size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size).background(Palette.OrangeSoft, CircleShape), contentAlignment = Alignment.Center) {
        val initial = name.trim().firstOrNull()?.uppercase()
        if (initial != null) {
            Text(initial, style = MaterialTheme.typography.titleLarge, color = Palette.Orange)
        } else {
            Icon(Icons.Rounded.Person, null, tint = Palette.Orange, modifier = Modifier.size(size * 0.5f))
        }
    }
}

/** The actions of an editor, pinned under its scrolling content and above the keyboard. */
@Composable
fun BottomActions(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Palette.Background)
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Asks for a name, for a new room or a renamed one. */
@Composable
fun NameDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    extraAction: (@Composable () -> Unit)? = null,
) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Card,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            AppTextField(
                name, { name = it.take(32) }, stringResource(R.string.name),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(name.trim()) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.save), color = if (name.isNotBlank()) Palette.Orange else Palette.InkSoft)
            }
        },
        dismissButton = {
            Row {
                extraAction?.invoke()
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = Palette.InkSoft) }
            }
        },
    )
}

/** Name, room, icon and visibility of a switch. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SwitchEditSheet(info: SwitchInfo, home: Home, viewModel: AppViewModel, onDismiss: () -> Unit) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    var name by rememberSaveable { mutableStateOf(info.name) }
    var roomId by rememberSaveable { mutableStateOf(info.roomId) }
    var icon by rememberSaveable { mutableStateOf(info.icon) }
    var hidden by rememberSaveable { mutableStateOf(info.hidden) }
    var addingRoom by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Palette.Card) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.edit_switch), style = MaterialTheme.typography.headlineSmall)
            AppTextField(
                name, { name = it.take(32) }, stringResource(R.string.name),
                placeholder = stringResource(R.string.switch_default_name, info.relay),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                supportingText = stringResource(R.string.relay_on_controller, info.relay, home.controller(info.controllerId)?.name.orEmpty()),
            )

            Text(stringResource(R.string.room), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GreyChip(stringResource(R.string.no_room), roomId == null) { roomId = null }
                home.rooms.forEach { room -> GreyChip(room.name, roomId == room.id) { roomId = room.id } }
                GreyChip(stringResource(R.string.add_room), false, icon = true) { addingRoom = true }
            }

            Text(stringResource(R.string.icon), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SwitchIcon.entries.forEach { option ->
                    val description = stringResource(option.label)
                    IconBadge(
                        option.image, option == icon,
                        Modifier
                            .clickable { icon = option }
                            .semantics { contentDescription = description },
                        size = 48.dp,
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.show_on_home), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.show_on_home_detail), style = MaterialTheme.typography.bodySmall, color = Palette.InkSoft)
                }
                Switch(
                    checked = !hidden,
                    onCheckedChange = { hidden = !it },
                    colors = SwitchDefaults.colors(checkedTrackColor = Palette.Orange, checkedThumbColor = Color.White),
                )
            }

            OrangeButton(
                stringResource(R.string.save),
                onClick = {
                    viewModel.updateSwitch(info.copy(name = name.trim(), roomId = roomId, icon = icon, hidden = hidden))
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (addingRoom) {
        NameDialog(
            title = stringResource(R.string.new_room),
            initial = "",
            onDismiss = { addingRoom = false },
            onSave = {
                roomId = viewModel.addRoom(it)
                addingRoom = false
            },
        )
    }
}

/** A grey chip, orange when selected: for choices inside cards. */
@Composable
fun GreyChip(text: String, selected: Boolean, icon: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier
            .height(38.dp)
            .background(if (selected) Palette.Orange else Palette.Fill, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon) {
            Icon(Icons.Rounded.Add, null, tint = if (selected) Color.White else Palette.Ink, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, color = if (selected) Color.White else Palette.Ink, style = MaterialTheme.typography.labelLarge)
    }
}
