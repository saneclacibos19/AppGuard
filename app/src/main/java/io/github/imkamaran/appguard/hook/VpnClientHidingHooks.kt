package io.github.imkamaran.appguard.hook

import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.NetworkCapabilities
import de.robv.android.xposed.XposedBridge
import io.github.imkamaran.appguard.policy.AuditAction
import io.github.imkamaran.appguard.policy.Category
import io.github.imkamaran.appguard.policy.EffectivePolicy
import io.github.imkamaran.appguard.policy.Feature
import io.github.imkamaran.appguard.policy.Mode
import io.github.imkamaran.appguard.policy.Outcome

/**
 * Hides the VPN and proxy clients the user selected for this policy from package queries, so an app
 * cannot list installed VPN clients. Other apps and the client itself keep seeing everything.
 */
internal object VpnClientHidingHooks {
    private const val API = "PackageManager queries"
    private val IMPL = runCatching { Class.forName("android.app.ApplicationPackageManager") }.getOrNull()

    private fun hidden(policy: EffectivePolicy): Set<String> =
        if (policy.vpnVisibility == Mode.RESTRICT) policy.hiddenClientPackages else emptySet()

    fun install(rt: HookRuntime): String {
        val impl = IMPL ?: return "skipped: ApplicationPackageManager not found"
        val hooked = runCatching {
            XposedBridge.hookAllMethods(impl, "getInstalledApplications", filterList(rt, "getInstalledApplications") {
                (it as? ApplicationInfo)?.packageName
            })
            XposedBridge.hookAllMethods(impl, "getInstalledPackages", filterList(rt, "getInstalledPackages") {
                (it as? PackageInfo)?.packageName
            })
            XposedBridge.hookAllMethods(impl, "queryIntentServices", filterList(rt, "queryIntentServices") {
                ((it as? android.content.pm.ResolveInfo)?.serviceInfo?.packageName)
            })
            XposedBridge.hookAllMethods(impl, "getPackagesForUid", object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                override val hasAfter = true
                override fun accepts(param: MethodHookParam) = false

                override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                    val names = hidden(policy)
                    val result = param.result as? Array<*> ?: return
                    val kept = result.filterNot { it is String && it in names }
                    if (kept.size != result.size) {
                        runtime.record(policy, Category.VPN_VISIBILITY, API, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                        param.result = kept.toTypedArray()
                    }
                }
            })
            XposedBridge.hookAllMethods(impl, "getPackageInfo", object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                override val hasAfter = true
                override fun accepts(param: MethodHookParam) = false

                override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                    val name = param.args.firstOrNull() as? String ?: return
                    if (name !in hidden(policy)) return
                    runtime.record(policy, Category.VPN_VISIBILITY, API, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                    param.result = null
                    param.throwable = PackageManager.NameNotFoundException(name)
                }
            })
            XposedBridge.hookAllMethods(impl, "getApplicationInfo", object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                override val hasAfter = true
                override fun accepts(param: MethodHookParam) = false

                override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                    val name = param.args.firstOrNull() as? String ?: return
                    if (name !in hidden(policy)) return
                    runtime.record(policy, Category.VPN_VISIBILITY, API, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                    param.result = null
                    param.throwable = PackageManager.NameNotFoundException(name)
                }
            })
        }
        return if (hooked.isSuccess) "hooked: $API" else "skipped: package hooks unavailable"
    }

    private fun filterList(rt: HookRuntime, api: String, nameOf: (Any?) -> String?) =
        object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
            override val hasAfter = true
            override fun accepts(param: MethodHookParam) = false

            override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                val names = hidden(policy)
                if (names.isEmpty()) return
                @Suppress("UNCHECKED_CAST")
                val list = param.result as? List<Any?> ?: return
                val kept = list.filterNot { nameOf(it) in names }
                if (kept.size == list.size) return
                runtime.record(policy, Category.VPN_VISIBILITY, api, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                param.result = kept
            }
        }
}
