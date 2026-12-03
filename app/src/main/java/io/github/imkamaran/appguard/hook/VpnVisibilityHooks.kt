package io.github.imkamaran.appguard.hook

import android.net.NetworkCapabilities
import de.robv.android.xposed.XposedBridge
import io.github.imkamaran.appguard.policy.AuditAction
import io.github.imkamaran.appguard.policy.Category
import io.github.imkamaran.appguard.policy.EffectivePolicy
import io.github.imkamaran.appguard.policy.Feature
import io.github.imkamaran.appguard.policy.Mode
import io.github.imkamaran.appguard.policy.Outcome

internal object VpnVisibilityHooks {
    private const val API = "NetworkCapabilities.hasTransport"

    fun install(rt: HookRuntime): String {
        val method = NetworkCapabilities::class.java.getDeclaredMethod("hasTransport", Int::class.javaPrimitiveType)
        XposedBridge.hookMethod(method, object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
            override val hasAfter = true
            override fun accepts(param: MethodHookParam) = false // No policy lookup before the original call.

            override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                if (param.args[0] != NetworkCapabilities.TRANSPORT_VPN || policy.vpnVisibility != Mode.RESTRICT ||
                    param.hasThrowable() || param.result != true
                ) return
                runtime.record(policy, Category.VPN_VISIBILITY, API, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                param.result = false
            }
        })
        val interfaceApi = "NetworkInterface.getNetworkInterfaces"
        val status = runCatching {
            XposedBridge.hookMethod(java.net.NetworkInterface::class.java.getDeclaredMethod("getNetworkInterfaces"),
                object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                    override val hasAfter = true
                    override fun accepts(param: MethodHookParam) = false

                    override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                        if (policy.vpnVisibility != Mode.RESTRICT || param.hasThrowable()) return
                        val interfaces = param.result as? java.util.Enumeration<*> ?: return
                        val entries = interfaces.toList()
                        // shortcut: recognizes conventional Android TUN names, not arbitrary VPN interfaces.
                        val visible = entries.filterNot { entry ->
                            (entry as? java.net.NetworkInterface)?.name?.let { name ->
                                name.startsWith("tun") && name.drop(3).let { it.isNotEmpty() && it.all(Char::isDigit) }
                            } == true
                        }
                        param.result = java.util.Collections.enumeration(visible)
                        if (visible.size != entries.size) {
                            runtime.record(policy, Category.VPN_VISIBILITY, interfaceApi, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                        }
                    }
                })
        }
        return if (status.isSuccess) "hooked: $API, $interfaceApi" else "hooked: $API only; interface hook unavailable"
    }
}
