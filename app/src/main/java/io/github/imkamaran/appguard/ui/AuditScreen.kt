package io.github.imkamaran.appguard.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imkamaran.appguard.audit.AuditFilter
import io.github.imkamaran.appguard.policy.AuditAction
import io.github.imkamaran.appguard.policy.AuditEvent
import io.github.imkamaran.appguard.policy.AuditExport
import io.github.imkamaran.appguard.policy.Category
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import io.github.imkamaran.appguard.R
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes

private enum class Range(@StringRes val labelRes: Int, val millis: Long) {
    HOUR(R.string.audit_range_1h, 3_600_000L),
    DAY(R.string.audit_range_24h, 86_400_000L),
    WEEK(R.string.audit_range_7d, 7 * 86_400_000L),
    ALL(R.string.audit_range_all, 0L),
}

private enum class ActionFilter(@StringRes val labelRes: Int, val actions: Set<AuditAction>) {
    ANY(R.string.audit_action_any, emptySet()),
    MODIFIED(R.string.audit_action_modified, setOf(AuditAction.RESTRICTED, AuditAction.SIMULATED)),
    OBSERVED(R.string.audit_action_observed, setOf(AuditAction.OBSERVED)),
    HOOKS(R.string.audit_action_hooks, setOf(AuditAction.HOOK_INSTALLED, AuditAction.HOOK_FAILED, AuditAction.HOOK_ERROR)),
}

