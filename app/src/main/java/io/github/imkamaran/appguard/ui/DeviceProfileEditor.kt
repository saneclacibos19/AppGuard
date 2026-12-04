package io.github.imkamaran.appguard.ui

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.imkamaran.appguard.R
import io.github.imkamaran.appguard.policy.BuildProfile
import io.github.imkamaran.appguard.policy.DeviceProfile
import io.github.imkamaran.appguard.policy.DeviceProfiles
import io.github.imkamaran.appguard.policy.IdentifierPolicy

private fun thisPhoneProfile() = DeviceProfiles.thisPhone(DeviceProfile(
    id = DeviceProfiles.THIS_PHONE_ID, label = "", manufacturer = Build.MANUFACTURER,
    brand = Build.BRAND, model = Build.MODEL, device = Build.DEVICE, product = Build.PRODUCT,
    board = Build.BOARD, hardware = Build.HARDWARE,
    build = BuildProfile(Build.ID, Build.VERSION.INCREMENTAL, Build.TAGS, Build.TYPE, Build.HOST, Build.USER, Build.SOC_MODEL),
))

internal fun IdentifierPolicy.withThisPhoneProfile() = copy(
    deviceProfile = DeviceProfiles.THIS_PHONE_ID, customDeviceProfile = thisPhoneProfile(),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceProfileEditor(ids: IdentifierPolicy, editable: Boolean, onChange: (IdentifierPolicy) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var draft by remember(ids.deviceProfile, ids.customDeviceProfile) { mutableStateOf<DeviceProfile?>(null) }
    val phone = remember { thisPhoneProfile() }
    val phoneLabel = stringResource(R.string.device_profile_this_phone)
    val template = if (ids.deviceProfile == phone.id) phone else DeviceProfiles.byId(ids.deviceProfile)
    val selected = ids.resolvedDeviceProfile()
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { if (editable) open = it }) {
        OutlinedTextField(
            value = if (template?.id == phone.id) phoneLabel else template?.label ?: stringResource(R.string.ed_unknown_profile),
            onValueChange = {},
            readOnly = true,
            enabled = editable,
            label = { Text(stringResource(R.string.device_profile_base)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(phoneLabel) }, onClick = {
                open = false
                if (ids.deviceProfile != phone.id) onChange(ids.withThisPhoneProfile())
            })
            for (p in DeviceProfiles.ALL) {
                DropdownMenuItem(
                    text = { Text(p.label) },
                    onClick = {
                        open = false
                        if (ids.deviceProfile != p.id) onChange(ids.copy(deviceProfile = p.id, customDeviceProfile = null))
                    },
                )
            }
        }
    }
    Text(stringResource(R.string.device_profile_note), style = MaterialTheme.typography.bodySmall)
    if (selected == null) {
        Text(stringResource(R.string.device_profile_invalid), color = MaterialTheme.colorScheme.error)
    }
    val current = draft
    if (current != null && editable) {
        DeviceProfileFields(current) { draft = it }
        if (current.isWellFormed()) FingerprintPreview(current)
        TextButton(enabled = current.isWellFormed(), onClick = {
            draft = null
            onChange(ids.copy(customDeviceProfile = current.takeUnless { it == template && it.id != phone.id }))
        }) { Text(stringResource(R.string.device_profile_apply)) }
        TextButton(onClick = { draft = null }) { Text(stringResource(R.string.device_profile_cancel)) }
    } else {
        if (selected != null) {
            if (selected != template) Text(stringResource(R.string.device_profile_custom))
            KeyValue(stringResource(R.string.device_profile_model), selected.model)
            FingerprintPreview(selected)
        }
        if (template != null && editable) {
            TextButton(onClick = { draft = selected ?: template }) { Text(stringResource(R.string.device_profile_edit)) }
            if (ids.customDeviceProfile != null && selected != template) {
                TextButton(onClick = { onChange(ids.copy(customDeviceProfile = phone.takeIf { template.id == phone.id })) }) {
                    Text(stringResource(R.string.device_profile_reset))
                }
            }
        }
    }
}

@Composable
private fun FingerprintPreview(profile: DeviceProfile) {
    Text(stringResource(R.string.device_profile_fingerprint), style = MaterialTheme.typography.labelMedium)
    Text(profile.fingerprint(Build.VERSION.RELEASE), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun DeviceProfileFields(profile: DeviceProfile, onChange: (DeviceProfile) -> Unit) {
    ProfileField(R.string.device_profile_manufacturer, profile.manufacturer, R.string.device_profile_text_rule) { onChange(profile.copy(manufacturer = it)) }
    ProfileField(R.string.device_profile_brand, profile.brand, R.string.device_profile_token_rule) { onChange(profile.copy(brand = it)) }
    ProfileField(R.string.device_profile_model, profile.model, R.string.device_profile_text_rule) { onChange(profile.copy(model = it)) }
    ProfileField(R.string.device_profile_device, profile.device, R.string.device_profile_token_rule) { onChange(profile.copy(device = it)) }
    ProfileField(R.string.device_profile_product, profile.product, R.string.device_profile_token_rule) { onChange(profile.copy(product = it)) }
    ProfileField(R.string.device_profile_board, profile.board, R.string.device_profile_text_rule) { onChange(profile.copy(board = it)) }
    ProfileField(R.string.device_profile_hardware, profile.hardware, R.string.device_profile_text_rule) { onChange(profile.copy(hardware = it)) }
    ProfileField(R.string.device_profile_build_id, profile.build.id, R.string.device_profile_token_rule) { onChange(profile.copy(build = profile.build.copy(id = it))) }
    ProfileField(R.string.device_profile_build_incremental, profile.build.incremental, R.string.device_profile_token_rule) { onChange(profile.copy(build = profile.build.copy(incremental = it))) }
    ProfileField(R.string.device_profile_build_type, profile.build.type, R.string.device_profile_token_rule) { onChange(profile.copy(build = profile.build.copy(type = it))) }
    ProfileField(R.string.device_profile_build_tags, profile.build.tags, R.string.device_profile_token_rule) { onChange(profile.copy(build = profile.build.copy(tags = it))) }
    ProfileField(R.string.device_profile_build_host, profile.build.host, R.string.device_profile_text_rule) { onChange(profile.copy(build = profile.build.copy(host = it))) }
    ProfileField(R.string.device_profile_build_user, profile.build.user, R.string.device_profile_text_rule) { onChange(profile.copy(build = profile.build.copy(user = it))) }
    ProfileField(R.string.device_profile_build_socmodel, profile.build.socModel.orEmpty(), R.string.device_profile_soc_rule) { onChange(profile.copy(build = profile.build.copy(socModel = it.ifEmpty { null }))) }
}

@Composable
private fun ProfileField(@StringRes label: Int, value: String, @StringRes rule: Int, onValue: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(stringResource(label)) },
        supportingText = { Text(stringResource(rule)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}
