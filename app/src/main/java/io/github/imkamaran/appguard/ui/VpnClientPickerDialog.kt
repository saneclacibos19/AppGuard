package io.github.imkamaran.appguard.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.imkamaran.appguard.apps.InstalledApp
import io.github.imkamaran.appguard.config.LoopbackEndpoint
import io.github.imkamaran.appguard.config.VpnLoopbackFirewall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource
import io.github.imkamaran.appguard.R

/** Discovers ports only. The caller owns persistence and enforcement. */
@Composable
fun VpnClientPickerDialog(
    apps: List<InstalledApp>,
    onDismiss: () -> Unit,
    onConfirm: (InstalledApp, Set<LoopbackEndpoint>) -> Unit,
) {
    val pm = LocalContext.current.packageManager
    var query by remember { mutableStateOf("") }
    var client by remember { mutableStateOf<InstalledApp?>(null) }
    var discovered by remember { mutableStateOf<Result<Set<LoopbackEndpoint>>?>(null) }
    var checked by remember { mutableStateOf(emptySet<LoopbackEndpoint>()) }

    LaunchedEffect(client) {
        val app = client ?: return@LaunchedEffect
        val result = try {
            val uid = withContext(Dispatchers.IO) { pm.getPackageUid(app.packageName, 0) }
            VpnLoopbackFirewall.discover(uid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        checked = result.getOrDefault(emptySet())
        discovered = result
    }

    val current = client
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (current == null) stringResource(R.string.vpn_add_client) else stringResource(R.string.vpn_confirm_ports)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (current == null) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(stringResource(R.string.vpn_search_apps)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val term = query.trim()
                    val matches = apps.filter {
                        it.label.contains(term, ignoreCase = true) || it.packageName.contains(term, ignoreCase = true)
                    }
                    if (matches.isEmpty()) Text(if (apps.isEmpty()) stringResource(R.string.vpn_no_apps) else stringResource(R.string.vpn_no_matching))
                    LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        items(matches, key = { it.packageName }) { app ->
                            Row(
                                Modifier.fillMaxWidth().clickable { client = app }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AppIcon(app.packageName, 32.dp)
                                Column {
                                    Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                    Text(app.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                } else {
                    Text(current.label, style = MaterialTheme.typography.titleSmall)
                    val result = discovered
                    val endpoints = result?.getOrNull()
                    when {
                        result == null -> {
                            Text(stringResource(R.string.vpn_looking))
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        endpoints == null -> Text(stringResource(R.string.vpn_port_error), color = MaterialTheme.colorScheme.error)
                        endpoints.isEmpty() -> Text(
                            stringResource(R.string.vpn_no_ports),
                        )
                        else -> {
                            Text(stringResource(R.string.vpn_select_ports))
                            LazyColumn(Modifier.heightIn(max = 240.dp)) {
                                items(endpoints.sortedWith(compareBy({ it.address }, { it.port }))) { endpoint ->
                                    Row(
                                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                            .toggleable(value = endpoint in checked, role = Role.Checkbox, onValueChange = {
                                                checked = if (it) checked + endpoint else checked - endpoint
                                            }),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Checkbox(checked = endpoint in checked, onCheckedChange = null)
                                        val address = if (':' in endpoint.address) "[${endpoint.address}]" else endpoint.address
                                        Text("$address:${endpoint.port}", style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val target = current
            when {
                target == null -> TextButton(onClick = onDismiss) { Text(stringResource(R.string.vpn_cancel)) }
                discovered?.getOrNull()?.isEmpty() == true ->
                    TextButton(onClick = { onConfirm(target, emptySet()) }) { Text(stringResource(R.string.vpn_hide_without)) }
                else -> TextButton(enabled = checked.isNotEmpty(), onClick = { onConfirm(target, checked) }) { Text(stringResource(R.string.vpn_confirm)) }
            }
        },
        dismissButton = {
            if (current != null) TextButton(onClick = {
                client = null
                discovered = null
                checked = emptySet()
            }) { Text(stringResource(R.string.vpn_back)) }
        },
    )
}
