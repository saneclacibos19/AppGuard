package io.github.imkamaran.appguard.hook

import android.app.AndroidAppHelper
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.pm.VersionedPackage
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import de.robv.android.xposed.XposedBridge
import io.github.imkamaran.appguard.policy.AuditAction
import io.github.imkamaran.appguard.policy.Category
import io.github.imkamaran.appguard.policy.EffectivePolicy
import io.github.imkamaran.appguard.policy.Feature
import io.github.imkamaran.appguard.policy.Mode
import io.github.imkamaran.appguard.policy.Outcome

/**
 * Hides packages from this process's package queries: the VPN and proxy clients chosen for the
 * policy, and, with the empty profile, every third-party package. Only queries are filtered.
 * Intents, the system chooser, the file picker and file access are left alone, so sharing and
 * saving keep working.
 */
internal object VpnClientHidingHooks {
    private const val API = "PackageManager queries"
    private val IMPL = runCatching { Class.forName("android.app.ApplicationPackageManager") }.getOrNull()

    private fun hiddenClients(policy: EffectivePolicy): Set<String> =
        if (policy.vpnVisibility == Mode.RESTRICT) policy.hiddenClientPackages else emptySet()

    /** The package a lookup argument names; `getPackageInfo` also takes a [VersionedPackage]. */
    private fun nameOf(arg: Any?): String? = when (arg) {
        is String -> arg
        is VersionedPackage -> arg.packageName
        else -> null
    }

    /** Flags of [name], or 0 when the manager already treats it as absent. */
    private fun flagsOf(name: String): Int = runCatching {
        AndroidAppHelper.currentApplication()?.packageManager?.getApplicationInfo(name, 0)?.flags
    }.getOrNull() ?: 0

    /** True when a query result for [name] must disappear under this policy. */
    private fun hide(policy: EffectivePolicy, name: String?, flags: Int, selfPackage: String): Boolean {
        if (name == null) return false
        if (name in hiddenClients(policy)) return true
        return !keepVisible(name, flags, selfPackage, policy.emptyProfile)
    }

