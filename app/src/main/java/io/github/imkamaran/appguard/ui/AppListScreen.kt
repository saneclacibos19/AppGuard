package io.github.imkamaran.appguard.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imkamaran.appguard.apps.InstalledApp
import androidx.compose.ui.text.style.TextOverflow
import io.github.imkamaran.appguard.policy.PolicySummary
import io.github.imkamaran.appguard.policy.RestartAdvisor
import io.github.imkamaran.appguard.policy.Templates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.imkamaran.appguard.R
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes

private enum class AppFilter(@StringRes val labelRes: Int) {
    ALL(R.string.apps_filter_all),
    POLICY(R.string.apps_filter_policy),
    USER(R.string.apps_filter_user),
    SYSTEM(R.string.apps_filter_system),
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppListScreen(modifier: Modifier, onOpenApp: (String) -> Unit) {
    val app = appGuard()
    val config by app.policies.state.collectAsStateWithLifecycle()
    val auditVersion by app.audit.version.collectAsStateWithLifecycle()
    val apps by produceState<List<InstalledApp>?>(null) { value = app.apps.load() }
    val hookTimes by produceState(emptyMap<String, Long>(), auditVersion) {
        value = withContext(Dispatchers.IO) { app.audit.allLastHookReportTimes() }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(AppFilter.USER) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var showTemplatePicker by remember { mutableStateOf(false) }

    Column(modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
            placeholder = { Text(stringResource(R.string.apps_search)) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.search_clear)) }
            },
            singleLine = true,
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = selecting,
                onClick = { selecting = !selecting; if (!selecting) selected = emptySet() },
                label = { Text(stringResource(R.string.apps_select)) },
            )
            for (f in AppFilter.entries) FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(stringResource(f.labelRes)) })
        }

        val list = apps
        if (list == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return
        }
        val q = query.trim().lowercase()
        val shown = list.filter { a ->
            val p = config.policies[a.packageName]
            val matchesFilter = when (filter) {
                AppFilter.ALL -> true
                AppFilter.POLICY -> p != null
                AppFilter.USER -> !a.isSystem
                AppFilter.SYSTEM -> a.isSystem
            }
            matchesFilter && (q.isEmpty() || a.label.lowercase().contains(q) || a.packageName.lowercase().contains(q))
        }

        if (selecting) {
            val shownPkgs = shown.map { it.packageName }.toSet()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    selected = if (selected.containsAll(shownPkgs)) emptySet() else shownPkgs
                }) { Text(stringResource(if (selected.containsAll(shownPkgs)) R.string.apps_deselect_all else R.string.apps_select_all)) }
                Spacer(Modifier.weight(1f))
                Text(stringResource(R.string.apps_selected_count, selected.size), style = MaterialTheme.typography.labelMedium)
            }
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { app.policies.bulkSetEnabled(selected.toList(), true); selecting = false; selected = emptySet() },
                    enabled = selected.isNotEmpty(),
                ) { Text(stringResource(R.string.apps_enable)) }
                OutlinedButton(
                    onClick = { app.policies.bulkSetEnabled(selected.toList(), false); selecting = false; selected = emptySet() },
                    enabled = selected.isNotEmpty(),
                ) { Text(stringResource(R.string.apps_disable)) }
                OutlinedButton(
                    onClick = { showTemplatePicker = true },
                    enabled = selected.isNotEmpty(),
                ) { Text(stringResource(R.string.apps_template)) }
            }
        }

        if (shown.isEmpty()) {
            EmptyState(
                Icons.Filled.Search,
                stringResource(R.string.apps_no_matching),
                if (q.isNotEmpty()) {
                    stringResource(R.string.apps_no_match_query, query.trim(), stringResource(filter.labelRes))
                } else {
                    stringResource(R.string.apps_nothing_to_show, stringResource(filter.labelRes))
                },
            )
            return
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(shown, key = { it.packageName }) { a ->
                val p = config.policies[a.packageName]
                val needsRestart = p?.let { RestartAdvisor.needsRestart(it, hookTimes[a.packageName]) } == true
                val isSelected = a.packageName in selected
                val active = PolicySummary.activeCategories(a.packageName, p, config.global)
                ListItem(
                    headlineContent = { Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Column {
                            Text(a.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            CategoryBadges(active, Modifier.padding(top = 4.dp))
                        }
                    },
                    leadingContent = {
                        if (selecting) Checkbox(checked = isSelected, onCheckedChange = null)
                        else AppIcon(a.packageName)
                    },
                    trailingContent = {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (needsRestart) StatusPill(stringResource(R.string.apps_restart), Tone.WARN)
                            when {
                                a.protectedReason != null -> StatusPill(stringResource(R.string.apps_protected), Tone.NEUTRAL)
                                p == null || active.isNotEmpty() -> Unit
                                p.enabled && config.global.masterEnabled -> StatusPill(stringResource(R.string.apps_audit_only), Tone.NEUTRAL)
                                p.enabled -> StatusPill(stringResource(R.string.apps_paused), Tone.WARN)
                                else -> StatusPill(stringResource(R.string.apps_policy_off), Tone.NEUTRAL)
                            }
                        }
                    },
                    modifier = Modifier.combinedClickable(
                        onClick = {
                            if (selecting) selected = if (isSelected) selected - a.packageName else selected + a.packageName
                            else onOpenApp(a.packageName)
                        },
                        // A long press starts picking apps on the spot, without the chip above.
                        onLongClick = {
                            if (!selecting) {
                                selecting = true
                                selected = selected + a.packageName
                            }
                        },
                    ),
                )
            }
        }
    }

    if (showTemplatePicker) {
        val templates = Templates.all(config.templates)
        AlertDialog(
            onDismissRequest = { showTemplatePicker = false },
            title = { Text(stringResource(R.string.apps_apply_template, selected.size)) },
            text = {
                Column {
                    for (t in templates) {
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                app.policies.bulkApplyTemplate(selected.toList(), t)
                                showTemplatePicker = false; selecting = false; selected = emptySet()
                            }.padding(vertical = 10.dp),
                        ) {
                            Text(t.displayName(), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    if (templates.isEmpty()) Text(stringResource(R.string.apps_no_templates), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { showTemplatePicker = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}
