package io.github.imkamaran.appguard.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imkamaran.appguard.BuildConfig
import io.github.imkamaran.appguard.ModuleStatus
import io.github.imkamaran.appguard.policy.AuditLevel
import io.github.imkamaran.appguard.policy.BackupCodec
import io.github.imkamaran.appguard.policy.CategoryDefaults
import io.github.imkamaran.appguard.policy.ConfigState
import io.github.imkamaran.appguard.policy.Feature
import io.github.imkamaran.appguard.policy.GlobalSettings
import io.github.imkamaran.appguard.policy.Implementation
import io.github.imkamaran.appguard.policy.ImportResult
import io.github.imkamaran.appguard.policy.Mode
import io.github.imkamaran.appguard.policy.PolicySchema
import io.github.imkamaran.appguard.policy.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import io.github.imkamaran.appguard.R
import androidx.compose.ui.res.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(modifier: Modifier) {
    val app = appGuard()
    val context = LocalContext.current
    val config by app.policies.state.collectAsStateWithLifecycle()
    val publish by app.policies.publishStatus.collectAsStateWithLifecycle()
    val g = config.global
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var confirmDisableAll by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf<ConfigState?>(null) }
    var restoreNotes by remember { mutableStateOf(emptyList<String>()) }
    val stamp = remember { SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val json = BackupCodec.export(config, System.currentTimeMillis(), BuildConfig.VERSION_NAME)
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }
            }
            snackbar.showSnackbar(result.fold({ context.getString(R.string.set_backup_exported) }, { context.getString(R.string.set_export_failed, it.message ?: "") }))
        }
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) app.policies.updateGlobal { it.copy(notifyRestricted = true) }
        else scope.launch { snackbar.showSnackbar(context.getString(R.string.set_notif_denied)) }
    }
    val restoreLauncher =rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }
            }
            raw.fold(
                onSuccess = { text ->
                    when (val result = BackupCodec.import(text)) {
                        is ImportResult.Ok -> { confirmRestore = result.config; restoreNotes = result.notes }
                        is ImportResult.Rejected -> snackbar.showSnackbar(result.reason)
                    }
                },
                onFailure = { snackbar.showSnackbar(context.getString(R.string.set_read_failed, it.message ?: "")) },
            )
        }
    }

    Scaffold(modifier, snackbarHost = { SnackbarHost(snackbar) }, contentWindowInsets = WindowInsets(0)) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(vertical = 12.dp)) {
            item {
                SectionCard(stringResource(R.string.set_appearance), icon = Icons.Filled.Create) {
                    val themes = listOf(
                        ThemeMode.SYSTEM to stringResource(R.string.set_theme_system),
                        ThemeMode.LIGHT to stringResource(R.string.set_theme_light),
                        ThemeMode.DARK to stringResource(R.string.set_theme_dark),
                    )
                    SingleChoiceSegmentedButtonRow {
                        themes.forEachIndexed { i, (mode, label) ->
                            SegmentedButton(
                                selected = config.ui.theme == mode,
                                onClick = { app.policies.updateUi { it.copy(theme = mode) } },
                                shape = SegmentedButtonDefaults.itemShape(i, themes.size),
                            ) { Text(label) }
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.set_dynamic_color))
                                Text(stringResource(R.string.set_dynamic_desc), style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = config.ui.dynamicColor, onCheckedChange = { on -> app.policies.updateUi { it.copy(dynamicColor = on) } })
                        }
                    }
                }
            }
            item {
                SectionCard(stringResource(R.string.set_defaults_title), icon = AppIcons.Shield, subtitle = stringResource(R.string.set_defaults_sub)) {
                    DefaultRow(stringResource(R.string.set_loc), g.defaults.location, true) { m -> app.policies.updateGlobal { it.copy(defaults = it.defaults.copy(location = m)) } }
                    DefaultRow(stringResource(R.string.set_clip), g.defaults.clipboard, true) { m -> app.policies.updateGlobal { it.copy(defaults = it.defaults.copy(clipboard = m)) } }
                    DefaultRow(stringResource(R.string.set_sensors), g.defaults.sensors, true) { m -> app.policies.updateGlobal { it.copy(defaults = it.defaults.copy(sensors = m)) } }
                    DefaultRow(stringResource(R.string.set_wifi), g.defaults.network, true) { m -> app.policies.updateGlobal { it.copy(defaults = it.defaults.copy(network = m)) } }
                    DefaultRow(stringResource(R.string.set_contacts), g.defaults.contacts, true) { m -> app.policies.updateGlobal { it.copy(defaults = it.defaults.copy(contacts = m)) } }
                    DefaultRow(stringResource(R.string.set_phone), g.defaults.telephony, true) { m -> app.policies.updateGlobal { it.copy(defaults = it.defaults.copy(telephony = m)) } }
                    DefaultRow(stringResource(R.string.set_ident), g.defaults.identifiers, false) { m -> app.policies.updateGlobal { it.copy(defaults = it.defaults.copy(identifiers = m)) } }
                    TextButton(onClick = { app.policies.updateGlobal { it.copy(defaults = CategoryDefaults()) } }) { Text(stringResource(R.string.set_reset_defaults)) }
                }
            }
            item {
                SectionCard(stringResource(R.string.set_logging), icon = Icons.Filled.Notifications, subtitle = stringResource(R.string.set_logging_sub)) {
                    val levels = listOf(
                        AuditLevel.OFF to stringResource(R.string.set_level_off),
                        AuditLevel.ACTIONS to stringResource(R.string.set_level_actions),
                        AuditLevel.VERBOSE to stringResource(R.string.set_level_all),
                    )
                    SingleChoiceSegmentedButtonRow {
                        levels.forEachIndexed { i, (level, label) ->
                            SegmentedButton(
                                selected = g.auditLevel == level,
                                onClick = { app.policies.updateGlobal { it.copy(auditLevel = level) } },
                                shape = SegmentedButtonDefaults.itemShape(i, levels.size),
                            ) { Text(label) }
                        }
                    }
                    Text(
                        when (g.auditLevel) {
                            AuditLevel.OFF -> stringResource(R.string.set_log_off)
                            AuditLevel.ACTIONS -> stringResource(R.string.set_log_actions)
                            AuditLevel.VERBOSE -> stringResource(R.string.set_log_all)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.set_redact))
                            Text(stringResource(R.string.set_redact_desc), style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = g.redactSensitive, onCheckedChange = { on -> app.policies.updateGlobal { it.copy(redactSensitive = on) } })
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.set_notifications))
                            Text(stringResource(R.string.set_notifications_desc), style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = g.notifyRestricted, onCheckedChange = { on ->
                            val needsGrant = on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                            if (needsGrant) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            else app.policies.updateGlobal { it.copy(notifyRestricted = on) }
                        })
                    }
                }
            }
            item {
                SectionCard(stringResource(R.string.set_retention), icon = Icons.Filled.DateRange) {
                    var days by remember(g.retentionDays) { mutableFloatStateOf(g.retentionDays.toFloat()) }
                    Text(stringResource(R.string.set_keep_days, days.roundToInt()))
                    Slider(
                        value = days,
                        onValueChange = { days = it },
                        valueRange = 1f..90f,
                        onValueChangeFinished = { app.policies.updateGlobal { it.copy(retentionDays = days.roundToInt()) } },
                    )
                    var max by remember(g.maxEvents) { mutableFloatStateOf(g.maxEvents.toFloat()) }
                    Text(stringResource(R.string.set_keep_max, ((max.roundToInt() / 100) * 100)))
                    Slider(
                        value = max,
                        onValueChange = { max = it },
                        valueRange = GlobalSettings.MIN_MAX_EVENTS.toFloat()..50_000f,
                        onValueChangeFinished = { app.policies.updateGlobal { it.copy(maxEvents = (max.roundToInt() / 100) * 100) } },
                    )
                    OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { app.audit.enforceRetention(app.policies.state.value.global) } }) { Text(stringResource(R.string.set_apply_retention)) }
                }
            }
            item {
                SectionCard(stringResource(R.string.set_backup), icon = Icons.Filled.Share, subtitle = stringResource(R.string.set_backup_sub)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { backupLauncher.launch("appguard-backup-$stamp.json") }) { Text(stringResource(R.string.set_export)) }
                        OutlinedButton(onClick = { restoreLauncher.launch(arrayOf("application/json", "application/octet-stream")) }) { Text(stringResource(R.string.set_import)) }
                    }
                }
            }
            item {
                SectionCard(stringResource(R.string.set_recovery), icon = Icons.Filled.Build) {
                    Bullet(stringResource(R.string.set_recovery_1))
                    Bullet(stringResource(R.string.set_recovery_2))
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { confirmDisableAll = true }) { Text(stringResource(R.string.set_disable_all)) }
                        OutlinedButton(onClick = {
                            scope.launch {
                                val installed = withContext(Dispatchers.IO) { app.apps.load().map { it.packageName }.toSet() }
                                val n = app.policies.cleanUninstalledPolicies(installed)
                                snackbar.showSnackbar(if (n > 0) context.getString(R.string.set_removed_n, n) else context.getString(R.string.set_all_installed))
                            }
                        }) { Text(stringResource(R.string.set_clean)) }
                    }
                }
            }
            item {
                SectionCard(stringResource(R.string.set_scope), icon = AppIcons.Shield, subtitle = stringResource(R.string.set_scope_sub)) {
                    // The manager can only read a module's scope from its manifest, so the list is
                    // written through its CLI: exactly the apps whose policy is on.
                    OutlinedButton(onClick = {
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { app.policies.syncScope() }
                            snackbar.showSnackbar(
                                when {
                                    r == null -> context.getString(R.string.set_scope_missing)
                                    r.isFailure -> context.getString(R.string.set_scope_failed)
                                    else -> context.getString(R.string.set_scope_ok, r.getOrDefault(0))
                                },
                            )
                        }
                    }) { Text(stringResource(R.string.set_scope_sync)) }
                }
            }
            item {
                SectionCard(stringResource(R.string.set_diagnostics), icon = Icons.Filled.Info) {
                    KeyValue(stringResource(R.string.set_hook_runtime), if (ModuleStatus.isActive) stringResource(R.string.set_hook_active, ModuleStatus.hookApiVersion) else stringResource(R.string.set_hook_inactive))
                    KeyValue(stringResource(R.string.set_shared_config), stringResource(if (publish.remoteAvailable) R.string.set_available else R.string.set_unavailable))
                    KeyValue(
                        stringResource(R.string.set_policy_channel),
                        stringResource(if (publish.perAppFiles) R.string.set_policy_channel_per_app else R.string.set_unavailable),
                    )
                    if (publish.error != null) StatusLine(stringResource(R.string.set_policy_publish_problem), Tone.WARN)
                    KeyValue(stringResource(R.string.set_schema), "v${PolicySchema.SCHEMA_VERSION}")
                    KeyValue(stringResource(R.string.set_android), "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    KeyValue(stringResource(R.string.set_device), "${Build.MANUFACTURER} ${Build.MODEL}")
                    KeyValue(stringResource(R.string.set_abi), Build.SUPPORTED_ABIS.joinToString())
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    for (f in Feature.entries) {
                        val (text, tone) = when (f.implementation) {
                            Implementation.VERIFIED -> stringResource(R.string.set_status_verified) to Tone.GOOD
                            Implementation.UNVERIFIED -> stringResource(R.string.set_status_unverified) to Tone.WARN
                            Implementation.NOT_IMPLEMENTED -> stringResource(R.string.set_status_missing) to Tone.NEUTRAL
                        }
                        Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(f.title(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            StatusPill(text, tone)
                        }
                    }
                }
            }
            item { AboutPanel() }
        }
    }

    if (confirmDisableAll) {
        AlertDialog(
            onDismissRequest = { confirmDisableAll = false },
            title = { Text(stringResource(R.string.set_disable_all_title)) },
            text = { Text(stringResource(R.string.set_disable_all_body)) },
            confirmButton = { TextButton(onClick = { confirmDisableAll = false; app.policies.disableAllPolicies() }) { Text(stringResource(R.string.set_disable_all_confirm)) } },
            dismissButton = { TextButton(onClick = { confirmDisableAll = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    confirmRestore?.let { restoredConfig ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text(stringResource(R.string.set_restore_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.set_restore_body))
                    if (restoreNotes.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        for (n in restoreNotes) Bullet(n)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val adopted = app.policies.importConfig(restoredConfig)
                    confirmRestore = null
                    scope.launch {
                        // Only a revision that was saved and published may be called restored.
                        snackbar.showSnackbar(
                            adopted.fold(
                                onSuccess = { context.getString(R.string.set_restored) },
                                onFailure = { context.getString(R.string.set_restore_failed, it.message ?: "") },
                            ),
                        )
                    }
                }) { Text(stringResource(R.string.set_restore)) }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }


}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DefaultRow(label: String, value: Mode, enabled: Boolean, onChange: (Mode) -> Unit) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        val choices = GlobalSettings.DEFAULT_CHOICES
        SingleChoiceSegmentedButtonRow {
            choices.forEachIndexed { i, m ->
                SegmentedButton(
                    selected = value == m,
                    onClick = { onChange(m) },
                    enabled = enabled,
                    shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                ) { Text(m.label()) }
            }
        }
    }
}