    private fun record(rt: HookRuntime, policy: EffectivePolicy, api: String) {
        // The empty profile owns these hooks whenever it is on, so the audit says which one acted.
        val category = if (policy.emptyProfile) Category.ISOLATION else Category.VPN_VISIBILITY
        rt.record(policy, category, api, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
    }

    fun install(rt: HookRuntime): String {
        val impl = IMPL ?: return "skipped: ApplicationPackageManager not found"
        val self = rt.packageName
        val hooked = runCatching {
            XposedBridge.hookAllMethods(
                impl,
                "getInstalledApplications",
                filterList(rt, "getInstalledApplications") { (it as? ApplicationInfo)?.let { ai -> ai.packageName to ai.flags } },
            )
            XposedBridge.hookAllMethods(
                impl,
                "getInstalledPackages",
                filterList(rt, "getInstalledPackages") { (it as? PackageInfo)?.let { pi -> pi.packageName to (pi.applicationInfo?.flags ?: 0) } },
            )
            XposedBridge.hookAllMethods(
                impl,
                "queryIntentServices",
                filterList(rt, "queryIntentServices") {
                    val ri = it as? ResolveInfo
                    (ri?.serviceInfo?.packageName ?: ri?.activityInfo?.packageName) to (ri?.serviceInfo?.applicationInfo?.flags ?: 0)
                },
            )
            XposedBridge.hookAllMethods(
                impl,
                "queryBroadcastReceivers",
                filterList(rt, "queryBroadcastReceivers") {
                    val ri = it as? ResolveInfo
                    (ri?.activityInfo?.packageName ?: ri?.serviceInfo?.packageName) to
                        (ri?.activityInfo?.applicationInfo?.flags ?: 0)
                },
            )
            XposedBridge.hookAllMethods(
                impl,
                "queryIntentActivities",
                filterList(rt, "queryIntentActivities") {
                    val ri = it as? ResolveInfo
                    (ri?.activityInfo?.packageName ?: ri?.serviceInfo?.packageName) to (ri?.activityInfo?.applicationInfo?.flags ?: 0)
                },
            )

            XposedBridge.hookAllMethods(impl, "resolveActivity", singleResult(rt, "resolveActivity") { param, policy ->
                val ri = param.result as? ResolveInfo ?: return@singleResult false
                hide(policy, ri.activityInfo?.packageName, ri.activityInfo?.applicationInfo?.flags ?: 0, self)
            })
            XposedBridge.hookAllMethods(impl, "resolveService", singleResult(rt, "resolveService") { param, policy ->
                val ri = param.result as? ResolveInfo ?: return@singleResult false
                hide(policy, ri.serviceInfo?.packageName, ri.serviceInfo?.applicationInfo?.flags ?: 0, self)
            })

            XposedBridge.hookAllMethods(impl, "getPackageInfo", object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                override val hasAfter = true
                override fun accepts(param: MethodHookParam) = false

                override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                    val name = nameOf(param.args.firstOrNull()) ?: return
                    val flags = (param.result as? PackageInfo)?.applicationInfo?.flags ?: 0
                    if (!hide(policy, name, flags, self)) return
                    record(rt, policy, API)
                    param.result = null
                    param.throwable = PackageManager.NameNotFoundException(name)
                }
            })

            XposedBridge.hookAllMethods(impl, "getApplicationInfo", object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                override val hasAfter = true
                override fun accepts(param: MethodHookParam) = false

                override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                    val name = param.args.firstOrNull() as? String ?: return
                    val flags = (param.result as? ApplicationInfo)?.flags ?: 0
                    if (!hide(policy, name, flags, self)) return
                    record(rt, policy, API)
                    param.result = null
                    param.throwable = PackageManager.NameNotFoundException(name)
                }
            })

            XposedBridge.hookAllMethods(impl, "getPackagesForUid", object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                override val hasAfter = true
                override fun accepts(param: MethodHookParam) = false

                override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                    if (hiddenClients(policy).isEmpty() && !policy.emptyProfile) return
                    val result = param.result as? Array<*> ?: return
                    // Judge every name with the same rule as the list queries, so a system package stays
                    // reachable through its uid and a hidden one does not leak through it.
                    val kept = result.filterNot { it is String && hide(policy, it, flagsOf(it), self) }
                    if (kept.size == result.size) return
                    record(rt, policy, "getPackagesForUid")
                    param.result = kept.toTypedArray()
                }
            })

            XposedBridge.hookAllMethods(impl, "getPackageUid", object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                override val hasAfter = true
                override fun accepts(param: MethodHookParam) = false

                override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                    val name = nameOf(param.args.firstOrNull()) ?: return
                    if (!hide(policy, name, flagsOf(name), self)) return
                    record(rt, policy, "getPackageUid")
                    param.result = null
                    param.throwable = PackageManager.NameNotFoundException(name)
                }
            })

            XposedBridge.hookAllMethods(impl, "getLaunchIntentForPackage", object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                override val hasAfter = true
                override fun accepts(param: MethodHookParam) = false

                override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                    val name = param.args.firstOrNull() as? String ?: return
                    if (param.result == null) return
                    // The result Intent carries no flags, so ask the manager; a hidden package answers
                    // with NameNotFoundException here, which reads as "not installed".
                    if (!hide(policy, name, flagsOf(name), self)) return
                    record(rt, policy, "getLaunchIntentForPackage")
                    param.result = null
                }
            })
        }
        return if (hooked.isSuccess) "hooked: $API" else "skipped: package hooks unavailable"
    }

    private fun singleResult(rt: HookRuntime, api: String, hidden: (MethodHookParam, EffectivePolicy) -> Boolean) =
        object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
            override val hasAfter = true
            override fun accepts(param: MethodHookParam) = false

            override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                if (param.result == null) return
                if (!hidden(param, policy)) return
                record(rt, policy, api)
                param.result = null
            }
        }

    private fun filterList(rt: HookRuntime, api: String, describe: (Any?) -> Pair<String?, Int>?) =
        object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
            override val hasAfter = true
            override fun accepts(param: MethodHookParam) = false

            override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                if (hiddenClients(policy).isEmpty() && !policy.emptyProfile) return
                @Suppress("UNCHECKED_CAST")
                val list = param.result as? List<Any?> ?: return
                val self = rt.packageName
                val kept = list.filterNot { item -> describe(item)?.let { (name, flags) -> hide(policy, name, flags, self) } == true }
                if (kept.size == list.size) return
                record(rt, policy, api)
                param.result = kept
            }
        }

    /**
     * System packages always stay visible; so does the app this policy belongs to. An unknown name is
     * left visible: hiding what we cannot identify would break queries we do not understand.
     */
    internal fun keepVisible(pkg: String?, flags: Int, selfPackage: String, emptyProfile: Boolean): Boolean =
        pkg == null || !emptyProfile || pkg == selfPackage || (flags and ApplicationInfo.FLAG_SYSTEM) != 0

}