@Composable
fun AuditScreen(modifier: Modifier) {
    val app = appGuard()
    val context = LocalContext.current
    val version by app.audit.version.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var categories by remember { mutableStateOf(emptySet<Category>()) }
    var range by rememberSaveable { mutableStateOf(Range.ALL) }
    var action by rememberSaveable { mutableStateOf(ActionFilter.ANY) }
    var pkg by rememberSaveable { mutableStateOf<String?>(null) }
    var pkgMenu by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<AuditEvent?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun filter(limit: Int) = AuditFilter(
        query = query,
        categories = categories,
        packageName = pkg,
        actions = action.actions,
        since = if (range.millis > 0) System.currentTimeMillis() - range.millis else 0L,
        limit = limit,
    )

    val events by produceState(emptyList<AuditEvent>(), version, query, categories, range, action, pkg) {
        value = withContext(Dispatchers.IO) { app.audit.query(filter(500)) }
    }
    val packages by produceState(emptyList<String>(), version) { value = withContext(Dispatchers.IO) { app.audit.eventPackages() } }

    // "Export" is a decision: the file leaves the app and, with redaction off, carries the values.
    var confirmExport by remember { mutableStateOf<Boolean?>(null) }

    fun export(uri: Uri?, csv: Boolean) {
        if (uri == null) return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val all = app.audit.query(filter(100_000))
                    val text = if (csv) AuditExport.toCsv(all) else AuditExport.toJson(all)
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    all.size
                }
            }
            snackbar.showSnackbar(result.fold({ context.getString(R.string.audit_exported, it) }, { context.getString(R.string.audit_export_failed, it.message ?: "") }))
        }
    }

    val jsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { export(it, csv = false) }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { export(it, csv = true) }
    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())

    // The root Scaffold already applies system-bar insets.
    Scaffold(modifier, snackbarHost = { SnackbarHost(snackbar) }, contentWindowInsets = WindowInsets(0)) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.audit_search)) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.audit_clear_search)) } },
                    singleLine = true,
                )
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.audit_more)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.audit_export_json)) }, onClick = { menu = false; confirmExport = false })
                        DropdownMenuItem(text = { Text(stringResource(R.string.audit_export_csv)) }, onClick = { menu = false; confirmExport = true })
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.audit_delete_events)) },
                            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                            onClick = { menu = false; confirmClear = true },
                        )
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in Category.entries) {
                    FilterChip(
                        selected = c in categories,
                        onClick = { categories = if (c in categories) categories - c else categories + c },
                        label = { Text(c.label) },
                    )
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (r in Range.entries) FilterChip(selected = range == r, onClick = { range = r }, label = { Text(stringResource(r.labelRes)) })
                for (a in ActionFilter.entries) FilterChip(selected = action == a, onClick = { action = a }, label = { Text(stringResource(a.labelRes)) })
                Box {
                    FilterChip(selected = pkg != null, onClick = { pkgMenu = true }, label = { Text(pkg ?: stringResource(R.string.audit_all_apps), maxLines = 1) })
                    DropdownMenu(expanded = pkgMenu, onDismissRequest = { pkgMenu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.audit_all_apps)) }, onClick = { pkg = null; pkgMenu = false })
                        for (p in packages) DropdownMenuItem(text = { Text(p) }, onClick = { pkg = p; pkgMenu = false })
                    }
                }
            }
            if (events.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.audit_no_events), style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(events) { e ->
                        ListItem(
                            overlineContent = { Text(e.action.label()) },
                            headlineContent = { Text(e.api, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Text(
                                    "${formatTime(e.timestamp)} · ${e.packageName}" + (if (e.count > 1) " · ×${e.count}" else ""),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingContent = { AppIcon(e.packageName, 32.dp) },
                            trailingContent = { OutcomePill(e) },
                            modifier = Modifier.clickable { selected = e },
                        )
                    }
                }
            }
        }
    }

    selected?.let { e ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(e.action.label(), fontWeight = FontWeight.SemiBold) },
            text = {
                Column {
                    KeyValue(stringResource(R.string.audit_col_time), formatTime(e.timestamp))
                    KeyValue(stringResource(R.string.audit_col_app), e.packageName)
                    KeyValue(stringResource(R.string.audit_col_pid), e.pid.toString())
                    KeyValue(stringResource(R.string.audit_col_category), e.category.label())
                    KeyValue(stringResource(R.string.audit_col_api), e.api)
                    KeyValue(stringResource(R.string.audit_col_policy), e.policy.label())
                    KeyValue(stringResource(R.string.audit_col_action), e.action.label())
                    KeyValue(stringResource(R.string.audit_col_outcome), e.outcome.label())
                    KeyValue(stringResource(R.string.audit_col_count), e.count.toString())
                    if (e.detail.isNotEmpty()) KeyValue(stringResource(R.string.audit_col_detail), e.detail)
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text(stringResource(R.string.audit_close)) } },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(if (pkg == null) stringResource(R.string.audit_delete_all_title) else stringResource(R.string.audit_delete_pkg_title, pkg!!)) },
            text = { Text(stringResource(R.string.audit_delete_warning)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    val target = pkg
                    scope.launch { withContext(Dispatchers.IO) { app.audit.clear(target) } }
                }) { Text(stringResource(R.string.audit_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    confirmExport?.let { csv ->
        AlertDialog(
            onDismissRequest = { confirmExport = null },
            title = { Text(stringResource(R.string.audit_export_confirm_title)) },
            text = { Text(stringResource(R.string.audit_export_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    val asCsv = csv
                    confirmExport = null
                    if (asCsv) csvLauncher.launch("appguard-audit-$stamp.csv") else jsonLauncher.launch("appguard-audit-$stamp.json")
                }) { Text(stringResource(R.string.audit_export_confirm_yes)) }
            },
            dismissButton = { TextButton(onClick = { confirmExport = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun OutcomePill(e: AuditEvent) {
    val tone = when (e.outcome) {
        io.github.imkamaran.appguard.policy.Outcome.SUCCEEDED -> if (e.action == AuditAction.OBSERVED) Tone.NEUTRAL else Tone.GOOD
        io.github.imkamaran.appguard.policy.Outcome.FAILED -> Tone.BAD
        io.github.imkamaran.appguard.policy.Outcome.UNDETERMINED -> Tone.WARN
    }
    StatusPill(e.outcome.label(), tone)

}
