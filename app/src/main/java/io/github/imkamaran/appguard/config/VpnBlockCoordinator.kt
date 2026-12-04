package io.github.imkamaran.appguard.config

import android.content.Context
import android.content.pm.PackageManager
import android.util.AtomicFile
import io.github.imkamaran.appguard.policy.ConfigState
import io.github.imkamaran.appguard.policy.FirewallOwnership
import io.github.imkamaran.appguard.policy.PolicySchema
import io.github.imkamaran.appguard.policy.Mode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException

data class VpnBlockStatus(
    /** Loopback endpoints currently blocked across all policies. */
    val rules: Int = 0,
    /** Chains found in the kernel that this installation does not own; they are never deleted. */
    val unknownChains: List<String> = emptyList(),
    val error: String? = null,
)

/**
 * Keeps the root firewall rules in step with the configuration: only enabled RESTRICT policies with
 * a confirmed client port produce rules, and the target must own its UID exclusively.
 */
class VpnBlockCoordinator(context: Context, private val policies: PolicyRepository) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var lastApplied: Map<Int, Set<LoopbackEndpoint>>? = null

    private val ownershipFile = AtomicFile(File(appContext.filesDir, OWNERSHIP_FILE))

    private val _status = MutableStateFlow(VpnBlockStatus())
    val status: StateFlow<VpnBlockStatus> = _status.asStateFlow()

    private val reconcileLock = Mutex()

    fun start() {
        if (job != null) return
        job = scope.launch { policies.state.collect { reconcile() } }
    }

    /** Package changes can change the UID without changing the configured policy. */
    fun refreshNow() {
        scope.launch { reconcile(force = true) }
    }

    private suspend fun reconcile(force: Boolean = false) = reconcileLock.withLock {
        try {
            val desired = desired(policies.state.value)
            if (!force && desired == lastApplied) return@withLock
            lastApplied = null
            val owned = readOwnership()
            val result = VpnLoopbackFirewall.reconcile(desired, owned).getOrThrow()
            if (owned != result.ownership) writeOwnership(result.ownership)
            _status.value = VpnBlockStatus(
                rules = result.rules,
                unknownChains = result.unknown.sorted(),
            )
            lastApplied = desired
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _status.value = VpnBlockStatus(error = e.message ?: "Local port blocking failed")
        }
    }

    /** Only chains this installation wrote down are ever removed; see [FirewallOwnership]. */
    private fun readOwnership(): FirewallOwnership = try {
        if (!ownershipFile.baseFile.exists()) FirewallOwnership()
        else PolicySchema.json.decodeFromString(FirewallOwnership.serializer(), ownershipFile.readFully().toString(Charsets.UTF_8))
    } catch (e: Exception) {
        // Keep the unreadable record instead of silently forgetting what this installation owned.
        runCatching { ownershipFile.baseFile.copyTo(File(ownershipFile.baseFile.parentFile, "$OWNERSHIP_FILE.corrupt"), overwrite = true) }
        throw IOException("The firewall ownership record could not be read", e)
    }

    private fun writeOwnership(ownership: FirewallOwnership) {
        val out = ownershipFile.startWrite()
        try {
            out.write(PolicySchema.json.encodeToString(FirewallOwnership.serializer(), ownership).toByteArray(Charsets.UTF_8))
            ownershipFile.finishWrite(out)
        } catch (e: IOException) {
            ownershipFile.failWrite(out)
            throw IOException("The firewall ownership record could not be written", e)
        }
    }

    private fun desired(config: ConfigState): Map<Int, Set<LoopbackEndpoint>> {
        if (!config.global.masterEnabled) return emptyMap()
        val pm = appContext.packageManager
        val out = mutableMapOf<Int, MutableSet<LoopbackEndpoint>>()
        for (policy in config.policies.values) {
            if (!policy.enabled || policy.vpnVisibility.mode != Mode.RESTRICT) continue
            val ports = policy.vpnVisibility.clients.flatMap { it.ports }
            if (ports.isEmpty()) continue
            val uid = try {
                pm.getPackageUid(policy.packageName, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                continue
            }
            if (pm.getPackagesForUid(uid)?.size != 1) continue
            val set = out.getOrPut(uid) { mutableSetOf() }
            for (port in ports) {
                try {
                    set += LoopbackEndpoint(port.address, port.port)
                } catch (_: IllegalArgumentException) {
                    // Sanitized on write; skip anything that still does not parse.
                }
            }
        }
        return out
    }

    private companion object {
        const val OWNERSHIP_FILE = "firewall-owned.json"
    }
}
