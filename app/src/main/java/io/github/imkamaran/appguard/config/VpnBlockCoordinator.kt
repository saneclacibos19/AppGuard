package io.github.imkamaran.appguard.config

import android.content.Context
import android.content.pm.PackageManager
import io.github.imkamaran.appguard.policy.ConfigState
import io.github.imkamaran.appguard.policy.Mode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class VpnBlockStatus(
    /** Loopback endpoints currently blocked across all policies. */
    val rules: Int = 0,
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

    private val _status = MutableStateFlow(VpnBlockStatus())
    val status: StateFlow<VpnBlockStatus> = _status.asStateFlow()

    fun start() {
        if (job != null) return
        job = scope.launch {
            policies.state.collect { config ->
                val desired = try {
                    desired(config)
                } catch (e: Exception) {
                    _status.value = VpnBlockStatus(error = e.message ?: "Could not read the configuration")
                    return@collect
                }
                if (desired == lastApplied) return@collect
                VpnLoopbackFirewall.reconcile(desired).fold(
                    onSuccess = {
                        lastApplied = desired
                        _status.value = VpnBlockStatus(rules = desired.values.sumOf { it.size })
                    },
                    onFailure = { e -> _status.value = VpnBlockStatus(error = e.message ?: "Local port blocking failed") },
                )
            }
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
}
