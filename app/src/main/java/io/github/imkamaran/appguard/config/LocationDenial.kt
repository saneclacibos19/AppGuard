package io.github.imkamaran.appguard.config

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import io.github.imkamaran.appguard.apps.RootShell
import io.github.imkamaran.appguard.policy.ConfigState
import io.github.imkamaran.appguard.policy.Mode
import io.github.imkamaran.appguard.policy.PermissionState
import io.github.imkamaran.appguard.policy.PolicySchema
import io.github.imkamaran.appguard.policy.ProtectedPackages
import io.github.imkamaran.appguard.policy.SystemDenial
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Observed Android runtime grants, not an assertion that all access paths are blocked. */
data class SystemDenialStatus(
    val packageName: String = "",
    val observed: Map<String, PermissionState> = emptyMap(),
    val sharedUid: List<String> = emptyList(),
    val busy: Boolean = false,
    val error: String? = null,
) {
    val granted: List<String> get() = observed.values.filter { it.granted }.map { it.permission }
    val denied: List<String> get() = observed.values.filterNot { it.granted }.map { it.permission }
}

/** Companion-side, revoke-only reconciliation for the current Android user. */
class LocationDenial(context: Context, private val policies: PolicyRepository) {
    private val pm = context.applicationContext.packageManager
    private val userId = SystemDenial.userId(android.os.Process.myUid())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val _status = MutableStateFlow(SystemDenialStatus())
    val status: StateFlow<SystemDenialStatus> = _status.asStateFlow()

    fun desired(packageName: String): Boolean = desiredPermissions(policies.state.value, packageName).isNotEmpty()

    internal fun start() {
        scope.launch {
            var previous = emptyMap<String, List<String>>()
            policies.state.map { config ->
                config.policies.keys.associateWith { desiredPermissions(config, it) }.filterValues { it.isNotEmpty() }
            }.distinctUntilChanged().collect { active ->
                for ((pkg, permissions) in active) {
                    if (previous[pkg] != permissions) reconcile(pkg, select = false)
                }
                previous = active
            }
        }
    }

    /** Check actual grants and reapply the saved policy, if active. Never grant anything. */
    suspend fun refresh(packageName: String) = reconcile(packageName, select = true)

    private suspend fun reconcile(packageName: String, select: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val show = select || _status.value.packageName == packageName || _status.value.packageName.isEmpty()
            if (show) _status.value = SystemDenialStatus(packageName, busy = true)
            val result = try {
                checkPermissions(packageName)
            } catch (e: CancellationException) {
                if (show) _status.value = _status.value.copy(busy = false)
                throw e
            } catch (e: Exception) {
                SystemDenialStatus(packageName, error = e.message ?: "Could not check Android permissions")
            }
            if (show) _status.value = result
        }
    }

    private suspend fun checkPermissions(packageName: String): SystemDenialStatus {
        val status = SystemDenialStatus(packageName)
        if (!canTarget(packageName)) return status.copy(error = "AppGuard does not change this package's permissions")
        val info = packageInfo(packageName)
        val uid = info.applicationInfo?.uid
        if (uid == null || SystemDenial.userId(uid) != userId) {
            return status.copy(error = "Package is not installed in this Android user")
        }
        val before = observed(info)
        val requested = desiredPermissions(policies.state.value, packageName)
        val current = status.copy(observed = before)
        if (requested.isEmpty()) return current

        // Fail closed if root cannot prove the package owns its UID in this user.
        val listing = RootShell.run("[ \"\$(id -u)\" = 0 ] && pm list packages -U --user $userId")
            .getOrElse { return current.copy(error = "Root privileges required to verify/revoke Android permissions: ${it.message}") }
        val owners = uidPackages(listing, uid)
        if (owners != setOf(packageName) || info.sharedUserId != null) {
            return current.copy(sharedUid = owners.toList(), error = if (owners.size > 1 || info.sharedUserId != null) {
                "AppGuard does not revoke permissions for a shared UID"
            } else "Could not verify the package UID in this Android user")
        }

        val failures = mutableListOf<String>()
        for (permission in requested) {
            if (before[permission]?.granted != true) continue
            if (permission !in desiredPermissions(policies.state.value, packageName)) continue
            val latest = packageInfo(packageName)
            if (latest.applicationInfo?.uid != uid || latest.sharedUserId != null || latest.lastUpdateTime != info.lastUpdateTime) {
                return current.copy(error = "Package changed during the check; check again")
            }
            RootShell.run("pm revoke --user $userId $packageName $permission").onFailure {
                failures += "$permission: ${it.message}"
            }
        }
        val verified = packageInfo(packageName)
        if (verified.applicationInfo?.uid != uid || verified.lastUpdateTime != info.lastUpdateTime) {
            return status.copy(error = "Package changed during the check; check again")
        }
        val after = observed(verified)
        val stillGranted = desiredPermissions(policies.state.value, packageName).filter { after[it]?.granted == true }
        return current.copy(observed = after, error = if (stillGranted.isEmpty()) null else {
            "Android permissions still granted: ${stillGranted.joinToString()}" +
                if (failures.isEmpty()) "" else ". ${failures.joinToString("; ")}"
        })
    }

    private fun packageInfo(packageName: String): PackageInfo =
        pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))

    private fun observed(info: PackageInfo): Map<String, PermissionState> {
        val names = info.requestedPermissions ?: return emptyMap()
        val flags = checkNotNull(info.requestedPermissionsFlags)
        return names.mapIndexedNotNull { index, name ->
            if (name !in allPermissions) null else {
                name to PermissionState(name, (flags[index] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0)
            }
        }.toMap()
    }
}

private fun canTarget(packageName: String) =
    PolicySchema.isValidPackageName(packageName) && !ProtectedPackages.isProtected(packageName)

private val location = androidPermissions("ACCESS_BACKGROUND_LOCATION", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION")
private val contacts = androidPermissions("READ_CONTACTS", "WRITE_CONTACTS", "GET_ACCOUNTS")
private val media = androidPermissions(
    "READ_MEDIA_VISUAL_USER_SELECTED", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "READ_MEDIA_AUDIO",
    "ACCESS_MEDIA_LOCATION", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE",
)
private val allPermissions = (location + contacts + media).toSet()

private fun androidPermissions(vararg names: String) = names.map { "android.permission.$it" }

internal fun desiredPermissions(config: ConfigState, packageName: String): List<String> {
    if (!config.global.masterEnabled || !canTarget(packageName)) return emptyList()
    val policy = config.policies[packageName]?.takeIf { it.enabled } ?: return emptyList()
    return buildList {
        if (policy.location.mode == Mode.RESTRICT && policy.location.systemDenial) addAll(location)
        if (policy.contacts.mode == Mode.RESTRICT && policy.contacts.systemDenial) addAll(contacts)
        if (policy.mediaSystemDenial) addAll(media)
    }
}

internal fun uidPackages(listing: String, uid: Int): Set<String> = listing.lineSequence()
    .map { it.trim() }
    .filter { it.startsWith("package:") && it.endsWith(" uid:$uid") }
    .map { it.removePrefix("package:").substringBefore(" uid:") }
    .toSet()
