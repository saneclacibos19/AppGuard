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
    private const val CAPABILITIES_API = "NetworkCapabilities.getTransportInfo/hasCapability"

    /** Bit [NetworkCapabilities.TRANSPORT_VPN] in the hidden transport bitmask. */
    private val TRANSPORT_TYPES = runCatching {
        NetworkCapabilities::class.java.getDeclaredField("mTransportTypes").apply { isAccessible = true }
    }.getOrNull()

    private fun isVpnNetwork(capabilities: Any): Boolean {
        val types = TRANSPORT_TYPES ?: return false
        return runCatching {
            types.getLong(capabilities) and (1L shl NetworkCapabilities.TRANSPORT_VPN) != 0L
        }.getOrDefault(false)
    }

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
        val capabilities = runCatching {
            XposedBridge.hookMethod(NetworkCapabilities::class.java.getDeclaredMethod("getTransportInfo"),
                object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                    override val hasAfter = true
                    override fun accepts(param: MethodHookParam) = false

                    override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                        if (policy.vpnVisibility != Mode.RESTRICT || param.hasThrowable()) return
                        if (param.result == null || !isVpnNetwork(param.thisObject)) return
                        runtime.record(policy, Category.VPN_VISIBILITY, CAPABILITIES_API, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                        param.result = null
                    }
                })
            XposedBridge.hookMethod(
                NetworkCapabilities::class.java.getDeclaredMethod("hasCapability", Int::class.javaPrimitiveType),
                object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                    override val hasAfter = true
                    override fun accepts(param: MethodHookParam) = false

                    override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                        if (policy.vpnVisibility != Mode.RESTRICT || param.hasThrowable() || param.result == true) return
                        if (param.args[0] != NetworkCapabilities.NET_CAPABILITY_NOT_VPN || !isVpnNetwork(param.thisObject)) return
                        runtime.record(policy, Category.VPN_VISIBILITY, CAPABILITIES_API, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                        // The app sees an ordinary network; the VPN transport itself stays hidden by the other hooks.
                        param.result = true
                    }
                })
        }
        val hooked = listOf(status.isSuccess, capabilities.isSuccess).count { it }
        return if (hooked == 2) "hooked: $API, $interfaceApi, $CAPABILITIES_API" else "hooked: $API only; some optional hooks unavailable"
    }
}
