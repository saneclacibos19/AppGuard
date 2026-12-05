package io.github.imkamaran.appguard.config

import io.github.imkamaran.appguard.apps.RootShell
import io.github.imkamaran.appguard.policy.ConfigState
import io.github.imkamaran.appguard.policy.PolicySchema
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Keeps the framework's injection scope in step with the policies.
 *
 * A manager can read a module's declared scope only from the APK manifest, which is fixed at build
 * time, so the list is written through the framework's own CLI instead: the module is injected into
 * exactly the apps whose policy is enabled, without ticking them by hand.
 */
object ScopeSync {
    private const val CLI = "/data/adb/lspd/cli"

    /** Newest list this app wrote, so a republish with the same policies costs no root call. */
    private val written = AtomicReference<List<String>>(emptyList())

    /** Packages the module has to be injected into: every app whose policy is enabled. */
    fun targets(config: ConfigState): List<String> =
        config.policies.values.filter { it.enabled }.map { it.packageName }.sorted()

    /**
     * Overwrites the module's scope with [packages]. Returns null when the framework's CLI is not
     * installed, and a failure when it refused; nothing is reported to the user either way unless
     * [force] is set by a button.
     */
    suspend fun sync(packages: List<String>, force: Boolean = false): Result<Int>? {
        val entries = packages.sorted()
        if (!force && entries == written.get()) return Result.success(entries.size)
        return withContext(Dispatchers.IO) {
            val available = RootShell.run("test -x $CLI && echo yes").getOrNull()?.contains("yes") == true
            if (!available) return@withContext null
            val args = entries.joinToString(" ") { "$it/0" }
            val result = RootShell.run("$CLI scope set ${PolicySchema.MODULE_PACKAGE} $args")
            if (result.isSuccess) written.set(entries)
            result.map { entries.size }
        }
    }
}
