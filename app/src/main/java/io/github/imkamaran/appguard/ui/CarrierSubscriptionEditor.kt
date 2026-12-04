package io.github.imkamaran.appguard.ui

import android.Manifest
import android.content.pm.PackageManager
import android.telephony.SubscriptionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.imkamaran.appguard.R
import io.github.imkamaran.appguard.policy.SubscriptionCarrier
import io.github.imkamaran.appguard.policy.TelephonyPolicy
import java.util.Locale

private data class ActiveCarrier(val id: Int, val slot: Int, val embedded: Boolean, val carrier: SubscriptionCarrier)

@Composable
internal fun CarrierSubscriptionEditor(policy: TelephonyPolicy, editable: Boolean, onChange: (TelephonyPolicy) -> Unit) {
    val context = LocalContext.current
    var active by remember { mutableStateOf(emptyList<ActiveCarrier>()) }
    var message by remember { mutableStateOf<Int?>(null) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var draft by remember { mutableStateOf<SubscriptionCarrier?>(null) }
    fun load() {
        active = try {
            context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty().mapNotNull { info ->
                // No number, ICCID, EID, display name or inactive profile is read.
                if (!SubscriptionManager.isValidSubscriptionId(info.subscriptionId) || info.simSlotIndex < 0) return@mapNotNull null
                ActiveCarrier(info.subscriptionId, info.simSlotIndex, info.isEmbedded, SubscriptionCarrier(
                    info.carrierName?.toString()?.trim().orEmpty(),
                    if (info.mccString != null && info.mncString != null) info.mccString + info.mncString else "",
                    info.countryIso.orEmpty().lowercase(Locale.ROOT),
                ))
            }.sortedWith(compareBy(ActiveCarrier::slot, ActiveCarrier::id))
        } catch (_: SecurityException) {
            message = R.string.carrier_import_unavailable
            return
        } catch (_: UnsupportedOperationException) {
            message = R.string.carrier_import_unavailable
            return
        }
        message = if (active.isEmpty()) R.string.carrier_import_empty else null
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) load() else message = R.string.carrier_import_unavailable
    }
    Text(stringResource(R.string.carrier_import_note), style = MaterialTheme.typography.bodySmall)
    TextButton(enabled = editable, onClick = {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) load()
        else permission.launch(Manifest.permission.READ_PHONE_STATE)
    }) { Text(stringResource(R.string.carrier_import_active)) }
    message?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
    for (id in (active.map { it.id } + policy.subscriptionCarriers.keys.sorted()).distinct()) {
        val row = active.firstOrNull { it.id == id }
        val saved = policy.subscriptionCarriers[id]
        Text(if (row == null) stringResource(R.string.carrier_subscription_id, id) else stringResource(
            if (row.embedded) R.string.carrier_subscription_esim else R.string.carrier_subscription_sim, row.slot + 1,
        ), style = MaterialTheme.typography.titleSmall)
        if (saved != null) Text("${saved.name} · ${saved.mccMnc} · ${saved.countryIso}")
        TextButton(enabled = editable, onClick = {
            editing = id
            draft = saved ?: row?.carrier
        }) { Text(stringResource(if (saved == null) R.string.carrier_import_edit else R.string.carrier_edit)) }
        if (saved != null) TextButton(enabled = editable, onClick = {
            if (editing == id) { editing = null; draft = null }
            onChange(policy.copy(subscriptionCarriers = policy.subscriptionCarriers - id))
        }) { Text(stringResource(R.string.carrier_remove)) }
        val current = draft
        if (editing == id && current != null && editable) {
            OutlinedTextField(current.name, { draft = current.copy(name = it) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.carrier_name)) }, singleLine = true)
            OutlinedTextField(current.mccMnc, { draft = current.copy(mccMnc = it) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.carrier_network_code)) }, singleLine = true)
            OutlinedTextField(current.countryIso, { draft = current.copy(countryIso = it.lowercase(Locale.ROOT)) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.carrier_country_code)) }, singleLine = true)
            if (current.profile() == null) Text(stringResource(R.string.carrier_invalid), color = MaterialTheme.colorScheme.error)
            TextButton(enabled = current.profile() != null, onClick = {
                editing = null
                draft = null
                onChange(policy.copy(subscriptionCarriers = policy.subscriptionCarriers + (id to current)))
            }) { Text(stringResource(R.string.carrier_save)) }
        }
    }
}
