package io.github.imkamaran.appguard.config

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import android.util.Log
import io.github.imkamaran.appguard.ModuleStatus
import io.github.imkamaran.appguard.apps.RootShell
import io.github.imkamaran.appguard.policy.AppPolicy
import io.github.imkamaran.appguard.policy.ConfigState
import io.github.imkamaran.appguard.policy.GlobalSettings
import io.github.imkamaran.appguard.policy.IdentifierPolicy
import io.github.imkamaran.appguard.policy.PolicySchema
import io.github.imkamaran.appguard.policy.ProtectedPackages
import io.github.imkamaran.appguard.policy.PolicyTemplate
import io.github.imkamaran.appguard.policy.RestartAdvisor
import io.github.imkamaran.appguard.policy.SyntheticIds
import io.github.imkamaran.appguard.policy.Templates
import io.github.imkamaran.appguard.policy.UiSettings
import io.github.imkamaran.appguard.policy.VpnVisibilityPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import java.io.File
import java.util.concurrent.Executors

data class PublishStatus(
    /** True when hooked processes can read a configuration at all. */
    val remoteAvailable: Boolean,
    val lastPublishedAt: Long = 0L,
    /** Each package has its own file, readable by that app's UID only. */
    val perAppFiles: Boolean = false,
    val error: String? = null,
)

/**
 * Source of truth for policies.
 *
 * - Canonical copy: `files/config.json`, written atomically. Survives the module being inactive.
 * - Published copy: the "policies" SharedPreferences opened with MODE_WORLD_READABLE. With
 *   `xposedsharedprefs` LSPosed/Vector stores that file in its own directory and lets only
 *   processes in the module's scope read it (no world-readable file in app data). Every change,
 *   and every start of this app, republishes the complete config and removes stale keys.
 */
