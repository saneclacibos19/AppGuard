package io.github.imkamaran.appguard.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.imkamaran.appguard.R
import io.github.imkamaran.appguard.policy.AuditAction
import io.github.imkamaran.appguard.policy.Category
import io.github.imkamaran.appguard.policy.Feature
import io.github.imkamaran.appguard.policy.Mode
import io.github.imkamaran.appguard.policy.Outcome
import io.github.imkamaran.appguard.policy.PolicyTemplate
import io.github.imkamaran.appguard.policy.ContactSource
import io.github.imkamaran.appguard.policy.SensorGroup

/** The string resource behind [Category.label], for code that runs outside a composition. */
fun Category.labelRes(): Int = when (this) {
    Category.LOCATION -> R.string.category_location
    Category.CLIPBOARD -> R.string.category_clipboard
    Category.IDENTIFIERS -> R.string.category_identifiers
    Category.SENSORS -> R.string.category_sensors
    Category.SYSTEM -> R.string.category_system
    Category.NETWORK -> R.string.category_network
    Category.CONTACTS -> R.string.category_contacts
    Category.TELEPHONY -> R.string.category_telephony
    Category.VPN_VISIBILITY -> R.string.category_vpn
    Category.ISOLATION -> R.string.category_isolation
}

/** Resource-backed names for the enums shown in the UI; the policy module stays language-neutral. */
@Composable
fun Category.label(): String = stringResource(labelRes())

@Composable
fun AuditAction.label(): String = stringResource(
    when (this) {
        AuditAction.OBSERVED -> R.string.action_observed
        AuditAction.RESTRICTED -> R.string.action_restricted
        AuditAction.SIMULATED -> R.string.action_simulated
        AuditAction.HOOK_INSTALLED -> R.string.action_hook_installed
        AuditAction.HOOK_FAILED -> R.string.action_hook_failed
        AuditAction.HOOK_ERROR -> R.string.action_hook_error
    },
)

@Composable
fun Feature.title(): String = stringResource(
    when (this) {
        Feature.ANDROID_ID -> R.string.feat_android_id
        Feature.DEVICE_INFO -> R.string.feat_device_info
        Feature.LOCATION -> R.string.feat_location
        Feature.CLIPBOARD -> R.string.feat_clipboard
        Feature.SENSORS -> R.string.feat_sensors
        Feature.NETWORK -> R.string.feat_network
        Feature.VPN_VISIBILITY -> R.string.feat_vpn
        Feature.ISOLATION -> R.string.feat_isolation
        Feature.CONTACTS -> R.string.feat_contacts
        Feature.TELEPHONY -> R.string.feat_telephony
        Feature.CRASH_GUARD -> R.string.feat_crash_guard
    },
)

/** Built-in presets get a translated name; a user's own template keeps the name they typed. */
@Composable
fun PolicyTemplate.displayName(): String = when (id) {
    "builtin.strict" -> stringResource(R.string.tpl_strict)
    "builtin.personal" -> stringResource(R.string.tpl_personal)
    "builtin.antitrack" -> stringResource(R.string.tpl_antitrack)
    "builtin.clipboard" -> stringResource(R.string.tpl_clipboard)
    "builtin.audit" -> stringResource(R.string.tpl_audit)
    "builtin.isolated" -> stringResource(R.string.tpl_isolated)
    "builtin.novpn" -> stringResource(R.string.tpl_novpn)
    else -> name
}

@Composable
fun Mode.label(): String = stringResource(
    when (this) {
        Mode.DEFAULT -> R.string.mode_default
        Mode.ALLOW -> R.string.mode_allow
        Mode.RESTRICT -> R.string.mode_restrict
        Mode.SIMULATE -> R.string.mode_simulate
    },
)

@Composable
fun ContactSource.localizedEntry(): Triple<String, String, String> {
    val (labelRes, descriptionRes) = when (id) {
        "contacts" -> R.string.contact_source_contacts to R.string.contact_source_contacts_desc
        "call_log" -> R.string.contact_source_call_log to R.string.contact_source_call_log_desc
        "calendar" -> R.string.contact_source_calendar to R.string.contact_source_calendar_desc
        else -> return Triple(id, label, description)
    }
    return Triple(id, stringResource(labelRes), stringResource(descriptionRes))
}

@Composable
fun SensorGroup.localizedEntry(): Triple<String, String, String> {
    val (labelRes, descriptionRes) = when (id) {
        "motion" -> R.string.sensor_group_motion to R.string.sensor_group_motion_desc
        "compass" -> R.string.sensor_group_compass to R.string.sensor_group_compass_desc
        "environment" -> R.string.sensor_group_environment to R.string.sensor_group_environment_desc
        "activity" -> R.string.sensor_group_activity to R.string.sensor_group_activity_desc
        "body" -> R.string.sensor_group_body to R.string.sensor_group_body_desc
        else -> return Triple(id, label, description)
    }
    return Triple(id, stringResource(labelRes), stringResource(descriptionRes))
}

@Composable
fun Outcome.label(): String = stringResource(
    when (this) {
        Outcome.SUCCEEDED -> R.string.outcome_succeeded
        Outcome.FAILED -> R.string.outcome_failed
        Outcome.UNDETERMINED -> R.string.outcome_undetermined
    },
)
