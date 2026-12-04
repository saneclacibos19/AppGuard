package io.github.imkamaran.appguard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imkamaran.appguard.ModuleStatus
import io.github.imkamaran.appguard.apps.InstalledApp
import io.github.imkamaran.appguard.apps.RootShell
import io.github.imkamaran.appguard.audit.HookStatus
import io.github.imkamaran.appguard.policy.AppPolicy
import io.github.imkamaran.appguard.policy.Feature
import io.github.imkamaran.appguard.policy.Implementation
import io.github.imkamaran.appguard.policy.LocationPolicy
import io.github.imkamaran.appguard.policy.LocationSpec
import io.github.imkamaran.appguard.policy.Mode
import io.github.imkamaran.appguard.policy.PolicyResolver
import io.github.imkamaran.appguard.policy.SensorGroups
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import io.github.imkamaran.appguard.policy.CarrierProfiles
import io.github.imkamaran.appguard.policy.Category
import io.github.imkamaran.appguard.policy.ContactSources
import io.github.imkamaran.appguard.policy.PolicySummary
import io.github.imkamaran.appguard.policy.TelephonyPolicy
import io.github.imkamaran.appguard.policy.PolicyTemplate
import io.github.imkamaran.appguard.policy.RestartAdvisor
import io.github.imkamaran.appguard.policy.SyntheticIds
import io.github.imkamaran.appguard.policy.Templates
import io.github.imkamaran.appguard.policy.VpnBlockedClient
import io.github.imkamaran.appguard.policy.VpnLoopbackPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.imkamaran.appguard.R
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PolicyEditorScreen(packageName: String, onBack: () -> Unit) {
    val app = appGuard()
    val context = LocalContext.current
    val config by app.policies.state.collectAsStateWithLifecycle()
    val auditVersion by app.audit.version.collectAsStateWithLifecycle()
    val info by produceState<InstalledApp?>(null, packageName) { value = app.apps.find(packageName) }
    val hooks by produceState(emptyList<HookStatus>(), packageName, auditVersion) {
        value = withContext(Dispatchers.IO) { app.audit.hookStatus(packageName) }
    }
    val stored = config.policies[packageName]
    val policy = stored ?: AppPolicy(packageName)
    val lifecycle = LocalLifecycleOwner.current
    val permissionScope = rememberCoroutineScope()
    DisposableEffect(packageName, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionScope.launch { app.locationDenial.refresh(packageName) }
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    val resolution = PolicyResolver.resolve(packageName, stored, config.global)
    val protectedReason = info?.protectedReason
    val editable = protectedReason == null
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    var showApplyTemplate by remember { mutableStateOf(false) }
    var showSaveTemplate by remember { mutableStateOf(false) }
    var showVpnPicker by remember { mutableStateOf(false) }
    val vpnStatus by app.vpnBlocks.status.collectAsStateWithLifecycle()
    val lastHookReport by produceState<Long?>(null, packageName, auditVersion) {
        value = withContext(Dispatchers.IO) { app.audit.lastHookReportTime(packageName) }
    }
    // No report at all is already explained by the runtime status card.
    val needsRestart = lastHookReport != null && stored?.let { RestartAdvisor.needsRestart(it, lastHookReport) } == true

    fun update(transform: (AppPolicy) -> AppPolicy) {
        if (editable) app.policies.updatePolicy(packageName, transform)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(info?.label ?: packageName, maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.ed_back)) } },
                actions = {
                    if (stored != null) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.ed_delete_policy)) }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Card(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(28.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (resolution != null) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(packageName, 56.dp)
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(info?.label ?: packageName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                                Text(packageName, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        if (protectedReason != null) {
                            StatusLine(stringResource(R.string.ed_never_hooks), Tone.NEUTRAL)
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.ed_apply_policy), style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        if (policy.enabled) stringResource(R.string.ed_settings_apply) else stringResource(R.string.ed_settings_off),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Switch(checked = policy.enabled, onCheckedChange = { on -> update { it.copy(enabled = on) } })
                            }
                            // Modes the resolver had to downgrade: the policy is not fully in force,
                            // and that must be visible instead of only landing in the audit log.
                            resolution?.issues?.forEach { issue ->
                                Spacer(Modifier.height(8.dp))
                                StatusLine(stringResource(R.string.ed_resolver_issue, issue), Tone.WARN)
                            }
                            val active = resolution?.let { PolicySummary.activeCategories(it.effective) }.orEmpty()
                            if (active.isNotEmpty()) {
                                Spacer(Modifier.height(12.dp))
                                Text(stringResource(R.string.ed_protected_now), style = MaterialTheme.typography.labelLarge)
                                Spacer(Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    for (c in active) CategoryChip(c)
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { showApplyTemplate = true }) { Text(stringResource(R.string.ed_apply_template)) }
                                OutlinedButton(onClick = { showSaveTemplate = true }) { Text(stringResource(R.string.ed_save_template)) }
                            }
                        }
                    }
                }
            }
            item {
                SectionCard(Category.ISOLATION.label(), icon = AppIcons.forCategory(Category.ISOLATION)) {
                    FeatureStatus(Feature.ISOLATION, hooks)
                    SystemDenialBlock(packageName, policy.mediaSystemDenial, editable,
                        { on -> update { it.copy(mediaSystemDenial = on) } },
                        R.string.ed_media_denial, R.string.ed_media_denial_desc)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.ed_empty_profile), Modifier.weight(1f))
                        Switch(
                            checked = policy.isolation.emptyProfile,
                            enabled = editable,
                            onCheckedChange = { on -> update { it.copy(isolation = it.isolation.copy(emptyProfile = on)) } },
                        )
                    }
                    Text(
                        stringResource(R.string.ed_empty_profile_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (resolution != null && resolution.issues.isNotEmpty()) item {
                SectionCard(stringResource(R.string.ed_not_applied)) {
                    for (issue in resolution.issues) StatusLine(issue, Tone.WARN)
                }
            }
            item { LocationSection(packageName, policy.location, editable, hooks) { loc -> update { it.copy(location = loc) } } }
            item {
                SectionCard(Category.NETWORK.label(), icon = AppIcons.forCategory(Category.NETWORK)) {
                    FeatureStatus(Feature.NETWORK, hooks)
                    ModeSelector(networkOptions(), policy.network.mode, editable) { m -> update { it.copy(network = it.network.copy(mode = m)) } }
                    if (policy.network.mode == Mode.SIMULATE) {
                        val seed = policy.identifiers.seed
                        if (SyntheticIds.isValidSeed(seed)) {
                            KeyValue(stringResource(R.string.ed_network_name), SyntheticIds.wifiSsid(packageName, seed))
                            KeyValue(stringResource(R.string.ed_bssid), SyntheticIds.wifiBssid(packageName, seed))
                            Text(
                                stringResource(R.string.ed_network_derived),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            StatusLine(stringResource(R.string.ed_no_seed), Tone.WARN)
                        }
                    }
                }
            }
            item {
                SectionCard(Category.VPN_VISIBILITY.label(), icon = AppIcons.forCategory(Category.VPN_VISIBILITY)) {
                    FeatureStatus(Feature.VPN_VISIBILITY, hooks)
                    ModeSelector(vpnOptions(), if (policy.vpnVisibility.mode == Mode.RESTRICT) Mode.RESTRICT else Mode.DEFAULT, editable) { mode ->
                        update { it.copy(vpnVisibility = it.vpnVisibility.copy(mode = mode)) }
                    }
                    if (policy.vpnVisibility.mode == Mode.RESTRICT) {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.ed_vpn_clients), style = MaterialTheme.typography.titleSmall)
                        if (policy.vpnVisibility.clients.isEmpty()) {
                            Text(
                                stringResource(R.string.ed_no_client),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        for (client in policy.vpnVisibility.clients) {
                            val ports = client.ports.joinToString { (if (':' in it.address) "[${it.address}]" else it.address) + ":${it.port}" }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(client.label.ifBlank { client.packageName }, style = MaterialTheme.typography.bodyLarge)
                                    Text(ports.ifBlank { stringResource(R.string.ed_no_ports) }, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                                }
                                if (editable) IconButton(onClick = {
                                    update { p ->
                                        p.copy(vpnVisibility = p.vpnVisibility.copy(clients = p.vpnVisibility.clients.filterNot { c -> c.packageName == client.packageName }))
                                    }
                                }) { Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.ed_remove_client, client.packageName)) }
                            }
                        }
                        if (editable) {
                            OutlinedButton(onClick = { showVpnPicker = true }) { Text(stringResource(R.string.ed_add_client)) }
                        }
                        if (vpnStatus.error != null) StatusLine(stringResource(R.string.ed_vpn_rules_problem), Tone.WARN)
                        if (vpnStatus.rules > 0 && vpnStatus.error == null) {
                            Text(stringResource(R.string.ed_blocked_rules, vpnStatus.rules), style = MaterialTheme.typography.bodySmall)
                        }
                        // Rules that exist in the kernel but are not recorded as ours: another
                        // AppGuard build or hand-made work. Shown, never removed.
                        if (vpnStatus.unknownChains.isNotEmpty()) {
                            StatusLine(
                                stringResource(R.string.ed_vpn_unknown_chains, vpnStatus.unknownChains.joinToString()),
                                Tone.WARN,
                            )
                        }
                    }
                }
            }
            item { TelephonySection(policy, editable, hooks) { t -> update { it.copy(telephony = t) } } }
            item {
                IdentifierSection(policy, editable, hooks, onChange = { ids -> update { it.copy(identifiers = ids) } }, onRotate = {
                    app.policies.rotateIdentity(packageName)
                })
            }
            item {
                SectionCard(Category.CONTACTS.label(), icon = AppIcons.forCategory(Category.CONTACTS)) {
                    FeatureStatus(Feature.CONTACTS, hooks)
                    if (policy.contacts.mode == Mode.RESTRICT) {
                        SystemDenialBlock(packageName, policy.contacts.systemDenial, editable,
                            { on -> update { it.copy(contacts = it.contacts.copy(systemDenial = on)) } },
                            R.string.ed_contacts_denial, R.string.ed_contacts_denial_desc)
                    }
                    ModeSelector(contactsOptions(), policy.contacts.mode, editable) { m -> update { it.copy(contacts = it.contacts.copy(mode = m)) } }
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.ed_data_hidden), style = MaterialTheme.typography.titleSmall)
                    CheckGroup(ContactSources.ALL.map { it.localizedEntry() }, policy.contacts.restrictedSources, editable) { id, on ->
                        update {
                            val s = it.contacts.restrictedSources
                            it.copy(contacts = it.contacts.copy(restrictedSources = if (on) s + id else s - id))
                        }
                    }
                }
            }
            item {
                SectionCard(Category.CLIPBOARD.label(), icon = AppIcons.forCategory(Category.CLIPBOARD)) {
                    FeatureStatus(Feature.CLIPBOARD, hooks)
                    ModeSelector(clipboardOptions(), policy.clipboard.mode, editable) { m -> update { it.copy(clipboard = it.clipboard.copy(mode = m)) } }
                }
            }
            item {
                SectionCard(Category.SENSORS.label(), icon = AppIcons.forCategory(Category.SENSORS)) {
                    FeatureStatus(Feature.SENSORS, hooks)
                    ModeSelector(sensorOptions(), policy.sensors.mode, editable) { m -> update { it.copy(sensors = it.sensors.copy(mode = m)) } }
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.ed_sensor_hidden), style = MaterialTheme.typography.titleSmall)
                    CheckGroup(SensorGroups.ALL.map { it.localizedEntry() }, policy.sensors.restrictedGroups, editable) { id, on ->
                        update {
                            val g = it.sensors.restrictedGroups
                            it.copy(sensors = it.sensors.copy(restrictedGroups = if (on) g + id else g - id))
                        }
                    }
                }
            }
            item {
                SectionCard(stringResource(R.string.ed_crash_guard), icon = AppIcons.Shield) {
                    FeatureStatus(Feature.CRASH_GUARD, hooks)
                }
            }
            item {
                SectionCard(stringResource(R.string.ed_audit), icon = Icons.Filled.Notifications, subtitle = stringResource(R.string.ed_audit_sub)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.ed_audit_toggle), Modifier.weight(1f))
                        Switch(checked = policy.auditEnabled, enabled = editable, onCheckedChange = { on -> update { it.copy(auditEnabled = on) } })
                    }
                }
            }
            if (needsRestart) item {
                SectionCard(stringResource(R.string.ed_restart_needed), icon = Icons.Filled.Refresh) {
                    StatusLine(stringResource(R.string.ed_restart_body), Tone.WARN)
                }
            }
            if (editable) item {
                RuntimeCard(policy.enabled, hooks, stored?.updatedAt ?: 0L) {
                    scope.launch {
                        val r = RootShell.forceStop(packageName)
                        snackbar.showSnackbar(
                            if (r.isSuccess) context.getString(R.string.ed_stopped)
                            else context.getString(R.string.ed_stop_failed, r.exceptionOrNull()?.message ?: ""),
                        )
                    }
                }
            }
        }
    }

    if (showVpnPicker) {
        val apps by produceState<List<InstalledApp>?>(null) { value = app.apps.load() }
        VpnClientPickerDialog(
            apps = apps.orEmpty().filter { it.packageName != packageName },
            onDismiss = { showVpnPicker = false },
            onConfirm = { client, endpoints ->
                showVpnPicker = false
                update { p ->
                    val ports = endpoints.map { VpnLoopbackPort(it.address, it.port) }
                    p.copy(
                        vpnVisibility = p.vpnVisibility.copy(
                            clients = p.vpnVisibility.clients.filterNot { it.packageName == client.packageName } +
                                VpnBlockedClient(client.packageName, client.label, ports),
                        ),
                    )
                }
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.ed_delete_title)) },
            text = { Text(stringResource(R.string.ed_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        app.policies.removePolicy(packageName)
                        onBack()
                    }
                }) { Text(stringResource(R.string.audit_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    if (showApplyTemplate) {
        val templates = Templates.all(config.templates)
        AlertDialog(
            onDismissRequest = { showApplyTemplate = false },
            title = { Text(stringResource(R.string.ed_apply_template)) },
            text = {
                Column {
                    if (templates.isEmpty()) Text(stringResource(R.string.ed_no_templates), style = MaterialTheme.typography.bodySmall)
                    for (t in templates) {
                        val displayName = t.displayName()
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                val applied = Templates.apply(t, policy)
                                update { applied.copy(packageName = packageName) }
                                showApplyTemplate = false
                                scope.launch { snackbar.showSnackbar(context.getString(R.string.ed_template_applied, displayName)) }
                            }.padding(vertical = 10.dp),
                        ) {
                            Text(displayName, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showApplyTemplate = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    if (showSaveTemplate) {
        var name by remember { mutableStateOf(info?.label ?: packageName) }
        AlertDialog(
            onDismissRequest = { showSaveTemplate = false },
            title = { Text(stringResource(R.string.ed_save_template)) },
            text = {
                Column {
                    Text(stringResource(R.string.ed_save_template_desc), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.ed_template_name)) }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val t = Templates.fromPolicy(java.util.UUID.randomUUID().toString(), name.trim(), policy)
                        app.policies.addTemplate(t)
                        showSaveTemplate = false
                        scope.launch { snackbar.showSnackbar(context.getString(R.string.ed_template_saved, t.name)) }
                    },
                    enabled = name.isNotBlank(),
                ) { Text(stringResource(R.string.ed_save)) }
            },
            dismissButton = { TextButton(onClick = { showSaveTemplate = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun CategoryChip(c: Category) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f))
            .padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.forCategory(c), contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(6.dp))
        Text(c.label(), style = MaterialTheme.typography.labelMedium)
    }
}

/** Checkbox list of (id, label, description) entries; [selected] holds the checked ids. */
@Composable
private fun CheckGroup(items: List<Triple<String, String, String>>, selected: Set<String>, editable: Boolean, onToggle: (String, Boolean) -> Unit) {
    for ((id, label, description) in items) {
        val checked = id in selected
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).toggleable(value = checked, enabled = editable, role = Role.Checkbox) { onToggle(id, it) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = checked, onCheckedChange = null, enabled = editable)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(label)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TelephonySection(policy: AppPolicy, editable: Boolean, hooks: List<HookStatus>, onChange: (TelephonyPolicy) -> Unit) {
    val t = policy.telephony
    SectionCard(Category.TELEPHONY.label(), icon = AppIcons.forCategory(Category.TELEPHONY)) {
        FeatureStatus(Feature.TELEPHONY, hooks)
        ModeSelector(telephonyOptions(), t.mode, editable) { m -> onChange(t.copy(mode = m)) }
        if (t.mode == Mode.SIMULATE) {
            var open by remember { mutableStateOf(false) }
            val selected = CarrierProfiles.byId(t.carrierProfile)
            ExposedDropdownMenuBox(expanded = open, onExpandedChange = { if (editable) open = it }) {
                OutlinedTextField(
                    value = selected?.label ?: stringResource(R.string.ed_unknown_carrier),
                    onValueChange = {},
                    readOnly = true,
                    enabled = editable,
                    label = { Text(stringResource(R.string.ed_carrier)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
                    modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
                )
                ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    for (c in CarrierProfiles.ALL) {
                        DropdownMenuItem(
                            text = { Text("${c.label}  ·  ${c.mccMnc}") },
                            onClick = {
                                open = false
                                onChange(t.copy(carrierProfile = c.id))
                            },
                        )
                    }
                }
            }
            if (selected != null) {
                Spacer(Modifier.height(6.dp))
                KeyValue(stringResource(R.string.ed_operator), "${selected.name} (${selected.mccMnc})")
                KeyValue(stringResource(R.string.ed_country), selected.countryIso.uppercase())
                KeyValue(stringResource(R.string.ed_phone), stringResource(R.string.ed_phone_hidden))
            }
            CarrierSubscriptionEditor(t, editable, onChange)
        }
    }
}

@Composable
private fun RuntimeCard(enabled: Boolean, hooks: List<HookStatus>, savedRevision: Long, onRestart: () -> Unit) {
    SectionCard(stringResource(R.string.ed_runtime), icon = AppIcons.VerifiedUser, subtitle = stringResource(R.string.ed_runtime_sub)) {
        when {
            !ModuleStatus.isActive -> StatusLine(stringResource(R.string.ed_module_off), Tone.BAD)
            !enabled -> StatusLine(stringResource(R.string.ed_policy_off), Tone.NEUTRAL)
            hooks.isEmpty() -> StatusLine(
                stringResource(R.string.ed_no_report),
                Tone.WARN,
            )
            else -> {
                // A report written before the process name was recorded cannot be attributed to a
                // process, so it is mentioned separately and never compared with the saved revision.
                val attributed = hooks.filter { it.process.isNotEmpty() }
                val unattributed = hooks.filter { it.process.isEmpty() }
                if (attributed.isEmpty()) {
                    StatusLine(stringResource(R.string.ed_no_report), Tone.WARN)
                }
                // One block per process: a report from `:remote` says nothing about the main process.
                for ((process, rows) in attributed.groupBy { it.process }.toList().sortedBy { it.first }) {
                    val latest = rows.maxBy { it.timestamp }
                    val failed = rows.filter { !it.installed }
                    StatusLine(
                        stringResource(R.string.ed_last_start_process, formatTime(latest.timestamp), latest.pid, processLabel(process)),
                        if (failed.isEmpty()) Tone.GOOD else Tone.WARN,
                    )
                    // What this process applied, compared with what is saved.
                    val applied = rows.maxOf { it.revision }
                    if (applied > 0 && savedRevision > 0 && applied < savedRevision) {
                        StatusLine(stringResource(R.string.ed_revision_stale, applied, savedRevision), Tone.WARN)
                    } else if (applied > 0) {
                        Text(stringResource(R.string.ed_revision_applied, applied), style = MaterialTheme.typography.bodySmall)
                    }
                    for (f in failed) StatusLine(stringResource(R.string.ed_hook_failed_feature, Feature.entries.firstOrNull { it.name == f.feature }?.title() ?: f.feature), Tone.BAD)
                }
                if (unattributed.isNotEmpty()) {
                    StatusLine(stringResource(R.string.ed_legacy_report, unattributed.size), Tone.NEUTRAL)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onRestart, enabled = enabled) {
            Icon(Icons.Filled.Refresh, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.ed_force_stop))
        }
    }
}

/** "main" for the default process, the suffix for a secondary one (`:remote`), the full name otherwise. */
private fun processLabel(process: String): String = when {
    process.isEmpty() -> "main"
    ':' in process -> process.substringAfter(':')
    else -> process.substringAfterLast('.')
}

/** Build-time implementation status plus what this app's process reported. */
@Composable
private fun FeatureStatus(feature: Feature, hooks: List<HookStatus>) {
    when (feature.implementation) {
        Implementation.VERIFIED -> {
            val environment = when (feature) {
                Feature.VPN_VISIBILITY, Feature.ISOLATION -> R.string.ed_verified_device
                else -> R.string.ed_verified_emulator
            }
            StatusLine(stringResource(R.string.ed_verified, stringResource(environment)), Tone.GOOD)
        }
        Implementation.UNVERIFIED -> StatusLine(stringResource(R.string.ed_unverified), Tone.WARN)
        Implementation.NOT_IMPLEMENTED -> StatusLine(stringResource(R.string.ed_not_implemented), Tone.NEUTRAL)
    }
    if (feature.implementation != Implementation.NOT_IMPLEMENTED) {
        val rows = hooks.filter { it.feature == feature.name }
        when {
            rows.isEmpty() -> StatusLine(stringResource(R.string.ed_no_hooks), Tone.NEUTRAL)
            else -> for (h in rows) {
                val label = processLabel(h.process)
                if (h.installed) {
                    StatusLine(stringResource(R.string.ed_hooks_installed_summary, formatTime(h.timestamp), label), Tone.GOOD)
                } else {
                    StatusLine(stringResource(R.string.ed_hooks_failed_summary, label), Tone.BAD)
                }
            }
        }
    }
    Expandable(stringResource(R.string.ed_interception)) {
        val descriptions = stringArrayResource(R.array.interception_points)
        // Map only entries that contain prose; bare API names are displayed verbatim.
        val localizedIndices = when (feature) {
            Feature.ANDROID_ID -> mapOf(1 to 0, 2 to 1)
            Feature.DEVICE_INFO -> mapOf(0 to 2, 1 to 3)
            Feature.LOCATION -> mapOf(2 to 4, 4 to 5)
            Feature.CLIPBOARD -> mapOf(0 to 6)
            Feature.SENSORS -> mapOf(0 to 7, 1 to 8)
            Feature.NETWORK -> mapOf(0 to 9, 1 to 10, 2 to 11)
            Feature.VPN_VISIBILITY -> mapOf(4 to 12, 5 to 13, 6 to 14, 7 to 15)
            Feature.ISOLATION -> emptyMap()
            Feature.CONTACTS -> mapOf(0 to 16)
            Feature.TELEPHONY -> mapOf(0 to 17, 2 to 18, 3 to 19)
            Feature.CRASH_GUARD -> mapOf(0 to 20)
        }
        feature.interceptionPoints.forEachIndexed { index, point ->
            Bullet(localizedIndices[index]?.let { descriptions[it] } ?: point)
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        val limitationsRes = when (feature) {
            Feature.ANDROID_ID -> R.array.limit_android_id
            Feature.DEVICE_INFO -> R.array.limit_device_info
            Feature.LOCATION -> R.array.limit_location
            Feature.CLIPBOARD -> R.array.limit_clipboard
            Feature.SENSORS -> R.array.limit_sensors
            Feature.NETWORK -> R.array.limit_network
            Feature.VPN_VISIBILITY -> R.array.limit_vpn
            Feature.ISOLATION -> R.array.limit_isolation
            Feature.CONTACTS -> R.array.limit_contacts
            Feature.TELEPHONY -> R.array.limit_telephony
            Feature.CRASH_GUARD -> R.array.limit_crash_guard
        }
        for (limitation in stringArrayResource(limitationsRes)) Bullet(limitation)
    }
}

@Composable
private fun locationOptions() = listOf(
    ModeOption(Mode.DEFAULT, stringResource(R.string.mode_default), stringResource(R.string.ed_loc_default)),
    ModeOption(Mode.ALLOW, stringResource(R.string.mode_allow), stringResource(R.string.ed_loc_allow)),
    ModeOption(Mode.RESTRICT, stringResource(R.string.mode_restrict), stringResource(R.string.ed_loc_restrict)),
    ModeOption(Mode.SIMULATE, stringResource(R.string.mode_simulate), stringResource(R.string.ed_loc_simulate)),
)
@Composable
private fun androidIdOptions() = listOf(
    ModeOption(Mode.DEFAULT, stringResource(R.string.mode_default), stringResource(R.string.ed_id_default)),
    ModeOption(Mode.ALLOW, stringResource(R.string.mode_allow), stringResource(R.string.ed_android_allow)),
    ModeOption(Mode.SIMULATE, stringResource(R.string.mode_simulate), stringResource(R.string.ed_android_simulate)),
)
@Composable
private fun deviceInfoOptions() = listOf(
    ModeOption(Mode.DEFAULT, stringResource(R.string.mode_default), stringResource(R.string.ed_id_default)),
    ModeOption(Mode.ALLOW, stringResource(R.string.mode_allow), stringResource(R.string.ed_device_allow)),
    ModeOption(Mode.SIMULATE, stringResource(R.string.mode_simulate), stringResource(R.string.ed_device_simulate)),
)
@Composable
private fun clipboardOptions() = listOf(
    ModeOption(Mode.DEFAULT, stringResource(R.string.mode_default), stringResource(R.string.ed_clip_default)),
    ModeOption(Mode.ALLOW, stringResource(R.string.mode_allow), stringResource(R.string.ed_clip_allow)),
    ModeOption(Mode.RESTRICT, stringResource(R.string.mode_restrict), stringResource(R.string.ed_clip_restrict)),
)
@Composable
private fun vpnOptions() = listOf(
    ModeOption(Mode.DEFAULT, stringResource(R.string.mode_default), stringResource(R.string.ed_vpn_allow)),
    ModeOption(Mode.RESTRICT, stringResource(R.string.mode_restrict), stringResource(R.string.ed_vpn_restrict)),
)
@Composable
private fun networkOptions() = listOf(
    ModeOption(Mode.DEFAULT, stringResource(R.string.mode_default), stringResource(R.string.ed_net_default)),
    ModeOption(Mode.ALLOW, stringResource(R.string.mode_allow), stringResource(R.string.ed_net_allow)),
    ModeOption(Mode.RESTRICT, stringResource(R.string.mode_restrict), stringResource(R.string.ed_net_restrict)),
    ModeOption(Mode.SIMULATE, stringResource(R.string.mode_simulate), stringResource(R.string.ed_net_simulate)),
)
@Composable
private fun contactsOptions() = listOf(
    ModeOption(Mode.DEFAULT, stringResource(R.string.mode_default), stringResource(R.string.ed_contacts_default)),
    ModeOption(Mode.ALLOW, stringResource(R.string.mode_allow), stringResource(R.string.ed_contacts_allow)),
    ModeOption(Mode.RESTRICT, stringResource(R.string.mode_restrict), stringResource(R.string.ed_contacts_restrict)),
)
@Composable
private fun telephonyOptions() = listOf(
    ModeOption(Mode.DEFAULT, stringResource(R.string.mode_default), stringResource(R.string.ed_tel_default)),
    ModeOption(Mode.ALLOW, stringResource(R.string.mode_allow), stringResource(R.string.ed_tel_allow)),
    ModeOption(Mode.RESTRICT, stringResource(R.string.mode_restrict), stringResource(R.string.ed_tel_restrict)),
    ModeOption(Mode.SIMULATE, stringResource(R.string.mode_simulate), stringResource(R.string.ed_tel_simulate)),
)
@Composable
private fun sensorOptions() = listOf(
    ModeOption(Mode.DEFAULT, stringResource(R.string.mode_default), stringResource(R.string.ed_sens_default)),
    ModeOption(Mode.ALLOW, stringResource(R.string.mode_allow), stringResource(R.string.ed_sens_allow_desc)),
    ModeOption(Mode.RESTRICT, stringResource(R.string.mode_restrict), stringResource(R.string.ed_sens_restrict)),
)

@Composable
private fun LocationSection(
    packageName: String,
    loc: LocationPolicy,
    editable: Boolean,
    hooks: List<HookStatus>,
    onChange: (LocationPolicy) -> Unit,
) {
    SectionCard(Category.LOCATION.label(), icon = AppIcons.forCategory(Category.LOCATION)) {
        FeatureStatus(Feature.LOCATION, hooks)
        ModeSelector(locationOptions(), loc.mode, editable) { m -> onChange(loc.copy(mode = m)) }
        if (loc.mode == Mode.RESTRICT) {
            Spacer(Modifier.height(12.dp))
            SystemDenialBlock(packageName, loc.systemDenial, editable, { onChange(loc.copy(systemDenial = it)) })
        }
        if (loc.mode == Mode.SIMULATE) {
            Spacer(Modifier.height(8.dp))
            LocationEditor(loc, editable, onChange)
        }
    }
}

/**
 * Android permission withdrawal is reconciled from the saved policy.
 */
@Composable
private fun SystemDenialBlock(packageName: String, enabled: Boolean, editable: Boolean, onEnabled: (Boolean) -> Unit,
    title: Int = R.string.ed_loc_denial, description: Int = R.string.ed_loc_denial_desc) {
    val app = appGuard()
    val status by app.locationDenial.status.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(description), style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = enabled, enabled = editable, onCheckedChange = onEnabled)
    }
    if (enabled && status.packageName == packageName && status.error != null) {
        StatusLine(stringResource(R.string.ed_system_denial_problem), Tone.WARN)
    }
}

@Composable
private fun LocationEditor(loc: LocationPolicy, editable: Boolean, onChange: (LocationPolicy) -> Unit) {
    var lat by rememberSaveable(loc.latitude) { mutableStateOf(loc.latitude.toString()) }
    var lon by rememberSaveable(loc.longitude) { mutableStateOf(loc.longitude.toString()) }
    var acc by rememberSaveable(loc.accuracyMeters) { mutableStateOf(loc.accuracyMeters?.toString() ?: "") }
    var alt by rememberSaveable(loc.altitudeMeters) { mutableStateOf(loc.altitudeMeters?.toString() ?: "") }

    val latV = lat.trim().toDoubleOrNull()
    val lonV = lon.trim().toDoubleOrNull()
    val accV = acc.trim().takeIf { it.isNotEmpty() }?.toFloatOrNull()
    val altV = alt.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
    val parseErrors = buildList {
        if (latV == null) add(stringResource(R.string.ed_lat_err))
        if (lonV == null) add(stringResource(R.string.ed_lon_err))
        if (acc.isNotBlank() && accV == null) add(stringResource(R.string.ed_acc_err))
        if (alt.isNotBlank() && altV == null) add(stringResource(R.string.ed_alt_err))
    }
    val errors = parseErrors.ifEmpty { LocationSpec.validate(latV!!, lonV!!, accV, altV) }
    val dirty = latV != loc.latitude || lonV != loc.longitude || accV != loc.accuracyMeters || altV != loc.altitudeMeters

    StatusPill(stringResource(R.string.ed_location_saved, loc.latitude.toString(), loc.longitude.toString()), Tone.WARN)
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(stringResource(R.string.ed_latitude), lat, editable, Modifier.weight(1f)) { lat = it }
        NumberField(stringResource(R.string.ed_longitude), lon, editable, Modifier.weight(1f)) { lon = it }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(stringResource(R.string.ed_accuracy), acc, editable, Modifier.weight(1f)) { acc = it }
        NumberField(stringResource(R.string.ed_altitude), alt, editable, Modifier.weight(1f)) { alt = it }
    }
    for (e in errors) StatusLine(e, Tone.BAD)
    if (errors.isEmpty() && latV == 0.0 && lonV == 0.0) StatusLine(stringResource(R.string.ed_location_zero_warning), Tone.WARN)
    Spacer(Modifier.height(4.dp))
    Button(
        onClick = { onChange(loc.copy(latitude = latV!!, longitude = lonV!!, accuracyMeters = accV, altitudeMeters = altV)) },
        enabled = editable && errors.isEmpty() && dirty,
    ) { Text(stringResource(R.string.ed_save_location)) }
}

@Composable
private fun NumberField(label: String, value: String, enabled: Boolean, modifier: Modifier, onValue: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(label) },
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier.padding(vertical = 2.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IdentifierSection(
    policy: AppPolicy,
    editable: Boolean,
    hooks: List<HookStatus>,
    onChange: (io.github.imkamaran.appguard.policy.IdentifierPolicy) -> Unit,
    onRotate: () -> Unit,
) {
    val ids = policy.identifiers
    SectionCard(stringResource(R.string.ed_device_identifiers), icon = AppIcons.forCategory(Category.IDENTIFIERS)) {
        Text(stringResource(R.string.ed_android_id), style = MaterialTheme.typography.titleSmall)
        FeatureStatus(Feature.ANDROID_ID, hooks)
        ModeSelector(androidIdOptions(), ids.androidId, editable) { m -> onChange(ids.copy(androidId = m)) }
        if (ids.androidId == Mode.SIMULATE) {
            val preview = if (SyntheticIds.isValidSeed(ids.seed)) SyntheticIds.androidId(policy.packageName, ids.seed) else stringResource(R.string.ed_no_seed_short)
            KeyValue(stringResource(R.string.ed_app_will_read), preview)
            TextButton(onClick = onRotate, enabled = editable) { Text(stringResource(R.string.ed_rotate)) }
            Text(
                stringResource(R.string.ed_sim_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        Text(stringResource(R.string.ed_device_model), style = MaterialTheme.typography.titleSmall)
        FeatureStatus(Feature.DEVICE_INFO, hooks)
        ModeSelector(deviceInfoOptions(), ids.deviceInfo, editable) { m ->
            val next = ids.copy(deviceInfo = m)
            onChange(if (m == Mode.SIMULATE && ids.customDeviceProfile == null &&
                ids.deviceProfile == io.github.imkamaran.appguard.policy.DeviceProfiles.DEFAULT_ID
            ) next.withThisPhoneProfile() else next)
        }
        if (ids.deviceInfo == Mode.SIMULATE) {
            DeviceProfileEditor(ids, editable, onChange)
        }
    }
}
