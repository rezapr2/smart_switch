package com.goldatlas.smartswitch.ui.settings

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.data.Controller
import com.goldatlas.smartswitch.device.DeviceClient
import com.goldatlas.smartswitch.device.DeviceTime
import com.goldatlas.smartswitch.ui.AppState
import com.goldatlas.smartswitch.ui.AppTextField
import com.goldatlas.smartswitch.ui.AppViewModel
import com.goldatlas.smartswitch.ui.Avatar
import com.goldatlas.smartswitch.ui.components.CircleIconButton
import com.goldatlas.smartswitch.ui.components.IconBadge
import com.goldatlas.smartswitch.ui.components.OrangeButton
import com.goldatlas.smartswitch.ui.components.SectionHeader
import com.goldatlas.smartswitch.ui.components.SoftButton
import com.goldatlas.smartswitch.ui.components.SoftCard
import com.goldatlas.smartswitch.ui.components.StatusDot
import com.goldatlas.smartswitch.ui.formatTime
import com.goldatlas.smartswitch.ui.rememberTicker
import com.goldatlas.smartswitch.ui.tabContentPadding
import com.goldatlas.smartswitch.ui.theme.Palette
import java.time.Duration
import java.time.LocalDateTime
import kotlin.math.abs

@Composable
fun SettingsScreen(
    state: AppState,
    viewModel: AppViewModel,
    onEditController: (String) -> Unit,
    onAddController: () -> Unit,
) {
    val home = state.home
    var name by remember(state.loaded) { mutableStateOf(home.userName) }
    var showLicences by remember { mutableStateOf(false) }
    val context = LocalContext.current

    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = top + 12.dp, bottom = tabContentPadding().calculateBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(stringResource(R.string.tab_settings), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        }
        item {
            SoftCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(name, 56.dp)
                    Spacer(Modifier.width(14.dp))
                    AppTextField(
                        name,
                        {
                            name = it
                            viewModel.setUserName(it)
                        },
                        stringResource(R.string.your_name),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    )
                }
            }
        }

        item {
            SectionHeader(stringResource(R.string.controllers)) {
                CircleIconButton(
                    Icons.Rounded.Add, stringResource(R.string.add_controller), onAddController,
                    size = 40.dp, container = Palette.Orange, content = Color.White,
                )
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
        items(home.controllers, key = { it.id }) { controller ->
            ControllerCard(controller, state, viewModel, onEdit = { onEditController(controller.id) })
        }

        item { SectionHeader(stringResource(R.string.about)) }
        item {
            SoftCard(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 8.dp)) {
                Column {
                    val version = remember {
                        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
                    }
                    AboutRow(stringResource(R.string.app_version), version) {}
                    HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = Palette.Fill)
                    AboutRow(stringResource(R.string.licences), "") { showLicences = true }
                }
            }
        }
        item {
            Text(
                stringResource(R.string.security_note),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.InkSoft,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }

    if (showLicences) {
        val text = remember {
            runCatching { context.assets.open("font_license.txt").bufferedReader().use { it.readText() } }.getOrDefault("")
        }
        AlertDialog(
            onDismissRequest = { showLicences = false },
            containerColor = Palette.Card,
            title = { Text(stringResource(R.string.licences)) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.font_credit), style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(8.dp))
                    Text(text, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { showLicences = false }) { Text(stringResource(R.string.ok), color = Palette.Orange) }
            },
        )
    }
}

@Composable
private fun AboutRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodyMedium, color = Palette.InkSoft)
        else Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Palette.InkSoft)
    }
}

@Composable
private fun ControllerCard(controller: Controller, state: AppState, viewModel: AppViewModel, onEdit: () -> Unit) {
    val context = LocalContext.current
    val live = state.live[controller.id]
    val status = live?.status
    val online = state.isOnline(controller.id)
    val now = rememberTicker(online)

    SoftCard(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Rounded.Router, online)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(controller.name, style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(
                            when {
                                online -> Palette.Online
                                state.isConnecting(controller.id) -> Palette.Warning
                                else -> MaterialTheme.colorScheme.error
                            },
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when {
                                online -> stringResource(R.string.online_at, controller.address)
                                state.isConnecting(controller.id) -> stringResource(R.string.connecting)
                                live?.searching == true -> stringResource(R.string.searching_for_controller)
                                else -> live?.error?.let { stringResource(AppViewModel.reasonText(it)) } ?: stringResource(R.string.offline)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.InkSoft,
                        )
                    }
                }
                CircleIconButton(Icons.Rounded.Edit, stringResource(R.string.edit_controller), onEdit, container = Palette.Fill, size = 42.dp)
            }

            if (status != null) {
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = Palette.Fill)
                Spacer(Modifier.height(10.dp))
                Detail(
                    stringResource(R.string.home_wifi),
                    if (status.wifi) stringResource(R.string.home_wifi_connected, status.ip) else stringResource(R.string.home_wifi_not_connected),
                )
                Detail(stringResource(R.string.relays), status.count.toString())
                val deviceNow = live.deviceTime(now)
                val clockText = if (deviceNow == null) stringResource(R.string.clock_not_set) else {
                    val device = DeviceTime.toLocal(deviceNow)
                    val drift = Duration.between(LocalDateTime.now(), device).toMinutes()
                    formatTime(device.hour, device.minute) + "  ·  " + when {
                        abs(drift) < 2 -> stringResource(R.string.clock_in_sync)
                        drift > 0 -> stringResource(R.string.clock_ahead, drift)
                        else -> stringResource(R.string.clock_behind, -drift)
                    }
                }
                Detail(stringResource(R.string.clock), clockText)
                Detail(stringResource(R.string.running_for), formatUptime(status.uptime))
                Detail(stringResource(R.string.memory), stringResource(R.string.memory_free, status.heap / 1024))
                if (!status.storageOk) Detail(stringResource(R.string.storage), stringResource(R.string.storage_problem), warn = true)
                if (status.crashes > 0) Detail(stringResource(R.string.crashes), status.crashes.toString(), warn = true)

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SoftButton(
                        stringResource(R.string.sync_clock),
                        onClick = { viewModel.syncClock(controller.id) },
                        icon = Icons.Rounded.Schedule,
                        modifier = Modifier.weight(1f),
                        enabled = online,
                    )
                    SoftButton(
                        stringResource(R.string.setup_page),
                        onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, DeviceClient.baseUrl(controller.address).toUri()))
                        },
                        icon = Icons.AutoMirrored.Rounded.OpenInNew,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun Detail(label: String, value: String, warn: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Palette.InkSoft, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = if (warn) MaterialTheme.colorScheme.error else Palette.Ink,
        )
    }
}

@Composable
private fun formatUptime(seconds: Long): String {
    val days = seconds / 86_400
    val hours = (seconds % 86_400) / 3600
    val minutes = (seconds % 3600) / 60
    return when {
        days > 0 -> pluralStringResource(R.plurals.uptime_days, days.toInt(), days, hours)
        hours > 0 -> stringResource(R.string.uptime_hours, hours, minutes)
        else -> stringResource(R.string.duration_minutes, minutes.toInt())
    }
}