class PolicyRepository(context: Context) {
    private val appContext = context.applicationContext
    private val file = AtomicFile(File(appContext.filesDir, "config.json"))
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "AppGuard-config") }
    private val channel = PolicyChannel(appContext)

    private val _state = MutableStateFlow(readCanonical())
    val state: StateFlow<ConfigState> = _state.asStateFlow()

    private val _publish = MutableStateFlow(PublishStatus(remoteAvailable = false))
    val publishStatus: StateFlow<PublishStatus> = _publish.asStateFlow()

    fun policy(packageName: String): AppPolicy? = _state.value.policies[packageName]

    /** Creates the policy on first edit, with a fresh identity seed. */
    fun updatePolicy(packageName: String, transform: (AppPolicy) -> AppPolicy) {
        require(PolicySchema.isValidPackageName(packageName)) { "invalid package name" }
        require(!ProtectedPackages.isProtected(packageName)) { "protected package" }
        mutate { s ->
            val current = s.policies[packageName] ?: newPolicy(packageName)
            val now = System.currentTimeMillis()
            var next = sanitizeVpn(transform(current)).copy(packageName = packageName, updatedAt = now)
            if (RestartAdvisor.startupFieldsDiffer(current, next)) {
                next = next.copy(startupChangedAt = now)
            }
            s.copy(policies = s.policies + (packageName to next))
        }
    }

    fun removePolicy(packageName: String) = mutate { s -> s.copy(policies = s.policies - packageName) }

    fun updateGlobal(transform: (GlobalSettings) -> GlobalSettings) =
        mutate { s -> s.copy(global = PolicySchema.sanitize(transform(s.global))) }

    fun updateUi(transform: (UiSettings) -> UiSettings) = mutate { s -> s.copy(ui = transform(s.ui)) }

    /** Recovery: switch every policy off (kept for later re-enabling). */
    fun disableAllPolicies() = mutate { s ->
        s.copy(policies = s.policies.mapValues { (_, p) -> p.copy(enabled = false, updatedAt = System.currentTimeMillis()) })
    }

    fun rotateIdentity(packageName: String) = updatePolicy(packageName) {
        it.copy(identifiers = it.identifiers.copy(seed = SyntheticIds.newSeed()))
    }

    /** Re-publishes the current config, e.g. after the module was activated. */
    fun republish() = io.execute { publish(_state.value) }

    /** Rewrites the framework's injection scope from the current policies; for the settings button. */
    suspend fun syncScope(): Result<Int>? = ScopeSync.sync(ScopeSync.targets(_state.value), force = true)

    fun addTemplate(template: PolicyTemplate) = mutate { s ->
        val sanitized = Templates.sanitize(template)
        val updated = s.templates.filter { it.id != sanitized.id } + sanitized
        s.copy(templates = updated.take(Templates.MAX_USER_TEMPLATES))
    }

    fun removeTemplate(id: String) = mutate { s ->
        s.copy(templates = s.templates.filter { it.id != id })
    }

    fun bulkApplyTemplate(packages: List<String>, template: PolicyTemplate) = mutate { s ->
        val now = System.currentTimeMillis()
        val updated = s.policies.toMutableMap()
        packages.filter { PolicySchema.isValidPackageName(it) && !ProtectedPackages.isProtected(it) }.forEach { pkg ->
            val existing = updated[pkg]
            val next = Templates.apply(template, existing ?: newPolicy(pkg)).copy(packageName = pkg, updatedAt = now)
            updated[pkg] = stampStartupChange(existing, next, now)
        }
        s.copy(policies = updated)
    }

    /**
     * Stops the running processes of [packages] so they pick up the current revision, and clears
     * their restart marker. Fails only when nothing at all could be stopped.
     */
    suspend fun restartOutdated(packages: List<String>): Result<Int> {
        var lastError: Throwable? = null
        val stopped = packages.filter { pkg ->
            if (!PolicySchema.isValidPackageName(pkg) || ProtectedPackages.isProtected(pkg)) return@filter false
            val r = RootShell.forceStop(pkg)
            if (r.isFailure) lastError = r.exceptionOrNull()
            r.isSuccess
        }
        if (stopped.isNotEmpty()) {
            mutate { s ->
                s.copy(policies = s.policies.mapValues { (pkg, policy) ->
                    // Nothing is running with the older revision any more, so the app no longer
                    // needs a restart: the next start reads what is saved now.
                    if (pkg in stopped) policy.copy(startupChangedAt = 0L) else policy
                })
            }
        }
        return if (stopped.isEmpty() && lastError != null) Result.failure(lastError!!) else Result.success(stopped.size)
    }

    /** Drops the policy and every setting of [packages], leaving them unprotected. */
    fun bulkReset(packages: List<String>) = mutate { s ->
        val targets = packages.filter { PolicySchema.isValidPackageName(it) && !ProtectedPackages.isProtected(it) }.toSet()
        if (targets.isEmpty()) s else s.copy(policies = s.policies - targets)
    }

    private fun stampStartupChange(old: AppPolicy?, next: AppPolicy, now: Long) =
        if (RestartAdvisor.startupFieldsDiffer(old, next)) next.copy(startupChangedAt = now) else next

    /**
     * Adopts a validated backup. The revision is written to the canonical file first and published
     * after that; if either step fails, the configuration that is still on disk stays in effect and
     * the failure is returned instead of a green "restored".
     */
    fun importConfig(config: ConfigState): Result<Unit> {
        val adopted = try {
            PolicySchema.adopt(config)
        } catch (e: Exception) {
            return Result.failure(IllegalStateException(e.message ?: "The backup cannot be adopted"))
        }
        val previous = _state.value
        try {
            writeCanonicalOrThrow(adopted)
        } catch (e: Exception) {
            _state.value = previous
            _publish.value = _publish.value.copy(error = "The restored configuration could not be saved: ${e.message}")
            return Result.failure(e)
        }
        _state.value = adopted
        publish(adopted)
        return Result.success(Unit)
    }

    fun cleanUninstalledPolicies(installed: Set<String>): Int {
        if (installed.isEmpty()) return 0
        val before = _state.value.policies.size
        mutate { s -> s.copy(policies = s.policies.filterKeys { it in installed }) }
        return before - _state.value.policies.size
    }

    private fun sanitizeVpn(policy: AppPolicy) = policy.copy(
        vpnVisibility = policy.vpnVisibility.copy(clients = VpnVisibilityPolicy.sanitizeClients(policy.vpnVisibility.clients)),
    )

    private fun newPolicy(packageName: String) = AppPolicy(
        packageName = packageName,
        identifiers = IdentifierPolicy(seed = SyntheticIds.newSeed()),
    )

    private fun mutate(change: (ConfigState) -> ConfigState) {
        _state.update(change)
        val snapshot = _state.value
        io.execute {
            try {
                writeCanonicalOrThrow(snapshot)
                publish(snapshot)
            } catch (e: java.io.IOException) {
                // Do not publish what is not on disk: the previous revision stays in effect, and the
                // screen must learn about it instead of showing an edit that was never saved.
                Log.e(TAG, "failed to save the configuration; keeping the saved revision", e)
                _state.value = readCanonical()
                _publish.value = _publish.value.copy(error = "The change could not be saved; the saved revision is still in effect.")
            }
        }
    }

    private fun readCanonical(): ConfigState {
        if (!file.baseFile.exists()) return ConfigState()
        return try {
            val raw = file.readFully().toString(Charsets.UTF_8)
            val decoded = PolicySchema.json.decodeFromString(ConfigState.serializer(), raw)
            // A file from a newer version must not be reinterpreted field by field.
            if (!PolicySchema.isSupportedSchema(decoded.schema)) throw IllegalArgumentException("Unsupported policy schema ${decoded.schema}")
            // Drop records whose key and content disagree, or that name protected packages.
            decoded.copy(
                global = PolicySchema.sanitize(decoded.global),
                policies = decoded.policies.mapValues { (_, v) -> sanitizeVpn(v) }.filter { (k, v) ->
                    k == v.packageName && PolicySchema.isValidPackageName(k) && !ProtectedPackages.isProtected(k)
                },
            )
        } catch (e: SerializationException) {
            quarantine(e)
        } catch (e: IllegalArgumentException) {
            quarantine(e)
        } catch (e: java.io.IOException) {
            quarantine(e)
        }
    }

    /** Keeps a corrupt file for inspection and starts from defaults (all policies off). */
    private fun quarantine(e: Exception): ConfigState {
        Log.e(TAG, "config.json unreadable; starting with defaults", e)
        runCatching { file.baseFile.copyTo(File(appContext.filesDir, "config.corrupt.json"), overwrite = true) }
        return ConfigState()
    }

    /** Throws when the revision is not on disk, so callers decide whether to publish or roll back. */
    private fun writeCanonicalOrThrow(state: ConfigState) {
        val out = file.startWrite()
        try {
            out.write(PolicySchema.json.encodeToString(ConfigState.serializer(), state).toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: java.io.IOException) {
            file.failWrite(out)
            throw e
        }
    }

    /**
     * Hands each package its own file, readable by that app's UID only (see [PolicyChannel]).
     * A failure to isolate is reported without writing a shared copy.
     */
    private fun publish(state: ConfigState) {
        if (!ModuleStatus.isActive) {
            _publish.value = PublishStatus(remoteAvailable = false, error = "Module not active: hooked apps cannot read the configuration.")
            return
        }
        // The framework must inject the module into the apps this revision covers, not into the
        // list someone ticked by hand earlier.
        runBlocking { ScopeSync.sync(ScopeSync.targets(state)) }
        val status = runBlocking { channel.publish(state) }
        _publish.value = PublishStatus(
            remoteAvailable = status.perApp,
            lastPublishedAt = if (status.perApp) System.currentTimeMillis() else _publish.value.lastPublishedAt,
            perAppFiles = status.perApp,
            error = status.error,
        )
    }

    private companion object {
        const val TAG = "AppGuard"
    }
}
