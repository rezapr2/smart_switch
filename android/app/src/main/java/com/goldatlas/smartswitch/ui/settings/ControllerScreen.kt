package com.goldatlas.smartswitch.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.device.DeviceException
import com.goldatlas.smartswitch.device.LanNetwork
import com.goldatlas.smartswitch.ui.AppState
import com.goldatlas.smartswitch.ui.AppPasswordField
import com.goldatlas.smartswitch.ui.AppTextField
import com.goldatlas.smartswitch.ui.AppViewModel
import com.goldatlas.smartswitch.ui.ConnectResult
import com.goldatlas.smartswitch.ui.components.IconBadge
import com.goldatlas.smartswitch.ui.components.OrangeButton
import com.goldatlas.smartswitch.ui.components.SoftButton
import com.goldatlas.smartswitch.ui.components.SoftCard
import com.goldatlas.smartswitch.ui.components.TopBar
import com.goldatlas.smartswitch.ui.theme.Palette
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

@Composable
fun ControllerScreen(id: String, state: AppState, viewModel: AppViewModel, onBack: () -> Unit) {
    val existing = if (id.isEmpty()) null else state.home.controller(id)
    val defaultName = stringResource(
        if (state.home.controllers.isEmpty()) R.string.default_controller_name else R.string.default_controller_name_n,
        state.home.controllers.size + 1,
    )
    var name by rememberSaveable { mutableStateOf(existing?.name ?: defaultName) }
    var address by rememberSaveable { mutableStateOf(existing?.address ?: "") }
    val keyState = rememberTextFieldState(if (existing != null) viewModel.accessKey(existing.id) else "")
    var showKey by rememberSaveable { mutableStateOf(false) }
    var failure by remember { mutableStateOf<DeviceException.Reason?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val scan by viewModel.scan.collectAsStateWithLifecycle()
    DisposableEffect(Unit) { onDispose { viewModel.stopScan() } }
    LaunchedEffect(keyState) { snapshotFlow { keyState.text.toString() }.drop(1).collect { failure = null } }

    fun save(check: Boolean) {
        saving = true
        failure = null
        scope.launch {
            when (val result = viewModel.saveController(existing?.id, name, address, keyState.text.toString(), check)) {
                ConnectResult.Saved -> onBack()
                is ConnectResult.Failed -> failure = result.reason
            }
            saving = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(stringResource(if (existing == null) R.string.add_controller else R.string.edit_controller), onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (existing == null) {
                SoftCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text(stringResource(R.string.find_on_wifi), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.find_on_wifi_detail), style = MaterialTheme.typography.bodySmall, color = Palette.InkSoft)
                        Spacer(Modifier.height(12.dp))
                        if (scan.running) {
                            LinearProgressIndicator(
                                progress = { if (scan.total == 0) 0f else scan.done.toFloat() / scan.total },
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                                color = Palette.Orange,
                                trackColor = Palette.Fill,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(pluralStringResource(R.plurals.scan_progress, scan.total, scan.done, scan.total), style = MaterialTheme.typography.bodySmall, color = Palette.InkSoft)
                        } else {
                            SoftButton(
                                stringResource(if (scan.total > 0) R.string.search_again else R.string.search),
                                onClick = viewModel::startScan,
                                icon = Icons.Rounded.Search,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (scan.total > 0 && scan.found.isEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Text(stringResource(R.string.scan_none), style = MaterialTheme.typography.bodySmall, color = Palette.InkSoft)
                            }
                        }
                        scan.found.forEach { found ->
                            Spacer(Modifier.height(8.dp))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable { address = found.address; failure = null }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconBadge(Icons.Rounded.Router, address == found.address, size = 40.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(found.address, style = MaterialTheme.typography.titleSmall)
                                    val added = found.chipId?.let { id -> state.home.controllers.firstOrNull { it.chipId == id } }
                                    Text(
                                        if (added != null) stringResource(R.string.found_added, added.name)
                                        else stringResource(
                                            when {
                                                !found.configured -> R.string.found_not_set_up
                                                found.needsPassword -> R.string.found_needs_password
                                                else -> R.string.found_no_password
                                            },
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Palette.InkSoft,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            SoftCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppTextField(
                        name, { name = it.take(32) }, stringResource(R.string.name),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    )
                    AppTextField(
                        address, { address = it.trim(); failure = null }, stringResource(R.string.address),
                        placeholder = "192.168.1.40",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        isError = failure == DeviceException.Reason.UNREACHABLE,
                        supportingText = stringResource(R.string.address_help, LanNetwork.CONTROLLER_AP_ADDRESS),
                    )
                    AppPasswordField(
                        keyState,
                        stringResource(R.string.access_password),
                        visible = showKey,
                        onToggleVisible = { showKey = !showKey },
                        isError = failure == DeviceException.Reason.WRONG_PASSWORD,
                        supportingText = stringResource(R.string.access_password_help),
                    )
                }
            }

            failure?.let { reason ->
                SoftCard(Modifier.fillMaxWidth(), color = Palette.OrangeSoft) {
                    Column {
                        Text(stringResource(AppViewModel.reasonText(reason)), style = MaterialTheme.typography.bodyMedium)
                        if (reason == DeviceException.Reason.UNREACHABLE) {
                            Spacer(Modifier.height(10.dp))
                            SoftButton(stringResource(R.string.save_anyway), onClick = { save(check = false) }, color = Palette.Card)
                        }
                    }
                }
            }

            OrangeButton(
                stringResource(if (saving) R.string.connecting else R.string.connect_and_save),
                onClick = { save(check = true) },
                enabled = !saving && name.isNotBlank() && address.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                stringResource(R.string.not_set_up_help, LanNetwork.CONTROLLER_AP_ADDRESS),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.InkSoft,
                modifier = Modifier.padding(horizontal = 8.dp),
            )

            if (existing != null) {
                TextButton(onClick = { confirmRemove = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.remove_controller), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmRemove && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            containerColor = Palette.Card,
            title = { Text(stringResource(R.string.remove_controller_question, existing.name)) },
            text = { Text(stringResource(R.string.remove_controller_detail)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    viewModel.removeController(existing.id)
                    onBack()
                }) { Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.cancel), color = Palette.InkSoft) }
            },
        )
    }
}
